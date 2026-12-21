package kg.abfit.service;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import kg.abfit.domain.*;
import kg.abfit.repo.BookingRepository;
import kg.abfit.repo.PersonalRequestRepository;
import kg.abfit.repo.ReviewRepository;
import kg.abfit.repo.TrainerProfileRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.Views.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Отзывы и оценки тренеров (ТЗ 4.1, 4.3, 4.4), этап 80%.
 * <ul>
 *   <li>Клиент оставляет оценку 1–5 и текст только по посещённому занятию (отметка «пришёл»); на занятие — один отзыв.</li>
 *   <li>Отзыв сначала ждёт модерации; публикует или отклоняет его администратор. Клиент и тренер получают уведомление.</li>
 *   <li>Рейтинг тренера — среднее по <b>опубликованным</b> отзывам; он виден в публичном профиле и в кабинете тренера.</li>
 *   <li>Автор отзыва показывается коротко («Айгерим К.»), контакты не раскрываются.</li>
 * </ul>
 */
@Service
public class ReviewService {

    public static final int PUBLIC_LIMIT = 20;

    private final ReviewRepository reviews;
    private final BookingRepository bookings;
    private final PersonalRequestRepository personal;
    private final TrainerProfileRepository trainers;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final ZoneId clubZone;

    public ReviewService(ReviewRepository reviews, BookingRepository bookings, PersonalRequestRepository personal,
                         TrainerProfileRepository trainers, UserRepository users, NotificationService notifications,
                         AuditService audit, @Value("${app.club-zone}") String clubZone) {
        this.reviews = reviews;
        this.bookings = bookings;
        this.personal = personal;
        this.trainers = trainers;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.clubZone = ZoneId.of(clubZone);
    }

    // ---------- клиент ----------

    /** Посещённые занятия клиента, по которым отзыв ещё не оставлен (сначала недавние). */
    @Transactional(readOnly = true)
    public List<ReviewableLesson> reviewable(Long clientId) {
        List<ReviewableLesson> result = new ArrayList<>();
        for (Booking b : bookings.findAttendedByClient(clientId)) {
            if (reviews.existsByBookingId(b.getId())) {
                continue;
            }
            ClassSession s = b.getSession();
            result.add(new ReviewableLesson("B", b.getId(), s.getTrainingType().getName(),
                    s.getTrainer().getUser().getFullName(),
                    Fmt.dateTime(s.getStartAt(), ZoneId.of(s.getHall().getZoneId()))));
        }
        for (PersonalRequest r : personal.findByClientIdAndAttendanceOrderByStartAtDesc(clientId, Attendance.ATTENDED)) {
            if (reviews.existsByPersonalRequestId(r.getId())) {
                continue;
            }
            result.add(new ReviewableLesson("P", r.getId(), r.getTrainingType().getName(),
                    r.getTrainer().getUser().getFullName(), Fmt.dateTime(r.getStartAt(), zoneOf(r))));
        }
        return result;
    }

    /** Свои отзывы клиента со статусами модерации. */
    @Transactional(readOnly = true)
    public List<MyReviewView> mine(Long clientId) {
        return reviews.findByClientIdOrderByCreatedAtDesc(clientId).stream()
                .map(r -> new MyReviewView(r.getId(), r.getTrainer().getUser().getFullName(), r.getRating(), r.getText(),
                        r.getStatus(), r.getModerationNote(), Fmt.dateTime(r.getCreatedAt(), clubZone)))
                .toList();
    }

    /**
     * Клиент оставляет отзыв по посещённому занятию. {@code kind}: «B» — групповая запись, «P» — персональная
     * тренировка. Ошибки: оценка вне 1–5, длинный текст, занятие не посещено, отзыв уже есть. Чужое занятие — 403.
     */
    @Transactional
    public Review submit(AppUserDetails actor, String kind, Long lessonId, int rating, String text) {
        if (rating < 1 || rating > 5) {
            throw new BusinessException("review.error.rating");
        }
        String clean = text == null ? null : text.strip();
        if (clean != null && clean.isEmpty()) {
            clean = null;
        }
        if (clean != null && clean.length() > Review.TEXT_MAX) {
            throw new BusinessException("review.error.long");
        }
        User client = users.findById(actor.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (client.isBlocked()) {
            throw new BusinessException("review.error.blocked");
        }
        Review r = new Review();
        r.setClient(client);
        r.setRating(rating);
        r.setText(clean);
        if ("B".equals(kind)) {
            Booking b = bookings.findById(lessonId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            if (!b.getClient().getId().equals(client.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            if (b.getStatus() != BookingStatus.ACTIVE || b.getAttendance() != Attendance.ATTENDED) {
                throw new BusinessException("review.error.notAttended");
            }
            if (reviews.existsByBookingId(b.getId())) {
                throw new BusinessException("review.error.exists");
            }
            r.setBooking(b);
            r.setTrainer(b.getSession().getTrainer());
        } else if ("P".equals(kind)) {
            PersonalRequest pr = personal.findById(lessonId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            if (!pr.getClient().getId().equals(client.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            if (pr.getAttendance() != Attendance.ATTENDED) {
                throw new BusinessException("review.error.notAttended");
            }
            if (reviews.existsByPersonalRequestId(pr.getId())) {
                throw new BusinessException("review.error.exists");
            }
            r.setPersonalRequest(pr);
            r.setTrainer(pr.getTrainer());
        } else {
            throw new BusinessException("review.error.notAttended");
        }
        r.setStatus(ReviewStatus.PENDING);
        reviews.save(r);
        audit.log(actor, "REVIEW_SUBMIT", "отзыв #" + r.getId() + " тренеру " + r.getTrainer().getUser().getFullName()
                + ", оценка " + rating);
        notifications.notifyAdmins("REVIEW", "/admin/reviews", "notif.review.newForAdmin", client.getFullName());
        return r;
    }

    // ---------- публичный профиль и кабинет тренера ----------

    /** Рейтинг по опубликованным отзывам. */
    @Transactional(readOnly = true)
    public RatingStats stats(Long trainerProfileId) {
        long count = reviews.countByTrainerIdAndStatus(trainerProfileId, ReviewStatus.PUBLISHED);
        Double avg = count == 0 ? null : reviews.averageRating(trainerProfileId);
        return new RatingStats(avg == null ? 0 : avg, count);
    }

    /** Опубликованные отзывы тренера (для публичного профиля), сначала новые. */
    @Transactional(readOnly = true)
    public Page<ReviewView> published(Long trainerProfileId, int page, int size) {
        return reviews.findByTrainerIdAndStatusOrderByCreatedAtDesc(trainerProfileId, ReviewStatus.PUBLISHED,
                PageRequest.of(Math.max(page, 0), size)).map(this::toPublicView);
    }

    /** Кабинет тренера: свой рейтинг и опубликованные отзывы. */
    @Transactional(readOnly = true)
    public TrainerReviews forTrainerUser(Long trainerUserId, int page, int size) {
        TrainerProfile t = trainers.findByUserId(trainerUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new TrainerReviews(stats(t.getId()), published(t.getId(), page, size));
    }

    // ---------- администратор ----------

    /** Таблица модерации: отзывы в статусе (null — все), для «ожидают» сначала самые старые. */
    @Transactional(readOnly = true)
    public Page<AdminReviewView> adminList(ReviewStatus status, int page, int size) {
        return adminList(status, null, null, null, page, size);
    }

    /**
     * Таблица отзывов с поиском (имя клиента, имя тренера, текст) и фильтрами: статус (null — все),
     * оценка 1–5 (null — любая), тренер (null — любой). Ожидающие — сначала старые, остальные — сначала новые.
     */
    @Transactional(readOnly = true)
    public Page<AdminReviewView> adminList(ReviewStatus status, String query, Integer rating, Long trainerId,
                                           int page, int size) {
        String pattern = Filters.like(query);
        Specification<Review> spec = (root, cq, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (status != null) {
                ps.add(cb.equal(root.get("status"), status));
            }
            if (rating != null) {
                ps.add(cb.equal(root.get("rating"), rating));
            }
            if (trainerId != null) {
                ps.add(cb.equal(root.get("trainer").get("id"), trainerId));
            }
            if (pattern != null) {
                Join<Review, User> client = root.join("client", JoinType.LEFT);
                Join<Review, TrainerProfile> trainer = root.join("trainer", JoinType.LEFT);
                Join<TrainerProfile, User> trainerUser = trainer.join("user", JoinType.LEFT);
                ps.add(cb.or(cb.like(cb.lower(client.get("fullName")), pattern),
                        cb.like(cb.lower(trainerUser.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("text")), pattern)));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
        Sort sort = status == ReviewStatus.PENDING
                ? Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"))
                : Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        Page<Review> data = reviews.findAll(spec, PageRequest.of(Math.max(page, 0), size, sort));
        return data.map(r -> new AdminReviewView(r.getId(), r.getClient().getFullName(),
                r.getTrainer().getUser().getFullName(), lessonLabel(r), r.getRating(), r.getText(), r.getStatus(),
                r.getModerationNote(), Fmt.dateTime(r.getCreatedAt(), clubZone)));
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return reviews.countByStatus(ReviewStatus.PENDING);
    }

    /**
     * Администратор публикует или отклоняет отзыв (ТЗ 4.4). Обработать можно только ожидающий отзыв.
     * Клиент получает уведомление о решении, тренер — о новом опубликованном отзыве.
     */
    @Transactional
    public void moderate(AppUserDetails admin, Long reviewId, boolean publish, String note) {
        Review r = reviews.findById(reviewId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (r.getStatus() != ReviewStatus.PENDING) {
            throw new BusinessException("review.error.handled");
        }
        String clean = note == null || note.isBlank() ? null : note.strip();
        if (clean != null && clean.length() > 300) {
            clean = clean.substring(0, 300);
        }
        r.setStatus(publish ? ReviewStatus.PUBLISHED : ReviewStatus.REJECTED);
        r.setModerationNote(clean);
        r.setModeratedAt(Instant.now());
        audit.log(admin, publish ? "REVIEW_PUBLISH" : "REVIEW_REJECT", "отзыв #" + r.getId());
        String trainerName = r.getTrainer().getUser().getFullName();
        if (publish) {
            notifications.send(r.getClient(), "REVIEW", "/account/reviews", "notif.review.published", trainerName);
            notifications.send(r.getTrainer().getUser(), "REVIEW", "/trainer/reviews", "notif.review.newForTrainer",
                    String.valueOf(r.getRating()));
        } else {
            notifications.send(r.getClient(), "REVIEW", "/account/reviews", "notif.review.rejected", trainerName,
                    clean == null ? "—" : clean);
        }
    }

    // ---------- вспомогательное ----------

    private ReviewView toPublicView(Review r) {
        return new ReviewView(r.getId(), shortName(r.getClient().getFullName()), r.getRating(), r.getText(),
                Fmt.dateTime(r.getCreatedAt(), clubZone).substring(0, 10));
    }

    private String lessonLabel(Review r) {
        if (r.getBooking() != null) {
            ClassSession s = r.getBooking().getSession();
            return s.getTrainingType().getName() + ", " + Fmt.dateTime(s.getStartAt(), ZoneId.of(s.getHall().getZoneId()));
        }
        PersonalRequest p = r.getPersonalRequest();
        return p == null ? "—" : "Персональная: " + p.getTrainingType().getName() + ", "
                + Fmt.dateTime(p.getStartAt(), zoneOf(p));
    }

    private ZoneId zoneOf(PersonalRequest r) {
        return r.getHall() != null ? ZoneId.of(r.getHall().getZoneId()) : clubZone;
    }

    /** «Айгерим Касымова» → «Айгерим К.»: в публичном отзыве полное имя не показывается. */
    static String shortName(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "—";
        }
        String[] parts = fullName.trim().split("\\s+");
        return parts.length == 1 ? parts[0] : parts[0] + " " + parts[1].charAt(0) + ".";
    }
}
