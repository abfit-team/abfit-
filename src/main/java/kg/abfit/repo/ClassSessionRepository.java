package kg.abfit.repo;

import kg.abfit.domain.ClassSession;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ClassSessionRepository
        extends JpaRepository<ClassSession, Long>, JpaSpecificationExecutor<ClassSession> {

    long countByStartAtAfter(Instant moment);

    boolean existsByHallId(Long hallId);

    boolean existsByTrainingTypeId(Long typeId);

    /** Действующие (не отменённые) занятия, начинающиеся в заданном интервале — для проверки пересечений. */
    @Query("select s from ClassSession s where s.status = kg.abfit.domain.SessionStatus.SCHEDULED "
            + "and s.startAt >= :from and s.startAt < :to")
    List<ClassSession> findScheduledBetween(@Param("from") Instant from, @Param("to") Instant to);

    Page<ClassSession> findByStartAtGreaterThanEqual(Instant from, Pageable pageable);

    Page<ClassSession> findByTrainerIdAndStartAtGreaterThanEqual(Long trainerId, Instant from, Pageable pageable);

    /** Прошедшие занятия за период [from, to) — для отметки посещаемости. */
    Page<ClassSession> findByStartAtGreaterThanEqualAndStartAtLessThan(Instant from, Instant to, Pageable pageable);

    Page<ClassSession> findByTrainerIdAndStartAtGreaterThanEqualAndStartAtLessThan(Long trainerId, Instant from, Instant to,
                                                                                   Pageable pageable);

    long countByStartAtBefore(Instant moment);

    /** Занятия в статусе за период [from, to) — для отчётов. */
    List<ClassSession> findByStatusAndStartAtGreaterThanEqualAndStartAtLessThan(
            kg.abfit.domain.SessionStatus status, Instant from, Instant to);

    /** Будущие запланированные занятия тренера: по ним решается, можно ли менять что-то у тренера. */
    long countByTrainerIdAndStatusAndStartAtAfter(Long trainerId, kg.abfit.domain.SessionStatus status, Instant moment);

    /** Блокирует занятие до конца транзакции: запись на последнее место выполняется строго по очереди. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ClassSession s where s.id = :id")
    Optional<ClassSession> lockById(@Param("id") Long id);
}
