package kg.abfit.web;

import jakarta.validation.Valid;
import kg.abfit.domain.Attendance;
import kg.abfit.domain.ClassSession;
import kg.abfit.domain.Level;
import kg.abfit.domain.Role;
import kg.abfit.domain.SessionStatus;
import kg.abfit.service.*;
import kg.abfit.service.SessionService.SessionData;
import kg.abfit.web.forms.SessionForm;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Групповые занятия: создание, перенос, отмена. Один контроллер обслуживает и кабинет тренера (/trainer/sessions),
 * и админ-панель (/admin/sessions): доступ к префиксам ограничен в SecurityConfig, а тренер дополнительно
 * проверяется на владение занятием в SessionService.
 */
@Controller
public class SessionCabinetController {

    private static final int PAGE_SIZE = 15;
    /** За сколько дней показывать прошедшие занятия (вкладка «Прошедшие» — для отметки посещаемости). */
    private static final int PAST_DAYS = 14;

    private final SessionService sessions;
    private final TrainerService trainers;
    private final CatalogService catalog;
    private final AdminCatalogService adminCatalog;
    private final AttendanceService attendance;

    public SessionCabinetController(SessionService sessions, TrainerService trainers, CatalogService catalog,
                                    AdminCatalogService adminCatalog, AttendanceService attendance) {
        this.sessions = sessions;
        this.trainers = trainers;
        this.catalog = catalog;
        this.adminCatalog = adminCatalog;
        this.attendance = attendance;
    }

    private static boolean isAdmin(AppUserDetails u) { return u.getRole() == Role.ADMIN; }

    private static String base(AppUserDetails u) { return isAdmin(u) ? "/admin/sessions" : "/trainer/sessions"; }

    // ---------- список ----------

    @GetMapping({"/trainer/sessions", "/admin/sessions"})
    public String list(@AuthenticationPrincipal AppUserDetails user,
                       @RequestParam(required = false, defaultValue = "0") int page,
                       @RequestParam(required = false, defaultValue = "upcoming") String period,
                       @RequestParam(required = false, defaultValue = "") String trainer,
                       @RequestParam(required = false, defaultValue = "") String type,
                       @RequestParam(required = false, defaultValue = "") String hall,
                       @RequestParam(required = false, defaultValue = "") String status,
                       @RequestParam(required = false, defaultValue = "") String from,
                       @RequestParam(required = false, defaultValue = "") String to, Model model) {
        boolean past = "past".equals(period);
        for (String name : new String[]{"fTrainer", "fType", "fHall", "fStatus", "fFrom", "fTo"}) {
            model.addAttribute(name, "");
        }
        if (isAdmin(user)) {
            // таблица администратора с фильтрами по тренеру, типу, залу, статусу и датам (ТЗ 4.4)
            Long trainerId = idOrNull(trainer);
            Long typeId = idOrNull(type);
            Long hallId = idOrNull(hall);
            SessionStatus st = Filters.enumOf(SessionStatus.class, status);
            var fromDate = Filters.date(from);
            var toDate = Filters.date(to);
            model.addAttribute("sessions", sessions.search(new SessionService.SessionFilter(period, trainerId, typeId,
                    hallId, st, fromDate, toDate), PAST_DAYS, page, PAGE_SIZE));
            model.addAttribute("fTrainer", trainerId == null ? "" : String.valueOf(trainerId));
            model.addAttribute("fType", typeId == null ? "" : String.valueOf(typeId));
            model.addAttribute("fHall", hallId == null ? "" : String.valueOf(hallId));
            model.addAttribute("fStatus", st == null ? "" : st.name());
            model.addAttribute("fFrom", Filters.dateText(fromDate));
            model.addAttribute("fTo", Filters.dateText(toDate));
            model.addAttribute("trainerOptions", sessions.trainerOptions());
            model.addAttribute("typeOptions", sessions.typeOptions());
            model.addAttribute("hallOptions", sessions.hallOptions());
            model.addAttribute("statuses", SessionStatus.values());
        } else {
            Long trainerProfileId = trainers.profileOf(user.getId()).getId();
            model.addAttribute("sessions", past
                    ? sessions.recent(trainerProfileId, PAST_DAYS, page, PAGE_SIZE)
                    : sessions.upcoming(trainerProfileId, page, PAGE_SIZE));
        }
        model.addAttribute("past", past);
        model.addAttribute("pastDays", PAST_DAYS);
        model.addAttribute("base", base(user));
        model.addAttribute("cabinet", isAdmin(user) ? "admin" : "trainer");
        return "cabinet/sessions";
    }

    private static Long idOrNull(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------- создание ----------

    @GetMapping({"/trainer/sessions/new", "/admin/sessions/new"})
    public String newForm(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("form", new SessionForm());
        formModel(model, user, null);
        return "cabinet/session-form";
    }

    @PostMapping({"/trainer/sessions", "/admin/sessions"})
    public String create(@AuthenticationPrincipal AppUserDetails user,
                         @Valid @ModelAttribute("form") SessionForm form, BindingResult result,
                         Model model, RedirectAttributes ra) {
        Long trainerProfileId = null;
        if (isAdmin(user)) {
            if (form.getTrainerId() == null) {
                result.rejectValue("trainerId", "NotNull");
            } else {
                trainerProfileId = form.getTrainerId();
            }
        } else {
            trainerProfileId = trainers.profileOf(user.getId()).getId();
        }
        if (!result.hasErrors()) {
            try {
                sessions.create(toData(form), trainerProfileId, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            formModel(model, user, null);
            return "cabinet/session-form";
        }
        Flash.success(ra, "flash.session.created");
        return "redirect:" + base(user);
    }

    // ---------- перенос / правка ----------

    @GetMapping({"/trainer/sessions/{id}/edit", "/admin/sessions/{id}/edit"})
    public String editForm(@AuthenticationPrincipal AppUserDetails user, @PathVariable Long id, Model model) {
        ClassSession s = sessions.getForEdit(id, user);
        SessionData d = sessions.toData(s);
        SessionForm f = new SessionForm();
        f.setTypeId(d.typeId());
        f.setTrainerId(s.getTrainer().getId());
        f.setHallId(d.hallId());
        f.setStart(d.start());
        f.setDurationMinutes(d.durationMinutes());
        f.setLevel(d.level());
        f.setCapacity(d.capacity());
        model.addAttribute("form", f);
        formModel(model, user, s);
        return "cabinet/session-form";
    }

    @PostMapping({"/trainer/sessions/{id}/edit", "/admin/sessions/{id}/edit"})
    public String update(@AuthenticationPrincipal AppUserDetails user, @PathVariable Long id,
                         @Valid @ModelAttribute("form") SessionForm form, BindingResult result,
                         Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                sessions.update(id, toData(form), user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            formModel(model, user, sessions.getForEdit(id, user));
            return "cabinet/session-form";
        }
        Flash.success(ra, "flash.session.updated");
        return "redirect:" + base(user);
    }

    // ---------- отмена ----------

    @PostMapping({"/trainer/sessions/{id}/cancel", "/admin/sessions/{id}/cancel"})
    public String cancel(@AuthenticationPrincipal AppUserDetails user, @PathVariable Long id, RedirectAttributes ra) {
        try {
            sessions.cancel(id, user);
            Flash.success(ra, "flash.session.cancelled");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:" + base(user);
    }

    // ---------- список записавшихся и посещаемость (этап 60%) ----------

    /** Список записавшихся: имя и цель тренировок. Тренеру — свои занятия, администратору — любые (просмотр). */
    @GetMapping({"/trainer/sessions/{id}", "/admin/sessions/{id}"})
    public String roster(@AuthenticationPrincipal AppUserDetails user, @PathVariable Long id, Model model) {
        model.addAttribute("roster", attendance.roster(user, id));
        model.addAttribute("base", base(user));
        model.addAttribute("cabinet", isAdmin(user) ? "admin" : "trainer");
        model.addAttribute("markWindowDays", AttendanceService.MARK_WINDOW_DAYS);
        return "cabinet/session-roster";
    }

    /** Отметка посещаемости тренером: параметры вида a_{bookingId}=ATTENDED|NO_SHOW. */
    @PostMapping("/trainer/sessions/{id}/attendance")
    public String markAttendance(@AuthenticationPrincipal AppUserDetails user, @PathVariable Long id,
                                 @RequestParam Map<String, String> params, RedirectAttributes ra) {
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
            attendance.mark(user, id, marks);
            Flash.success(ra, "flash.attendance.saved");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/trainer/sessions/" + id;
    }

    // ---------- вспомогательное ----------

    private static SessionData toData(SessionForm f) {
        return new SessionData(f.getTypeId(), f.getHallId(), f.getStart(), f.getDurationMinutes(),
                f.getLevel(), f.getCapacity());
    }

    /** Справочники и режим страницы (создание или правка) для общего шаблона session-form. */
    private void formModel(Model model, AppUserDetails user, ClassSession editing) {
        model.addAttribute("halls", adminCatalog.halls());
        model.addAttribute("types", catalog.groupTypes());
        model.addAttribute("levels", Level.values());
        model.addAttribute("admin", isAdmin(user));
        if (isAdmin(user)) {
            model.addAttribute("trainers", catalog.trainers());
        }
        model.addAttribute("base", base(user));
        model.addAttribute("cabinet", isAdmin(user) ? "admin" : "trainer");
        model.addAttribute("editing", editing != null);
        if (editing != null) {
            model.addAttribute("sessionId", editing.getId());
            model.addAttribute("sessionTitle", editing.getTrainingType().getName());
            model.addAttribute("sessionTrainer", editing.getTrainer().getUser().getFullName());
        }
    }
}
