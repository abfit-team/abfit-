package kg.abfit;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.*;
import kg.abfit.service.PersonalTrainingService.RequestData;
import kg.abfit.service.Views.AdminReviewView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Проверки этапа 80% (Болотбекова А.Р.): отзыв и оценка тренеру, просмотр рейтинга, модерация отзывов и жалоб,
 * обработка запросов на индивидуальные абонементы, настройка N и T, исправление посещаемости администратором.
 * Каждый тест создаёт своих клиентов и тренера, планировщик в тестах выключен.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageFourAdminTests {

    private static final ZoneId CLUB = ZoneId.of("Asia/Bishkek");

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired HallRepository halls;
    @Autowired TrainerProfileRepository trainers;
    @Autowired TrainingTypeRepository trainingTypes;
    @Autowired PersonalRequestRepository requests;
    @Autowired PaymentRepository payments;
    @Autowired NotificationRepository notificationRepo;
    @Autowired MessageComplaintRepository complaintRepo;
    @Autowired AuditLogRepository auditLogs;
    @Autowired CustomMembershipRequestRepository customRequests;
    @Autowired PersonalTrainingService personal;
    @Autowired PaymentService paymentService;
    @Autowired PaymentSignature signature;
    @Autowired ReviewService reviews;
    @Autowired ComplaintService complaints;
    @Autowired ChatService chat;
    @Autowired SettingsService settings;
    @Autowired CustomMembershipService custom;
    @Autowired AttendanceService attendance;

    // ---------- вспомогательные методы ----------

    private User newUser(Role role, String name) {
        User u = new User();
        String id = UUID.randomUUID().toString().substring(0, 8);
        u.setFullName(name);
        u.setEmail(id + "@test.kg");
        u.setPhone("+996 555 " + id.substring(0, 3) + " 000");
        u.setPasswordHash("x");
        u.setRole(role);
        return users.save(u);
    }

    private TrainerProfile newTrainer() {
        User u = newUser(Role.TRAINER, "Тренер Тестовый");
        TrainerProfile p = new TrainerProfile();
        p.setUser(u);
        p.setSpecialization("Тестовая специализация");
        p.setExperienceYears(3);
        p.setAbout("Тренер для автотестов.");
        return trainers.save(p);
    }

    private Hall newHall() {
        Hall h = new Hall();
        h.setName("Зал " + UUID.randomUUID().toString().substring(0, 8));
        h.setCapacity(20);
        h.setZoneId(CLUB.getId());
        return halls.save(h);
    }

    private static AppUserDetails as(User u) {
        return new AppUserDetails(u);
    }

    private User admin() {
        return users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();
    }

    private String key(Runnable action) {
        return assertThrows(BusinessException.class, action::run).getKey();
    }

    private boolean hasNotification(User u, String fragment) {
        return notificationRepo.findByUserIdOrderByCreatedAtDescIdDesc(u.getId(), PageRequest.of(0, 100))
                .getContent().stream().anyMatch(n -> n.getText().contains(fragment));
    }

    /** Оплаченная персональная тренировка, которая уже началась (час назад). */
    private PersonalRequest startedPaidTraining(User client, TrainerProfile trainer, int dayOffset) {
        TrainingType type = trainingTypes.findAll().stream().filter(t -> !t.isGroupClass()).findFirst().orElseThrow();
        LocalDateTime start = LocalDate.now(CLUB).plusDays(dayOffset).atTime(10, 0);
        PersonalRequest r = personal.create(as(client), trainer.getId(), new RequestData(type.getId(), start, null));
        personal.accept(as(trainer.getUser()), r.getId(), newHall().getId());
        String ref = paymentService.createForPersonal(client.getId(), r.getId());
        Payment p = payments.findByProviderRef(ref).orElseThrow();
        paymentService.handleCallback(ref, "PAID", p.getAmount(), signature.sign(ref, "PAID", p.getAmount()));
        PersonalRequest paid = requests.findById(r.getId()).orElseThrow();
        paid.setStartAt(Instant.now().minus(Duration.ofHours(1)));
        return requests.save(paid);
    }

    private PersonalRequest attended(User client, TrainerProfile trainer, int dayOffset) {
        PersonalRequest r = startedPaidTraining(client, trainer, dayOffset);
        personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.ATTENDED);
        return requests.findById(r.getId()).orElseThrow();
    }

    private AdminReviewView adminView(Long reviewId) {
        return reviews.adminList(null, 0, 500).getContent().stream()
                .filter(v -> v.id().equals(reviewId)).findFirst().orElseThrow();
    }

    // ---------- отзывы и рейтинг ----------

    @Test
    void reviewOnlyAfterAttendedLessonAndPublishedAfterModeration() {
        User client = newUser(Role.CLIENT, "Айгерим Касымова");
        TrainerProfile trainer = newTrainer();
        PersonalRequest notMarked = startedPaidTraining(client, trainer, 30);
        assertEquals("review.error.notAttended", key(() -> reviews.submit(as(client), "P", notMarked.getId(), 5, "ok")));
        personal.markAttendance(as(trainer.getUser()), notMarked.getId(), Attendance.NO_SHOW);
        assertEquals("review.error.notAttended", key(() -> reviews.submit(as(client), "P", notMarked.getId(), 5, "ok")));

        PersonalRequest done = attended(client, trainer, 31);
        assertTrue(reviews.reviewable(client.getId()).stream().anyMatch(l -> l.id().equals(done.getId())));
        assertEquals("review.error.rating", key(() -> reviews.submit(as(client), "P", done.getId(), 6, null)));
        assertEquals("review.error.rating", key(() -> reviews.submit(as(client), "P", done.getId(), 0, null)));
        assertEquals("review.error.long", key(() -> reviews.submit(as(client), "P", done.getId(), 5, "x".repeat(1001))));

        Review r = reviews.submit(as(client), "P", done.getId(), 4, "Хорошая тренировка");
        assertEquals(ReviewStatus.PENDING, r.getStatus());
        assertEquals("review.error.exists", key(() -> reviews.submit(as(client), "P", done.getId(), 5, "ещё раз")));
        assertTrue(reviews.reviewable(client.getId()).stream().noneMatch(l -> l.id().equals(done.getId())));
        // до модерации в рейтинг и в публичный список отзыв не попадает
        assertEquals(0, reviews.stats(trainer.getId()).count());
        assertTrue(reviews.published(trainer.getId(), 0, 10).isEmpty());
        assertTrue(hasNotification(admin(), "Айгерим Касымова"));

        reviews.moderate(as(admin()), r.getId(), true, null);
        Views.RatingStats stats = reviews.stats(trainer.getId());
        assertEquals(1, stats.count());
        assertEquals(4.0, stats.average(), 0.001);
        var published = reviews.published(trainer.getId(), 0, 10).getContent();
        assertEquals("Айгерим К.", published.get(0).authorName(), "полное имя в публичном отзыве не показывается");
        assertTrue(hasNotification(client, "опубликован"));
        assertTrue(hasNotification(trainer.getUser(), "новый отзыв"));
        assertEquals("review.error.handled", key(() -> reviews.moderate(as(admin()), r.getId(), false, "поздно")));
    }

    @Test
    void rejectedReviewIsNotCountedAndAverageIsComputedOverPublished() {
        TrainerProfile trainer = newTrainer();
        User c1 = newUser(Role.CLIENT, "Первый Клиент");
        User c2 = newUser(Role.CLIENT, "Второй Клиент");
        User c3 = newUser(Role.CLIENT, "Третий Клиент");
        Review r1 = reviews.submit(as(c1), "P", attended(c1, trainer, 32).getId(), 5, null);
        Review r2 = reviews.submit(as(c2), "P", attended(c2, trainer, 33).getId(), 2, "Не понравилось");
        Review r3 = reviews.submit(as(c3), "P", attended(c3, trainer, 34).getId(), 1, "Спам");
        reviews.moderate(as(admin()), r1.getId(), true, null);
        reviews.moderate(as(admin()), r2.getId(), true, null);
        reviews.moderate(as(admin()), r3.getId(), false, "Не по делу");

        Views.RatingStats stats = reviews.stats(trainer.getId());
        assertEquals(2, stats.count());
        assertEquals(3.5, stats.average(), 0.001);
        assertEquals("3,5", stats.averageLabel());
        assertEquals(ReviewStatus.REJECTED, reviews.mine(c3.getId()).get(0).status());
        assertTrue(hasNotification(c3, "Не по делу"));
        assertEquals("Не по делу", adminView(r3.getId()).moderationNote());
    }

    @Test
    void foreignLessonCannotBeReviewed() {
        TrainerProfile trainer = newTrainer();
        User owner = newUser(Role.CLIENT, "Владелец Занятия");
        User stranger = newUser(Role.CLIENT, "Чужой Клиент");
        PersonalRequest done = attended(owner, trainer, 35);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> reviews.submit(as(stranger), "P", done.getId(), 5, "Хвалю чужое"));
        assertEquals(HttpStatus.FORBIDDEN.value(), e.getStatusCode().value());
    }

    @Test
    void reviewPagesAndPublicProfileOverHttp() throws Exception {
        TrainerProfile trainer = newTrainer();
        User client = newUser(Role.CLIENT, "Бермет Осмонова");
        PersonalRequest done = attended(client, trainer, 36);

        mvc.perform(post("/account/reviews").with(user(as(client))).with(csrf())
                .param("kind", "P").param("lessonId", done.getId().toString())
                .param("rating", "5").param("text", "Отличный тренер"))
                .andExpect(status().is3xxRedirection());
        Long reviewId = reviews.adminList(ReviewStatus.PENDING, 0, 500).getContent().stream()
                .filter(v -> "Бермет Осмонова".equals(v.clientName())).findFirst().orElseThrow().id();

        String before = body(mvc.perform(get("/trainers/" + trainer.getId())).andExpect(status().isOk()).andReturn());
        assertFalse(before.contains("Отличный тренер"), "неопубликованный отзыв не виден гостю");

        mvc.perform(post("/admin/reviews/" + reviewId + "/publish").with(user(as(admin()))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        String after = body(mvc.perform(get("/trainers/" + trainer.getId())).andExpect(status().isOk()).andReturn());
        assertTrue(after.contains("Отличный тренер"));
        assertTrue(after.contains("Бермет О."));
        assertFalse(after.contains("Осмонова"), "фамилия клиента скрыта");

        String trainerPage = body(mvc.perform(get("/trainer/reviews").with(user(as(trainer.getUser()))))
                .andExpect(status().isOk()).andReturn());
        assertTrue(trainerPage.contains("Отличный тренер"));
        mvc.perform(get("/trainer/reviews").with(user(as(client)))).andExpect(status().isForbidden());
        mvc.perform(get("/account/reviews").with(user(as(client)))).andExpect(status().isOk());
        mvc.perform(get("/account/reviews").with(user(as(trainer.getUser())))).andExpect(status().isForbidden());
        mvc.perform(get("/reviews").with(user(as(client)))).andExpect(status().is3xxRedirection());
    }

    // ---------- жалобы на сообщения ----------

    @Test
    void complaintModerationOpensDialogOnlyByComplaintAndLogsIt() {
        User client = newUser(Role.CLIENT, "Заявитель Жалобы");
        TrainerProfile trainer = newTrainer();
        Long convId = chat.startWithTrainer(as(client), trainer.getId());
        chat.send(as(client), convId, "Здравствуйте");
        ChatMessage rude = chat.send(as(trainer.getUser()), convId, "Грубое сообщение тренера");
        chat.complain(as(client), rude.getId(), "Оскорбление");
        MessageComplaint c = complaintRepo.findAll().stream()
                .filter(x -> x.getMessage().getId().equals(rude.getId())).findFirst().orElseThrow();

        long logsBefore = auditLogs.count();
        Views.ComplaintDialog dialog = complaints.openDialog(as(admin()), c.getId());
        assertEquals(2, dialog.messages().size());
        assertTrue(dialog.messages().stream().anyMatch(m -> m.highlighted() && m.text().contains("Грубое")));
        assertTrue(auditLogs.count() > logsBefore, "открытие диалога записано в журнал");
        assertTrue(auditLogs.findAll().stream().anyMatch(l -> "CHAT_OPEN_BY_ADMIN".equals(l.getActionCode())
                && l.getDetails().contains("жалоба #" + c.getId())));

        complaints.resolve(as(admin()), c.getId(), true);
        assertEquals(ComplaintStatus.ACCEPTED, complaintRepo.findById(c.getId()).orElseThrow().getStatus());
        assertTrue(hasNotification(client, "принята"));
        assertTrue(hasNotification(trainer.getUser(), "обоснованная жалоба"));
        assertEquals("complaint.error.handled", key(() -> complaints.resolve(as(admin()), c.getId(), false)));
    }

    @Test
    void complaintPagesAreAdminOnly() throws Exception {
        User client = newUser(Role.CLIENT, "Обычный Клиент");
        mvc.perform(get("/admin/complaints").with(user(as(admin())))).andExpect(status().isOk());
        mvc.perform(get("/admin/complaints").with(user(as(client)))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/reviews").with(user(as(admin())))).andExpect(status().isOk());
        mvc.perform(get("/admin/reviews").with(user(as(client)))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/settings").with(user(as(client)))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/custom-requests").with(user(as(admin())))).andExpect(status().isOk());
        mvc.perform(get("/admin/personal-attendance").with(user(as(admin())))).andExpect(status().isOk());
    }

    // ---------- настройки ----------

    @Test
    void adminSettingsPageSavesAllOrNothing() throws Exception {
        int oldPay = settings.payHours();
        int oldCancel = settings.cancelHours();
        try {
            mvc.perform(post("/admin/settings").with(user(as(admin()))).with(csrf())
                    .param("payHours", "36").param("cancelHours", "6").param("reminderHours", "2")
                    .param("cancelReminderHours", "4").param("expiryDays", "5"))
                    .andExpect(status().is3xxRedirection());
            assertEquals(36, settings.payHours());
            assertEquals(6, settings.cancelHours());
            assertEquals(2, settings.reminderHours());
            assertEquals(4, settings.cancelReminderHours());
            assertEquals(5, settings.expiryDays());

            // одно неверное значение — не сохраняется ничего
            mvc.perform(post("/admin/settings").with(user(as(admin()))).with(csrf())
                    .param("payHours", "50").param("cancelHours", "6").param("reminderHours", "2")
                    .param("cancelReminderHours", "4").param("expiryDays", "0"))
                    .andExpect(status().is3xxRedirection());
            assertEquals(36, settings.payHours());
            mvc.perform(post("/admin/settings").with(user(as(admin()))).with(csrf())
                    .param("payHours", "abc").param("cancelHours", "6").param("reminderHours", "2")
                    .param("cancelReminderHours", "4").param("expiryDays", "5"))
                    .andExpect(status().is3xxRedirection());
            assertEquals(36, settings.payHours());
            assertTrue(body(mvc.perform(get("/admin/settings").with(user(as(admin())))).andExpect(status().isOk())
                    .andReturn()).contains("36"));
        } finally {
            settings.setAll(Map.of(SettingsService.PAY_HOURS, oldPay, SettingsService.CANCEL_HOURS, oldCancel,
                    SettingsService.REMINDER_HOURS, 3, SettingsService.CANCEL_REMINDER_HOURS, 3,
                    SettingsService.EXPIRY_DAYS, 3), as(admin()));
        }
    }

    // ---------- индивидуальные абонементы ----------

    @Test
    void adminProcessesCustomMembershipRequestsOverHttp() throws Exception {
        User client = newUser(Role.CLIENT, "Клиент Индивидуальный");
        CustomMembershipRequest req = custom.submit(as(client), "Хочу 12 занятий в месяц, только вечером");
        mvc.perform(post("/admin/custom-requests/" + req.getId() + "/offer").with(user(as(admin()))).with(csrf())
                .param("name", "Вечерний 12").param("kind", "PACKAGE").param("sessions", "12").param("months", "1")
                .param("price", "3900").param("comment", "Согласовано по телефону"))
                .andExpect(status().is3xxRedirection());
        CustomMembershipRequest offered = customRequests.findById(req.getId()).orElseThrow();
        assertEquals(CustomRequestStatus.OFFERED, offered.getStatus());
        assertEquals(client.getId(), offered.getOfferedType().getForClient().getId());
        assertTrue(hasNotification(client, "Вечерний 12"));

        User second = newUser(Role.CLIENT, "Клиент Отказной");
        CustomMembershipRequest bad = custom.submit(as(second), "Абонемент на год за символическую плату");
        mvc.perform(post("/admin/custom-requests/" + bad.getId() + "/offer").with(user(as(admin()))).with(csrf())
                .param("name", "Год").param("kind", "UNLIMITED").param("months", "12").param("price", "не число"))
                .andExpect(status().is3xxRedirection());
        assertEquals(CustomRequestStatus.NEW, customRequests.findById(bad.getId()).orElseThrow().getStatus());
        mvc.perform(post("/admin/custom-requests/" + bad.getId() + "/reject").with(user(as(admin()))).with(csrf())
                .param("reason", "Такие условия невозможны")).andExpect(status().is3xxRedirection());
        assertEquals(CustomRequestStatus.REJECTED, customRequests.findById(bad.getId()).orElseThrow().getStatus());
        assertTrue(hasNotification(second, "Такие условия невозможны"));
    }

    // ---------- исправление посещаемости ----------

    @Test
    void adminCorrectsPersonalAttendanceWithReasonAndAudit() {
        User client = newUser(Role.CLIENT, "Клиент Посещаемость");
        TrainerProfile trainer = newTrainer();
        PersonalRequest r = startedPaidTraining(client, trainer, 37);
        personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.NO_SHOW);
        // давность отметки у тренера ограничена, у администратора — нет
        PersonalRequest old = requests.findById(r.getId()).orElseThrow();
        old.setStartAt(Instant.now().minus(Duration.ofDays(30)));
        requests.save(old);
        assertEquals("attendance.error.tooLate",
                key(() -> personal.markAttendance(as(trainer.getUser()), r.getId(), Attendance.ATTENDED)));

        assertEquals("attendance.error.reason",
                key(() -> personal.correctAttendance(as(admin()), r.getId(), Attendance.ATTENDED, " ")));
        ResponseStatusException denied = assertThrows(ResponseStatusException.class,
                () -> personal.correctAttendance(as(trainer.getUser()), r.getId(), Attendance.ATTENDED, "Я тренер"));
        assertEquals(HttpStatus.FORBIDDEN.value(), denied.getStatusCode().value());

        personal.correctAttendance(as(admin()), r.getId(), Attendance.ATTENDED, "Клиент пришёл, тренер ошибся");
        PersonalRequest fixed = requests.findById(r.getId()).orElseThrow();
        assertEquals(Attendance.ATTENDED, fixed.getAttendance());
        assertEquals(PersonalRequestStatus.COMPLETED, fixed.getStatus());
        assertTrue(auditLogs.findAll().stream().anyMatch(l -> "ATTENDANCE_ADMIN_FIX".equals(l.getActionCode())
                && l.getDetails().contains("NO_SHOW → ATTENDED") && l.getDetails().contains("тренер ошибся")));
        assertTrue(hasNotification(trainer.getUser(), "исправил посещаемость"));
        // после исправления клиент может оставить отзыв
        assertDoesNotThrow(() -> reviews.submit(as(client), "P", r.getId(), 5, null));
    }

    @Test
    void groupAttendanceCorrectionRequiresAdminAndReason() {
        User client = newUser(Role.CLIENT, "Клиент Группа");
        ResponseStatusException denied = assertThrows(ResponseStatusException.class,
                () -> attendance.correct(as(client), 1L, Map.of(), "причина"));
        assertEquals(HttpStatus.FORBIDDEN.value(), denied.getStatusCode().value());
        assertEquals("attendance.error.reason", key(() -> attendance.correct(as(admin()), 1L, Map.of(), "")));
    }

    private static String body(org.springframework.test.web.servlet.MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
