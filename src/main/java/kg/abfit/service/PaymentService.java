package kg.abfit.service;

import kg.abfit.domain.MembershipType;
import kg.abfit.domain.Payment;
import kg.abfit.domain.PaymentStatus;
import kg.abfit.domain.PersonalRequest;
import kg.abfit.domain.PersonalRequestStatus;
import kg.abfit.domain.User;
import kg.abfit.repo.MembershipTypeRepository;
import kg.abfit.repo.PaymentRepository;
import kg.abfit.repo.PersonalRequestRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.Views.PaymentView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Оплата через платёжную систему и статусы платежа: создан → оплачен / ошибка → возврат (ТЗ 4.2).
 * Платёж бывает двух видов: за абонемент и за персональную тренировку.
 *
 * <ul>
 *   <li>Платёж создаётся со статусом CREATED, цена и скидка фиксируются сразу.</li>
 *   <li>Абонемент активируется (а персональная тренировка становится «оплачена») <b>только</b> после
 *       подписанного уведомления «PAID» от провайдера.</li>
 *   <li>Подпись и сумма проверяются; повторное уведомление ничего не меняет (нет второго абонемента).</li>
 *   <li>Возврат (этап 80%): полный, автоматически, только за персональную тренировку при своевременной отмене.
 *       Возврат стоимости абонементов не предусмотрен. Повторная отмена не создаёт второй возврат.</li>
 *   <li>Если провайдер подтвердил оплату тренировки, которую уже отменили (например, клиент платил, а срок T истёк),
 *       деньги возвращаются сразу.</li>
 *   <li>Все изменения статуса пишутся в журнал действий.</li>
 * </ul>
 *
 * <p>Порядок блокировок везде один: сначала запрос персональной тренировки, потом платёж — это исключает
 * взаимную блокировку при одновременной оплате и отмене.
 */
@Service
public class PaymentService {

    private final PaymentRepository payments;
    private final UserRepository users;
    private final MembershipTypeRepository types;
    private final PersonalRequestRepository requests;
    private final PricingService pricing;
    private final MembershipService memberships;
    private final PaymentSignature signature;
    private final PaymentGateway gateway;
    private final AuditService audit;
    private final NotificationService notifications;
    private final CustomMembershipService custom;
    private final SettingsService settings;
    private final ZoneId clubZone;

    public PaymentService(PaymentRepository payments, UserRepository users, MembershipTypeRepository types,
                          PersonalRequestRepository requests, PricingService pricing, MembershipService memberships,
                          PaymentSignature signature, PaymentGateway gateway, AuditService audit,
                          NotificationService notifications, CustomMembershipService custom,
                          SettingsService settings, @Value("${app.club-zone}") String clubZone) {
        this.payments = payments;
        this.users = users;
        this.types = types;
        this.requests = requests;
        this.pricing = pricing;
        this.memberships = memberships;
        this.signature = signature;
        this.gateway = gateway;
        this.audit = audit;
        this.notifications = notifications;
        this.custom = custom;
        this.settings = settings;
        this.clubZone = ZoneId.of(clubZone);
    }

    // ---------- создание платежа ----------

    /** Создаёт платёж (статус CREATED) за абонемент; цена со скидкой фиксируется на этот момент. Возвращает ref. */
    @Transactional
    public String create(Long clientId, Long typeId) {
        User client = users.findById(clientId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (client.isBlocked()) {
            throw new BusinessException("payment.error.blocked");
        }
        MembershipType type = types.findById(typeId)
                .filter(MembershipType::isActive)
                .orElseThrow(() -> new BusinessException("membership.error.unavailable"));
        // индивидуальный абонемент может купить только тот клиент, для которого его создал администратор
        if (type.getForClient() != null && !type.getForClient().getId().equals(clientId)) {
            throw new BusinessException("membership.error.unavailable");
        }
        PricingService.Quote quote = pricing.quote(type);

        Payment p = new Payment();
        p.setProviderRef(UUID.randomUUID().toString().replace("-", ""));
        p.setClient(client);
        p.setType(type);
        p.setDescription(type.getName());
        p.setBasePrice(quote.basePrice());
        p.setDiscountPercent(quote.discountPercent());
        p.setDiscountName(quote.discountName());
        p.setAmount(quote.finalPrice());
        p.setStatus(PaymentStatus.CREATED);
        payments.save(p);
        audit.log(null, "PAYMENT_CREATED", p.getDescription() + ", " + p.getAmount() + ", " + client.getEmail());
        return p.getProviderRef();
    }

    /**
     * Создаёт платёж за принятую тренером персональную тренировку. Оплатить можно только свой запрос в статусе
     * «принят» и до срока T. Если по запросу уже есть созданный, но не оплаченный платёж, возвращается он же
     * (двойной щелчок не создаст два платежа). Скидки на персональные тренировки не действуют.
     */
    @Transactional
    public String createForPersonal(Long clientId, Long requestId) {
        User client = users.findById(clientId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        PersonalRequest r = requests.lockById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!r.getClient().getId().equals(clientId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (client.isBlocked()) {
            throw new BusinessException("payment.error.blocked");
        }
        if (r.getStatus() != PersonalRequestStatus.ACCEPTED) {
            throw new BusinessException("personal.error.notAccepted");
        }
        Instant now = Instant.now();
        if ((r.getPayDeadline() != null && !now.isBefore(r.getPayDeadline())) || !r.getStartAt().isAfter(now)) {
            throw new BusinessException("personal.error.payExpired");
        }
        Optional<Payment> open = payments.findFirstByPersonalRequestIdAndStatusOrderByIdDesc(
                requestId, PaymentStatus.CREATED);
        if (open.isPresent()) {
            return open.get().getProviderRef();
        }
        BigDecimal price = r.getTrainingType().getPersonalPrice();
        if (price == null || price.signum() <= 0) {
            throw new BusinessException("personal.error.noPrice");
        }
        ZoneId zone = r.getHall() != null ? ZoneId.of(r.getHall().getZoneId()) : clubZone;
        Payment p = new Payment();
        p.setProviderRef(UUID.randomUUID().toString().replace("-", ""));
        p.setClient(client);
        p.setPersonalRequest(r);
        p.setDescription(shorten("Персональная: " + r.getTrainingType().getName() + ", "
                + Fmt.dateTime(r.getStartAt(), zone), 80));
        p.setBasePrice(price);
        p.setDiscountPercent(0);
        p.setAmount(price);
        p.setStatus(PaymentStatus.CREATED);
        payments.save(p);
        audit.log(null, "PAYMENT_CREATED", p.getDescription() + ", " + p.getAmount() + ", " + client.getEmail());
        return p.getProviderRef();
    }

    // ---------- уведомление провайдера ----------

    /**
     * Обработка уведомления провайдера. {@code status} — «PAID» или «FAILED». Неверная подпись или сумма
     * отклоняются (и пишутся в журнал, поэтому откат транзакции для {@link BusinessException} отключён).
     * Платёж, уже получивший итоговый статус, повторно не обрабатывается.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public PaymentStatus handleCallback(String ref, String status, BigDecimal amount, String sign) {
        if (!signature.verify(ref, status, amount, sign)) {
            audit.log(null, "PAYMENT_BAD_SIGNATURE", "ref=" + ref);
            throw new BusinessException("payment.error.signature");
        }
        // сначала блокируем запрос тренировки (если платёж за неё), потом сам платёж — общий порядок блокировок
        payments.findPersonalRequestIdByRef(ref).ifPresent(requests::lockById);
        Payment p = payments.lockByProviderRef(ref)
                .orElseThrow(() -> new BusinessException("payment.error.notFound"));
        if (amount.compareTo(p.getAmount()) != 0) {
            audit.log(null, "PAYMENT_BAD_AMOUNT", "ref=" + ref + ", ожидалось " + p.getAmount() + ", пришло " + amount);
            throw new BusinessException("payment.error.amount");
        }
        if (!"PAID".equals(status) && !"FAILED".equals(status)) {
            throw new BusinessException("payment.error.status");
        }
        if (p.getStatus() != PaymentStatus.CREATED) {
            return p.getStatus(); // повторное уведомление: ничего не меняем
        }
        if ("PAID".equals(status)) {
            Instant now = Instant.now();
            p.setStatus(PaymentStatus.PAID);
            p.setPaidAt(now);
            if (p.getPersonalRequest() != null) {
                confirmPersonalPayment(p, now);
            } else {
                p.setMembership(memberships.activate(p));
                custom.onPurchased(p.getType());
                audit.log(null, "PAYMENT_PAID", p.getDescription() + ", " + p.getAmount() + ", " + p.getClient().getEmail());
                notifications.send(p.getClient(), "PAYMENT", "/account/memberships", "notif.membership.paid",
                        p.getDescription(), Fmt.money(p.getAmount()));
            }
        } else {
            p.setStatus(PaymentStatus.FAILED);
            audit.log(null, "PAYMENT_FAILED", p.getDescription() + ", " + p.getClient().getEmail());
        }
        return p.getStatus();
    }

    /**
     * Оплата персональной тренировки подтверждена. Если запрос всё ещё «принят» и тренировка не началась — она
     * становится «оплачена», срок бесплатной отмены (начало минус N часов) фиксируется. Если запрос уже отменён
     * (клиентом или автоматически) — деньги сразу возвращаются.
     */
    private void confirmPersonalPayment(Payment p, Instant now) {
        PersonalRequest r = requests.findById(p.getPersonalRequest().getId())
                .orElseThrow(() -> new BusinessException("payment.error.notFound"));
        if (r.getStatus() == PersonalRequestStatus.ACCEPTED && r.getStartAt().isAfter(now)) {
            ZoneId zone = r.getHall() != null ? ZoneId.of(r.getHall().getZoneId()) : clubZone;
            Instant cancelDeadline = r.getStartAt().minus(Duration.ofHours(settings.cancelHours()));
            r.setStatus(PersonalRequestStatus.PAID);
            r.setPaidAt(now);
            r.setCancelDeadline(cancelDeadline);
            audit.log(null, "PAYMENT_PAID", p.getDescription() + ", " + p.getAmount() + ", " + p.getClient().getEmail());
            String when = Fmt.dateTime(r.getStartAt(), zone);
            if (cancelDeadline.isAfter(now)) {
                notifications.send(p.getClient(), "PAYMENT", "/account/personal", "notif.personal.paid",
                        when, Fmt.dateTime(cancelDeadline, zone));
            } else {
                notifications.send(p.getClient(), "PAYMENT", "/account/personal", "notif.personal.paidNoCancel", when);
            }
            notifications.send(r.getTrainer().getUser(), "PERSONAL", "/trainer/requests", "notif.personal.paidTrainer",
                    p.getClient().getFullName(), when);
        } else {
            audit.log(null, "PAYMENT_LATE", "запрос #" + r.getId() + " уже " + r.getStatus() + ", " + p.getAmount());
            refundPayment(p, true);
        }
    }

    // ---------- возврат ----------

    /**
     * Полный возврат за отменённую персональную тренировку (ТЗ 4.2). Вызывается из транзакции отмены, где запрос
     * уже заблокирован. Платёж блокируется: повторный вызов ничего не вернёт второй раз. Если провайдер не смог
     * вернуть деньги, отмена сохраняется, платёж помечается для ручной обработки, администраторы получают уведомление.
     */
    @Transactional
    public RefundOutcome refundPersonal(PersonalRequest r) {
        RefundOutcome result = RefundOutcome.NONE;
        for (Payment p : payments.lockPaidByRequest(r.getId())) {
            RefundOutcome outcome = refundPayment(p, false);
            if (outcome != RefundOutcome.NONE && result != RefundOutcome.MANUAL) {
                result = outcome;
            }
        }
        return result;
    }

    private RefundOutcome refundPayment(Payment p, boolean late) {
        if (p.getStatus() != PaymentStatus.PAID) {
            return RefundOutcome.NONE; // уже возвращён или не оплачен — второй возврат не создаётся
        }
        boolean ok;
        try {
            ok = gateway.refund(p.getProviderRef(), p.getAmount());
        } catch (RuntimeException e) {
            ok = false;
        }
        if (ok) {
            p.setStatus(PaymentStatus.REFUNDED);
            p.setRefundedAt(Instant.now());
            p.setManualRefund(false);
            audit.log(null, "PAYMENT_REFUND", p.getDescription() + ", " + p.getAmount() + ", " + p.getClient().getEmail());
            if (late) {
                notifications.send(p.getClient(), "REFUND", "/account/payments", "notif.personal.lateRefund",
                        Fmt.money(p.getAmount()));
            }
            return RefundOutcome.REFUNDED;
        }
        p.setManualRefund(true);
        audit.log(null, "PAYMENT_REFUND_FAILED", p.getDescription() + ", " + p.getAmount() + ", " + p.getClient().getEmail());
        notifications.notifyAdmins("REFUND_FAILED", "/admin", "notif.refundFailed",
                Fmt.money(p.getAmount()), p.getClient().getEmail() + ", " + p.getDescription());
        return RefundOutcome.MANUAL;
    }

    // ---------- просмотр ----------

    /** Платёж клиента по ref; чужой платёж или неизвестный ref — 404. */
    @Transactional(readOnly = true)
    public PaymentView getOwned(String ref, Long clientId) {
        Payment p = payments.findByProviderRef(ref)
                .filter(x -> x.getClient().getId().equals(clientId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return toView(p);
    }

    @Transactional(readOnly = true)
    public List<PaymentView> history(Long clientId) {
        return payments.findByClientIdOrderByCreatedAtDesc(clientId).stream().map(this::toView).toList();
    }

    /** История платежей клиента постранично (ТЗ 5.2), сначала новые. */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<PaymentView> history(Long clientId, int page, int size) {
        return payments.findByClientIdOrderByCreatedAtDesc(clientId,
                org.springframework.data.domain.PageRequest.of(Math.max(page, 0), size)).map(this::toView);
    }

    private PaymentView toView(Payment p) {
        return new PaymentView(p.getProviderRef(), p.getType() == null ? null : p.getType().getId(),
                p.getDescription(), p.getAmount(), p.getDiscountPercent(), p.getStatus(),
                Fmt.dateTime(p.getCreatedAt(), clubZone),
                p.getPaidAt() == null ? null : Fmt.dateTime(p.getPaidAt(), clubZone),
                p.getPersonalRequest() == null ? null : p.getPersonalRequest().getId(),
                p.getRefundedAt() == null ? null : Fmt.dateTime(p.getRefundedAt(), clubZone),
                p.isManualRefund());
    }

    private static String shorten(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }
}
