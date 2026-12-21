package kg.abfit.service;

import jakarta.persistence.criteria.Predicate;
import kg.abfit.domain.ClassSession;
import kg.abfit.domain.Level;
import kg.abfit.domain.SessionStatus;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.ClassSessionRepository;
import kg.abfit.service.Views.SessionView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Расписание групповых занятий с фильтрами и подсчётом свободных мест. */
@Service
@Transactional(readOnly = true)
public class ScheduleService {

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("EEE, d MMMM", RU);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private final ClassSessionRepository sessions;
    private final BookingRepository bookings;
    private final ZoneId clubZone;

    public ScheduleService(ClassSessionRepository sessions, BookingRepository bookings,
                           @Value("${app.club-zone}") String clubZone) {
        this.sessions = sessions;
        this.bookings = bookings;
        this.clubZone = ZoneId.of(clubZone);
    }

    /**
     * Будущие занятия с фильтрами по дате, типу, тренеру и уровню (все фильтры необязательны).
     * Дата интерпретируется в часовом поясе клуба.
     */
    public Page<SessionView> search(LocalDate date, Long typeId, Long trainerId, Level level, int page, int size) {
        Instant from = Instant.now();
        Instant to = null;
        if (date != null) {
            Instant dayStart = date.atStartOfDay(clubZone).toInstant();
            to = date.plusDays(1).atStartOfDay(clubZone).toInstant();
            if (dayStart.isAfter(from)) {
                from = dayStart;
            }
        }
        PageRequest pageable = PageRequest.of(Math.max(page, 0), size,
                Sort.by("startAt").ascending().and(Sort.by("id").ascending()));
        Page<ClassSession> result = sessions.findAll(spec(from, to, typeId, trainerId, level), pageable);
        Map<Long, Integer> booked = bookedCounts(result.getContent());
        return result.map(s -> toView(s, booked.getOrDefault(s.getId(), 0)));
    }

    /** Одно занятие со свободными местами (для страницы подтверждения записи). */
    public SessionView view(Long sessionId) {
        ClassSession s = sessions.findById(sessionId)
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND));
        int booked = (int) bookings.countBySessionIdAndStatus(s.getId(), kg.abfit.domain.BookingStatus.ACTIVE);
        return toView(s, booked);
    }

    public List<SessionView> upcoming(int limit) {
        return search(null, null, null, null, 0, limit).getContent();
    }

    public List<SessionView> upcomingForTrainer(Long trainerId, int limit) {
        return search(null, null, trainerId, null, 0, limit).getContent();
    }

    private static Specification<ClassSession> spec(Instant from, Instant to, Long typeId,
                                                    Long trainerId, Level level) {
        return (root, query, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            // отменённые занятия в публичном расписании не показываются
            ps.add(cb.equal(root.get("status"), SessionStatus.SCHEDULED));
            ps.add(cb.greaterThanOrEqualTo(root.<Instant>get("startAt"), from));
            if (to != null) {
                ps.add(cb.lessThan(root.<Instant>get("startAt"), to));
            }
            if (typeId != null) {
                ps.add(cb.equal(root.get("trainingType").get("id"), typeId));
            }
            if (trainerId != null) {
                ps.add(cb.equal(root.get("trainer").get("id"), trainerId));
            }
            if (level != null) {
                ps.add(cb.equal(root.get("level"), level));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
    }

    private Map<Long, Integer> bookedCounts(List<ClassSession> content) {
        if (content.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = content.stream().map(ClassSession::getId).toList();
        Map<Long, Integer> map = new HashMap<>();
        for (Object[] row : bookings.countBySessionIds(ids)) {
            map.put((Long) row[0], ((Number) row[1]).intValue());
        }
        return map;
    }

    private SessionView toView(ClassSession s, int booked) {
        // Время показываем в часовом поясе зала; в БД хранится UTC.
        ZoneId zone = ZoneId.of(s.getHall().getZoneId());
        ZonedDateTime start = s.getStartAt().atZone(zone);
        ZonedDateTime end = start.plusMinutes(s.getDurationMinutes());
        String date = DATE_FMT.format(start);
        date = date.substring(0, 1).toUpperCase(RU) + date.substring(1);
        String time = TIME_FMT.format(start) + "–" + TIME_FMT.format(end);
        int free = Math.max(0, s.getCapacity() - booked);
        return new SessionView(s.getId(), s.getTrainingType().getName(), s.getTrainingType().getIconClass(),
                s.getTrainingType().getCategory().getName(),
                s.getTrainer().getId(), s.getTrainer().getUser().getFullName(),
                s.getHall().getName(), date, time, s.getDurationMinutes(), s.getLevel(),
                s.getCapacity(), free);
    }
}
