package kg.abfit.web;

import kg.abfit.domain.Level;
import kg.abfit.domain.Role;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BookingService;
import kg.abfit.service.CatalogService;
import kg.abfit.service.ScheduleService;
import kg.abfit.service.Views.SessionView;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** Расписание с фильтрами по дате, типу, тренеру и уровню; для каждого занятия видны свободные места. */
@Controller
public class ScheduleController {

    private static final int PAGE_SIZE = 10;

    private final ScheduleService schedule;
    private final CatalogService catalog;
    private final BookingService bookings;

    public ScheduleController(ScheduleService schedule, CatalogService catalog, BookingService bookings) {
        this.schedule = schedule;
        this.catalog = catalog;
        this.bookings = bookings;
    }

    @GetMapping("/schedule")
    public String schedule(@RequestParam(required = false, defaultValue = "") String date,
                           @RequestParam(required = false, defaultValue = "") String type,
                           @RequestParam(required = false, defaultValue = "") String trainer,
                           @RequestParam(required = false, defaultValue = "") String level,
                           @RequestParam(required = false, defaultValue = "0") int page,
                           @AuthenticationPrincipal AppUserDetails user,
                           Model model) {
        // Некорректные значения фильтров просто игнорируются
        LocalDate parsedDate = parseDate(date);
        Long typeId = parseLong(type);
        Long trainerId = parseLong(trainer);
        Level parsedLevel = parseLevel(level);

        Page<SessionView> sessions = schedule.search(parsedDate, typeId, trainerId, parsedLevel, page, PAGE_SIZE);

        model.addAttribute("sessions", sessions);
        if (user != null && user.getRole() == Role.CLIENT) {
            // занятия, на которые клиент уже записан: вместо кнопки «Записаться» показываем «Вы записаны»
            model.addAttribute("myBookedIds", bookings.bookedSessionIds(user.getId(),
                    sessions.getContent().stream().map(SessionView::id).toList()));
        }
        model.addAttribute("types", catalog.groupTypes());
        model.addAttribute("trainers", catalog.trainers());
        model.addAttribute("levels", Level.values());
        // значения фильтров в виде строк — для формы и ссылок пагинации
        model.addAttribute("qDate", parsedDate == null ? "" : parsedDate.toString());
        model.addAttribute("qType", typeId == null ? "" : typeId.toString());
        model.addAttribute("qTrainer", trainerId == null ? "" : trainerId.toString());
        model.addAttribute("qLevel", parsedLevel == null ? "" : parsedLevel.name());
        model.addAttribute("filtered", parsedDate != null || typeId != null || trainerId != null || parsedLevel != null);
        return "schedule";
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Long parseLong(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Level parseLevel(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Level.valueOf(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
