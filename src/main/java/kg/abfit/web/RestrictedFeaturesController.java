package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Точка входа для отзывов, недоступных гостю. Гость до неё не доходит — Spring Security перенаправляет его на вход.
 * Клиента отправляем на страницу его отзывов, тренера — на страницу рейтинга, администратора — на модерацию
 * (сами страницы — {@link ReviewController} и AdminModerationController).
 */
@Controller
public class RestrictedFeaturesController {

    @GetMapping("/reviews")
    public String reviews(@AuthenticationPrincipal AppUserDetails user) {
        return switch (user.getRole()) {
            case CLIENT -> "redirect:/account/reviews";
            case TRAINER -> "redirect:/trainer/reviews";
            default -> "redirect:/admin/reviews";
        };
    }
}
