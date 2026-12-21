package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Отзыв и оценка (1–5) клиента тренеру (ТЗ 4.1). Оставить отзыв можно только после посещённого занятия:
 * групповой записи ({@link #booking}) или персональной тренировки ({@link #personalRequest}) с отметкой «пришёл».
 * На одно занятие — один отзыв. Публикуется только после модерации администратором.
 */
@Entity
@Table(name = "reviews",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_review_booking", columnNames = "booking_id"),
                @UniqueConstraint(name = "uk_review_personal", columnNames = "personal_request_id")},
        indexes = @Index(name = "idx_review_trainer", columnList = "trainer_id, status"))
public class Review {

    public static final int TEXT_MAX = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    @ManyToOne(optional = false)
    @JoinColumn(name = "trainer_id")
    private TrainerProfile trainer;

    /** Занятие, после которого оставлен отзыв: либо запись на группу, либо персональная тренировка. */
    @ManyToOne
    @JoinColumn(name = "booking_id")
    private Booking booking;

    @ManyToOne
    @JoinColumn(name = "personal_request_id")
    private PersonalRequest personalRequest;

    @Column(nullable = false)
    private int rating;

    @Column(length = TEXT_MAX)
    private String text;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReviewStatus status = ReviewStatus.PENDING;

    /** Комментарий администратора (например, причина отклонения). */
    @Column(length = 300)
    private String moderationNote;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant moderatedAt;

    public Long getId() { return id; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public TrainerProfile getTrainer() { return trainer; }
    public void setTrainer(TrainerProfile trainer) { this.trainer = trainer; }
    public Booking getBooking() { return booking; }
    public void setBooking(Booking booking) { this.booking = booking; }
    public PersonalRequest getPersonalRequest() { return personalRequest; }
    public void setPersonalRequest(PersonalRequest personalRequest) { this.personalRequest = personalRequest; }
    public int getRating() { return rating; }
    public void setRating(int rating) { this.rating = rating; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public ReviewStatus getStatus() { return status; }
    public void setStatus(ReviewStatus status) { this.status = status; }
    public String getModerationNote() { return moderationNote; }
    public void setModerationNote(String moderationNote) { this.moderationNote = moderationNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getModeratedAt() { return moderatedAt; }
    public void setModeratedAt(Instant moderatedAt) { this.moderatedAt = moderatedAt; }
}
