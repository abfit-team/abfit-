package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Уведомление пользователю (значок-колокольчик на сайте и письмо на email, ТЗ 4.5).
 * Текст формируется при создании из шаблона в messages.properties. {@code dedupeKey} делает напоминания
 * идемпотентными: одно и то же напоминание одному пользователю не создаётся дважды.
 */
@Entity
@Table(name = "notifications",
        uniqueConstraints = @UniqueConstraint(name = "uk_notification_dedupe", columnNames = {"user_id", "dedupe_key"}),
        indexes = @Index(name = "idx_notification_user", columnList = "user_id, created_at"))
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    /** Вид уведомления: PAYMENT, REFUND, REMINDER, EXPIRY, CANCEL, CUSTOM_MEMBERSHIP и т. п. */
    @Column(nullable = false, length = 40)
    private String kind;

    @Column(nullable = false, length = 500)
    private String text;

    /** Адрес страницы, куда ведёт уведомление (внутри сайта). */
    @Column(length = 200)
    private String link;

    @Column(name = "dedupe_key", length = 80)
    private String dedupeKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    private Instant readAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EmailStatus emailStatus = EmailStatus.NONE;

    @Column(nullable = false)
    private int emailAttempts;

    public Long getId() { return id; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getLink() { return link; }
    public void setLink(String link) { this.link = link; }
    public String getDedupeKey() { return dedupeKey; }
    public void setDedupeKey(String dedupeKey) { this.dedupeKey = dedupeKey; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
    public void setReadAt(Instant readAt) { this.readAt = readAt; }
    public EmailStatus getEmailStatus() { return emailStatus; }
    public void setEmailStatus(EmailStatus emailStatus) { this.emailStatus = emailStatus; }
    public int getEmailAttempts() { return emailAttempts; }
    public void setEmailAttempts(int emailAttempts) { this.emailAttempts = emailAttempts; }
}
