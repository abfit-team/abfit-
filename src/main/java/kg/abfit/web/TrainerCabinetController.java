package kg.abfit.web;

import jakarta.validation.Valid;
import kg.abfit.domain.TrainerProfile;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.PersonalTrainingService;
import kg.abfit.service.SessionService;
import kg.abfit.service.TrainerService;
import kg.abfit.web.forms.TrainerProfileForm;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Кабинет тренера: обзор и публичный профиль. Занятия — в SessionCabinetController, запросы — в PersonalTrainingController. */
@Controller
public class TrainerCabinetController {

    private final TrainerService trainers;
    private final SessionService sessions;
    private final PersonalTrainingService personal;

    public TrainerCabinetController(TrainerService trainers, SessionService sessions, PersonalTrainingService personal) {
        this.trainers = trainers;
        this.sessions = sessions;
        this.personal = personal;
    }

    @GetMapping("/trainer")
    public String home(@AuthenticationPrincipal AppUserDetails user, Model model) {
        TrainerProfile profile = trainers.profileOf(user.getId());
        model.addAttribute("profile", profile);
        model.addAttribute("sessions", sessions.upcoming(profile.getId(), 0, 5).getContent());
        model.addAttribute("newRequests", personal.newCount(user.getId()));
        model.addAttribute("planned", personal.inbox(user.getId()).planned());
        return "trainer/index";
    }

    @GetMapping("/trainer/profile")
    public String profileForm(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("form", trainers.formOf(user.getId()));
        TrainerProfile profile = trainers.profileOf(user.getId());
        model.addAttribute("profileId", profile.getId());
        model.addAttribute("hasPhoto", profile.getPhotoFile() != null);
        model.addAttribute("photoVersion", profile.getPhotoFile() == null ? "" : profile.getPhotoFile().substring(0, 8));
        return "trainer/profile";
    }

    @PostMapping("/trainer/profile")
    public String saveProfile(@AuthenticationPrincipal AppUserDetails user,
                              @Valid @ModelAttribute("form") TrainerProfileForm form,
                              BindingResult result, Model model, RedirectAttributes ra) {
        if (result.hasErrors()) {
            TrainerProfile profile = trainers.profileOf(user.getId());
            model.addAttribute("profileId", profile.getId());
            model.addAttribute("hasPhoto", profile.getPhotoFile() != null);
            model.addAttribute("photoVersion", profile.getPhotoFile() == null ? "" : profile.getPhotoFile().substring(0, 8));
            return "trainer/profile";
        }
        trainers.update(user, form);
        Flash.success(ra, "flash.profile.saved");
        return "redirect:/trainer/profile";
    }

    /** Загрузка фото профиля. */
    @PostMapping("/trainer/profile/photo")
    public String uploadPhoto(@AuthenticationPrincipal AppUserDetails user,
                              @org.springframework.web.bind.annotation.RequestParam(value = "photo", required = false)
                              org.springframework.web.multipart.MultipartFile photo, RedirectAttributes ra) {
        try {
            trainers.changePhoto(user, photo);
            Flash.success(ra, "flash.photo.saved");
        } catch (kg.abfit.service.BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/trainer/profile";
    }

    @PostMapping("/trainer/profile/photo/delete")
    public String deletePhoto(@AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        trainers.removePhoto(user);
        Flash.success(ra, "flash.photo.removed");
        return "redirect:/trainer/profile";
    }
}
