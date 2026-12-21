package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Запись клиента на групповое занятие. Используется для подсчёта свободных мест, «Моего расписания»,
 * списка записавшихся у тренера и отметки посещаемости (этап 60%).
 */
@Entity
@Table(name = "bookings",
        uniqueConstraints = @UniqueConstraint(name = "uk_booking_session_client", columnNames = {"session_id", "client_id"}))
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "session_id")
    private ClassSession session;

    @ManyToOne(optional = false)
    @JoinColumn(name = "client_id")
    private User client;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, columnDefinition = "varchar(20) default 'ACTIVE' not null")
    private BookingStatus status = BookingStatus.ACTIVE;

    /** Абонемент, с которого списано занятие (null для демо-данных). Нужен, чтобы вернуть занятие при отмене. */
    @ManyToOne
    @JoinColumn(name = "membership_id")
    private UserMembership membership;

    /** Отметка тренера: пришёл / не пришёл; null — ещё не отмечено. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Attendance attendance;

    private Instant attendanceMarkedAt;

    public Long getId() { return id; }
    public ClassSession getSession() { return session; }
    public void setSession(ClassSession session) { this.session = session; }
    public User getClient() { return client; }
    public void setClient(User client) { this.client = client; }
    public Instant getCreatedAt() { return createdAt; }
    public BookingStatus getStatus() { return status; }
    public void setStatus(BookingStatus status) { this.status = status; }
    public UserMembership getMembership() { return membership; }
    public void setMembership(UserMembership membership) { this.membership = membership; }
    public Attendance getAttendance() { return attendance; }
    public void setAttendance(Attendance attendance) { this.attendance = attendance; }
    public Instant getAttendanceMarkedAt() { return attendanceMarkedAt; }
    public void setAttendanceMarkedAt(Instant attendanceMarkedAt) { this.attendanceMarkedAt = attendanceMarkedAt; }
}
