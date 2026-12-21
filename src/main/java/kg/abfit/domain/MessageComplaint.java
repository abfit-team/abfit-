package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Жалоба на сообщение (кнопка «Пожаловаться»). Один участник может пожаловаться на сообщение один раз.
 * Только по жалобе администратор сможет открыть переписку (модерация — этап 80%, ТЗ 4.4, 7.4).
 */
@Entity
@Table(name = "message_complaints",
        uniqueConstraints = @UniqueConstraint(name = "uk_complaint_message_reporter", columnNames = {"message_id", "reporter_id"}))
public class MessageComplaint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "message_id")
    private ChatMessage message;

    @ManyToOne(optional = false)
    @JoinColumn(name = "reporter_id")
    private User reporter;

    @Column(length = 300)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ComplaintStatus status = ComplaintStatus.PENDING;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public ChatMessage getMessage() { return message; }
    public void setMessage(ChatMessage message) { this.message = message; }
    public User getReporter() { return reporter; }
    public void setReporter(User reporter) { this.reporter = reporter; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public ComplaintStatus getStatus() { return status; }
    public void setStatus(ComplaintStatus status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
}
