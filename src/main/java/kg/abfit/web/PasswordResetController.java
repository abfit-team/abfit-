package kg.abfit.web;

import kg.abfit.service.BusinessException;
import kg.abfit.service.PasswordResetService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Восстановление пароля по email (ТЗ 4.1): запрос ссылки и установка нового пароля. Доступно гостю. */
@Controller
public class PasswordResetController {

    private final PasswordResetService reset;

    public PasswordResetController(PasswordResetService reset) {
        this.reset = reset;
    }

    @GetMapping("/forgot-password")
    public String forgotForm() {
        return "forgot-password";
    }

    /** Ответ одинаков для любого email: нельзя выяснить, зарегистрирован ли адрес. */
    @PostMapping("/forgot-password")
    public String forgot(@RequestParam(required = false, defaultValue = "") String email, RedirectAttributes ra) {
        reset.request(email);
        Flash.success(ra, "forgot.sent");
        return "redirect:/forgot-password";
    }

    @GetMapping("/reset-password")
    public String resetForm(@RequestParam(required = false, defaultValue = "") String token, Model model) {
        model.addAttribute("token", token);
        model.addAttribute("valid", reset.isValid(token));
        return "reset-password";
    }

    @PostMapping("/reset-password")
    public String doReset(@RequestParam(required = false, defaultValue = "") String token,
                          @RequestParam(required = false, defaultValue = "") String password,
                          @RequestParam(required = false, defaultValue = "") String confirmPassword,
                          Model model, RedirectAttributes ra) {
        try {
            reset.reset(token, password, confirmPassword);
        } catch (BusinessException e) {
            model.addAttribute("token", token);
            model.addAttribute("valid", reset.isValid(token));
            model.addAttribute("errorKey", e.getKey());
            return "reset-password";
        }
        Flash.success(ra, "reset.done");
        return "redirect:/login";
    }
}
