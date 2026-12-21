package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Диалог клиента с тренером (ТЗ 4.2): один на пару «клиент — тренер». Создаётся при запросе персональной
 * тренировки или по кнопке «Написать тренеру». Время последнего прочтения хранится для каждой стороны,
 * по нему считаются непрочитанные сообщения.
 */
@Entity
@Table(name = "conversations",
        uniqueConstraints = @UniqueConstraint(name = "uk_conversation_pair", columnNames = {"client_id", "trainer_id"}))
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    @ManyToOne(optional = false)
    @JoinColumn(name = "trainer_id")
    private TrainerProfile trainer;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    /** Время последнего сообщения — для сортировки списка диалогов. */
    @Column(nullable = false)
    private Instant lastMessageAt = Instant.now();

    private Instant clientReadAt;

    private Instant trainerReadAt;

    public Long getId() { return id; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public TrainerProfile getTrainer() { return trainer; }
    public void setTrainer(TrainerProfile trainer) { this.trainer = trainer; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastMessageAt() { return lastMessageAt; }
    public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
    public Instant getClientReadAt() { return clientReadAt; }
    public void setClientReadAt(Instant clientReadAt) { this.clientReadAt = clientReadAt; }
    public Instant getTrainerReadAt() { return trainerReadAt; }
    public void setTrainerReadAt(Instant trainerReadAt) { this.trainerReadAt = trainerReadAt; }
}
