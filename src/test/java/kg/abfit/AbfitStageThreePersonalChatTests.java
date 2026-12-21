package kg.abfit;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.*;
import kg.abfit.service.PersonalTrainingService.RequestData;
import kg.abfit.service.SessionService.SessionData;
import kg.abfit.service.Views.ChatPage;
import kg.abfit.service.Views.SessionRoster;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Проверки этапа 60% (Болотбекова А.Р.): запрос персональной тренировки со статусами, приём и отклонение
 * тренером, список записавшихся и посещаемость, чат клиента с тренером и жалобы.
 *
 * <p>Каждый тест создаёт своих клиентов, тренера и зал и берёт свою дату в будущем, поэтому тесты
 * не мешают друг другу и демо-данным.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageThreePersonalChatTests {

    private static final ZoneId CLUB = ZoneId.of("Asia/Bishkek");

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired HallRepository halls;
    @Autowired TrainerProfileRepository trainers;
    @Autowired TrainingTypeRepository trainingTypes;
    @Autowired ClassSessionRepository sessions;
    @Autowired BookingRepository bookings;
    @Autowired PersonalRequestRepository requests;
    @Autowired ConversationRepository conversations;
    @Autowired MessageComplaintRepository complaints;
    @Autowired AuditLogRepository auditLogs;
    @Autowired PersonalTrainingService personal;
    @Autowired AttendanceService attendance;
    @Autowired ChatService chat;
    @Autowired SessionService sessionService;

    // ---------- вспомогательные методы ----------

    private User newUser(Role role, String goal) {
        User u = new User();
        String id = UUID.randomUUID().toString().substring(0, 8);
        u.setFullName("Тест " + id);
        u.setEmail(id + "@test.kg");
        u.setPhone("+996 555 " + id.substring(0, 3) + " 000");
        u.setPasswordHash("x");
        u.setRole(role);
        u.setTrainingGoal(goal);
        return users.save(u);
    }

    private User newClient() {
        return newUser(Role.CLIENT, "Цель " + UUID.randomUUID().toString().substring(0, 6));
    }

    private TrainerProfile newTrainer() {
        User u = newUser(Role.TRAINER, null);
        TrainerProfile p = new TrainerProfile();
        p.setUser(u);
        p.setSpecialization("Тестовая специализация");
        p.setExperienceYears(3);
        p.setAbout("Тренер для автотестов этапа 60%.");
        return trainers.save(p);
    }

    private Hall newHall() {
        Hall h = new Hall();
        h.setName("Тестовый зал " + UUID.randomUUID().toString().substring(0, 8));
        h.setCapacity(20);
        h.setZoneId(CLUB.getId());
        return halls.save(h);
    }

    private TrainingType personalType() {
        return trainingTypes.findAll().stream().filter(t -> !t.isGroupClass()).findFirst().orElseThrow();
    }

    private TrainingType groupType() {
        return trainingTypes.findByGroupClassTrueOrderByNameAsc().get(0);
    }

    /** Местное время клуба через {@code days} дней в {@code hour}:00. */
    private static LocalDateTime at(int days, int hour) {
        return LocalDate.now(CLUB).plusDays(days).atTime(hour, 0);
    }

    private static AppUserDetails as(User u) {
        return new AppUserDetails(u);
    }

    private PersonalRequest request(User client, TrainerProfile trainer, LocalDateTime start) {
        return personal.create(as(client), trainer.getId(), new RequestData(personalType().getId(), start, "Комментарий"));
    }

    private PersonalRequest reload(PersonalRequest r) {
        return requests.findById(r.getId()).orElseThrow();
    }

    private String key(Runnable action) {
        return assertThrows(BusinessException.class, action::run).getKey();
    }

    private static HttpStatus statusOf(Runnable action) {
        return HttpStatus.valueOf(assertThrows(ResponseStatusException.class, action::run).getStatusCode().value());
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private ClassSession groupSession(TrainerProfile trainer, Hall hall, Instant start, int minutes) {
        ClassSession s = new ClassSession();
        s.setTrainingType(groupType());
        s.setTrainer(trainer);
        s.setHall(hall);
        s.setStartAt(start);
        s.setDurationMinutes(minutes);
        s.setLevel(Level.BEGINNER);
        s.setCapacity(10);
        s.setStatus(SessionStatus.SCHEDULED);
        return sessions.save(s);
    }

    private Booking booking(ClassSession s, User client) {
        Booking b = new Booking();
        b.setSession(s);
        b.setClient(client);
        b.setStatus(BookingStatus.ACTIVE);
        return bookings.save(b);
    }

    // ---------- запрос персональной тренировки ----------

    @Test
    void requestIsSentThenAcceptedWithHallAndPayDeadline() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();

        PersonalRequest r = request(client, trainer, at(20, 10));
        assertEquals(PersonalRequestStatus.SENT, r.getStatus());
        assertNull(r.getHall());
        assertEquals(PersonalTrainingService.DURATION_MINUTES, r.getDurationMinutes());
        // при запросе создаётся диалог «клиент — тренер»
        assertTrue(conversations.findByClientIdAndTrainerId(client.getId(), trainer.getId()).isPresent());

        personal.accept(as(trainer.getUser()), r.getId(), hall.getId());
        PersonalRequest accepted = reload(r);
        assertEquals(PersonalRequestStatus.ACCEPTED, accepted.getStatus());
        assertEquals(hall.getId(), accepted.getHall().getId());
        assertNotNull(accepted.getDecidedAt());
        // крайний срок оплаты — T (24 ч) от принятия, но не позже начала
        long hours = Duration.between(accepted.getDecidedAt(), accepted.getPayDeadline()).toHours();
        assertEquals(24, hours);
        assertFalse(accepted.getPayDeadline().isAfter(accepted.getStartAt()));

        // повторно принять или отклонить нельзя
        assertEquals("personal.error.notSent", key(() -> personal.accept(as(trainer.getUser()), r.getId(), hall.getId())));
        assertEquals("personal.error.notSent", key(() -> personal.decline(as(trainer.getUser()), r.getId(), "")));
    }

    @Test
    void requestValidation() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Long personalTypeId = personalType().getId();
        Long groupTypeId = groupType().getId();

        // групповой тип для персональной тренировки не подходит
        assertEquals("personal.error.type", key(() -> personal.create(as(client), trainer.getId(),
                new RequestData(groupTypeId, at(21, 10), null))));
        // слишком скоро и слишком далеко
        LocalDateTime soon = LocalDateTime.now(CLUB).plusMinutes(30);
        assertEquals("personal.error.tooSoon", key(() -> personal.create(as(client), trainer.getId(),
                new RequestData(personalTypeId, soon, null))));
        assertEquals("personal.error.tooFar", key(() -> personal.create(as(client), trainer.getId(),
                new RequestData(personalTypeId, at(PersonalTrainingService.MAX_DAYS_AHEAD + 5, 10), null))));
        // второй запрос на то же время (даже к другому тренеру) — нельзя
        request(client, trainer, at(21, 10));
        TrainerProfile other = newTrainer();
        assertEquals("personal.error.clientBusy", key(() -> request(client, other, at(21, 10).plusMinutes(30))));
        // заблокированный клиент запросить не может
        User blocked = newClient();
        blocked.setBlocked(true);
        users.save(blocked);
        assertEquals("personal.error.blocked", key(() -> request(blocked, trainer, at(21, 15))));
    }

    @Test
    void trainerDeclinesWithReasonAndClientCancelsOnlyUnpaid() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();

        PersonalRequest declined = request(client, trainer, at(22, 9));
        personal.decline(as(trainer.getUser()), declined.getId(), "  Занят в это время  ");
        assertEquals(PersonalRequestStatus.DECLINED, reload(declined).getStatus());
        assertEquals("Занят в это время", reload(declined).getDeclineReason());
        assertEquals("personal.error.cannotCancel", key(() -> personal.cancelByClient(as(client), declined.getId())));

        // отменить можно отправленный и принятый (неоплаченный) запрос
        PersonalRequest sent = request(client, trainer, at(22, 12));
        personal.cancelByClient(as(client), sent.getId());
        assertEquals(PersonalRequestStatus.CANCELLED, reload(sent).getStatus());

        PersonalRequest accepted = request(client, trainer, at(22, 15));
        personal.accept(as(trainer.getUser()), accepted.getId(), hall.getId());
        personal.cancelByClient(as(client), accepted.getId());
        assertEquals(PersonalRequestStatus.CANCELLED, reload(accepted).getStatus());
        assertNotNull(reload(accepted).getCancelledAt());

        // оплаченную отменить здесь нельзя (отмена с возвратом — этап 80%)
        PersonalRequest paid = request(client, trainer, at(22, 18));
        PersonalRequest p = reload(paid);
        p.setStatus(PersonalRequestStatus.PAID);
        requests.save(p);
        assertEquals("personal.error.cannotCancel", key(() -> personal.cancelByClient(as(client), paid.getId())));
    }

    @Test
    void onlyOwnTrainerDecidesAndOnlyOwnClientCancels() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        TrainerProfile stranger = newTrainer();
        User otherClient = newClient();
        Hall hall = newHall();
        PersonalRequest r = request(client, trainer, at(23, 10));

        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> personal.accept(as(stranger.getUser()), r.getId(), hall.getId())));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> personal.decline(as(stranger.getUser()), r.getId(), "")));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> personal.cancelByClient(as(otherClient), r.getId())));
        assertEquals(PersonalRequestStatus.SENT, reload(r).getStatus());
    }

    @Test
    void acceptChecksHallTrainerAndClientConflicts() {
        TrainerProfile trainer = newTrainer();
        TrainerProfile otherTrainer = newTrainer();
        Hall hall = newHall();
        Hall otherHall = newHall();
        LocalDateTime start = at(24, 11);
        Instant startUtc = start.atZone(CLUB).toInstant();

        // у тренера в это время групповое занятие в другом зале
        groupSession(trainer, otherHall, startUtc.minus(30, ChronoUnit.MINUTES), 60);
        PersonalRequest busyTrainer = request(newClient(), trainer, start);
        assertEquals("session.error.trainerBusy", key(() -> personal.accept(as(trainer.getUser()), busyTrainer.getId(), hall.getId())));

        // зал занят групповым занятием другого тренера
        groupSession(otherTrainer, hall, startUtc.plus(1, ChronoUnit.DAYS), 60);
        PersonalRequest busyHall = request(newClient(), trainer, start.plusDays(1));
        assertEquals("session.error.hallBusy", key(() -> personal.accept(as(trainer.getUser()), busyHall.getId(), hall.getId())));

        // занятие «встык» — не пересечение
        PersonalRequest adjacent = request(newClient(), trainer, start.plusDays(1).plusHours(1));
        personal.accept(as(trainer.getUser()), adjacent.getId(), hall.getId());
        assertEquals(PersonalRequestStatus.ACCEPTED, reload(adjacent).getStatus());

        // клиент за это время успел записаться на групповое занятие
        User client = newClient();
        PersonalRequest r = request(client, trainer, start.plusDays(2));
        ClassSession group = groupSession(otherTrainer, otherHall, startUtc.plus(2, ChronoUnit.DAYS), 60);
        booking(group, client);
        assertEquals("personal.error.clientBusyAccept", key(() -> personal.accept(as(trainer.getUser()), r.getId(), hall.getId())));
        assertEquals(PersonalRequestStatus.SENT, reload(r).getStatus());
    }

    @Test
    void acceptedPersonalTrainingBlocksGroupSessionsOfTrainerAndHall() {
        TrainerProfile trainer = newTrainer();
        TrainerProfile otherTrainer = newTrainer();
        Hall hall = newHall();
        Hall otherHall = newHall();
        LocalDateTime start = at(27, 16);
        PersonalRequest r = request(newClient(), trainer, start);
        personal.accept(as(trainer.getUser()), r.getId(), hall.getId());
        AppUserDetails admin = new AppUserDetails(users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow());

        // тренер не может поставить групповое занятие на время принятой персональной
        SessionData sameTrainer = new SessionData(groupType().getId(), otherHall.getId(), start.plusMinutes(30), 60, Level.BEGINNER, 5);
        assertEquals("session.error.trainerBusy", key(() -> sessionService.create(sameTrainer, trainer.getId(), admin)));
        // зал занят персональной тренировкой
        SessionData sameHall = new SessionData(groupType().getId(), hall.getId(), start.minusMinutes(30), 60, Level.BEGINNER, 5);
        assertEquals("session.error.hallBusy", key(() -> sessionService.create(sameHall, otherTrainer.getId(), admin)));
        // после отмены запроса клиентом время освобождается
        personal.cancelByClient(as(r.getClient()), r.getId());
        assertNotNull(sessionService.create(sameTrainer, trainer.getId(), admin).getId());
    }

    // ---------- посещаемость персональной тренировки ----------

    @Test
    void personalAttendanceOnlyForPaidAndStarted() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        PersonalRequest r = request(client, trainer, at(25, 10));
        // не оплачена — отметить нельзя
        assertEquals("personal.error.notPaid", key(() -> personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.ATTENDED)));

        // оплачена, но ещё не началась
        PersonalRequest p = reload(r);
        p.setHall(hall);
        p.setStatus(PersonalRequestStatus.PAID);
        requests.save(p);
        assertEquals("attendance.error.notStarted", key(() -> personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.ATTENDED)));

        // прошла вчера — отмечаем, статус «проведён»; отметку можно поменять
        p = reload(r);
        p.setStartAt(Instant.now().minus(1, ChronoUnit.DAYS));
        requests.save(p);
        personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.NO_SHOW);
        assertEquals(PersonalRequestStatus.COMPLETED, reload(r).getStatus());
        assertEquals(Attendance.NO_SHOW, reload(r).getAttendance());
        personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.ATTENDED);
        assertEquals(Attendance.ATTENDED, reload(r).getAttendance());

        // через 7 дней тренер уже не может менять отметку
        p = reload(r);
        p.setStartAt(Instant.now().minus(AttendanceService.MARK_WINDOW_DAYS + 1, ChronoUnit.DAYS));
        requests.save(p);
        assertEquals("attendance.error.tooLate", key(() -> personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.NO_SHOW)));
    }

    // ---------- список записавшихся и посещаемость групповых занятий ----------

    @Test
    void rosterShowsOnlyNameAndGoalAndTrainerMarksAttendance() {
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        User a = newClient();
        User b = newClient();
        ClassSession past = groupSession(trainer, hall, Instant.now().minus(2, ChronoUnit.HOURS), 60);
        Booking ba = booking(past, a);
        Booking bb = booking(past, b);

        SessionRoster roster = attendance.roster(as(trainer.getUser()), past.getId());
        assertTrue(roster.started());
        assertTrue(roster.canMark());
        assertEquals(2, roster.clients().size());
        assertTrue(roster.clients().stream().anyMatch(c -> c.clientName().equals(a.getFullName())
                && c.goal().equals(a.getTrainingGoal())));

        int changed = attendance.mark(as(trainer.getUser()), past.getId(),
                Map.of(ba.getId(), Attendance.ATTENDED, bb.getId(), Attendance.NO_SHOW));
        assertEquals(2, changed);
        assertEquals(Attendance.ATTENDED, bookings.findById(ba.getId()).orElseThrow().getAttendance());
        assertEquals(Attendance.NO_SHOW, bookings.findById(bb.getId()).orElseThrow().getAttendance());
        // повтор той же отметки ничего не меняет, исправление — пишется в журнал
        assertEquals(0, attendance.mark(as(trainer.getUser()), past.getId(), Map.of(ba.getId(), Attendance.ATTENDED)));
        assertEquals(1, attendance.mark(as(trainer.getUser()), past.getId(), Map.of(bb.getId(), Attendance.ATTENDED)));
        assertTrue(auditLogs.findAll().stream().anyMatch(l -> "ATTENDANCE_CHANGE".equals(l.getActionCode())
                && l.getDetails().contains(b.getFullName())));
    }

    @Test
    void attendanceRules() {
        TrainerProfile trainer = newTrainer();
        TrainerProfile stranger = newTrainer();
        Hall hall = newHall();
        User client = newClient();
        ClassSession future = groupSession(trainer, hall, Instant.now().plus(26, ChronoUnit.DAYS), 60);
        Booking fb = booking(future, client);
        ClassSession old = groupSession(trainer, hall, Instant.now().minus(AttendanceService.MARK_WINDOW_DAYS + 2, ChronoUnit.DAYS), 60);
        Booking ob = booking(old, client);
        ClassSession past = groupSession(trainer, hall, Instant.now().minus(3, ChronoUnit.HOURS), 60);
        Booking pb = booking(past, client);

        assertEquals("attendance.error.notStarted",
                key(() -> attendance.mark(as(trainer.getUser()), future.getId(), Map.of(fb.getId(), Attendance.ATTENDED))));
        assertEquals("attendance.error.tooLate",
                key(() -> attendance.mark(as(trainer.getUser()), old.getId(), Map.of(ob.getId(), Attendance.ATTENDED))));
        // чужое занятие: ни список, ни отметка
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> attendance.roster(as(stranger.getUser()), past.getId())));
        assertEquals(HttpStatus.FORBIDDEN,
                statusOf(() -> attendance.mark(as(stranger.getUser()), past.getId(), Map.of(pb.getId(), Attendance.ATTENDED))));
        // запись с другого занятия подставить нельзя
        assertEquals(HttpStatus.NOT_FOUND,
                statusOf(() -> attendance.mark(as(trainer.getUser()), past.getId(), Map.of(ob.getId(), Attendance.ATTENDED))));
        // администратор видит список, но отметить не может (исправление — этап 80%)
        AppUserDetails admin = new AppUserDetails(users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow());
        assertFalse(attendance.roster(admin, past.getId()).canMark());
        assertEquals(HttpStatus.FORBIDDEN,
                statusOf(() -> attendance.mark(admin, past.getId(), Map.of(pb.getId(), Attendance.ATTENDED))));
        // отменённое занятие не отмечается
        past.setStatus(SessionStatus.CANCELLED);
        sessions.save(past);
        assertEquals("attendance.error.cancelled",
                key(() -> attendance.mark(as(trainer.getUser()), past.getId(), Map.of(pb.getId(), Attendance.ATTENDED))));
    }

    @Test
    void rosterAndAttendanceThroughWebHideClientContacts() throws Exception {
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        User client = newClient();
        ClassSession past = groupSession(trainer, hall, Instant.now().minus(1, ChronoUnit.HOURS), 60);
        Booking b = booking(past, client);
        var asTrainer = user(as(trainer.getUser()));

        String page = body(mvc.perform(get("/trainer/sessions/" + past.getId()).with(asTrainer))
                .andExpect(status().isOk()).andReturn());
        assertTrue(page.contains(client.getFullName()));
        assertTrue(page.contains(client.getTrainingGoal()));
        assertFalse(page.contains(client.getEmail()));
        assertFalse(page.contains(client.getPhone()));

        // без CSRF-токена отметка не проходит
        mvc.perform(post("/trainer/sessions/" + past.getId() + "/attendance").with(asTrainer)
                .param("a_" + b.getId(), "ATTENDED")).andExpect(status().isForbidden());
        mvc.perform(post("/trainer/sessions/" + past.getId() + "/attendance").with(asTrainer).with(csrf())
                        .param("a_" + b.getId(), "ATTENDED"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/trainer/sessions/" + past.getId()));
        assertEquals(Attendance.ATTENDED, bookings.findById(b.getId()).orElseThrow().getAttendance());

        // вкладка «Прошедшие» показывает занятие
        String list = body(mvc.perform(get("/trainer/sessions").param("period", "past").with(asTrainer))
                .andExpect(status().isOk()).andReturn());
        assertTrue(list.contains("/trainer/sessions/" + past.getId()));
    }

    // ---------- чат и жалобы ----------

    @Test
    void chatBetweenClientAndTrainerWithUnreadCounters() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        AppUserDetails c = as(client);
        AppUserDetails t = as(trainer.getUser());

        Long chatId = chat.startWithTrainer(c, trainer.getId());
        // «Написать тренеру» второй раз — тот же диалог (один на пару)
        assertEquals(chatId, chat.startWithTrainer(c, trainer.getId()));

        chat.send(c, chatId, "  Здравствуйте! Можно вопрос?  ");
        assertEquals(1, chat.unreadTotal(trainer.getUser().getId()));
        assertEquals(0, chat.unreadTotal(client.getId()));
        assertEquals(1, chat.list(t).get(0).unread());

        ChatPage page = chat.open(t, chatId, 0);
        assertEquals(1, page.messages().size());
        assertEquals("Здравствуйте! Можно вопрос?", page.messages().get(0).text());
        assertFalse(page.messages().get(0).mine());
        // тренер видит цель клиента, но не его контакты
        assertEquals(client.getTrainingGoal(), page.subtitle());
        assertEquals(0, chat.unreadTotal(trainer.getUser().getId()));

        chat.send(t, chatId, "Да, конечно.");
        assertEquals(1, chat.unreadTotal(client.getId()));
        ChatPage clientPage = chat.open(c, chatId, 0);
        assertEquals(2, clientPage.messages().size());
        assertTrue(clientPage.messages().get(0).mine());
        assertEquals("Да, конечно.", clientPage.messages().get(1).text());

        assertEquals("chat.error.empty", key(() -> chat.send(c, chatId, "   ")));
        assertEquals("chat.error.tooLong", key(() -> chat.send(c, chatId, "a".repeat(ChatMessage.MAX_LENGTH + 1))));
    }

    @Test
    void outsidersCannotReadChatAndBlockedUserCannotWrite() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Long chatId = chat.startWithTrainer(as(client), trainer.getId());
        chat.send(as(client), chatId, "Привет");

        User stranger = newClient();
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> chat.open(as(stranger), chatId, 0)));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> chat.send(as(stranger), chatId, "Я тоже тут")));
        // администратор переписку без жалобы не читает
        AppUserDetails admin = new AppUserDetails(users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow());
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> chat.open(admin, chatId, 0)));

        client.setBlocked(true);
        users.save(client);
        assertEquals("chat.error.blocked", key(() -> chat.send(as(client), chatId, "Ещё сообщение")));
        assertFalse(chat.open(as(client), chatId, 0).canWrite());
    }

    @Test
    void complaintOnceOnOthersMessageAndAuditWithoutText() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Long chatId = chat.startWithTrainer(as(client), trainer.getId());
        ChatMessage mine = chat.send(as(client), chatId, "Моё сообщение");
        ChatMessage rude = chat.send(as(trainer.getUser()), chatId, "Секретный грубый текст");

        assertEquals("chat.error.ownMessage", key(() -> chat.complain(as(client), mine.getId(), "")));
        assertEquals(chatId, chat.complain(as(client), rude.getId(), "Грубость"));
        assertTrue(complaints.existsByMessageIdAndReporterId(rude.getId(), client.getId()));
        assertEquals("chat.error.alreadyComplained", key(() -> chat.complain(as(client), rude.getId(), "Ещё раз")));
        assertTrue(chat.open(as(client), chatId, 0).messages().stream()
                .anyMatch(m -> m.id().equals(rude.getId()) && m.complained()));
        // посторонний пожаловаться не может
        assertEquals(HttpStatus.FORBIDDEN, statusOf(() -> chat.complain(as(newClient()), rude.getId(), "")));
        // в журнале есть факт жалобы, но нет текста переписки
        assertTrue(auditLogs.findAll().stream().anyMatch(l -> "CHAT_COMPLAINT".equals(l.getActionCode())
                && l.getDetails().contains("#" + rude.getId())));
        assertTrue(auditLogs.findAll().stream().noneMatch(l -> l.getDetails() != null
                && l.getDetails().contains("Секретный грубый текст")));
    }

    // ---------- через сайт: роли, CSRF, страницы ----------

    @Test
    void accessByRoles() throws Exception {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        var asClient = user(as(client));
        var asTrainer = user(as(trainer.getUser()));
        var asAdmin = user(new AppUserDetails(users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow()));

        // гость уходит на вход
        mvc.perform(get("/chat")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/trainers/" + trainer.getId() + "/request")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/account/personal")).andExpect(status().is3xxRedirection());
        // чат — клиенту и тренеру, но не администратору
        mvc.perform(get("/chat").with(asClient)).andExpect(status().isOk());
        mvc.perform(get("/chat").with(asTrainer)).andExpect(status().isOk());
        mvc.perform(get("/chat").with(asAdmin)).andExpect(status().isForbidden());
        // запрос тренировки — только клиенту; входящие запросы — только тренеру
        mvc.perform(get("/trainers/" + trainer.getId() + "/request").with(asClient)).andExpect(status().isOk());
        mvc.perform(get("/trainers/" + trainer.getId() + "/request").with(asTrainer)).andExpect(status().isForbidden());
        mvc.perform(get("/trainer/requests").with(asTrainer)).andExpect(status().isOk());
        mvc.perform(get("/trainer/requests").with(asClient)).andExpect(status().isForbidden());
        // публичная страница тренера: кнопки для клиента, для гостя — приглашение войти
        assertTrue(body(mvc.perform(get("/trainers/" + trainer.getId()).with(asClient)).andReturn()).contains("Написать тренеру"));
        assertFalse(body(mvc.perform(get("/trainers/" + trainer.getId())).andReturn()).contains("Написать тренеру"));
    }

    @Test
    void fullPersonalFlowThroughWebPages() throws Exception {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        var asClient = user(as(client));
        var asTrainer = user(as(trainer.getUser()));
        String start = at(28, 13).toString();   // 2026-12-09T13:00

        // без CSRF-токена запрос не создаётся
        mvc.perform(post("/trainers/" + trainer.getId() + "/request").with(asClient)
                .param("typeId", personalType().getId().toString()).param("start", start)).andExpect(status().isForbidden());
        // с токеном — редирект в «Персональные», статус «Отправлен»
        mvc.perform(post("/trainers/" + trainer.getId() + "/request").with(asClient).with(csrf())
                        .param("typeId", personalType().getId().toString()).param("start", start)
                        .param("comment", "Хочу укрепить спину"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/account/personal"));
        String mine = body(mvc.perform(get("/account/personal").with(asClient)).andExpect(status().isOk()).andReturn());
        assertTrue(mine.contains("Отправлен"));
        assertTrue(mine.contains("Хочу укрепить спину"));

        // ошибка формы (время в прошлом) — страница формы с сообщением
        String bad = body(mvc.perform(post("/trainers/" + trainer.getId() + "/request").with(asClient).with(csrf())
                        .param("typeId", personalType().getId().toString())
                        .param("start", LocalDateTime.now(CLUB).minusDays(1).withSecond(0).withNano(0).toString()))
                .andExpect(status().isOk()).andReturn());
        assertTrue(bad.contains("Запрос нужно отправить не позже"));

        // тренер видит имя и цель клиента, но не контакты; принимает с залом
        String inbox = body(mvc.perform(get("/trainer/requests").with(asTrainer)).andExpect(status().isOk()).andReturn());
        assertTrue(inbox.contains(client.getFullName()));
        assertTrue(inbox.contains(client.getTrainingGoal()));
        assertFalse(inbox.contains(client.getEmail()));
        PersonalRequest r = requests.findByClientIdOrderByCreatedAtDesc(client.getId(),
                org.springframework.data.domain.PageRequest.of(0, 1)).getContent().get(0);
        mvc.perform(post("/trainer/requests/" + r.getId() + "/accept").with(asTrainer).with(csrf())
                        .param("hallId", hall.getId().toString()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/trainer/requests"));
        assertEquals(PersonalRequestStatus.ACCEPTED, reload(r).getStatus());
        assertTrue(body(mvc.perform(get("/account/personal").with(asClient)).andReturn()).contains("Оплатить до"));

        // чат открывается из запроса; сообщение уходит тренеру
        Long chatId = conversations.findByClientIdAndTrainerId(client.getId(), trainer.getId()).orElseThrow().getId();
        mvc.perform(post("/chat/" + chatId).with(asClient).with(csrf()).param("text", "Буду вовремя!"))
                .andExpect(status().is3xxRedirection());
        String trainerChat = body(mvc.perform(get("/chat/" + chatId).with(asTrainer)).andExpect(status().isOk()).andReturn());
        assertTrue(trainerChat.contains("Буду вовремя!"));
        assertTrue(trainerChat.contains("Пожаловаться"));
        // HTML в сообщении экранируется (XSS)
        mvc.perform(post("/chat/" + chatId).with(asClient).with(csrf()).param("text", "<script>alert(1)</script>"))
                .andExpect(status().is3xxRedirection());
        String escaped = body(mvc.perform(get("/chat/" + chatId).with(asTrainer)).andReturn());
        assertFalse(escaped.contains("<script>alert(1)</script>"));
        assertTrue(escaped.contains("&lt;script&gt;"));
    }

    /** Все новые страницы открываются на демо-данных (запросы во всех статусах, диалоги, прошедшие занятия). */
    @Test
    void demoPagesRender() throws Exception {
        var client = user(new AppUserDetails(users.findByEmailIgnoreCase("client@abfit.kg").orElseThrow()));
        var trainer1 = user(new AppUserDetails(users.findByEmailIgnoreCase("trainer1@abfit.kg").orElseThrow()));
        var trainer2 = user(new AppUserDetails(users.findByEmailIgnoreCase("trainer2@abfit.kg").orElseThrow()));
        var admin = user(new AppUserDetails(users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow()));

        for (String url : new String[]{"/account", "/account/personal", "/chat"}) {
            mvc.perform(get(url).with(client)).andExpect(status().isOk());
        }
        String personalPage = body(mvc.perform(get("/account/personal").with(client)).andReturn());
        assertTrue(personalPage.contains("Отклонён"));
        assertTrue(personalPage.contains("предложите время"));

        Long clientId = users.findByEmailIgnoreCase("client@abfit.kg").orElseThrow().getId();
        for (Conversation c : conversations.findByClientIdOrderByLastMessageAtDesc(clientId)) {
            mvc.perform(get("/chat/" + c.getId()).with(client)).andExpect(status().isOk());
        }

        // тренер по йоге: новый запрос и вчерашняя оплаченная тренировка, которую можно отметить
        String yoga = body(mvc.perform(get("/trainer/requests").with(trainer1)).andExpect(status().isOk()).andReturn());
        assertTrue(yoga.contains("Принять"));
        assertTrue(yoga.contains("Не пришёл"));
        // силовой тренер: принятый (ждёт оплаты) и отклонённый в истории
        String strength = body(mvc.perform(get("/trainer/requests").with(trainer2)).andExpect(status().isOk()).andReturn());
        assertTrue(strength.contains("Оплатить до"));
        assertTrue(strength.contains("Отклонён"));
        for (String url : new String[]{"/trainer", "/chat", "/trainer/sessions?period=past"}) {
            mvc.perform(get(url).with(trainer1)).andExpect(status().isOk());
        }

        // прошедшее занятие тренера по йоге: список записавшихся с возможностью отметки; администратору — просмотр
        Long trainer1Profile = trainers.findByUserId(users.findByEmailIgnoreCase("trainer1@abfit.kg").orElseThrow().getId())
                .orElseThrow().getId();
        ClassSession past = sessions.findAll().stream()
                .filter(s -> s.getTrainer().getId().equals(trainer1Profile))
                .filter(s -> s.getStatus() == SessionStatus.SCHEDULED)
                .filter(s -> s.getStartAt().isBefore(Instant.now().minus(1, ChronoUnit.DAYS))
                        && s.getStartAt().isAfter(Instant.now().minus(5, ChronoUnit.DAYS)))
                .findFirst().orElseThrow();
        String roster = body(mvc.perform(get("/trainer/sessions/" + past.getId()).with(trainer1))
                .andExpect(status().isOk()).andReturn());
        assertTrue(roster.contains("Сохранить отметки"));
        assertTrue(roster.contains("Укрепить спину"));
        mvc.perform(get("/admin/sessions/" + past.getId()).with(admin)).andExpect(status().isOk());
        mvc.perform(get("/admin").with(admin)).andExpect(status().isOk());
    }

    @Test
    void clientSavesTrainingGoal() throws Exception {
        User client = newClient();
        mvc.perform(post("/account/goal").with(user(as(client))).with(csrf()).param("goal", "  Пробежать полумарафон  "))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/account"));
        assertEquals("Пробежать полумарафон", users.findById(client.getId()).orElseThrow().getTrainingGoal());
        mvc.perform(post("/account/goal").with(user(as(client))).with(csrf()).param("goal", "x".repeat(201)))
                .andExpect(status().is3xxRedirection());
        assertEquals("Пробежать полумарафон", users.findById(client.getId()).orElseThrow().getTrainingGoal());
    }

    // ---------- предложение другого времени ----------

    @Test
    void trainerProposesAnotherTimeAndClientAgrees() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        PersonalRequest r = request(client, trainer, at(5, 10));

        personal.propose(as(trainer.getUser()), r.getId(), at(5, 15), hall.getId());
        PersonalRequest sent = reload(r);
        assertEquals(PersonalRequestStatus.SENT, sent.getStatus());
        assertNotNull(sent.getProposedStartAt());
        Views.PersonalView view = personal.forClient(client.getId(), 0, 10).getContent().get(0);
        assertTrue(view.canAnswerProposal());
        assertEquals(hall.getName(), view.proposalHall());

        personal.agreeProposal(as(client), r.getId());
        PersonalRequest accepted = reload(r);
        assertEquals(PersonalRequestStatus.ACCEPTED, accepted.getStatus());
        assertEquals(at(5, 15).atZone(CLUB).toInstant(), accepted.getStartAt());
        assertEquals(hall.getId(), accepted.getHall().getId());
        assertNull(accepted.getProposedStartAt());
        assertNotNull(accepted.getPayDeadline());
    }

    @Test
    void clientRejectsProposalAndRequestIsCancelled() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        PersonalRequest r = request(client, trainer, at(6, 10));
        personal.propose(as(trainer.getUser()), r.getId(), at(6, 16), newHall().getId());

        personal.rejectProposal(as(client), r.getId());
        assertEquals(PersonalRequestStatus.CANCELLED, reload(r).getStatus());
        assertEquals("personal.error.notSent", key(() -> personal.agreeProposal(as(client), r.getId())));
    }

    @Test
    void proposalRulesAndOwnership() {
        User client = newClient();
        User stranger = newClient();
        TrainerProfile trainer = newTrainer();
        TrainerProfile otherTrainer = newTrainer();
        Hall hall = newHall();
        PersonalRequest r = request(client, trainer, at(7, 10));

        assertEquals("personal.error.proposeTooSoon", key(() -> personal.propose(as(trainer.getUser()), r.getId(),
                LocalDateTime.now(CLUB).plusMinutes(30), hall.getId())));
        assertEquals("personal.error.proposeTooFar", key(() -> personal.propose(as(trainer.getUser()), r.getId(),
                at(90, 10), hall.getId())));
        assertEquals("session.error.hall", key(() -> personal.propose(as(trainer.getUser()), r.getId(), at(7, 15), null)));
        // чужой тренер не может предлагать
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> personal.propose(as(otherTrainer.getUser()), r.getId(), at(7, 15), hall.getId()));

        personal.propose(as(trainer.getUser()), r.getId(), at(7, 15), hall.getId());
        // чужой клиент не может ни согласиться, ни отказаться
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> personal.agreeProposal(as(stranger), r.getId()));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> personal.rejectProposal(as(stranger), r.getId()));
        // без предложения согласиться нельзя
        PersonalRequest plain = request(newClient(), trainer, at(8, 10));
        assertEquals("personal.error.noProposal", key(() -> personal.agreeProposal(as(users.findById(
                plain.getClient().getId()).orElseThrow()), plain.getId())));
    }

    @Test
    void agreeFailsIfProposedTimeWasTakenMeanwhile() {
        User client = newClient();
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        PersonalRequest r = request(client, trainer, at(9, 10));
        personal.propose(as(trainer.getUser()), r.getId(), at(9, 15), hall.getId());

        // тот же тренер принимает другой запрос ровно на это время
        PersonalRequest other = request(newClient(), trainer, at(9, 15));
        personal.accept(as(trainer.getUser()), other.getId(), hall.getId());

        assertEquals("personal.error.proposalBusy", key(() -> personal.agreeProposal(as(client), r.getId())));
        assertEquals(PersonalRequestStatus.SENT, reload(r).getStatus());
    }
}
