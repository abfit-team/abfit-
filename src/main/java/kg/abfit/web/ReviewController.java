package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.service.ReviewService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Отзывы и оценки тренеров (этап 80%): клиент оставляет отзыв по посещённому занятию, тренер смотрит свой
 * рейтинг и опубликованные отзывы. Доступ к /account/reviews — только клиенту, к /trainer/reviews — только тренеру
 * (правила в SecurityConfig).
 */
@Controller
public class ReviewController {

    private static final int PAGE_SIZE = 10;

    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping("/account/reviews")
    public String clientPage(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("lessons", reviews.reviewable(user.getId()));
        model.addAttribute("mine", reviews.mine(user.getId()));
        return "account-reviews";
    }

    @PostMapping("/account/reviews")
    public String submit(@AuthenticationPrincipal AppUserDetails user, @RequestParam String kind,
                         @RequestParam Long lessonId, @RequestParam(required = false, defaultValue = "0") int rating,
                         @RequestParam(required = false, defaultValue = "") String text, RedirectAttributes ra) {
        try {
            reviews.submit(user, kind, lessonId, rating, text);
            Flash.success(ra, "flash.review.sent");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/account/reviews";
    }

    @GetMapping("/trainer/reviews")
    public String trainerPage(@AuthenticationPrincipal AppUserDetails user,
                              @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        model.addAttribute("data", reviews.forTrainerUser(user.getId(), page, PAGE_SIZE));
        return "trainer/reviews";
    }
}
