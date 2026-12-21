package kg.abfit.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Платёж за абонемент через внешнюю платёжную систему. Цена и скидка фиксируются при создании платежа,
 * абонемент создаётся только после подтверждения оплаты провайдером (статус PAID).
 * Данные банковских карт в системе не хранятся: ввод происходит на стороне провайдера (ТЗ 7.3).
 */
@Entity
@Table(name = "payments", indexes = @Index(name = "idx_payments_client", columnList = "client_id"))
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Случайный идентификатор платежа для провайдера и адресов страниц (по нему нельзя угадать чужой платёж). */
    @Column(nullable = false, unique = true, length = 40)
    private String providerRef;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    /** Тип абонемента; для платежа за персональную тренировку — null (тогда заполнен personalRequest). */
    @ManyToOne
    @JoinColumn(name = "type_id")
    private MembershipType type;

    /** Персональная тренировка, за которую платёж (этап 80%); для оплаты абонемента — null. */
    @ManyToOne
    @JoinColumn(name = "personal_request_id")
    private PersonalRequest personalRequest;

    /** Название абонемента на момент оплаты. */
    @Column(nullable = false, length = 80)
    private String description;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal basePrice;

    @Column(nullable = false)
    private int discountPercent;

    @Column(length = 80)
    private String discountName;

    /** Сумма к оплате (с учётом скидки). */
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status = PaymentStatus.CREATED;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant paidAt;

    /** Когда деньги возвращены клиенту (статус REFUNDED). */
    private Instant refundedAt;

    /** Возврат не удался: отмена сохранена, деньги нужно вернуть вручную (ТЗ 5.1), администратор уведомлён. */
    @Column(nullable = false, columnDefinition = "boolean default false not null")
    private boolean manualRefund;

    /** Абонемент, созданный по этому платежу. Уникален: один платёж не может создать два абонемента. */
    @OneToOne
    @JoinColumn(name = "membership_id", unique = true)
    private UserMembership membership;

    public Long getId() { return id; }
    public String getProviderRef() { return providerRef; }
    public void setProviderRef(String providerRef) { this.providerRef = providerRef; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public MembershipType getType() { return type; }
    public void setType(MembershipType type) { this.type = type; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public PersonalRequest getPersonalRequest() { return personalRequest; }
    public void setPersonalRequest(PersonalRequest personalRequest) { this.personalRequest = personalRequest; }
    public Instant getRefundedAt() { return refundedAt; }
    public void setRefundedAt(Instant refundedAt) { this.refundedAt = refundedAt; }
    public boolean isManualRefund() { return manualRefund; }
    public void setManualRefund(boolean manualRefund) { this.manualRefund = manualRefund; }
    public BigDecimal getBasePrice() { return basePrice; }
    public void setBasePrice(BigDecimal basePrice) { this.basePrice = basePrice; }
    public int getDiscountPercent() { return discountPercent; }
    public void setDiscountPercent(int discountPercent) { this.discountPercent = discountPercent; }
    public String getDiscountName() { return discountName; }
    public void setDiscountName(String discountName) { this.discountName = discountName; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public PaymentStatus getStatus() { return status; }
    public void setStatus(PaymentStatus status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
    public UserMembership getMembership() { return membership; }
    public void setMembership(UserMembership membership) { this.membership = membership; }
}
