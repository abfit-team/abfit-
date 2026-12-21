package kg.abfit.web;

import jakarta.validation.Valid;
import kg.abfit.service.*;
import kg.abfit.service.Views.MembershipView;
import kg.abfit.web.forms.TrainerApplicationForm;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Функции клиента: «Моё расписание», абонементы (покупка с оплатой через платёжную систему), заявка тренера. Только роль CLIENT. */
@Controller
public class ClientController {

    private final MyScheduleService mySchedule;
    private final MembershipService memberships;
    private final CatalogService catalog;
    private final TrainerApplicationService applications;
    private final PaymentService payments;
    private final PaymentGateway gateway;

    public ClientController(MyScheduleService mySchedule, MembershipService memberships,
                            CatalogService catalog, TrainerApplicationService applications,
                            PaymentService payments, PaymentGateway gateway) {
        this.mySchedule = mySchedule;
        this.memberships = memberships;
        this.catalog = catalog;
        this.applications = applications;
        this.payments = payments;
        this.gateway = gateway;
    }

    // ---------- Моё расписание ----------

    @GetMapping("/account/schedule")
    public String mySchedule(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("days", mySchedule.upcomingByDay(user.getId()));
        return "account-schedule";
    }

    // ---------- абонементы ----------

    @GetMapping("/account/memberships")
    public String myMemberships(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("tickets", memberships.tickets(user.getId()));
        return "account-memberships";
    }

    /** Страница оформления: условия, расчёт скидки и итоговая цена. */
    @GetMapping("/prices/{id}/buy")
    public String buyPage(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, Model model) {
        // общий тип из каталога или индивидуальный тип именно этого клиента
        MembershipView m = catalog.membershipFor(id, user.getId());
        model.addAttribute("m", m);
        return "buy";
    }

    /**
     * Создаёт платёж и перенаправляет клиента на страницу платёжной системы. Абонемент появится
     * только после подтверждения оплаты провайдером (см. {@link PaymentService#handleCallback}).
     */
    @PostMapping("/prices/{id}/buy")
    public String buy(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            String ref = payments.create(user.getId(), id);
            return "redirect:" + gateway.checkoutUrl(ref);
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
            return "redirect:/prices";
        }
    }

    // ---------- заявка тренера ----------

    @GetMapping("/account/trainer-application")
    public String applicationForm(@AuthenticationPrincipal AppUserDetails user, Model model, RedirectAttributes ra) {
        if (!applications.canApply(user.getId(), user.getRole())) {
            Flash.error(ra, "application.error.cannotApply");
            return "redirect:/account";
        }
        model.addAttribute("form", new TrainerApplicationForm());
        return "trainer-application";
    }

    @PostMapping("/account/trainer-application")
    public String submitApplication(@AuthenticationPrincipal AppUserDetails user,
                                    @Valid @ModelAttribute("form") TrainerApplicationForm form,
                                    BindingResult result, RedirectAttributes ra) {
        applications.validate(form, result);
        if (result.hasErrors()) {
            return "trainer-application";
        }
        try {
            applications.submit(user.getId(), user.getRole(), form);
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
            return "redirect:/account";
        }
        Flash.success(ra, "flash.application.sent");
        return "redirect:/account";
    }
}
