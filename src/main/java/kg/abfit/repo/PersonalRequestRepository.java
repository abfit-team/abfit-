package kg.abfit.repo;

import kg.abfit.domain.Attendance;
import kg.abfit.domain.PersonalRequest;
import kg.abfit.domain.PersonalRequestStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PersonalRequestRepository extends JpaRepository<PersonalRequest, Long> {

    /** Запросы клиента: сначала новые. */
    Page<PersonalRequest> findByClientIdOrderByCreatedAtDesc(Long clientId, Pageable pageable);

    /** Запросы тренера в нужных статусах, по времени тренировки. */
    List<PersonalRequest> findByTrainerIdAndStatusInOrderByStartAtAsc(Long trainerId, Collection<PersonalRequestStatus> statuses);

    /** История тренера (отклонённые, отменённые, проведённые) — сначала последние. */
    Page<PersonalRequest> findByTrainerIdAndStatusInOrderByStartAtDesc(Long trainerId, Collection<PersonalRequestStatus> statuses,
                                                                       Pageable pageable);

    long countByTrainerIdAndStatus(Long trainerId, PersonalRequestStatus status);

    /**
     * Блокирует запрос до конца транзакции. Оплата, отмена клиентом и автоотмена выполняются строго по очереди:
     * один запрос не будет одновременно и оплачен, и отменён, а деньги не вернутся дважды.
     * Порядок блокировок везде один: сначала запрос, потом платёж.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PersonalRequest r where r.id = :id")
    Optional<PersonalRequest> lockById(@Param("id") Long id);

    /** Принятые запросы, которые не оплатили к сроку (T часов) — их отменяет планировщик. */
    @Query("select r.id from PersonalRequest r where r.status = kg.abfit.domain.PersonalRequestStatus.ACCEPTED "
            + "and r.payDeadline <= :now")
    List<Long> findUnpaidExpiredIds(@Param("now") Instant now);

    /** Запросы в нужных статусах, начинающиеся в интервале [from, to) — для отчётов. */
    List<PersonalRequest> findByStatusInAndStartAtGreaterThanEqualAndStartAtLessThan(
            Collection<PersonalRequestStatus> statuses, Instant from, Instant to);

    /** Запросы в статусе, начинающиеся в интервале (from, to] — для напоминаний перед занятием. */
    List<PersonalRequest> findByStatusAndStartAtGreaterThanAndStartAtLessThanEqual(
            PersonalRequestStatus status, Instant from, Instant to);

    /** Оплаченные тренировки, у которых срок бесплатной отмены наступит в интервале (from, to]. */
    @Query("select r from PersonalRequest r where r.status = kg.abfit.domain.PersonalRequestStatus.PAID "
            + "and r.cancelDeadline > :from and r.cancelDeadline <= :to")
    List<PersonalRequest> findPaidWithCancelDeadlineBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Посещённые персональные тренировки клиента — по ним можно оставить отзыв. */
    List<PersonalRequest> findByClientIdAndAttendanceOrderByStartAtDesc(Long clientId, Attendance attendance);

    /** Для администратора: проведённые и оплаченные начавшиеся тренировки — исправление посещаемости. */
    org.springframework.data.domain.Page<PersonalRequest> findByStatusInAndStartAtBeforeOrderByStartAtDesc(
            java.util.Collection<PersonalRequestStatus> statuses, Instant before,
            org.springframework.data.domain.Pageable pageable);

    /** Будущие оплаченные тренировки клиента — для «Моего расписания». */
    List<PersonalRequest> findByClientIdAndStatusAndStartAtGreaterThanEqualOrderByStartAtAsc(
            Long clientId, PersonalRequestStatus status, Instant from);

    /**
     * Принятые и оплаченные тренировки, начинающиеся в интервале [from, to): они занимают время тренера, зала и клиента.
     * Используется при проверке пересечений.
     */
    @Query("select r from PersonalRequest r where r.status in (kg.abfit.domain.PersonalRequestStatus.ACCEPTED, "
            + "kg.abfit.domain.PersonalRequestStatus.PAID) and r.startAt >= :from and r.startAt < :to")
    List<PersonalRequest> findHoldingTimeBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Открытые запросы клиента (отправлен, принят, оплачен) в интервале — клиент не может запросить два на одно время. */
    @Query("select r from PersonalRequest r where r.client.id = :clientId and r.status in "
            + "(kg.abfit.domain.PersonalRequestStatus.SENT, kg.abfit.domain.PersonalRequestStatus.ACCEPTED, "
            + "kg.abfit.domain.PersonalRequestStatus.PAID) and r.startAt >= :from and r.startAt < :to")
    List<PersonalRequest> findOpenOfClientBetween(@Param("clientId") Long clientId,
                                                  @Param("from") Instant from, @Param("to") Instant to);
}
