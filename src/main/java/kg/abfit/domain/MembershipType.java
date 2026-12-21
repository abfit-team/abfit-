package kg.abfit.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;

/** Тип абонемента: разовое посещение, пакет занятий или безлимит. */
@Entity
@Table(name = "membership_types")
public class MembershipType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 300)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipKind kind;

    /** Количество занятий (для разового посещения и пакетов). */
    private Integer sessionsCount;

    /** Срок действия в месяцах (для пакетов и безлимита). */
    private Integer durationMonths;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private int sortOrder;

    /**
     * Если задан — это индивидуальный абонемент, созданный администратором по запросу клиента (ТЗ 4.2):
     * в общем каталоге и на странице цен он не показывается и покупается только этим клиентом.
     */
    @ManyToOne
    @JoinColumn(name = "for_client_id")
    private User forClient;

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public MembershipKind getKind() { return kind; }
    public void setKind(MembershipKind kind) { this.kind = kind; }
    public Integer getSessionsCount() { return sessionsCount; }
    public void setSessionsCount(Integer sessionsCount) { this.sessionsCount = sessionsCount; }
    public Integer getDurationMonths() { return durationMonths; }
    public void setDurationMonths(Integer durationMonths) { this.durationMonths = durationMonths; }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public User getForClient() { return forClient; }
    public void setForClient(User forClient) { this.forClient = forClient; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
}
