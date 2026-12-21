package kg.abfit.web.admin;

import kg.abfit.domain.Attendance;
import kg.abfit.domain.ComplaintStatus;
import kg.abfit.domain.MembershipKind;
import kg.abfit.domain.ReviewStatus;
import kg.abfit.repo.TrainerProfileRepository;
import kg.abfit.service.*;
import kg.abfit.service.Views.Option;
import kg.abfit.web.Flash;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Админ-панель, этап 80% (Болотбекова А.Р.): модерация отзывов и жалоб, обработка запросов на индивидуальные
 * абонементы, настройки N и T и напоминаний, исправление посещаемости. Весь префикс /admin/** доступен только
 * администратору (SecurityConfig); бизнес-правила и журналирование — в сервисах.
 */
@Controller
@RequestMapping("/admin")
public class AdminModerationController {

    private static final int PAGE_SIZE = 15;

    private final ReviewService reviews;
    private final ComplaintService complaints;
    private final CustomMembershipService custom;
    private final SettingsService settings;
    private final AttendanceService attendance;
    private final PersonalTrainingService personal;
    private final TrainerProfileRepository trainerProfiles;

    public AdminModerationController(ReviewService reviews, ComplaintService complaints, CustomMembershipService custom,
                                     SettingsService settings, AttendanceService attendance,
                                     PersonalTrainingService personal, TrainerProfileRepository trainerProfiles) {
        this.trainerProfiles = trainerProfiles;
        this.reviews = reviews;
        this.complaints = complaints;
        this.custom = custom;
        this.settings = settings;
        this.attendance = attendance;
        this.personal = personal;
    }

    // ---------- отзывы ----------

    @GetMapping("/reviews")
    public String reviews(@RequestParam(required = false, defaultValue = "PENDING") String status,
                          @RequestParam(required = false, defaultValue = "") String q,
                          @RequestParam(required = false, defaultValue = "") String rating,
                          @RequestParam(required = false, defaultValue = "") String trainer,
                          @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        ReviewStatus st = parse(ReviewStatus.class, status);
        Integer stars = number(rating, 1, 5);
        Long trainerId = id(trainer);
        model.addAttribute("items", reviews.adminList(st, q, stars, trainerId, page, PAGE_SIZE));
        model.addAttribute("status", st == null ? "ALL" : st.name());
        model.addAttribute("q", q);
        model.addAttribute("rating", stars == null ? "" : String.valueOf(stars));
        model.addAttribute("trainer", trainerId == null ? "" : String.valueOf(trainerId));
        model.addAttribute("trainers", trainerOptions());
        return "admin/reviews";
    }

    @PostMapping("/reviews/{id}/publish")
    public String publish(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return moderate(id, true, "", user, ra);
    }

    @PostMapping("/reviews/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String note,
                         @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return moderate(id, false, note, user, ra);
    }

    private String moderate(Long id, boolean publish, String note, AppUserDetails user, RedirectAttributes ra) {
        try {
            reviews.moderate(user, id, publish, note);
            Flash.success(ra, publish ? "flash.review.published" : "flash.review.rejected");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/reviews";
    }

    // ---------- жалобы на сообщения ----------

    @GetMapping("/complaints")
    public String complaints(@RequestParam(required = false, defaultValue = "PENDING") String status,
                             @RequestParam(required = false, defaultValue = "") String q,
                             @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        ComplaintStatus st = parse(ComplaintStatus.class, status);
        model.addAttribute("items", complaints.list(st, q, page, PAGE_SIZE));
        model.addAttribute("status", st == null ? "ALL" : st.name());
        model.addAttribute("q", q);
        return "admin/complaints";
    }

    /** Диалог открывается только по жалобе; открытие пишется в журнал (ТЗ 7.4). */
    @GetMapping("/complaints/{id}")
    public String dialog(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("dialog", complaints.openDialog(user, id));
        return "admin/complaint-dialog";
    }

    @PostMapping("/complaints/{id}/accept")
    public String accept(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return resolve(id, true, user, ra);
    }

    @PostMapping("/complaints/{id}/reject")
    public String rejectComplaint(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user,
                                  RedirectAttributes ra) {
        return resolve(id, false, user, ra);
    }

    private String resolve(Long id, boolean accept, AppUserDetails user, RedirectAttributes ra) {
        try {
            complaints.resolve(user, id, accept);
            Flash.success(ra, accept ? "flash.complaint.accepted" : "flash.complaint.rejected");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/complaints";
    }

    // ---------- индивидуальные абонементы ----------

    @GetMapping("/custom-requests")
    public String customRequests(@RequestParam(required = false, defaultValue = "0") int page, Model model) {
        model.addAttribute("pending", custom.pending(0, 50));
        model.addAttribute("history", custom.handled(page, PAGE_SIZE));
        model.addAttribute("kinds", MembershipKind.values());
        return "admin/custom-requests";
    }

    @PostMapping("/custom-requests/{id}/offer")
    public String offer(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String name,
                        @RequestParam(required = false) MembershipKind kind,
                        @RequestParam(required = false) Integer sessions, @RequestParam(required = false) Integer months,
                        @RequestParam(required = false, defaultValue = "") String price,
                        @RequestParam(required = false, defaultValue = "") String comment,
                        @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            BigDecimal amount;
            try {
                amount = new BigDecimal(price.trim().replace(',', '.'));
            } catch (NumberFormatException e) {
                throw new BusinessException("custom.error.price");
            }
            custom.offer(user, id, new CustomMembershipService.OfferData(name, kind, sessions, months, amount, comment));
            Flash.success(ra, "flash.custom.offered");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/custom-requests";
    }

    @PostMapping("/custom-requests/{id}/reject")
    public String rejectCustom(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String reason,
                               @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            custom.reject(user, id, reason);
            Flash.success(ra, "flash.custom.rejected");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/custom-requests";
    }

    // ---------- настройки N, T и напоминаний ----------

    @GetMapping("/settings")
    public String settings(Model model) {
        model.addAttribute("payHours", settings.payHours());
        model.addAttribute("cancelHours", settings.cancelHours());
        model.addAttribute("reminderHours", settings.reminderHours());
        model.addAttribute("cancelReminderHours", settings.cancelReminderHours());
        model.addAttribute("expiryDays", settings.expiryDays());
        return "admin/settings";
    }

    @PostMapping("/settings")
    public String saveSettings(@RequestParam Map<String, String> params, @AuthenticationPrincipal AppUserDetails user,
                               RedirectAttributes ra) {
        try {
            Map<String, Integer> values = new LinkedHashMap<>();
            values.put(SettingsService.PAY_HOURS, number(params.get("payHours")));
            values.put(SettingsService.CANCEL_HOURS, number(params.get("cancelHours")));
            values.put(SettingsService.REMINDER_HOURS, number(params.get("reminderHours")));
            values.put(SettingsService.CANCEL_REMINDER_HOURS, number(params.get("cancelReminderHours")));
            values.put(SettingsService.EXPIRY_DAYS, number(params.get("expiryDays")));
            settings.setAll(values, user);
            Flash.success(ra, "flash.settings.saved");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/settings";
    }

    private static int number(String value) {
        try {
            return Integer.parseInt(value == null ? "" : value.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException("settings.error.number");
        }
    }

    // ---------- исправление посещаемости ----------

    /** Исправление отметок группового занятия: параметры a_{bookingId}=ATTENDED|NO_SHOW и причина. */
    @PostMapping("/sessions/{id}/attendance")
    public String fixGroup(@PathVariable Long id, @RequestParam Map<String, String> params,
                           @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        Map<Long, Attendance> marks = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!e.getKey().startsWith("a_") || e.getValue() == null || e.getValue().isBlank()) {
                continue;
            }
            try {
                marks.put(Long.valueOf(e.getKey().substring(2)), Attendance.valueOf(e.getValue()));
            } catch (IllegalArgumentException ignored) {
                // неизвестный параметр или значение — пропускаем
            }
        }
        try {
            attendance.correct(user, id, marks, params.get("reason"));
            Flash.success(ra, "flash.attendance.fixed");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/sessions/" + id;
    }

    @GetMapping("/personal-attendance")
    public String personalAttendance(@RequestParam(required = false, defaultValue = "0") int page, Model model) {
        model.addAttribute("items", personal.adminAttendanceList(page, PAGE_SIZE));
        return "admin/personal-attendance";
    }

    @PostMapping("/personal/{id}/attendance")
    public String fixPersonal(@PathVariable Long id, @RequestParam(required = false) Attendance attendance,
                              @RequestParam(required = false, defaultValue = "") String reason,
                              @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            personal.correctAttendance(user, id, attendance, reason);
            Flash.success(ra, "flash.attendance.fixed");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/personal-attendance";
    }

    /** Список тренеров для фильтра отзывов. */
    private List<Option> trainerOptions() {
        return trainerProfiles.findAllByOrderByUserFullNameAsc().stream()
                .map(t -> new Option(t.getId(), t.getUser().getFullName())).toList();
    }

    private static Integer number(String value, int min, int max) {
        try {
            int n = Integer.parseInt(value.trim());
            return n >= min && n <= max ? n : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long id(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** «ALL» или неизвестное значение — без фильтра. */
    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
