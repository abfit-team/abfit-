package kg.abfit.web;

import jakarta.validation.Valid;
import kg.abfit.domain.Attendance;
import kg.abfit.repo.HallRepository;
import kg.abfit.service.*;
import kg.abfit.service.PersonalTrainingService.RequestData;
import kg.abfit.web.forms.PersonalRequestForm;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDateTime;

/**
 * Персональные тренировки (ТЗ 4.2, 4.3).
 * Клиент: запрос со страницы тренера, «Мои персональные» и отмена до оплаты.
 * Тренер: новые запросы (принять с указанием зала / отклонить), запланированные, история, отметка посещаемости.
 * Права по ролям заданы в SecurityConfig; владение запросом проверяет PersonalTrainingService.
 */
@Controller
public class PersonalTrainingController {

    private static final int PAGE_SIZE = 15;

    private final PersonalTrainingService personal;
    private final CatalogService catalog;
    private final HallRepository halls;
    private final PaymentService payments;
    private final PaymentGateway gateway;

    public PersonalTrainingController(PersonalTrainingService personal, CatalogService catalog, HallRepository halls,
                                      PaymentService payments, PaymentGateway gateway) {
        this.personal = personal;
        this.catalog = catalog;
        this.halls = halls;
        this.payments = payments;
        this.gateway = gateway;
    }

    // ---------- клиент ----------

    @GetMapping("/trainers/{id}/request")
    public String requestForm(@PathVariable Long id, Model model) {
        model.addAttribute("form", new PersonalRequestForm());
        requestModel(model, id);
        return "personal-request";
    }

    @PostMapping("/trainers/{id}/request")
    public String request(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user,
                          @Valid @ModelAttribute("form") PersonalRequestForm form, BindingResult result,
                          Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                personal.create(user, id, new RequestData(form.getTypeId(), form.getStart(), form.getComment()));
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            requestModel(model, id);
            return "personal-request";
        }
        Flash.success(ra, "flash.personal.sent");
        return "redirect:/account/personal";
    }

    @GetMapping("/account/personal")
    public String myRequests(@AuthenticationPrincipal AppUserDetails user,
                             @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        model.addAttribute("requests", personal.forClient(user.getId(), page, PAGE_SIZE));
        model.addAttribute("cancelHours", personal.cancelHours());
        return "account-personal";
    }

    @PostMapping("/account/personal/{id}/cancel")
    public String cancel(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            RefundOutcome outcome = personal.cancelByClient(user, id);
            Flash.success(ra, switch (outcome) {
                case REFUNDED -> "flash.personal.cancelledRefunded";
                case MANUAL -> "flash.personal.cancelledManual";
                default -> "flash.personal.cancelled";
            });
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/account/personal";
    }

    /** Оплата принятой тренировки: создаёт платёж и перенаправляет на страницу платёжной системы. */
    @PostMapping("/account/personal/{id}/pay")
    public String pay(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            String ref = payments.createForPersonal(user.getId(), id);
            return "redirect:" + gateway.checkoutUrl(ref);
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/account/personal";
    }

    /** Клиент согласен на время, которое предложил тренер: запрос принимается, дальше обычная оплата. */
    @PostMapping("/account/personal/{id}/proposal/agree")
    public String agreeProposal(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.agreeProposal(user, id);
            Flash.success(ra, "flash.personal.proposalAgreed");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/account/personal";
    }

    /** Клиент отказывается от предложенного времени: запрос отменяется. */
    @PostMapping("/account/personal/{id}/proposal/reject")
    public String rejectProposal(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.rejectProposal(user, id);
            Flash.success(ra, "flash.personal.proposalRejected");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/account/personal";
    }

    // ---------- тренер ----------

    @GetMapping("/trainer/requests")
    public String inbox(@AuthenticationPrincipal AppUserDetails user,
                        @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        PersonalTrainingService.TrainerInbox inbox = personal.inbox(user.getId());
        model.addAttribute("incoming", inbox.incoming());
        model.addAttribute("planned", inbox.planned());
        model.addAttribute("history", personal.history(user.getId(), page, PAGE_SIZE));
        model.addAttribute("halls", halls.findAllByOrderByNameAsc());
        return "trainer/requests";
    }

    @PostMapping("/trainer/requests/{id}/accept")
    public String accept(@PathVariable Long id, @RequestParam(required = false) Long hallId,
                         @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.accept(user, id, hallId);
            Flash.success(ra, "flash.personal.accepted");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/trainer/requests";
    }

    /** Тренер предлагает другое время и зал вместо запрошенного. */
    @PostMapping("/trainer/requests/{id}/propose")
    public String propose(@PathVariable Long id,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime start,
                          @RequestParam(required = false) Long hallId,
                          @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.propose(user, id, start, hallId);
            Flash.success(ra, "flash.personal.proposed");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/trainer/requests";
    }

    @PostMapping("/trainer/requests/{id}/decline")
    public String decline(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String reason,
                          @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.decline(user, id, reason);
            Flash.success(ra, "flash.personal.declined");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/trainer/requests";
    }

    @PostMapping("/trainer/requests/{id}/attendance")
    public String attendance(@PathVariable Long id, @RequestParam(required = false) Attendance value,
                             @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.markAttendance(user, id, value);
            Flash.success(ra, "flash.attendance.saved");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (OptimisticLockingFailureException e) {
            Flash.error(ra, "personal.error.conflict");
        }
        return "redirect:/trainer/requests";
    }

    private void requestModel(Model model, Long trainerId) {
        model.addAttribute("trainer", catalog.trainer(trainerId));
        model.addAttribute("types", personal.personalTypes());
        model.addAttribute("minLeadHours", PersonalTrainingService.MIN_LEAD_HOURS);
        model.addAttribute("duration", PersonalTrainingService.DURATION_MINUTES);
        model.addAttribute("payHours", personal.payHours());
        model.addAttribute("cancelHours", personal.cancelHours());
    }
}
