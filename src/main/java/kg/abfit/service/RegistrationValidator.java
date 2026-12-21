package kg.abfit.service;

import kg.abfit.repo.UserRepository;
import kg.abfit.web.RegistrationForm;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;

import java.nio.charset.StandardCharsets;

/** Проверки регистрации, не выражаемые аннотациями (сверка паролей, уникальность email, заявка тренера). */
@Component
public class RegistrationValidator {

    private final UserRepository users;
    private final FileStorageService files;

    public RegistrationValidator(UserRepository users, FileStorageService files) {
        this.users = users;
        this.files = files;
    }

    public void validate(RegistrationForm f, BindingResult br) {
        if (!br.hasFieldErrors("password") && f.getPassword() != null) {
            // BCrypt работает с первыми 72 байтами пароля
            if (f.getPassword().getBytes(StandardCharsets.UTF_8).length > 72) {
                br.rejectValue("password", "password.toolong");
            }
        }
        if (!br.hasFieldErrors("password") && f.getPassword() != null
                && !f.getPassword().equals(f.getConfirmPassword())) {
            br.rejectValue("confirmPassword", "password.mismatch");
        }
        if (!br.hasFieldErrors("email") && f.getEmail() != null
                && users.existsByEmailIgnoreCase(f.getEmail().trim())) {
            br.rejectValue("email", "email.taken");
        }
        if (f.isTrainer()) {
            if (isBlank(f.getSpecialization()) && !br.hasFieldErrors("specialization")) {
                br.rejectValue("specialization", "trainer.specialization.required");
            }
            if (!br.hasFieldErrors("experienceYears")
                    && (f.getExperienceYears() == null || f.getExperienceYears() < 0 || f.getExperienceYears() > 60)) {
                br.rejectValue("experienceYears", "trainer.experience.invalid");
            }
            if (!br.hasFieldErrors("about") && (isBlank(f.getAbout()) || f.getAbout().trim().length() < 20)) {
                br.rejectValue("about", "trainer.about.invalid");
            }
            if (f.getDocument() == null || f.getDocument().isEmpty()) {
                br.rejectValue("document", "trainer.document.required");
            } else if (!files.isAllowed(f.getDocument())) {
                br.rejectValue("document", "trainer.document.invalid");
            }
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
