package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.ClassSessionRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.Views.BookingPreview;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;

/**
 * Запись клиента на групповое занятие (ТЗ 4.2, 4.5). Запись возможна, если одновременно выполнено:
 * <ul>
 *   <li>занятие не отменено и ещё не началось;</li>
 *   <li>клиент на него ещё не записан;</li>
 *   <li>есть свободное место;</li>
 *   <li>нет записи на пересекающееся по времени занятие;</li>
 *   <li>есть действующий абонемент с остатком занятий, не истекающий до начала занятия.</li>
 * </ul>
 * Запись атомарна: занятие блокируется в базе на время транзакции, поэтому два клиента не займут последнее место,
 * а занятие списывается с абонемента в той же транзакции. Групповую запись отменить нельзя — клиента об этом
 * предупреждают на странице подтверждения и после записи.
 */
@Service
public class BookingService {

    private final ClassSessionRepository sessions;
    private final BookingRepository bookings;
    private final UserRepository users;
    private final MembershipService memberships;
    private final ScheduleService schedule;
    private final ScheduleConflicts conflicts;
    private final NotificationService notifications;

    public BookingService(ClassSessionRepository sessions, BookingRepository bookings, UserRepository users,
                          MembershipService memberships, ScheduleService schedule, ScheduleConflicts conflicts,
                          NotificationService notifications) {
        this.notifications = notifications;
        this.sessions = sessions;
        this.bookings = bookings;
        this.users = users;
        this.memberships = memberships;
        this.schedule = schedule;
        this.conflicts = conflicts;
    }

    /** Страница подтверждения: данные занятия, абонемент, с которого спишется занятие, и причина отказа (если есть). */
    @Transactional(readOnly = true)
    public BookingPreview preview(Long clientId, Long sessionId) {
        ClassSession s = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String problem = problem(s, clientId, Instant.now());
        Optional<UserMembership> ticket = memberships.findUsable(clientId, s.getStartAt());
        String name = ticket.map(UserMembership::getName).orElse(null);
        boolean unlimited = ticket.map(t -> t.getKind() == MembershipKind.UNLIMITED).orElse(false);
        Integer after = ticket.filter(t -> t.getKind() != MembershipKind.UNLIMITED && t.getRemainingSessions() != null)
                .map(t -> t.getRemainingSessions() - 1).orElse(null);
        return new BookingPreview(schedule.view(sessionId), name, unlimited, after, problem);
    }

    /**
     * Записывает клиента на занятие и списывает занятие с абонемента (одна транзакция).
     * При нарушении любого правила бросает {@link BusinessException} с кодом сообщения.
     */
    @Transactional
    public Booking book(Long clientId, Long sessionId) {
        User client = users.findById(clientId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (client.isBlocked()) {
            throw new BusinessException("booking.error.blocked");
        }
        // Блокировка строки занятия: проверка мест и запись выполняются строго по очереди.
        ClassSession s = sessions.lockById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String problem = problem(s, clientId, Instant.now());
        if (problem != null) {
            throw new BusinessException(problem);
        }
        UserMembership ticket = memberships.consumeSession(clientId, s.getStartAt());

        Booking b = new Booking();
        b.setSession(s);
        b.setClient(client);
        b.setMembership(ticket);
        b.setStatus(BookingStatus.ACTIVE);
        Booking saved = bookings.save(b);
        // подтверждение записи (ТЗ 4.2): время — в часовом поясе зала
        notifications.send(client, "BOOKING", "/account/schedule", "notif.booking.confirmed",
                s.getTrainingType().getName(), Fmt.dateTime(s.getStartAt(), ZoneId.of(s.getHall().getZoneId())));
        return saved;
    }

    /** Из перечисленных занятий — те, на которые клиент уже записан (для кнопок в расписании). */
    @Transactional(readOnly = true)
    public Set<Long> bookedSessionIds(Long clientId, Collection<Long> sessionIds) {
        if (sessionIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(bookings.findBookedSessionIds(clientId, sessionIds));
    }

    // ---------- проверки ----------

    /** Код сообщения о причине отказа или null, если записаться можно. */
    private String problem(ClassSession s, Long clientId, Instant now) {
        if (s.getStatus() != SessionStatus.SCHEDULED || !s.getStartAt().isAfter(now)) {
            return "booking.error.unavailable";
        }
        if (bookings.existsBySessionIdAndClientIdAndStatus(s.getId(), clientId, BookingStatus.ACTIVE)) {
            return "booking.error.already";
        }
        if (bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE) >= s.getCapacity()) {
            return "booking.error.full";
        }
        if (overlapsAnother(s, clientId)) {
            return "booking.error.overlap";
        }
        if (memberships.findUsable(clientId, s.getStartAt()).isEmpty()) {
            return "booking.error.noMembership";
        }
        return null;
    }

    /**
     * У клиента уже есть действующая запись на пересекающееся по времени занятие (встык — не пересечение)
     * или принятая / оплаченная персональная тренировка. Проверка общая с персональными тренировками
     * ({@link ScheduleConflicts#clientBusy}); на это же занятие клиент не записан — это проверено выше.
     */
    private boolean overlapsAnother(ClassSession s, Long clientId) {
        return conflicts.clientBusy(clientId, s.getStartAt(), s.getDurationMinutes(), null, false);
    }
}
