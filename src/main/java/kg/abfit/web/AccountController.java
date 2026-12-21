package kg.abfit.web;

import kg.abfit.domain.Role;
import kg.abfit.repo.TrainerApplicationRepository;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.service.ClientProfileService;
import kg.abfit.service.Fmt;
import kg.abfit.service.MembershipService;
import kg.abfit.service.MyScheduleService;
import kg.abfit.service.PersonalTrainingService;
import kg.abfit.service.TrainerApplicationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.ZoneId;

/** Личный кабинет: для клиента — абонементы и ближайшие занятия, для тренера и администратора — вход в их разделы. */
@Controller
public class AccountController {

    private final TrainerApplicationRepository applications;
    private final TrainerApplicationService applicationService;
    private final MembershipService memberships;
    private final MyScheduleService mySchedule;
    private final ClientProfileService profiles;
    private final PersonalTrainingService personal;
    private final ZoneId clubZone;

    public AccountController(TrainerApplicationRepository applications, TrainerApplicationService applicationService,
                             MembershipService memberships, MyScheduleService mySchedule,
                             ClientProfileService profiles, PersonalTrainingService personal,
                             @Value("${app.club-zone}") String clubZone) {
        this.applications = applications;
        this.applicationService = applicationService;
        this.memberships = memberships;
        this.mySchedule = mySchedule;
        this.profiles = profiles;
        this.personal = personal;
        this.clubZone = ZoneId.of(clubZone);
    }

    @GetMapping("/account")
    public String account(@AuthenticationPrincipal AppUserDetails user, Model model) {
        var application = applications.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElse(null);
        model.addAttribute("trainerApp", application);
        if (application != null) {
            // даты хранятся в UTC, показываем во времени клуба
            model.addAttribute("appliedAt", Fmt.dateTime(application.getCreatedAt(), clubZone));
        }
        if (user.getRole() == Role.CLIENT) {
            model.addAttribute("tickets", memberships.activeTickets(user.getId()));
            model.addAttribute("nextBookings", mySchedule.upcoming(user.getId()).stream().limit(3).toList());
            model.addAttribute("canApply", applicationService.canApply(user.getId(), user.getRole()));
            model.addAttribute("goal", profiles.goalOf(user.getId()));
            model.addAttribute("personal", personal.forClient(user.getId(), 0, 3).getContent());
        }
        return "account";
    }

    /** Цель тренировок клиента — её видит тренер вместе с именем (ТЗ 4.3). */
    @PostMapping("/account/goal")
    public String saveGoal(@AuthenticationPrincipal AppUserDetails user,
                           @RequestParam(required = false, defaultValue = "") String goal, RedirectAttributes ra) {
        try {
            profiles.updateGoal(user.getId(), goal);
            Flash.success(ra, "flash.goal.saved");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/account";
    }
}
