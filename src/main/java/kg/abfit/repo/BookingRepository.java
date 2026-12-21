package kg.abfit.repo;

import kg.abfit.domain.Booking;
import kg.abfit.domain.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    /** Возвращает пары [id занятия, число действующих записей]. Отменённые записи места не занимают. */
    @Query("select b.session.id, count(b) from Booking b "
            + "where b.session.id in :ids and b.status = kg.abfit.domain.BookingStatus.ACTIVE "
            + "group by b.session.id")
    List<Object[]> countBySessionIds(@Param("ids") Collection<Long> ids);

    /** Будущие записи клиента (включая отменённые клубом — чтобы клиент видел, что занятие не состоится). */
    List<Booking> findByClientIdAndSessionStartAtGreaterThanEqualOrderBySessionStartAtAsc(Long clientId, Instant from);

    List<Booking> findBySessionIdAndStatus(Long sessionId, BookingStatus status);

    /** Список записавшихся на занятие (для тренера) — по имени клиента. */
    List<Booking> findBySessionIdAndStatusOrderByClientFullNameAsc(Long sessionId, BookingStatus status);

    long countBySessionIdAndStatus(Long sessionId, BookingStatus status);

    boolean existsBySessionIdAndClientIdAndStatus(Long sessionId, Long clientId, BookingStatus status);

    /** Действующие записи клиента на занятия, начинающиеся в интервале [from, to) — для проверки пересечений. */
    @Query("select b from Booking b join fetch b.session s where b.client.id = :clientId "
            + "and b.status = kg.abfit.domain.BookingStatus.ACTIVE "
            + "and s.status = kg.abfit.domain.SessionStatus.SCHEDULED "
            + "and s.startAt >= :from and s.startAt < :to")
    List<Booking> findActiveOfClientBetween(@Param("clientId") Long clientId,
                                            @Param("from") Instant from, @Param("to") Instant to);

    /** Посещённые занятия клиента (отмечено «пришёл») — по ним можно оставить отзыв тренеру. */
    @Query("select b from Booking b join fetch b.session s where b.client.id = :clientId "
            + "and b.status = kg.abfit.domain.BookingStatus.ACTIVE "
            + "and b.attendance = kg.abfit.domain.Attendance.ATTENDED order by s.startAt desc")
    List<Booking> findAttendedByClient(@Param("clientId") Long clientId);

    /** Действующие записи на занятия, которые начнутся в интервале (from, to] — для напоминаний. */
    @Query("select b from Booking b join fetch b.session s join fetch b.client where "
            + "b.status = kg.abfit.domain.BookingStatus.ACTIVE and s.status = kg.abfit.domain.SessionStatus.SCHEDULED "
            + "and s.startAt > :from and s.startAt <= :to")
    List<Booking> findActiveStartingBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Действующие записи на состоявшиеся и запланированные занятия за период [from, to) — для отчётов. */
    @Query("select b from Booking b join fetch b.session s where b.status = kg.abfit.domain.BookingStatus.ACTIVE "
            + "and s.status = kg.abfit.domain.SessionStatus.SCHEDULED and s.startAt >= :from and s.startAt < :to")
    List<Booking> findActiveInPeriod(@Param("from") Instant from, @Param("to") Instant to);

    /** Из перечисленных занятий — те, на которые клиент уже записан. */
    @Query("select b.session.id from Booking b where b.client.id = :clientId "
            + "and b.status = kg.abfit.domain.BookingStatus.ACTIVE and b.session.id in :ids")
    List<Long> findBookedSessionIds(@Param("clientId") Long clientId, @Param("ids") Collection<Long> ids);
}
