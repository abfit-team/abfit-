package kg.abfit.service;

import kg.abfit.domain.Booking;
import kg.abfit.domain.BookingStatus;
import kg.abfit.domain.ClassSession;
import kg.abfit.domain.PersonalRequest;
import kg.abfit.domain.PersonalRequestStatus;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.PersonalRequestRepository;
import kg.abfit.service.Views.BookingView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «Моё расписание» клиента: будущие записи на групповые занятия и оплаченные персональные тренировки по датам.
 * Для персональной тренировки показан крайний срок бесплатной отмены (ТЗ 4.2); когда он прошёл — пометка,
 * что отмена уже недоступна.
 */
@Service
@Transactional(readOnly = true)
public class MyScheduleService {

    private final BookingRepository bookings;
    private final PersonalRequestRepository personal;
    private final SettingsService settings;
    private final ZoneId clubZone;

    public MyScheduleService(BookingRepository bookings, PersonalRequestRepository personal,
                             SettingsService settings, @Value("${app.club-zone}") String clubZone) {
        this.bookings = bookings;
        this.personal = personal;
        this.settings = settings;
        this.clubZone = ZoneId.of(clubZone);
    }

    private record Item(Instant start, BookingView view) {}

    public List<BookingView> upcoming(Long clientId) {
        Instant now = Instant.now();
        List<Item> items = new ArrayList<>();
        for (Booking b : bookings.findByClientIdAndSessionStartAtGreaterThanEqualOrderBySessionStartAtAsc(clientId, now)) {
            items.add(new Item(b.getSession().getStartAt(), toView(b)));
        }
        for (PersonalRequest r : personal.findByClientIdAndStatusAndStartAtGreaterThanEqualOrderByStartAtAsc(
                clientId, PersonalRequestStatus.PAID, now)) {
            items.add(new Item(r.getStartAt(), toView(r, now)));
        }
        items.sort(Comparator.comparing(Item::start));
        return items.stream().map(Item::view).toList();
    }

    /** Те же записи, сгруппированные по дате («Пт, 7 ноября» → занятия этого дня). */
    public Map<String, List<BookingView>> upcomingByDay(Long clientId) {
        Map<String, List<BookingView>> days = new LinkedHashMap<>();
        for (BookingView b : upcoming(clientId)) {
            days.computeIfAbsent(b.dateLabel(), k -> new ArrayList<>()).add(b);
        }
        return days;
    }

    private static BookingView toView(Booking b) {
        ClassSession s = b.getSession();
        ZonedDateTime start = s.getStartAt().atZone(ZoneId.of(s.getHall().getZoneId()));
        return new BookingView(b.getId(), s.getTrainingType().getName(), s.getTrainingType().getIconClass(),
                s.getTrainer().getId(), s.getTrainer().getUser().getFullName(), s.getHall().getName(),
                Fmt.dayLabel(start), Fmt.timeRange(start, s.getDurationMinutes()), b.getStatus(),
                false, null, false);
    }

    private BookingView toView(PersonalRequest r, Instant now) {
        ZoneId zone = r.getHall() != null ? ZoneId.of(r.getHall().getZoneId()) : clubZone;
        ZonedDateTime start = r.getStartAt().atZone(zone);
        Instant deadline = r.getCancelDeadline() != null ? r.getCancelDeadline()
                : r.getStartAt().minus(Duration.ofHours(settings.cancelHours()));
        boolean closed = now.isAfter(deadline);
        return new BookingView(r.getId(), r.getTrainingType().getName(), r.getTrainingType().getIconClass(),
                r.getTrainer().getId(), r.getTrainer().getUser().getFullName(),
                r.getHall() == null ? "" : r.getHall().getName(),
                Fmt.dayLabel(start), Fmt.timeRange(start, r.getDurationMinutes()), BookingStatus.ACTIVE,
                true, Fmt.dateTime(deadline, zone), closed);
    }
}
