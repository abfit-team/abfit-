package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Запрос персональной тренировки (ТЗ 4.2, 4.3). Клиент выбирает тренера, тип, желаемые дату и время,
 * пишет комментарий; тренер принимает запрос с указанием зала или отклоняет его.
 * Время хранится в UTC; при принятии фиксируется крайний срок оплаты (T часов).
 */
@Entity
@Table(name = "personal_requests", indexes = {
        @Index(name = "idx_personal_trainer", columnList = "trainer_id, status"),
        @Index(name = "idx_personal_client", columnList = "client_id"),
        @Index(name = "idx_personal_start", columnList = "start_at")})
public class PersonalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Версия строки: клиент и тренер не смогут одновременно перевести запрос в разные статусы. */
    @Version
    private Long version;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    @ManyToOne(optional = false)
    @JoinColumn(name = "trainer_id")
    private TrainerProfile trainer;

    @ManyToOne(optional = false)
    @JoinColumn(name = "training_type_id")
    private TrainingType trainingType;

    /** Зал назначает тренер при принятии запроса. */
    @ManyToOne
    @JoinColumn(name = "hall_id")
    private Hall hall;

    /**
     * Предложение тренера «давайте в другое время»: новое время и зал. Запрос остаётся в статусе «отправлен»
     * и ничего не занимает, пока клиент не согласится. Пусто, если предложения нет.
     */
    private Instant proposedStartAt;

    @ManyToOne
    @JoinColumn(name = "proposed_hall_id")
    private Hall proposedHall;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(nullable = false)
    private int durationMinutes;

    @Column(name = "client_comment", length = 500)
    private String comment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PersonalRequestStatus status = PersonalRequestStatus.SENT;

    /** Причина отклонения (тренером). */
    @Column(length = 300)
    private String declineReason;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant decidedAt;

    /** Крайний срок оплаты: время принятия + T часов, но не позже начала тренировки. */
    private Instant payDeadline;

    private Instant cancelledAt;

    /**
     * Крайний срок бесплатной отмены оплаченной тренировки: начало минус N часов. Фиксируется в момент оплаты,
     * поэтому позднее изменение N в настройках не меняет условия, которые клиент видел при оплате.
     */
    private Instant cancelDeadline;

    /** Момент подтверждения оплаты. */
    private Instant paidAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Attendance attendance;

    private Instant attendanceMarkedAt;

    public Instant getProposedStartAt() { return proposedStartAt; }
    public void setProposedStartAt(Instant proposedStartAt) { this.proposedStartAt = proposedStartAt; }
    public Hall getProposedHall() { return proposedHall; }
    public void setProposedHall(Hall proposedHall) { this.proposedHall = proposedHall; }
    /** Убирает предложение нового времени. */
    public void clearProposal() { this.proposedStartAt = null; this.proposedHall = null; }

    public Long getId() { return id; }
    public Long getVersion() { return version; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public TrainerProfile getTrainer() { return trainer; }
    public void setTrainer(TrainerProfile trainer) { this.trainer = trainer; }
    public TrainingType getTrainingType() { return trainingType; }
    public void setTrainingType(TrainingType trainingType) { this.trainingType = trainingType; }
    public Hall getHall() { return hall; }
    public void setHall(Hall hall) { this.hall = hall; }
    public Instant getStartAt() { return startAt; }
    public void setStartAt(Instant startAt) { this.startAt = startAt; }
    public int getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int durationMinutes) { this.durationMinutes = durationMinutes; }
    public Instant getEndAt() { return startAt.plusSeconds(60L * durationMinutes); }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public PersonalRequestStatus getStatus() { return status; }
    public void setStatus(PersonalRequestStatus status) { this.status = status; }
    public String getDeclineReason() { return declineReason; }
    public void setDeclineReason(String declineReason) { this.declineReason = declineReason; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
    public Instant getPayDeadline() { return payDeadline; }
    public void setPayDeadline(Instant payDeadline) { this.payDeadline = payDeadline; }
    public Instant getCancelDeadline() { return cancelDeadline; }
    public void setCancelDeadline(Instant cancelDeadline) { this.cancelDeadline = cancelDeadline; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(Instant cancelledAt) { this.cancelledAt = cancelledAt; }
    public Attendance getAttendance() { return attendance; }
    public void setAttendance(Attendance attendance) { this.attendance = attendance; }
    public Instant getAttendanceMarkedAt() { return attendanceMarkedAt; }
    public void setAttendanceMarkedAt(Instant attendanceMarkedAt) { this.attendanceMarkedAt = attendanceMarkedAt; }
}
