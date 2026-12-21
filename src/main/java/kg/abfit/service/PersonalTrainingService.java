package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.Views.PersonalView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

/**
 * Персональные тренировки (ТЗ 4.2, 4.3): запрос клиента, приём или отклонение тренером, отмена клиентом
 * до оплаты, отметка посещаемости.
 *
 * <p>Жизненный цикл: SENT (отправлен) → ACCEPTED (принят, зал назначен) / DECLINED (отклонён) / CANCELLED (отменён
 * клиентом). ACCEPTED → PAID (оплачен) → COMPLETED (проведён).
 *
 * <p>Этап 80% (Торобаева Б.Т.): оплата принятой тренировки ({@link PaymentService#createForPersonal}); отмена
 * оплаченной не позже чем за N часов до начала с полным автоматическим возвратом; автоотмена неоплаченных
 * через T часов ({@link #cancelUnpaid()}). N и T берутся из {@link SettingsService} (настройки в БД).
 *
 * <p>Принятая тренировка занимает время тренера, зала и клиента: проверяются пересечения с групповыми занятиями
 * и другими персональными тренировками ({@link ScheduleConflicts}); зал и тренер блокируются на время транзакции.
 */
@Service
public class PersonalTrainingService {

    /** Длительность персональной тренировки, минут. */
    public static final int DURATION_MINUTES = 60;
    /** Запрос нужно отправить не позже чем за столько часов до начала — чтобы тренер успел ответить. */
    public static final int MIN_LEAD_HOURS = 2;
    /** Насколько далеко вперёд можно запросить тренировку. */
    public static final int MAX_DAYS_AHEAD = 60;
    private static final int COMMENT_LENGTH = 500;
    private static final int REASON_LENGTH = 300;

    /** Данные формы запроса. start — местное время клуба. */
    public record RequestData(Long typeId, LocalDateTime start, String comment) {}

    /** Тип персональной тренировки с ценой — для формы запроса. */
    public record PersonalTypeView(Long id, String name, String description, String icon, BigDecimal price) {}

    private final PersonalRequestRepository requests;
    private final UserRepository users;
    private final TrainerProfileRepository trainers;
    private final TrainingTypeRepository types;
    private final HallRepository halls;
    private final ConversationRepository conversations;
    private final ScheduleConflicts conflicts;
    private final ChatService chat;
    private final AuditService audit;
    private final PaymentRepository payments;
    private final PaymentService paymentService;
    private final SettingsService settings;
    private final NotificationService notifications;
    private final ZoneId clubZone;

    public PersonalTrainingService(PersonalRequestRepository requests, UserRepository users,
                                   TrainerProfileRepository trainers, TrainingTypeRepository types,
                                   HallRepository halls, ConversationRepository conversations,
                                   ScheduleConflicts conflicts, ChatService chat, AuditService audit,
                                   PaymentRepository payments, PaymentService paymentService,
                                   SettingsService settings, NotificationService notifications,
                                   @Value("${app.club-zone}") String clubZone) {
        this.requests = requests;
        this.users = users;
        this.trainers = trainers;
        this.types = types;
        this.halls = halls;
        this.conversations = conversations;
        this.conflicts = conflicts;
        this.chat = chat;
        this.audit = audit;
        this.payments = payments;
        this.paymentService = paymentService;
        this.settings = settings;
        this.notifications = notifications;
        this.clubZone = ZoneId.of(clubZone);
    }

    /** Срок оплаты T после принятия запроса, часов (настройка в базе, ТЗ 5.4). */
    public int payHours() {
        return settings.payHours();
    }

    /** N — за сколько часов до начала оплаченную тренировку ещё можно отменить с возвратом. */
    public int cancelHours() {
        return settings.cancelHours();
    }

    // ---------- клиент ----------

    /** Типы персональных тренировок (не групповые) — для формы запроса. */
    @Transactional(readOnly = true)
    public List<PersonalTypeView> personalTypes() {
        return types.findAllByOrderByNameAsc().stream().filter(t -> !t.isGroupClass())
                .map(t -> new PersonalTypeView(t.getId(), t.getName(), t.getDescription(), t.getIconClass(),
                        t.getPersonalPrice()))
                .toList();
    }

    /**
     * Клиент отправляет запрос тренеру. Создаётся диалог «клиент — тренер», если его ещё не было (ТЗ 4.2).
     */
    @Transactional
    public PersonalRequest create(AppUserDetails actor, Long trainerProfileId, RequestData d) {
        User client = users.findById(actor.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (client.isBlocked()) {
            throw new BusinessException("personal.error.blocked");
        }
        TrainerProfile trainer = trainers.findById(trainerProfileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (trainer.getUser().getId().equals(client.getId())) {
            throw new BusinessException("personal.error.self");
        }
        TrainingType type = d.typeId() == null ? null
                : types.findById(d.typeId()).filter(t -> !t.isGroupClass()).orElse(null);
        if (type == null) {
            throw new BusinessException("personal.error.type");
        }
        if (d.start() == null) {
            throw new BusinessException("personal.error.start");
        }
        Instant now = Instant.now();
        Instant start = d.start().atZone(clubZone).toInstant();
        if (start.isBefore(now.plus(Duration.ofHours(MIN_LEAD_HOURS)))) {
            throw new BusinessException("personal.error.tooSoon", MIN_LEAD_HOURS);
        }
        if (start.isAfter(now.plus(Duration.ofDays(MAX_DAYS_AHEAD)))) {
            throw new BusinessException("personal.error.tooFar", MAX_DAYS_AHEAD);
        }
        if (conflicts.clientBusy(client.getId(), start, DURATION_MINUTES, null, true)) {
            throw new BusinessException("personal.error.clientBusy");
        }

        PersonalRequest r = new PersonalRequest();
        r.setClient(client);
        r.setTrainer(trainer);
        r.setTrainingType(type);
        r.setStartAt(start);
        r.setDurationMinutes(DURATION_MINUTES);
        r.setComment(clean(d.comment(), COMMENT_LENGTH));
        r.setStatus(PersonalRequestStatus.SENT);
        requests.save(r);
        chat.ensureConversation(client, trainer);
        audit.log(actor, "PERSONAL_REQUEST", "запрос #" + r.getId() + " тренеру " + trainer.getUser().getFullName()
                + ", " + d.start());
        return r;
    }

    /**
     * Клиент отменяет свой запрос (ТЗ 4.2).
     * <ul>
     *   <li>Пока тренировка не оплачена (статусы «отправлен» и «принят») — отмена без последствий.</li>
     *   <li>Оплаченную тренировку можно отменить не позже чем за N часов до начала — деньги возвращаются полностью
     *       и автоматически. После этого срока отмена недоступна ({@code personal.error.cancelTooLate}).</li>
     * </ul>
     * Запрос блокируется в базе: одновременные отмены не создадут второй возврат. Возвращает итог возврата:
     * NONE — возвращать нечего, REFUNDED — деньги возвращены, MANUAL — возврат не удался, помечен для ручной обработки
     * (отмена при этом сохраняется, ТЗ 5.1).
     */
    @Transactional
    public RefundOutcome cancelByClient(AppUserDetails actor, Long requestId) {
        PersonalRequest r = requests.lockById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!r.getClient().getId().equals(actor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Instant now = Instant.now();
        PersonalRequestStatus st = r.getStatus();
        if (st == PersonalRequestStatus.SENT || st == PersonalRequestStatus.ACCEPTED) {
            r.setStatus(PersonalRequestStatus.CANCELLED);
            r.setCancelledAt(now);
            audit.log(actor, "PERSONAL_CANCEL", "запрос #" + r.getId());
            return RefundOutcome.NONE;
        }
        if (st != PersonalRequestStatus.PAID || !r.getStartAt().isAfter(now)) {
            throw new BusinessException("personal.error.cannotCancel");
        }
        if (now.isAfter(cancelDeadlineOf(r))) {
            throw new BusinessException("personal.error.cancelTooLate");
        }
        r.setStatus(PersonalRequestStatus.CANCELLED);
        r.setCancelledAt(now);
        RefundOutcome outcome = paymentService.refundPersonal(r);
        audit.log(actor, "PERSONAL_CANCEL_PAID", "запрос #" + r.getId() + ", возврат: " + outcome);

        ZoneId zone = zoneOf(r);
        String when = Fmt.dateTime(r.getStartAt(), zone);
        BigDecimal amount = payments.findByPersonalRequestIdInOrderByIdAsc(List.of(r.getId())).stream()
                .reduce((first, second) -> second).map(Payment::getAmount).orElse(null);
        String money = amount == null ? "0" : Fmt.money(amount);
        if (outcome == RefundOutcome.MANUAL) {
            notifications.send(r.getClient(), "REFUND", "/account/personal", "notif.personal.cancelledManual", when, money);
        } else if (outcome == RefundOutcome.REFUNDED) {
            notifications.send(r.getClient(), "REFUND", "/account/personal", "notif.personal.cancelledRefund", when, money);
        }
        notifications.send(r.getTrainer().getUser(), "CANCEL", "/trainer/requests", "notif.personal.cancelledByClient",
                r.getClient().getFullName(), when);
        return outcome;
    }

    /**
     * Автоматическая отмена неоплаченных запросов (ТЗ 4.5): принятый запрос, который не оплатили за T часов,
     * переходит в «отменён», клиент и тренер получают уведомление. Вызывается планировщиком каждую минуту.
     * Каждый запрос блокируется и перепроверяется: если клиент успел оплатить, запрос не трогается.
     * Возвращает число отменённых запросов.
     */
    @Transactional
    public int cancelUnpaid() {
        Instant now = Instant.now();
        int cancelled = 0;
        for (Long id : requests.findUnpaidExpiredIds(now)) {
            PersonalRequest r = requests.lockById(id).orElse(null);
            if (r == null || r.getStatus() != PersonalRequestStatus.ACCEPTED
                    || r.getPayDeadline() == null || r.getPayDeadline().isAfter(now)) {
                continue;
            }
            r.setStatus(PersonalRequestStatus.CANCELLED);
            r.setCancelledAt(now);
            audit.log(null, "PERSONAL_AUTO_CANCEL", "запрос #" + r.getId() + " не оплачен до "
                    + Fmt.dateTime(r.getPayDeadline(), zoneOf(r)));
            String when = Fmt.dateTime(r.getStartAt(), zoneOf(r));
            notifications.send(r.getClient(), "CANCEL", "/account/personal", "notif.personal.autoCancel",
                    when, String.valueOf(settings.payHours()));
            notifications.send(r.getTrainer().getUser(), "CANCEL", "/trainer/requests", "notif.personal.autoCancelTrainer",
                    when, r.getClient().getFullName());
            cancelled++;
        }
        return cancelled;
    }

    @Transactional(readOnly = true)
    public Page<PersonalView> forClient(Long clientId, int page, int size) {
        Map<Long, Long> chats = new HashMap<>();
        conversations.findByClientIdOrderByLastMessageAtDesc(clientId)
                .forEach(c -> chats.put(c.getTrainer().getId(), c.getId()));
        Instant now = Instant.now();
        Page<PersonalRequest> data = requests.findByClientIdOrderByCreatedAtDesc(clientId,
                PageRequest.of(Math.max(page, 0), size));
        Map<Long, Payment> paymentByRequest = latestPayments(data.getContent());
        return data.map(r -> view(r, now, true, chats.get(r.getTrainer().getId()), paymentByRequest.get(r.getId())));
    }

    // ---------- тренер ----------

    /** Тренер принимает запрос и указывает зал. Фиксируется крайний срок оплаты: сейчас + T часов, но не позже начала. */
    @Transactional
    public void accept(AppUserDetails actor, Long requestId, Long hallId) {
        PersonalRequest r = ownedByTrainer(actor, requestId);
        requireSent(r);
        Instant now = Instant.now();
        if (!r.getStartAt().isAfter(now)) {
            throw new BusinessException("personal.error.past");
        }
        if (hallId == null) {
            throw new BusinessException("session.error.hall");
        }
        // зал и тренер блокируются до конца транзакции — как при создании групповых занятий
        Hall hall = halls.lockById(hallId).orElseThrow(() -> new BusinessException("session.error.hall"));
        trainers.lockById(r.getTrainer().getId()).orElseThrow(() -> new BusinessException("session.error.trainer"));
        conflicts.checkHallAndTrainer(hall.getId(), r.getTrainer().getId(), r.getStartAt(), r.getDurationMinutes(),
                null, r.getId());
        if (conflicts.clientBusy(r.getClient().getId(), r.getStartAt(), r.getDurationMinutes(), r.getId(), false)) {
            throw new BusinessException("personal.error.clientBusyAccept");
        }
        Instant deadline = now.plus(Duration.ofHours(settings.payHours()));
        r.clearProposal();
        r.setHall(hall);
        r.setStatus(PersonalRequestStatus.ACCEPTED);
        r.setDecidedAt(now);
        r.setPayDeadline(deadline.isBefore(r.getStartAt()) ? deadline : r.getStartAt());
        audit.log(actor, "PERSONAL_ACCEPT", "запрос #" + r.getId() + ", зал «" + hall.getName() + "»");
        notifications.send(r.getClient(), "PERSONAL", "/account/personal", "notif.personal.accepted",
                Fmt.dateTime(r.getStartAt(), zoneOf(r)), Fmt.dateTime(r.getPayDeadline(), zoneOf(r)));
    }

    /**
     * Тренер предлагает другое время и зал, если на запрошенное время все залы заняты. Запрос остаётся «отправленным»
     * и ничего не занимает: время проверяется сейчас (чтобы не предлагать занятое) и ещё раз, когда клиент согласится.
     * Новое предложение заменяет прежнее. Клиент получает уведомление.
     */
    @Transactional
    public void propose(AppUserDetails actor, Long requestId, LocalDateTime start, Long hallId) {
        PersonalRequest r = ownedByTrainer(actor, requestId);
        requireSent(r);
        if (start == null) {
            throw new BusinessException("personal.error.start");
        }
        Instant now = Instant.now();
        Instant s = start.atZone(clubZone).toInstant();
        if (s.isBefore(now.plus(Duration.ofHours(MIN_LEAD_HOURS)))) {
            throw new BusinessException("personal.error.proposeTooSoon");
        }
        if (s.isAfter(now.plus(Duration.ofDays(MAX_DAYS_AHEAD)))) {
            throw new BusinessException("personal.error.proposeTooFar");
        }
        if (hallId == null) {
            throw new BusinessException("session.error.hall");
        }
        Hall hall = halls.findById(hallId).orElseThrow(() -> new BusinessException("session.error.hall"));
        conflicts.checkHallAndTrainer(hall.getId(), r.getTrainer().getId(), s, r.getDurationMinutes(), null, r.getId());
        if (conflicts.clientBusy(r.getClient().getId(), s, r.getDurationMinutes(), r.getId(), false)) {
            throw new BusinessException("personal.error.proposalClientBusy");
        }
        r.setProposedStartAt(s);
        r.setProposedHall(hall);
        ZoneId zone = ZoneId.of(hall.getZoneId());
        audit.log(actor, "PERSONAL_PROPOSE", "запрос #" + r.getId() + " → " + Fmt.dateTime(s, zone)
                + ", зал «" + hall.getName() + "»");
        notifications.send(r.getClient(), "PERSONAL", "/account/personal", "notif.personal.proposed",
                r.getTrainer().getUser().getFullName(), Fmt.dateTime(r.getStartAt(), zoneOf(r)),
                Fmt.dateTime(s, zone), hall.getName());
    }

    /**
     * Клиент соглашается на предложенное время: запрос принимается на новое время и зал (как при обычном принятии:
     * зал и тренер блокируются, время проверяется заново, назначается срок оплаты). Если время за это время заняли
     * или оно слишком близко, согласие не проходит — нужно новое предложение.
     */
    @Transactional
    public void agreeProposal(AppUserDetails actor, Long requestId) {
        PersonalRequest r = ownedByClient(actor, requestId);
        Instant now = Instant.now();
        Instant start = r.getProposedStartAt();
        if (start == null || r.getProposedHall() == null) {
            throw new BusinessException("personal.error.noProposal");
        }
        if (start.isBefore(now.plus(Duration.ofHours(MIN_LEAD_HOURS)))) {
            throw new BusinessException("personal.error.proposalExpired");
        }
        Hall hall = halls.lockById(r.getProposedHall().getId())
                .orElseThrow(() -> new BusinessException("session.error.hall"));
        trainers.lockById(r.getTrainer().getId()).orElseThrow(() -> new BusinessException("session.error.trainer"));
        try {
            conflicts.checkHallAndTrainer(hall.getId(), r.getTrainer().getId(), start, r.getDurationMinutes(), null, r.getId());
        } catch (BusinessException e) {
            throw new BusinessException("personal.error.proposalBusy");
        }
        if (conflicts.clientBusy(actor.getId(), start, r.getDurationMinutes(), r.getId(), false)) {
            throw new BusinessException("personal.error.clientBusy");
        }
        Instant deadline = now.plus(Duration.ofHours(settings.payHours()));
        r.clearProposal();
        r.setStartAt(start);
        r.setHall(hall);
        r.setStatus(PersonalRequestStatus.ACCEPTED);
        r.setDecidedAt(now);
        r.setPayDeadline(deadline.isBefore(start) ? deadline : start);
        audit.log(actor, "PERSONAL_PROPOSAL_AGREE", "запрос #" + r.getId() + " → " + Fmt.dateTime(start, zoneOf(r)));
        notifications.send(r.getClient(), "PERSONAL", "/account/personal", "notif.personal.accepted",
                Fmt.dateTime(start, zoneOf(r)), Fmt.dateTime(r.getPayDeadline(), zoneOf(r)));
        notifications.send(r.getTrainer().getUser(), "PERSONAL", "/trainer/requests", "notif.personal.proposalAgreed",
                r.getClient().getFullName(), Fmt.dateTime(start, zoneOf(r)));
    }

    /** Клиент отказывается от предложенного времени: запрос отменяется (платить ещё не за что), тренер узнаёт. */
    @Transactional
    public void rejectProposal(AppUserDetails actor, Long requestId) {
        PersonalRequest r = ownedByClient(actor, requestId);
        if (r.getProposedStartAt() == null) {
            throw new BusinessException("personal.error.noProposal");
        }
        String original = Fmt.dateTime(r.getStartAt(), zoneOf(r));
        r.clearProposal();
        r.setStatus(PersonalRequestStatus.CANCELLED);
        r.setCancelledAt(Instant.now());
        audit.log(actor, "PERSONAL_PROPOSAL_REJECT", "запрос #" + r.getId());
        notifications.send(r.getTrainer().getUser(), "PERSONAL", "/trainer/requests", "notif.personal.proposalRejected",
                r.getClient().getFullName(), original);
    }

    /** Запрос клиента, заблокированный в базе, со статусом «отправлен». */
    private PersonalRequest ownedByClient(AppUserDetails actor, Long requestId) {
        PersonalRequest r = requests.lockById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!r.getClient().getId().equals(actor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        requireSent(r);
        return r;
    }

    /** Тренер отклоняет запрос; причина необязательна, клиент её увидит. */
    @Transactional
    public void decline(AppUserDetails actor, Long requestId, String reason) {
        PersonalRequest r = ownedByTrainer(actor, requestId);
        requireSent(r);
        r.clearProposal();
        r.setStatus(PersonalRequestStatus.DECLINED);
        r.setDecidedAt(Instant.now());
        r.setDeclineReason(clean(reason, REASON_LENGTH));
        audit.log(actor, "PERSONAL_DECLINE", "запрос #" + r.getId());
        notifications.send(r.getClient(), "PERSONAL", "/account/personal", "notif.personal.declined",
                Fmt.dateTime(r.getStartAt(), zoneOf(r)));
    }

    /**
     * Отметка посещаемости персональной тренировки: только оплаченной и уже начавшейся, в течение
     * {@link AttendanceService#MARK_WINDOW_DAYS} дней. После отметки статус — «проведён».
     */
    @Transactional
    public void markAttendance(AppUserDetails actor, Long requestId, Attendance attendance) {
        if (attendance == null) {
            throw new BusinessException("attendance.error.value");
        }
        PersonalRequest r = ownedByTrainer(actor, requestId);
        if (r.getStatus() != PersonalRequestStatus.PAID && r.getStatus() != PersonalRequestStatus.COMPLETED) {
            throw new BusinessException("personal.error.notPaid");
        }
        Instant now = Instant.now();
        AttendanceService.requireMarkable(r.getStartAt(), now);
        Attendance before = r.getAttendance();
        r.setAttendance(attendance);
        r.setAttendanceMarkedAt(now);
        r.setStatus(PersonalRequestStatus.COMPLETED);
        audit.log(actor, before == null ? "ATTENDANCE_MARK" : "ATTENDANCE_CHANGE",
                "персональная #" + r.getId() + ": " + (before == null ? "" : before + " → ") + attendance);
    }

    /**
     * Исправление посещаемости персональной тренировки администратором (ТЗ 4.4, этап 80%): без ограничения по
     * давности, только для оплаченной или проведённой начавшейся тренировки, причина обязательна, пишется в журнал.
     */
    @Transactional
    public void correctAttendance(AppUserDetails admin, Long requestId, Attendance attendance, String reason) {
        if (admin.getRole() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (attendance == null) {
            throw new BusinessException("attendance.error.value");
        }
        String why = reason == null ? "" : reason.strip();
        if (why.length() < 3) {
            throw new BusinessException("attendance.error.reason");
        }
        if (why.length() > 200) {
            why = why.substring(0, 200);
        }
        PersonalRequest r = requests.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (r.getStatus() != PersonalRequestStatus.PAID && r.getStatus() != PersonalRequestStatus.COMPLETED) {
            throw new BusinessException("personal.error.notPaid");
        }
        Instant now = Instant.now();
        if (r.getStartAt().isAfter(now)) {
            throw new BusinessException("attendance.error.notStarted");
        }
        Attendance before = r.getAttendance();
        if (before == attendance) {
            return;
        }
        r.setAttendance(attendance);
        r.setAttendanceMarkedAt(now);
        r.setStatus(PersonalRequestStatus.COMPLETED);
        audit.log(admin, "ATTENDANCE_ADMIN_FIX", "персональная #" + r.getId() + ", " + r.getClient().getFullName() + ": "
                + (before == null ? "—" : before.name()) + " → " + attendance + ". Причина: " + why);
        notifications.send(r.getTrainer().getUser(), "ATTENDANCE", "/trainer/requests", "notif.attendance.fixed",
                r.getTrainingType().getName(), Fmt.dateTime(r.getStartAt(), zoneOf(r)));
    }

    /** Список для исправления посещаемости: оплаченные и проведённые уже начавшиеся тренировки, сначала новые. */
    @Transactional(readOnly = true)
    public Page<Views.AdminPersonalView> adminAttendanceList(int page, int size) {
        return requests.findByStatusInAndStartAtBeforeOrderByStartAtDesc(
                EnumSet.of(PersonalRequestStatus.PAID, PersonalRequestStatus.COMPLETED), Instant.now(),
                PageRequest.of(Math.max(page, 0), size))
                .map(r -> new Views.AdminPersonalView(r.getId(), r.getClient().getFullName(),
                        r.getTrainer().getUser().getFullName(), r.getTrainingType().getName(),
                        Fmt.dateTime(r.getStartAt(), zoneOf(r)), r.getAttendance()));
    }

    /** Новые (ожидают ответа) и запланированные (приняты / оплачены) запросы тренера. */
    public record TrainerInbox(List<PersonalView> incoming, List<PersonalView> planned) {}

    @Transactional(readOnly = true)
    public TrainerInbox inbox(Long trainerUserId) {
        TrainerProfile t = trainers.findByUserId(trainerUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Map<Long, Long> chats = chatsOfTrainer(trainerUserId);
        Instant now = Instant.now();
        List<PersonalView> incoming = new ArrayList<>();
        List<PersonalView> planned = new ArrayList<>();
        for (PersonalRequest r : requests.findByTrainerIdAndStatusInOrderByStartAtAsc(t.getId(), EnumSet.of(
                PersonalRequestStatus.SENT, PersonalRequestStatus.ACCEPTED, PersonalRequestStatus.PAID))) {
            PersonalView v = view(r, now, false, chats.get(r.getClient().getId()), null);
            (r.getStatus() == PersonalRequestStatus.SENT ? incoming : planned).add(v);
        }
        return new TrainerInbox(incoming, planned);
    }

    /** История тренера: отклонённые, отменённые и проведённые — постранично. */
    @Transactional(readOnly = true)
    public Page<PersonalView> history(Long trainerUserId, int page, int size) {
        TrainerProfile t = trainers.findByUserId(trainerUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Map<Long, Long> chats = chatsOfTrainer(trainerUserId);
        Instant now = Instant.now();
        return requests.findByTrainerIdAndStatusInOrderByStartAtDesc(t.getId(), EnumSet.of(
                        PersonalRequestStatus.DECLINED, PersonalRequestStatus.CANCELLED, PersonalRequestStatus.COMPLETED),
                        PageRequest.of(Math.max(page, 0), size))
                .map(r -> view(r, now, false, chats.get(r.getClient().getId()), null));
    }

    /** Число новых запросов — для кабинета тренера. */
    @Transactional(readOnly = true)
    public long newCount(Long trainerUserId) {
        return trainers.findByUserId(trainerUserId)
                .map(t -> requests.countByTrainerIdAndStatus(t.getId(), PersonalRequestStatus.SENT))
                .orElse(0L);
    }

    // ---------- вспомогательное ----------

    private PersonalRequest ownedByTrainer(AppUserDetails actor, Long requestId) {
        PersonalRequest r = requests.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!r.getTrainer().getUser().getId().equals(actor.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return r;
    }

    private static void requireSent(PersonalRequest r) {
        if (r.getStatus() != PersonalRequestStatus.SENT) {
            throw new BusinessException("personal.error.notSent");
        }
    }

    private Map<Long, Long> chatsOfTrainer(Long trainerUserId) {
        Map<Long, Long> chats = new HashMap<>();
        conversations.findByTrainerUserIdOrderByLastMessageAtDesc(trainerUserId)
                .forEach(c -> chats.put(c.getClient().getId(), c.getId()));
        return chats;
    }

    /** Крайний срок бесплатной отмены: зафиксированный при оплате или (для старых записей) начало минус N часов. */
    private Instant cancelDeadlineOf(PersonalRequest r) {
        return r.getCancelDeadline() != null ? r.getCancelDeadline()
                : r.getStartAt().minus(Duration.ofHours(settings.cancelHours()));
    }

    private ZoneId zoneOf(PersonalRequest r) {
        return r.getHall() != null ? ZoneId.of(r.getHall().getZoneId()) : clubZone;
    }

    /** Последний платёж по каждой из перечисленных тренировок. */
    private Map<Long, Payment> latestPayments(Collection<PersonalRequest> list) {
        if (list.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = list.stream().map(PersonalRequest::getId).toList();
        Map<Long, Payment> result = new HashMap<>();
        for (Payment p : payments.findByPersonalRequestIdInOrderByIdAsc(ids)) {
            result.put(p.getPersonalRequest().getId(), p); // идут по возрастанию id — остаётся самый новый
        }
        return result;
    }

    /**
     * forClient — смотрит клиент (кнопки «Оплатить» и «Отменить»), иначе тренер (принять/отклонить, отметить
     * посещаемость). payment — последний платёж по запросу (для клиента), нужен для цены и состояния возврата.
     */
    private PersonalView view(PersonalRequest r, Instant now, boolean forClient, Long chatId, Payment payment) {
        ZoneId zone = zoneOf(r);
        ZonedDateTime start = r.getStartAt().atZone(zone);
        PersonalRequestStatus st = r.getStatus();
        boolean started = !r.getStartAt().isAfter(now);
        boolean canAccept = !forClient && st == PersonalRequestStatus.SENT && !started;
        boolean canMark = !forClient && (st == PersonalRequestStatus.PAID || st == PersonalRequestStatus.COMPLETED)
                && started && AttendanceService.withinWindow(r.getStartAt(), now);
        String deadline = st == PersonalRequestStatus.ACCEPTED && r.getPayDeadline() != null
                ? Fmt.dateTime(r.getPayDeadline(), zone) : null;

        // оплаченная тренировка: бесплатно отменить можно до cancelDeadline (начало минус N часов)
        Instant cancelDeadline = (st == PersonalRequestStatus.PAID || st == PersonalRequestStatus.COMPLETED)
                ? cancelDeadlineOf(r) : null;
        boolean paidAhead = st == PersonalRequestStatus.PAID && !started;
        boolean canCancelPaid = paidAhead && !now.isAfter(cancelDeadline);
        boolean canCancel = forClient && (st == PersonalRequestStatus.SENT || st == PersonalRequestStatus.ACCEPTED
                || canCancelPaid);
        boolean cancelClosed = forClient && paidAhead && !canCancelPaid;

        BigDecimal price = payment != null ? payment.getAmount() : r.getTrainingType().getPersonalPrice();
        boolean canPay = forClient && st == PersonalRequestStatus.ACCEPTED && !started
                && price != null && price.signum() > 0
                && (r.getPayDeadline() == null || now.isBefore(r.getPayDeadline()));
        String refundState = null;
        if (payment != null) {
            if (payment.getStatus() == PaymentStatus.REFUNDED) {
                refundState = "REFUNDED";
            } else if (payment.isManualRefund()) {
                refundState = "MANUAL";
            }
        }
        // предложение другого времени действует, пока до него осталось не меньше MIN_LEAD_HOURS
        boolean hasProposal = st == PersonalRequestStatus.SENT && r.getProposedStartAt() != null
                && r.getProposedHall() != null
                && !r.getProposedStartAt().isBefore(now.plus(Duration.ofHours(MIN_LEAD_HOURS)));
        String proposalLabel = null;
        String proposalHall = null;
        if (hasProposal) {
            ZonedDateTime p = r.getProposedStartAt().atZone(ZoneId.of(r.getProposedHall().getZoneId()));
            proposalLabel = Fmt.dayLabel(p) + ", " + Fmt.timeRange(p, r.getDurationMinutes());
            proposalHall = r.getProposedHall().getName();
        }
        return new PersonalView(r.getId(), r.getTrainer().getId(), r.getTrainer().getUser().getFullName(),
                r.getClient().getFullName(), r.getClient().getTrainingGoal(),
                r.getTrainingType().getName(), r.getTrainingType().getIconClass(),
                Fmt.dayLabel(start), Fmt.timeRange(start, r.getDurationMinutes()),
                r.getHall() == null ? null : r.getHall().getName(),
                r.getComment(), st, r.getDeclineReason(), deadline, r.getAttendance(),
                canCancel, canAccept, canMark, chatId,
                price, canPay, cancelDeadline == null ? null : Fmt.dateTime(cancelDeadline, zone),
                cancelClosed, refundState, proposalLabel, proposalHall, forClient && hasProposal, canAccept);
    }

    private static String clean(String text, int max) {
        if (text == null) {
            return null;
        }
        String t = text.strip();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }
}
