package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Запрос клиента на индивидуальный абонемент (ТЗ 4.2): клиент описывает, что ему нужно, администратор
 * согласует условия и создаёт персональный {@link MembershipType}, после чего клиент оплачивает его обычным путём.
 */
@Entity
@Table(name = "custom_membership_requests",
        indexes = @Index(name = "idx_custom_request_client", columnList = "client_id, created_at"))
public class CustomMembershipRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Клиент и администратор могут менять запрос одновременно — версия не даст затереть чужое решение. */
    @Version
    private Long version;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    @Column(nullable = false, length = 1000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CustomRequestStatus status = CustomRequestStatus.NEW;

    /** Комментарий администратора (условия или причина отказа). */
    @Column(length = 500)
    private String adminComment;

    /** Персональный тип абонемента, созданный администратором (виден и доступен только этому клиенту). */
    @ManyToOne
    @JoinColumn(name = "offered_type_id")
    private MembershipType offeredType;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant decidedAt;

    public Long getId() { return id; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public CustomRequestStatus getStatus() { return status; }
    public void setStatus(CustomRequestStatus status) { this.status = status; }
    public String getAdminComment() { return adminComment; }
    public void setAdminComment(String adminComment) { this.adminComment = adminComment; }
    public MembershipType getOfferedType() { return offeredType; }
    public void setOfferedType(MembershipType offeredType) { this.offeredType = offeredType; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
}
