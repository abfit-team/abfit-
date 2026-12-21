package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.ClassSessionRepository;
import kg.abfit.service.Views.RosterEntry;
import kg.abfit.service.Views.SessionRoster;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Список записавшихся на групповое занятие и отметка посещаемости (ТЗ 4.3).
 * <ul>
 *   <li>тренер видит о клиентах только имя и цель тренировок (ТЗ 7.4);</li>
 *   <li>отмечать «пришёл / не пришёл» может тренер этого занятия — после начала занятия и в течение
 *       {@link #MARK_WINDOW_DAYS} дней; позже исправить отметку сможет только администратор (этап 80%);</li>
 *   <li>каждая отметка и её изменение пишутся в журнал (ТЗ 4.5: «исправления посещаемости»).</li>
 * </ul>
 * Неявка занятие на абонемент не возвращает (ТЗ 4.2) — отметка на остаток не влияет.
 */
@Service
public class AttendanceService {

    /** Сколько дней после начала занятия тренер может ставить и менять отметки. */
    public static final int MARK_WINDOW_DAYS = 7;

    private final ClassSessionRepository sessions;
    private final BookingRepository bookings;
    private final AuditService audit;
    private final NotificationService notifications;

    public AttendanceService(ClassSessionRepository sessions, BookingRepository bookings, AuditService audit,
                             NotificationService notifications) {
        this.sessions = sessions;
        this.bookings = bookings;
        this.audit = audit;
        this.notifications = notifications;
    }

    /** Список записавшихся. Администратор видит любое занятие (только просмотр), тренер — только свои. */
    @Transactional(readOnly = true)
    public SessionRoster roster(AppUserDetails actor, Long sessionId) {
        ClassSession s = sessions.findById(sessionId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        boolean owner = s.getTrainer().getUser().getId().equals(actor.getId());
        if (!owner && actor.getRole() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        List<RosterEntry> clients = bookings.findBySessionIdAndStatusOrderByClientFullNameAsc(s.getId(), BookingStatus.ACTIVE)
                .stream()
                .map(b -> new RosterEntry(b.getId(), b.getClient().getFullName(), b.getClient().getTrainingGoal(),
                        b.getAttendance()))
                .toList();
        Instant now = Instant.now();
        boolean started = !s.getStartAt().isAfter(now);
        boolean canMark = owner && actor.getRole() == Role.TRAINER && s.getStatus() == SessionStatus.SCHEDULED
                && started && withinWindow(s.getStartAt(), now);
        return new SessionRoster(SessionService.managed(s, clients.size()), started, canMark, clients);
    }

    /**
     * Сохраняет отметки тренера: bookingId → пришёл / не пришёл. Записи без выбора не меняются.
     * Возвращает число изменённых отметок.
     */
    @Transactional
    public int mark(AppUserDetails actor, Long sessionId, Map<Long, Attendance> marks) {
        ClassSession s = sessions.findById(sessionId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (actor.getRole() != Role.TRAINER || !s.getTrainer().getUser().getId().equals(actor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (s.getStatus() != SessionStatus.SCHEDULED) {
            throw new BusinessException("attendance.error.cancelled");
        }
        Instant now = Instant.now();
        requireMarkable(s.getStartAt(), now);

        int changed = 0;
        for (Map.Entry<Long, Attendance> e : marks.entrySet()) {
            Booking b = bookings.findById(e.getKey()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            if (!b.getSession().getId().equals(s.getId())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            if (b.getStatus() != BookingStatus.ACTIVE || e.getValue() == null || e.getValue() == b.getAttendance()) {
                continue;
            }
            Attendance before = b.getAttendance();
            b.setAttendance(e.getValue());
            b.setAttendanceMarkedAt(now);
            changed++;
            audit.log(actor, before == null ? "ATTENDANCE_MARK" : "ATTENDANCE_CHANGE",
                    s.getTrainingType().getName() + " #" + s.getId() + ", " + b.getClient().getFullName() + ": "
                            + (before == null ? "" : before + " → ") + e.getValue());
        }
        return changed;
    }

    /**
     * Исправление посещаемости администратором (ТЗ 4.4, этап 80%): без ограничения по давности, но только после начала
     * занятия и только с указанием причины. Каждое исправление пишется в журнал («было → стало» и причина),
     * тренер занятия получает уведомление. Возвращает число изменённых отметок.
     */
    @Transactional
    public int correct(AppUserDetails admin, Long sessionId, Map<Long, Attendance> marks, String reason) {
        if (admin.getRole() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        String why = reason == null ? "" : reason.strip();
        if (why.length() < 3) {
            throw new BusinessException("attendance.error.reason");
        }
        if (why.length() > 200) {
            why = why.substring(0, 200);
        }
        ClassSession s = sessions.findById(sessionId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (s.getStatus() != SessionStatus.SCHEDULED) {
            throw new BusinessException("attendance.error.cancelled");
        }
        Instant now = Instant.now();
        if (s.getStartAt().isAfter(now)) {
            throw new BusinessException("attendance.error.notStarted");
        }
        int changed = 0;
        for (Map.Entry<Long, Attendance> e : marks.entrySet()) {
            Booking b = bookings.findById(e.getKey()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            if (!b.getSession().getId().equals(s.getId())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            if (b.getStatus() != BookingStatus.ACTIVE || e.getValue() == null || e.getValue() == b.getAttendance()) {
                continue;
            }
            Attendance before = b.getAttendance();
            b.setAttendance(e.getValue());
            b.setAttendanceMarkedAt(now);
            changed++;
            audit.log(admin, "ATTENDANCE_ADMIN_FIX", s.getTrainingType().getName() + " #" + s.getId() + ", "
                    + b.getClient().getFullName() + ": " + (before == null ? "—" : before.name()) + " → " + e.getValue()
                    + ". Причина: " + why);
        }
        if (changed > 0) {
            notifications.send(s.getTrainer().getUser(), "ATTENDANCE", "/trainer/sessions/" + s.getId(),
                    "notif.attendance.fixed", s.getTrainingType().getName(),
                    Fmt.dateTime(s.getStartAt(), ZoneId.of(s.getHall().getZoneId())));
        }
        return changed;
    }

    /** Отметку можно поставить после начала занятия и не позже {@link #MARK_WINDOW_DAYS} дней. */
    static void requireMarkable(Instant start, Instant now) {
        if (start.isAfter(now)) {
            throw new BusinessException("attendance.error.notStarted");
        }
        if (!withinWindow(start, now)) {
            throw new BusinessException("attendance.error.tooLate", MARK_WINDOW_DAYS);
        }
    }

    static boolean withinWindow(Instant start, Instant now) {
        return !now.isAfter(start.plus(Duration.ofDays(MARK_WINDOW_DAYS)));
    }
}
