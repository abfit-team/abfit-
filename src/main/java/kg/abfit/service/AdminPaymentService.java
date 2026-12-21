package kg.abfit.service;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import kg.abfit.domain.Payment;
import kg.abfit.domain.PaymentStatus;
import kg.abfit.domain.User;
import kg.abfit.repo.PaymentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Таблица платежей для администратора (ТЗ 4.4): поиск и фильтры по статусу, виду платежа и периоду. */
@Service
public class AdminPaymentService {

    /** Строка таблицы платежей; даты показываются во времени клуба. */
    public record Row(Long id, String createdLabel, String clientName, String clientEmail, String description,
                      boolean personal, BigDecimal amount, int discountPercent, PaymentStatus status,
                      boolean manualRefund, String paidLabel, String refundedLabel) {}

    private final PaymentRepository payments;
    private final ZoneId clubZone;

    public AdminPaymentService(PaymentRepository payments, @Value("${app.club-zone}") String clubZone) {
        this.payments = payments;
        this.clubZone = ZoneId.of(clubZone);
    }

    /**
     * Платежи по условиям: поиск по имени и email клиента и названию (необязательно), статус, вид
     * ({@code MEMBERSHIP} — абонемент, {@code PERSONAL} — персональная тренировка), период создания платежа
     * (даты включительно, по времени клуба), только требующие ручного возврата. Сначала новые.
     */
    @Transactional(readOnly = true)
    public Page<Row> search(String query, PaymentStatus status, String kind, LocalDate from, LocalDate to,
                            boolean manualOnly, int page, int size) {
        String pattern = Filters.like(query);
        Specification<Payment> spec = (root, cq, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (pattern != null) {
                Join<Payment, User> client = root.join("client", JoinType.LEFT);
                ps.add(cb.or(cb.like(cb.lower(client.get("fullName")), pattern),
                        cb.like(cb.lower(client.get("email")), pattern),
                        cb.like(cb.lower(root.get("description")), pattern)));
            }
            if (status != null) {
                ps.add(cb.equal(root.get("status"), status));
            }
            if ("PERSONAL".equals(kind)) {
                ps.add(cb.isNotNull(root.get("personalRequest")));
            } else if ("MEMBERSHIP".equals(kind)) {
                ps.add(cb.isNull(root.get("personalRequest")));
            }
            if (from != null) {
                ps.add(cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"), Filters.startOfDay(from, clubZone)));
            }
            if (to != null) {
                ps.add(cb.lessThan(root.<Instant>get("createdAt"), Filters.endOfDay(to, clubZone)));
            }
            if (manualOnly) {
                ps.add(cb.isTrue(root.get("manualRefund")));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
        PageRequest pageable = PageRequest.of(Math.max(page, 0), size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return payments.findAll(spec, pageable).map(this::row);
    }

    private Row row(Payment p) {
        return new Row(p.getId(), Fmt.dateTime(p.getCreatedAt(), clubZone), p.getClient().getFullName(),
                p.getClient().getEmail(), p.getDescription(), p.getPersonalRequest() != null, p.getAmount(),
                p.getDiscountPercent(), p.getStatus(), p.isManualRefund(),
                p.getPaidAt() == null ? null : Fmt.dateTime(p.getPaidAt(), clubZone),
                p.getRefundedAt() == null ? null : Fmt.dateTime(p.getRefundedAt(), clubZone));
    }
}
