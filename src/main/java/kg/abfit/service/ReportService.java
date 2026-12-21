package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.ClassSessionRepository;
import kg.abfit.repo.PaymentRepository;
import kg.abfit.repo.PersonalRequestRepository;
import kg.abfit.repo.ReviewRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Отчёты за период для администратора (ТЗ 4.4): посещаемость; оплаты и доход (оплаты минус возвраты);
 * загруженность залов и времени; популярные типы тренировок и тренеры.
 *
 * <p>Период задаётся датами «с» и «по» включительно по времени клуба. Правила подсчёта:
 * <ul>
 *   <li><b>посещаемость</b> считается по занятиям, которые уже начались: групповые записи (действующие записи на
 *       неотменённые занятия) и оплаченные / проведённые персональные тренировки; отметки «пришёл», «не пришёл»
 *       и «не отмечено»;</li>
 *   <li><b>доход</b> = оплаты, подтверждённые в период, минус возвраты, выполненные в период (возврат учитывается в
 *       день возврата, а не в день оплаты); платежи в статусах «создан» и «ошибка» в доход не входят;</li>
 *   <li><b>загруженность</b> — групповые занятия (не отменённые) и оплаченные / проведённые персональные
 *       тренировки по залам, часам и дням недели; заполняемость = записи / места на групповых занятиях;</li>
 *   <li><b>популярность</b> — число записей на групповые занятия плюс оплаченные персональные тренировки.</li>
 * </ul>
 */
@Service
public class ReportService {

    private static final Locale RU = Locale.forLanguageTag("ru");
    /** Максимальная длина периода отчёта, дней. */
    public static final int MAX_DAYS = 366;
    /** Персональные тренировки, которые занимали зал и тренера: оплачены или проведены. */
    private static final EnumSet<PersonalRequestStatus> HELD =
            EnumSet.of(PersonalRequestStatus.PAID, PersonalRequestStatus.COMPLETED);

    /** Посещаемость: записей всего, пришли, не пришли, не отмечено; доля пришедших среди отмеченных, %. */
    public record AttendanceStats(int total, int attended, int noShow, int unmarked, int attendedPercent) {}

    public record AttendanceReport(AttendanceStats group, AttendanceStats personal, AttendanceStats all) {}

    /** Оплаты и доход за период. Суммы — и числом, и готовой строкой для страницы. */
    public record IncomeReport(BigDecimal paid, BigDecimal refunded, BigDecimal net, String paidLabel,
                               String refundedLabel, String netLabel, int paidCount, int refundCount,
                               String membershipLabel, String personalLabel, long manualRefundPending) {}

    public record HallLoad(String hall, int groupSessions, int personalSessions, String hoursLabel, int booked,
                           int capacity, int fillPercent) {}

    /** Столбик гистограммы: подпись, число занятий и длина столбика в процентах от максимального. */
    public record Bucket(String label, int count, int percent) {}

    public record PopularType(String name, int sessions, int bookings, int personal, int total, int percent) {}

    public record TrainerRow(String name, int sessions, int bookings, int personal, int total, String rating,
                             long reviews) {}

    public record Report(LocalDate from, LocalDate to, boolean clamped, AttendanceReport attendance,
                         IncomeReport income, List<HallLoad> halls, List<Bucket> byHour, List<Bucket> byWeekday,
                         List<PopularType> types, List<TrainerRow> trainers) {}

    private final ClassSessionRepository sessions;
    private final BookingRepository bookings;
    private final PersonalRequestRepository personal;
    private final PaymentRepository payments;
    private final ReviewRepository reviews;
    private final ZoneId clubZone;

    public ReportService(ClassSessionRepository sessions, BookingRepository bookings,
                         PersonalRequestRepository personal, PaymentRepository payments, ReviewRepository reviews,
                         @Value("${app.club-zone}") String clubZone) {
        this.sessions = sessions;
        this.bookings = bookings;
        this.personal = personal;
        this.payments = payments;
        this.reviews = reviews;
        this.clubZone = ZoneId.of(clubZone);
    }

    /** Период по умолчанию: последние 30 дней по сегодняшний день включительно (по времени клуба). */
    public LocalDate defaultTo() {
        return LocalDate.now(clubZone);
    }

    public LocalDate defaultFrom() {
        return defaultTo().minusDays(29);
    }

    @Transactional(readOnly = true)
    public Report build(LocalDate fromDate, LocalDate toDate) {
        LocalDate to = toDate == null ? defaultTo() : toDate;
        LocalDate from = fromDate == null ? to.minusDays(29) : fromDate;
        if (from.isAfter(to)) {
            LocalDate t = from;
            from = to;
            to = t;
        }
        boolean clamped = false;
        if (from.plusDays(MAX_DAYS).isBefore(to)) {
            from = to.minusDays(MAX_DAYS - 1);
            clamped = true;
        }
        Instant start = Filters.startOfDay(from, clubZone);
        Instant end = Filters.endOfDay(to, clubZone);

        List<ClassSession> groupSessions = sessions.findByStatusAndStartAtGreaterThanEqualAndStartAtLessThan(
                SessionStatus.SCHEDULED, start, end);
        List<Booking> groupBookings = bookings.findActiveInPeriod(start, end);
        List<PersonalRequest> held = personal.findByStatusInAndStartAtGreaterThanEqualAndStartAtLessThan(HELD, start, end);

        Map<Long, Integer> bookedBySession = new HashMap<>();
        for (Booking b : groupBookings) {
            bookedBySession.merge(b.getSession().getId(), 1, Integer::sum);
        }
        return new Report(from, to, clamped, attendance(groupBookings, held), income(start, end),
                halls(groupSessions, held, bookedBySession), byHour(groupSessions, held), byWeekday(groupSessions, held),
                types(groupSessions, held, bookedBySession), trainers(groupSessions, held, bookedBySession));
    }

    // ---------- посещаемость ----------

    private AttendanceReport attendance(List<Booking> groupBookings, List<PersonalRequest> held) {
        Instant now = Instant.now();
        int[] g = new int[3];
        for (Booking b : groupBookings) {
            if (b.getSession().getStartAt().isAfter(now)) {
                continue; // занятие ещё не началось — отмечать нечего
            }
            count(g, b.getAttendance());
        }
        int[] p = new int[3];
        for (PersonalRequest r : held) {
            if (r.getStartAt().isAfter(now)) {
                continue;
            }
            count(p, r.getAttendance());
        }
        int[] all = {g[0] + p[0], g[1] + p[1], g[2] + p[2]};
        return new AttendanceReport(stats(g), stats(p), stats(all));
    }

    /** Счётчики: [0] пришли, [1] не пришли, [2] не отмечено. */
    private static void count(int[] c, Attendance a) {
        if (a == Attendance.ATTENDED) {
            c[0]++;
        } else if (a == Attendance.NO_SHOW) {
            c[1]++;
        } else {
            c[2]++;
        }
    }

    private static AttendanceStats stats(int[] c) {
        int marked = c[0] + c[1];
        return new AttendanceStats(c[0] + c[1] + c[2], c[0], c[1], c[2], marked == 0 ? 0 : Math.round(100f * c[0] / marked));
    }

    // ---------- оплаты и доход ----------

    private IncomeReport income(Instant start, Instant end) {
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal membership = BigDecimal.ZERO;
        BigDecimal personalSum = BigDecimal.ZERO;
        int paidCount = 0;
        for (Payment p : payments.findByPaidAtGreaterThanEqualAndPaidAtLessThan(start, end)) {
            if (p.getStatus() != PaymentStatus.PAID && p.getStatus() != PaymentStatus.REFUNDED) {
                continue;
            }
            paid = paid.add(p.getAmount());
            paidCount++;
            if (p.getPersonalRequest() != null) {
                personalSum = personalSum.add(p.getAmount());
            } else {
                membership = membership.add(p.getAmount());
            }
        }
        BigDecimal refunded = BigDecimal.ZERO;
        int refundCount = 0;
        for (Payment p : payments.findByRefundedAtGreaterThanEqualAndRefundedAtLessThan(start, end)) {
            if (p.getStatus() != PaymentStatus.REFUNDED) {
                continue;
            }
            refunded = refunded.add(p.getAmount());
            refundCount++;
        }
        BigDecimal net = paid.subtract(refunded);
        return new IncomeReport(paid, refunded, net, Fmt.money(paid), Fmt.money(refunded), Fmt.money(net),
                paidCount, refundCount, Fmt.money(membership), Fmt.money(personalSum), payments.countByManualRefundTrue());
    }

    // ---------- загруженность ----------

    private List<HallLoad> halls(List<ClassSession> groupSessions, List<PersonalRequest> held,
                                 Map<Long, Integer> bookedBySession) {
        Map<String, int[]> byHall = new TreeMap<>(); // [группы, персональные, минуты, записи, места]
        for (ClassSession s : groupSessions) {
            int[] c = byHall.computeIfAbsent(s.getHall().getName(), k -> new int[5]);
            c[0]++;
            c[2] += s.getDurationMinutes();
            c[3] += bookedBySession.getOrDefault(s.getId(), 0);
            c[4] += s.getCapacity();
        }
        for (PersonalRequest r : held) {
            if (r.getHall() == null) {
                continue;
            }
            int[] c = byHall.computeIfAbsent(r.getHall().getName(), k -> new int[5]);
            c[1]++;
            c[2] += r.getDurationMinutes();
        }
        List<HallLoad> result = new ArrayList<>();
        byHall.forEach((name, c) -> result.add(new HallLoad(name, c[0], c[1], hours(c[2]), c[3], c[4],
                c[4] == 0 ? 0 : Math.round(100f * c[3] / c[4]))));
        return result;
    }

    private List<Bucket> byHour(List<ClassSession> groupSessions, List<PersonalRequest> held) {
        Map<Integer, Integer> counts = new TreeMap<>();
        for (ClassSession s : groupSessions) {
            counts.merge(s.getStartAt().atZone(ZoneId.of(s.getHall().getZoneId())).getHour(), 1, Integer::sum);
        }
        for (PersonalRequest r : held) {
            ZoneId zone = r.getHall() == null ? clubZone : ZoneId.of(r.getHall().getZoneId());
            counts.merge(r.getStartAt().atZone(zone).getHour(), 1, Integer::sum);
        }
        Map<String, Integer> labelled = new LinkedHashMap<>();
        counts.forEach((hour, n) -> labelled.put(String.format("%02d:00", hour), n));
        return buckets(labelled);
    }

    private List<Bucket> byWeekday(List<ClassSession> groupSessions, List<PersonalRequest> held) {
        Map<DayOfWeek, Integer> counts = new LinkedHashMap<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            counts.put(d, 0);
        }
        for (ClassSession s : groupSessions) {
            counts.merge(s.getStartAt().atZone(ZoneId.of(s.getHall().getZoneId())).getDayOfWeek(), 1, Integer::sum);
        }
        for (PersonalRequest r : held) {
            ZoneId zone = r.getHall() == null ? clubZone : ZoneId.of(r.getHall().getZoneId());
            counts.merge(r.getStartAt().atZone(zone).getDayOfWeek(), 1, Integer::sum);
        }
        Map<String, Integer> labelled = new LinkedHashMap<>();
        counts.forEach((d, n) -> labelled.put(d.getDisplayName(TextStyle.SHORT, RU), n));
        return buckets(labelled);
    }

    private static List<Bucket> buckets(Map<String, Integer> counts) {
        int max = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        List<Bucket> result = new ArrayList<>();
        counts.forEach((label, n) -> result.add(new Bucket(label, n, max == 0 ? 0 : Math.round(100f * n / max))));
        return result;
    }

    // ---------- популярность ----------

    private List<PopularType> types(List<ClassSession> groupSessions, List<PersonalRequest> held,
                                    Map<Long, Integer> bookedBySession) {
        Map<String, int[]> byType = new HashMap<>(); // [занятия, записи, персональные]
        for (ClassSession s : groupSessions) {
            int[] c = byType.computeIfAbsent(s.getTrainingType().getName(), k -> new int[3]);
            c[0]++;
            c[1] += bookedBySession.getOrDefault(s.getId(), 0);
        }
        for (PersonalRequest r : held) {
            byType.computeIfAbsent(r.getTrainingType().getName(), k -> new int[3])[2]++;
        }
        int max = byType.values().stream().mapToInt(c -> c[1] + c[2]).max().orElse(0);
        List<PopularType> result = new ArrayList<>();
        byType.forEach((name, c) -> result.add(new PopularType(name, c[0], c[1], c[2], c[1] + c[2],
                max == 0 ? 0 : Math.round(100f * (c[1] + c[2]) / max))));
        result.sort(Comparator.comparingInt(PopularType::total).reversed().thenComparing(PopularType::name));
        return result;
    }

    private List<TrainerRow> trainers(List<ClassSession> groupSessions, List<PersonalRequest> held,
                                      Map<Long, Integer> bookedBySession) {
        Map<Long, int[]> byTrainer = new HashMap<>(); // [занятия, записи, персональные]
        Map<Long, String> names = new HashMap<>();
        for (ClassSession s : groupSessions) {
            Long id = s.getTrainer().getId();
            names.put(id, s.getTrainer().getUser().getFullName());
            int[] c = byTrainer.computeIfAbsent(id, k -> new int[3]);
            c[0]++;
            c[1] += bookedBySession.getOrDefault(s.getId(), 0);
        }
        for (PersonalRequest r : held) {
            Long id = r.getTrainer().getId();
            names.put(id, r.getTrainer().getUser().getFullName());
            byTrainer.computeIfAbsent(id, k -> new int[3])[2]++;
        }
        List<TrainerRow> result = new ArrayList<>();
        byTrainer.forEach((id, c) -> {
            Double avg = reviews.averageRating(id);
            result.add(new TrainerRow(names.get(id), c[0], c[1], c[2], c[1] + c[2],
                    avg == null ? null : String.format(RU, "%.1f", avg),
                    reviews.countByTrainerIdAndStatus(id, ReviewStatus.PUBLISHED)));
        });
        result.sort(Comparator.comparingInt(TrainerRow::total).reversed().thenComparing(TrainerRow::name));
        return result;
    }

    private static String hours(int minutes) {
        return String.format(RU, "%.1f", minutes / 60.0);
    }
}
