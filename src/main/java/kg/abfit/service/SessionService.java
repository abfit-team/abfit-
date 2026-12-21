package kg.abfit.service;

import jakarta.persistence.criteria.Predicate;
import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.Views.ManagedSession;
import kg.abfit.service.Views.Option;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Групповые занятия: создание, перенос и отмена тренером или администратором.
 * Занятия в одном зале и занятия одного тренера не пересекаются (ТЗ 4.3) — ни между собой, ни с принятыми
 * персональными тренировками (этап 60%, {@link ScheduleConflicts}). Зал и тренер блокируются на время транзакции,
 * поэтому два одновременных запроса не создадут пересекающиеся занятия.
 */
@Service
public class SessionService {

    public static final int MIN_DURATION = 15;
    public static final int MAX_DURATION = 240;

    /** Параметры занятия, введённые в форме. Время start — местное время зала. */
    public record SessionData(Long typeId, Long hallId, LocalDateTime start, int durationMinutes,
                              Level level, int capacity) {}

    private final ClassSessionRepository sessions;
    private final BookingRepository bookings;
    private final HallRepository halls;
    private final TrainingTypeRepository types;
    private final TrainerProfileRepository trainers;
    private final MembershipService memberships;
    private final AuditService audit;
    private final ScheduleConflicts conflicts;
    private final NotificationService notifications;
    private final ZoneId clubZone;

    public SessionService(ClassSessionRepository sessions, BookingRepository bookings, HallRepository halls,
                          TrainingTypeRepository types, TrainerProfileRepository trainers,
                          MembershipService memberships, AuditService audit, ScheduleConflicts conflicts,
                          NotificationService notifications, @Value("${app.club-zone}") String clubZone) {
        this.notifications = notifications;
        this.clubZone = ZoneId.of(clubZone);
        this.sessions = sessions;
        this.bookings = bookings;
        this.halls = halls;
        this.types = types;
        this.trainers = trainers;
        this.memberships = memberships;
        this.audit = audit;
        this.conflicts = conflicts;
    }

    // ---------- создание ----------

    @Transactional
    public ClassSession create(SessionData d, Long trainerProfileId, AppUserDetails actor) {
        Hall hall = halls.lockById(d.hallId()).orElseThrow(() -> new BusinessException("session.error.hall"));
        TrainerProfile trainer = trainers.lockById(trainerProfileId)
                .orElseThrow(() -> new BusinessException("session.error.trainer"));
        TrainingType type = types.findById(d.typeId()).filter(TrainingType::isGroupClass)
                .orElseThrow(() -> new BusinessException("session.error.type"));

        Instant start = toInstant(d.start(), hall);
        validate(d, hall, trainer, start, null, 0);

        ClassSession s = new ClassSession();
        s.setTrainingType(type);
        s.setTrainer(trainer);
        s.setHall(hall);
        s.setStartAt(start);
        s.setDurationMinutes(d.durationMinutes());
        s.setLevel(d.level());
        s.setCapacity(d.capacity());
        s.setStatus(SessionStatus.SCHEDULED);
        sessions.save(s);
        audit.log(actor, "SESSION_CREATE", type.getName() + ", " + d.start() + ", " + trainer.getUser().getFullName());
        return s;
    }

    // ---------- перенос и правка ----------

    /** Перенос занятия: новые дата/время, зал, длительность, уровень и число мест. Тип и тренер не меняются. */
    @Transactional
    public ClassSession update(Long sessionId, SessionData d, AppUserDetails actor) {
        ClassSession s = ownedSession(sessionId, actor);
        requireEditable(s);
        Hall hall = halls.lockById(d.hallId()).orElseThrow(() -> new BusinessException("session.error.hall"));
        TrainerProfile trainer = trainers.lockById(s.getTrainer().getId())
                .orElseThrow(() -> new BusinessException("session.error.trainer"));

        Instant start = toInstant(d.start(), hall);
        int active = (int) bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE);
        validate(d, hall, trainer, start, s.getId(), active);

        boolean moved = !start.equals(s.getStartAt()) || !hall.getId().equals(s.getHall().getId());
        s.setHall(hall);
        s.setStartAt(start);
        s.setDurationMinutes(d.durationMinutes());
        s.setLevel(d.level());
        s.setCapacity(d.capacity());
        audit.log(actor, moved ? "SESSION_MOVE" : "SESSION_UPDATE",
                s.getTrainingType().getName() + " #" + s.getId() + " → " + d.start());
        if (moved) {
            // клиенты узнают о переносе (ТЗ 4.3): новое время и зал
            String when = Fmt.dateTime(start, ZoneId.of(hall.getZoneId()));
            for (Booking b : bookings.findBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE)) {
                notifications.send(b.getClient(), "SESSION", "/account/schedule", "notif.session.moved",
                        s.getTrainingType().getName(), when, hall.getName());
            }
        }
        return s;
    }

    // ---------- отмена ----------

    /**
     * Отмена занятия. Записи помечаются «отменено клубом», списанные занятия возвращаются на абонементы.
     * Каждый записанный клиент получает уведомление (ТЗ 4.3).
     */
    @Transactional
    public void cancel(Long sessionId, AppUserDetails actor) {
        ClassSession s = ownedSession(sessionId, actor);
        requireEditable(s);
        s.setStatus(SessionStatus.CANCELLED);
        for (Booking b : bookings.findBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE)) {
            b.setStatus(BookingStatus.CANCELLED_BY_CLUB);
            if (b.getMembership() != null) {
                memberships.restoreSession(b.getMembership());
            }
            notifications.send(b.getClient(), "CANCEL", "/account/schedule", "notif.session.cancelled",
                    s.getTrainingType().getName(), Fmt.dateTime(s.getStartAt(), ZoneId.of(s.getHall().getZoneId())));
        }
        audit.log(actor, "SESSION_CANCEL", s.getTrainingType().getName() + " #" + s.getId());
    }

    // ---------- чтение ----------

    /** Занятие для формы правки; чужое занятие тренеру не отдаётся. */
    @Transactional(readOnly = true)
    public ClassSession getForEdit(Long sessionId, AppUserDetails actor) {
        return ownedSession(sessionId, actor);
    }

    /** Значения формы для существующего занятия: время переводится в местное время зала. */
    public SessionData toData(ClassSession s) {
        LocalDateTime local = s.getStartAt().atZone(ZoneId.of(s.getHall().getZoneId())).toLocalDateTime();
        return new SessionData(s.getTrainingType().getId(), s.getHall().getId(), local,
                s.getDurationMinutes(), s.getLevel(), s.getCapacity());
    }

    /** Будущие занятия (включая отменённые): все — для администратора, свои — для тренера. */
    @Transactional(readOnly = true)
    public Page<ManagedSession> upcoming(Long trainerProfileId, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), size,
                Sort.by("startAt").ascending().and(Sort.by("id").ascending()));
        Instant now = Instant.now();
        Page<ClassSession> result = trainerProfileId == null
                ? sessions.findByStartAtGreaterThanEqual(now, pageable)
                : sessions.findByTrainerIdAndStartAtGreaterThanEqual(trainerProfileId, now, pageable);

        Map<Long, Integer> booked = new HashMap<>();
        if (!result.isEmpty()) {
            List<Long> ids = result.getContent().stream().map(ClassSession::getId).toList();
            for (Object[] row : bookings.countBySessionIds(ids)) {
                booked.put((Long) row[0], ((Number) row[1]).intValue());
            }
        }
        return result.map(s -> managed(s, booked.getOrDefault(s.getId(), 0)));
    }

    /**
     * Прошедшие занятия за последние {@code days} дней (сначала последние) — для списка записавшихся и отметки
     * посещаемости: все — для администратора, свои — для тренера.
     */
    @Transactional(readOnly = true)
    public Page<ManagedSession> recent(Long trainerProfileId, int days, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), size,
                Sort.by("startAt").descending().and(Sort.by("id").descending()));
        Instant now = Instant.now();
        Instant from = now.minus(java.time.Duration.ofDays(days));
        Page<ClassSession> result = trainerProfileId == null
                ? sessions.findByStartAtGreaterThanEqualAndStartAtLessThan(from, now, pageable)
                : sessions.findByTrainerIdAndStartAtGreaterThanEqualAndStartAtLessThan(trainerProfileId, from, now, pageable);
        Map<Long, Integer> booked = new HashMap<>();
        if (!result.isEmpty()) {
            List<Long> ids = result.getContent().stream().map(ClassSession::getId).toList();
            for (Object[] row : bookings.countBySessionIds(ids)) {
                booked.put((Long) row[0], ((Number) row[1]).intValue());
            }
        }
        return result.map(s -> managed(s, booked.getOrDefault(s.getId(), 0)));
    }

    /** Условия отбора занятий в таблице администратора; пустые поля (null) в отборе не участвуют. */
    public record SessionFilter(String period, Long trainerId, Long typeId, Long hallId, SessionStatus status,
                                LocalDate from, LocalDate to) {}

    /**
     * Таблица занятий администратора с фильтрами по тренеру, типу, залу, статусу и датам (ТЗ 4.4).
     * Если даты не заданы: {@code period=past} — прошедшие за последние {@code pastDays} дней (сначала последние),
     * иначе — ближайшие. Если задана хотя бы одна дата, показывается выбранный период (даты — по времени клуба),
     * а {@code period=past} лишь меняет порядок на «сначала последние».
     */
    @Transactional(readOnly = true)
    public Page<ManagedSession> search(SessionFilter f, int pastDays, int page, int size) {
        Instant now = Instant.now();
        boolean past = "past".equals(f.period());
        Instant lower;
        Instant upper = null;
        boolean desc = past;
        if (f.from() != null || f.to() != null) {
            lower = f.from() == null ? null : Filters.startOfDay(f.from(), clubZone);
            upper = f.to() == null ? null : Filters.endOfDay(f.to(), clubZone);
        } else if (past) {
            lower = now.minus(java.time.Duration.ofDays(pastDays));
            upper = now;
        } else {
            lower = now;
        }
        final Instant from = lower;
        final Instant to = upper;
        Specification<ClassSession> spec = (root, cq, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (from != null) {
                ps.add(cb.greaterThanOrEqualTo(root.<Instant>get("startAt"), from));
            }
            if (to != null) {
                ps.add(cb.lessThan(root.<Instant>get("startAt"), to));
            }
            if (f.trainerId() != null) {
                ps.add(cb.equal(root.get("trainer").get("id"), f.trainerId()));
            }
            if (f.typeId() != null) {
                ps.add(cb.equal(root.get("trainingType").get("id"), f.typeId()));
            }
            if (f.hallId() != null) {
                ps.add(cb.equal(root.get("hall").get("id"), f.hallId()));
            }
            if (f.status() != null) {
                ps.add(cb.equal(root.get("status"), f.status()));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
        Sort sort = desc ? Sort.by(Sort.Order.desc("startAt"), Sort.Order.desc("id"))
                : Sort.by(Sort.Order.asc("startAt"), Sort.Order.asc("id"));
        Page<ClassSession> result = sessions.findAll(spec, PageRequest.of(Math.max(page, 0), size, sort));
        Map<Long, Integer> booked = new HashMap<>();
        if (!result.isEmpty()) {
            List<Long> ids = result.getContent().stream().map(ClassSession::getId).toList();
            for (Object[] row : bookings.countBySessionIds(ids)) {
                booked.put((Long) row[0], ((Number) row[1]).intValue());
            }
        }
        return result.map(s -> managed(s, booked.getOrDefault(s.getId(), 0)));
    }

    /** Тренеры, типы групповых занятий и залы — для выпадающих списков фильтров. */
    @Transactional(readOnly = true)
    public List<Option> trainerOptions() {
        return trainers.findAllByOrderByUserFullNameAsc().stream()
                .map(t -> new Option(t.getId(), t.getUser().getFullName())).toList();
    }

    @Transactional(readOnly = true)
    public List<Option> typeOptions() {
        return types.findByGroupClassTrueOrderByNameAsc().stream().map(t -> new Option(t.getId(), t.getName())).toList();
    }

    @Transactional(readOnly = true)
    public List<Option> hallOptions() {
        return halls.findAllByOrderByNameAsc().stream().map(h -> new Option(h.getId(), h.getName())).toList();
    }

    /** Занятие для таблиц кабинета: время — в часовом поясе зала. */
    static ManagedSession managed(ClassSession s, int booked) {
        ZonedDateTime start = s.getStartAt().atZone(ZoneId.of(s.getHall().getZoneId()));
        return new ManagedSession(s.getId(), s.getTrainingType().getName(), s.getTrainingType().getIconClass(),
                s.getTrainer().getUser().getFullName(), s.getHall().getName(),
                Fmt.dayLabel(start), Fmt.timeRange(start, s.getDurationMinutes()),
                booked, s.getCapacity(), s.getStatus() == SessionStatus.CANCELLED);
    }

    // ---------- проверки ----------

    private static Instant toInstant(LocalDateTime local, Hall hall) {
        return local.atZone(ZoneId.of(hall.getZoneId())).toInstant();
    }

    private ClassSession ownedSession(Long id, AppUserDetails actor) {
        ClassSession s = sessions.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        boolean admin = actor.getRole() == Role.ADMIN;
        if (!admin && !s.getTrainer().getUser().getId().equals(actor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return s;
    }

    private static void requireEditable(ClassSession s) {
        if (s.getStatus() == SessionStatus.CANCELLED) {
            throw new BusinessException("session.error.alreadyCancelled");
        }
        if (!s.getStartAt().isAfter(Instant.now())) {
            throw new BusinessException("session.error.pastEdit");
        }
    }

    private void validate(SessionData d, Hall hall, TrainerProfile trainer, Instant start,
                          Long excludeId, int activeBookings) {
        if (!start.isAfter(Instant.now())) {
            throw new BusinessException("session.error.past");
        }
        if (d.durationMinutes() < MIN_DURATION || d.durationMinutes() > MAX_DURATION) {
            throw new BusinessException("session.error.duration", MIN_DURATION, MAX_DURATION);
        }
        if (d.capacity() < 1 || d.capacity() > hall.getCapacity()) {
            throw new BusinessException("session.error.capacity", hall.getCapacity());
        }
        if (d.capacity() < activeBookings) {
            throw new BusinessException("session.error.capacityBooked", activeBookings);
        }
        checkOverlap(hall, trainer, start, d.durationMinutes(), excludeId);
    }

    /** Занятия в одном зале и занятия одного тренера не должны пересекаться по времени (с учётом персональных тренировок). */
    private void checkOverlap(Hall hall, TrainerProfile trainer, Instant start, int minutes, Long excludeId) {
        conflicts.checkHallAndTrainer(hall.getId(), trainer.getId(), start, minutes, excludeId, null);
    }
}
