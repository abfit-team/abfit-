package kg.abfit.service;

import kg.abfit.domain.Booking;
import kg.abfit.domain.ClassSession;
import kg.abfit.domain.PersonalRequest;
import kg.abfit.domain.PersonalRequestStatus;
import kg.abfit.domain.UserMembership;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.PersonalRequestRepository;
import kg.abfit.repo.UserMembershipRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * Автоматические напоминания (ТЗ 4.5), этап 80%:
 * <ul>
 *   <li>перед занятием — по групповой записи и по оплаченной персональной тренировке (клиенту и тренеру);</li>
 *   <li>перед окончанием срока бесплатной отмены оплаченной персональной тренировки;</li>
 *   <li>о скором окончании абонемента.</li>
 * </ul>
 * «За сколько» берётся из {@link SettingsService} (настройки в БД). Каждое напоминание создаётся один раз:
 * ключ {@code dedupeKey} не даёт отправить его повторно при следующем запуске планировщика.
 */
@Service
public class ReminderService {

    private final BookingRepository bookings;
    private final PersonalRequestRepository personal;
    private final UserMembershipRepository memberships;
    private final NotificationService notifications;
    private final SettingsService settings;
    private final ZoneId clubZone;

    public ReminderService(BookingRepository bookings, PersonalRequestRepository personal,
                           UserMembershipRepository memberships, NotificationService notifications,
                           SettingsService settings, @Value("${app.club-zone}") String clubZone) {
        this.bookings = bookings;
        this.personal = personal;
        this.memberships = memberships;
        this.notifications = notifications;
        this.settings = settings;
        this.clubZone = ZoneId.of(clubZone);
    }

    /** Создаёт все напоминания, которые наступили к текущему моменту. Возвращает число созданных уведомлений. */
    @Transactional
    public int sendReminders() {
        Instant now = Instant.now();
        return sessionReminders(now) + cancelDeadlineReminders(now) + expiryReminders(now);
    }

    /** Напоминание о занятии: групповая запись клиента и оплаченная персональная тренировка (клиент и тренер). */
    private int sessionReminders(Instant now) {
        Instant until = now.plus(Duration.ofHours(settings.reminderHours()));
        int created = 0;
        for (Booking b : bookings.findActiveStartingBetween(now, until)) {
            ClassSession s = b.getSession();
            ZoneId zone = ZoneId.of(s.getHall().getZoneId());
            if (notifications.sendOnce(b.getClient(), "REMIND:B:" + b.getId(), "REMINDER", "/account/schedule",
                    "notif.reminder.group", s.getTrainingType().getName(), Fmt.dateTime(s.getStartAt(), zone))) {
                created++;
            }
        }
        for (PersonalRequest r : personal.findByStatusAndStartAtGreaterThanAndStartAtLessThanEqual(
                PersonalRequestStatus.PAID, now, until)) {
            String when = Fmt.dateTime(r.getStartAt(), zoneOf(r));
            if (notifications.sendOnce(r.getClient(), "REMIND:P:" + r.getId(), "REMINDER", "/account/schedule",
                    "notif.reminder.personal", when)) {
                created++;
            }
            if (notifications.sendOnce(r.getTrainer().getUser(), "REMIND:P:" + r.getId(), "REMINDER",
                    "/trainer/requests", "notif.reminder.personalTrainer", r.getClient().getFullName(), when)) {
                created++;
            }
        }
        return created;
    }

    /** Напоминание, что бесплатно отменить оплаченную тренировку можно только до такого-то времени. */
    private int cancelDeadlineReminders(Instant now) {
        Instant until = now.plus(Duration.ofHours(settings.cancelReminderHours()));
        int created = 0;
        for (PersonalRequest r : personal.findPaidWithCancelDeadlineBetween(now, until)) {
            ZoneId zone = zoneOf(r);
            if (notifications.sendOnce(r.getClient(), "REMIND:C:" + r.getId(), "REMINDER", "/account/personal",
                    "notif.reminder.cancel", Fmt.dateTime(r.getStartAt(), zone), Fmt.dateTime(r.getCancelDeadline(), zone))) {
                created++;
            }
        }
        return created;
    }

    /** Предупреждение за несколько дней до конца срока абонемента (если по нему ещё можно заниматься). */
    private int expiryReminders(Instant now) {
        Instant until = now.plus(Duration.ofDays(settings.expiryDays()));
        int created = 0;
        for (UserMembership m : memberships.findExpiringBetween(now, until)) {
            if (!m.isActiveAt(now)) {
                continue; // занятия уже закончились или абонемент ещё не начал действовать — предупреждать не о чем
            }
            if (notifications.sendOnce(m.getClient(), "EXPIRY:" + m.getId(), "EXPIRY", "/account/memberships",
                    "notif.expiry", m.getName(), Fmt.dateTime(m.getExpiresAt(), clubZone))) {
                created++;
            }
        }
        return created;
    }

    private ZoneId zoneOf(PersonalRequest r) {
        return r.getHall() != null ? ZoneId.of(r.getHall().getZoneId()) : clubZone;
    }
}
