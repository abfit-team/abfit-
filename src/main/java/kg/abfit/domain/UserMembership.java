package kg.abfit.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Абонемент клиента (купленный экземпляр {@link MembershipType}). Название, цена и скидка
 * копируются на момент покупки, поэтому правка каталога не меняет уже купленные абонементы.
 * Срок действия отсчитывается с момента подтверждения оплаты (activatedAt).
 */
@Entity
@Table(name = "user_memberships")
public class UserMembership {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    @ManyToOne(optional = false)
    @JoinColumn(name = "type_id")
    private MembershipType type;

    @Column(nullable = false, length = 80)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipKind kind;

    /** Всего занятий в абонементе; null — безлимит. */
    private Integer totalSessions;

    /** Остаток занятий; null — безлимит. */
    private Integer remainingSessions;

    @Column(nullable = false)
    private Instant activatedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal basePrice;

    @Column(nullable = false)
    private int discountPercent;

    @Column(length = 80)
    private String discountName;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal pricePaid;

    /** Защита от одновременного списания двумя запросами. */
    @Version
    private long version;

    /** Абонемент действует: срок не истёк и остались занятия (или безлимит). */
    public boolean isActiveAt(Instant now) {
        if (now.isBefore(activatedAt) || !now.isBefore(expiresAt)) {
            return false;
        }
        return kind == MembershipKind.UNLIMITED || (remainingSessions != null && remainingSessions > 0);
    }

    /** Списывает одно занятие с остатка (для безлимита ничего не меняет). */
    public void consumeSession() {
        if (kind == MembershipKind.UNLIMITED) {
            return;
        }
        if (remainingSessions == null || remainingSessions <= 0) {
            throw new IllegalStateException("No sessions left");
        }
        remainingSessions = remainingSessions - 1;
    }

    /** Возвращает занятие на абонемент (например, при отмене занятия тренером). */
    public void restoreSession() {
        if (kind == MembershipKind.UNLIMITED || remainingSessions == null) {
            return;
        }
        if (totalSessions == null || remainingSessions < totalSessions) {
            remainingSessions = remainingSessions + 1;
        }
    }

    public Long getId() { return id; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public MembershipType getType() { return type; }
    public void setType(MembershipType type) { this.type = type; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public MembershipKind getKind() { return kind; }
    public void setKind(MembershipKind kind) { this.kind = kind; }
    public Integer getTotalSessions() { return totalSessions; }
    public void setTotalSessions(Integer totalSessions) { this.totalSessions = totalSessions; }
    public Integer getRemainingSessions() { return remainingSessions; }
    public void setRemainingSessions(Integer remainingSessions) { this.remainingSessions = remainingSessions; }
    public Instant getActivatedAt() { return activatedAt; }
    public void setActivatedAt(Instant activatedAt) { this.activatedAt = activatedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public BigDecimal getBasePrice() { return basePrice; }
    public void setBasePrice(BigDecimal basePrice) { this.basePrice = basePrice; }
    public int getDiscountPercent() { return discountPercent; }
    public void setDiscountPercent(int discountPercent) { this.discountPercent = discountPercent; }
    public String getDiscountName() { return discountName; }
    public void setDiscountName(String discountName) { this.discountName = discountName; }
    public BigDecimal getPricePaid() { return pricePaid; }
    public void setPricePaid(BigDecimal pricePaid) { this.pricePaid = pricePaid; }
}
