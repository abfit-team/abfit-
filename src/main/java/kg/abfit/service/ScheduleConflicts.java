package kg.abfit.service;

import kg.abfit.domain.Booking;
import kg.abfit.domain.ClassSession;
import kg.abfit.domain.PersonalRequest;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.ClassSessionRepository;
import kg.abfit.repo.PersonalRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Проверка пересечений по времени для групповых занятий и персональных тренировок (ТЗ 4.3: «занятия в одном зале
 * и занятия одного тренера не пересекаются»). Учитываются действующие групповые занятия и персональные тренировки,
 * которые уже держат время (приняты тренером или оплачены). Занятия «встык» не пересекаются.
 * Вызывается внутри транзакций, где зал и тренер уже заблокированы (HallRepository.lockById, TrainerProfileRepository.lockById).
 */
@Service
public class ScheduleConflicts {

    private final ClassSessionRepository sessions;
    private final PersonalRequestRepository personal;
    private final BookingRepository bookings;

    public ScheduleConflicts(ClassSessionRepository sessions, PersonalRequestRepository personal,
                             BookingRepository bookings) {
        this.sessions = sessions;
        this.personal = personal;
        this.bookings = bookings;
    }

    /**
     * Бросает {@link BusinessException} «session.error.hallBusy» или «session.error.trainerBusy», если в интервале
     * [start, start + minutes) зал или тренер заняты. excludeSessionId и excludeRequestId — проверяемая запись сама
     * с собой не конфликтует (при переносе).
     */
    @Transactional(readOnly = true)
    public void checkHallAndTrainer(Long hallId, Long trainerProfileId, Instant start, int minutes,
                                    Long excludeSessionId, Long excludeRequestId) {
        Instant end = start.plus(minutes, ChronoUnit.MINUTES);
        Instant from = start.minus(SessionService.MAX_DURATION, ChronoUnit.MINUTES);

        for (ClassSession other : sessions.findScheduledBetween(from, end)) {
            if (excludeSessionId != null && excludeSessionId.equals(other.getId())) {
                continue;
            }
            Instant otherEnd = other.getStartAt().plus(other.getDurationMinutes(), ChronoUnit.MINUTES);
            if (!overlaps(start, end, other.getStartAt(), otherEnd)) {
                continue;
            }
            if (other.getHall().getId().equals(hallId)) {
                throw new BusinessException("session.error.hallBusy");
            }
            if (other.getTrainer().getId().equals(trainerProfileId)) {
                throw new BusinessException("session.error.trainerBusy");
            }
        }
        for (PersonalRequest r : personal.findHoldingTimeBetween(from, end)) {
            if (excludeRequestId != null && excludeRequestId.equals(r.getId())) {
                continue;
            }
            if (!overlaps(start, end, r.getStartAt(), r.getEndAt())) {
                continue;
            }
            if (r.getHall() != null && r.getHall().getId().equals(hallId)) {
                throw new BusinessException("session.error.hallBusy");
            }
            if (r.getTrainer().getId().equals(trainerProfileId)) {
                throw new BusinessException("session.error.trainerBusy");
            }
        }
    }

    /**
     * У клиента в этот интервал уже есть действующая запись на групповое занятие или персональная тренировка.
     * includeSent — учитывать и запросы, на которые тренер ещё не ответил (при создании нового запроса).
     */
    @Transactional(readOnly = true)
    public boolean clientBusy(Long clientId, Instant start, int minutes, Long excludeRequestId, boolean includeSent) {
        Instant end = start.plus(minutes, ChronoUnit.MINUTES);
        Instant from = start.minus(SessionService.MAX_DURATION, ChronoUnit.MINUTES);
        for (Booking b : bookings.findActiveOfClientBetween(clientId, from, end)) {
            ClassSession s = b.getSession();
            if (overlaps(start, end, s.getStartAt(), s.getStartAt().plus(s.getDurationMinutes(), ChronoUnit.MINUTES))) {
                return true;
            }
        }
        for (PersonalRequest r : personal.findOpenOfClientBetween(clientId, from, end)) {
            if (excludeRequestId != null && excludeRequestId.equals(r.getId())) {
                continue;
            }
            if (!includeSent && !r.getStatus().holdsTime()) {
                continue;
            }
            if (overlaps(start, end, r.getStartAt(), r.getEndAt())) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlaps(Instant start, Instant end, Instant otherStart, Instant otherEnd) {
        return otherStart.isBefore(end) && otherEnd.isAfter(start);
    }
}
