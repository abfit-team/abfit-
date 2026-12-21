package kg.abfit.web;

import jakarta.validation.Valid;
import kg.abfit.service.LoginAttemptService;
import kg.abfit.service.RegistrationService;
import kg.abfit.service.RegistrationValidator;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Регистрация и вход. */
@Controller
public class AuthController {

    private final RegistrationService registration;
    private final RegistrationValidator validator;
    private final LoginAttemptService attempts;

    public AuthController(RegistrationService registration, RegistrationValidator validator,
                          LoginAttemptService attempts) {
        this.registration = registration;
        this.validator = validator;
        this.attempts = attempts;
    }

    @GetMapping("/login")
    public String login(Authentication auth, Model model) {
        if (isLoggedIn(auth)) {
            return "redirect:/account";
        }
        model.addAttribute("lockMinutes", attempts.getLockMinutes());
        return "login";
    }

    @GetMapping("/register")
    public String registerForm(Authentication auth, Model model) {
        if (isLoggedIn(auth)) {
            return "redirect:/account";
        }
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new RegistrationForm());
        }
        return "register";
    }

    @PostMapping("/register")
    public String register(@Valid @ModelAttribute("form") RegistrationForm form,
                           BindingResult result, RedirectAttributes ra) {
        validator.validate(form, result);
        if (result.hasErrors()) {
            return "register";
        }
        try {
            registration.register(form);
        } catch (DataIntegrityViolationException e) {
            // гонка: тот же email успели зарегистрировать между проверкой и записью
            result.rejectValue("email", "email.taken");
            return "register";
        }
        ra.addFlashAttribute("flashKey", form.isTrainer() ? "flash.registered.trainer" : "flash.registered");
        ra.addFlashAttribute("flashType", "success");
        return "redirect:/login";
    }

    private static boolean isLoggedIn(Authentication auth) {
        return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
    }
}
