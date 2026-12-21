package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BookingService;
import kg.abfit.service.BusinessException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Запись на групповое занятие. Сначала страница подтверждения с предупреждением, что групповую запись
 * отменить нельзя (ТЗ 4.2), затем POST с самой записью. Доступ — только роль CLIENT (SecurityConfig).
 */
@Controller
public class BookingController {

    private final BookingService bookings;

    public BookingController(BookingService bookings) {
        this.bookings = bookings;
    }

    @GetMapping("/schedule/{id}/book")
    public String confirm(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("p", bookings.preview(user.getId(), id));
        return "book-confirm";
    }

    @PostMapping("/schedule/{id}/book")
    public String book(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            bookings.book(user.getId(), id);
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
            return "redirect:/schedule";
        } catch (ConcurrencyFailureException | DataIntegrityViolationException e) {
            // одновременное изменение (например, два запроса списывают последнее занятие абонемента)
            Flash.error(ra, "booking.error.conflict");
            return "redirect:/schedule";
        }
        Flash.success(ra, "flash.booking.done");
        return "redirect:/account/schedule";
    }
}
