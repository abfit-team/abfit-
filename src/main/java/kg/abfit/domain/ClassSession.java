package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/** Групповое занятие в расписании. Время начала хранится в UTC. */
@Entity
@Table(name = "class_sessions", indexes = @Index(name = "idx_sessions_start", columnList = "start_at"))
public class ClassSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "training_type_id")
    private TrainingType trainingType;

    @ManyToOne(optional = false)
    @JoinColumn(name = "trainer_id")
    private TrainerProfile trainer;

    @ManyToOne(optional = false)
    @JoinColumn(name = "hall_id")
    private Hall hall;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(nullable = false)
    private int durationMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "level_code", nullable = false, length = 20)
    private Level level;

    @Column(nullable = false)
    private int capacity;

    /** Отменённое занятие скрыто из публичного расписания, но остаётся в базе (записи и история). */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "varchar(20) default 'SCHEDULED' not null")
    private SessionStatus status = SessionStatus.SCHEDULED;

    public Long getId() { return id; }
    public TrainingType getTrainingType() { return trainingType; }
    public void setTrainingType(TrainingType trainingType) { this.trainingType = trainingType; }
    public TrainerProfile getTrainer() { return trainer; }
    public void setTrainer(TrainerProfile trainer) { this.trainer = trainer; }
    public Hall getHall() { return hall; }
    public void setHall(Hall hall) { this.hall = hall; }
    public Instant getStartAt() { return startAt; }
    public void setStartAt(Instant startAt) { this.startAt = startAt; }
    public int getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int durationMinutes) { this.durationMinutes = durationMinutes; }
    public Level getLevel() { return level; }
    public void setLevel(Level level) { this.level = level; }
    public int getCapacity() { return capacity; }
    public void setCapacity(int capacity) { this.capacity = capacity; }
    public SessionStatus getStatus() { return status; }
    public void setStatus(SessionStatus status) { this.status = status; }
}
