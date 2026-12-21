package kg.abfit.repo;

import jakarta.persistence.LockModeType;
import kg.abfit.domain.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import kg.abfit.domain.PaymentStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long>, JpaSpecificationExecutor<Payment> {

    Optional<Payment> findByProviderRef(String providerRef);

    /** Платежи, подтверждённые в период [from, to) (оплачены, часть потом возвращена) — для отчёта о доходе. */
    List<Payment> findByPaidAtGreaterThanEqualAndPaidAtLessThan(java.time.Instant from, java.time.Instant to);

    /** Платежи, возвращённые в период [from, to). */
    List<Payment> findByRefundedAtGreaterThanEqualAndRefundedAtLessThan(java.time.Instant from, java.time.Instant to);

    /** Платежи, по которым возврат нужно выполнить вручную (ТЗ 5.1). */
    long countByManualRefundTrue();

    /** Блокирует платёж до конца транзакции: повторное уведомление провайдера не обработается дважды. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.providerRef = :ref")
    Optional<Payment> lockByProviderRef(@Param("ref") String ref);

    List<Payment> findByClientIdOrderByCreatedAtDesc(Long clientId);

    org.springframework.data.domain.Page<Payment> findByClientIdOrderByCreatedAtDesc(Long clientId,
            org.springframework.data.domain.Pageable pageable);

    /** Идентификатор персональной тренировки, за которую платёж (пусто — платёж за абонемент или платежа нет). */
    @Query("select p.personalRequest.id from Payment p where p.providerRef = :ref")
    Optional<Long> findPersonalRequestIdByRef(@Param("ref") String ref);

    /** Оплаченные платежи за тренировку, заблокированные до конца транзакции (возврат не выполнится дважды). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.personalRequest.id = :requestId "
            + "and p.status = kg.abfit.domain.PaymentStatus.PAID")
    List<Payment> lockPaidByRequest(@Param("requestId") Long requestId);

    /** Созданный, но ещё не оплаченный платёж за тренировку — клиент продолжает его, а не создаёт второй. */
    Optional<Payment> findFirstByPersonalRequestIdAndStatusOrderByIdDesc(Long requestId, PaymentStatus status);

    /** Платежи за перечисленные тренировки по возрастанию id (последний — самый новый). */
    List<Payment> findByPersonalRequestIdInOrderByIdAsc(Collection<Long> requestIds);
}
