package kg.abfit;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.*;
import kg.abfit.service.PersonalTrainingService.RequestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Проверки этапа 80% (Торобаева Б.Т.): оплата персональной тренировки, отмена не позже чем за N часов с полным
 * возвратом, автоотмена неоплаченных через T часов, напоминания и уведомление об окончании абонемента,
 * запрос индивидуального абонемента, настройки N и T в БД.
 *
 * <p>Каждый тест создаёт своих клиентов и тренера и берёт свой день в будущем, поэтому тесты не мешают друг другу
 * и демо-данным. Планировщик в тестах выключен — его задачи вызываются напрямую.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageFourPaymentsTests {

    private static final ZoneId CLUB = ZoneId.of("Asia/Bishkek");

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired HallRepository halls;
    @Autowired TrainerProfileRepository trainers;
    @Autowired TrainingTypeRepository trainingTypes;
    @Autowired MembershipTypeRepository membershipTypes;
    @Autowired PersonalRequestRepository requests;
    @Autowired PaymentRepository payments;
    @Autowired UserMembershipRepository userMemberships;
    @Autowired NotificationRepository notificationRepo;
    @Autowired CustomMembershipRequestRepository customRequests;
    @Autowired PersonalTrainingService personal;
    @Autowired PaymentService paymentService;
    @Autowired PaymentSignature signature;
    @Autowired SandboxPaymentGateway gateway;
    @Autowired SettingsService settings;
    @Autowired ReminderService reminders;
    @Autowired NotificationService notifications;
    @Autowired CustomMembershipService custom;
    @Autowired CatalogService catalog;
    @Autowired MyScheduleService schedule;

    // ---------- вспомогательные методы ----------

    private User newUser(Role role) {
        User u = new User();
        String id = UUID.randomUUID().toString().substring(0, 8);
        u.setFullName("Тест " + id);
        u.setEmail(id + "@test.kg");
        u.setPhone("+996 555 " + id.substring(0, 3) + " 000");
        u.setPasswordHash("x");
        u.setRole(role);
        return users.save(u);
    }

    private TrainerProfile newTrainer() {
        User u = newUser(Role.TRAINER);
        TrainerProfile p = new TrainerProfile();
        p.setUser(u);
        p.setSpecialization("Тестовая специализация");
        p.setExperienceYears(3);
        p.setAbout("Тренер для автотестов этапа 80%.");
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

    private static LocalDateTime at(int days, int hour) {
        return LocalDate.now(CLUB).plusDays(days).atTime(hour, 0);
    }

    private static AppUserDetails as(User u) {
        return new AppUserDetails(u);
    }

    /** Запрос, принятый тренером: статус «принят», срок оплаты T часов. */
    private PersonalRequest accepted(User client, TrainerProfile trainer, Hall hall, LocalDateTime start) {
        PersonalRequest r = personal.create(as(client), trainer.getId(),
                new RequestData(personalType().getId(), start, "Комментарий"));
        personal.accept(as(trainer.getUser()), r.getId(), hall.getId());
        return reload(r);
    }

    /** Платёж подтверждён провайдером: тренировка оплачена. */
    private PersonalRequest paid(User client, TrainerProfile trainer, Hall hall, LocalDateTime start) {
        PersonalRequest r = accepted(client, trainer, hall, start);
        callback(paymentService.createForPersonal(client.getId(), r.getId()), "PAID");
        return reload(r);
    }

    private void callback(String ref, String status) {
        Payment p = payments.findByProviderRef(ref).orElseThrow();
        paymentService.handleCallback(ref, status, p.getAmount(), signature.sign(ref, status, p.getAmount()));
    }

    private PersonalRequest reload(PersonalRequest r) {
        return requests.findById(r.getId()).orElseThrow();
    }

    private Payment paymentOf(PersonalRequest r) {
        return payments.findByPersonalRequestIdInOrderByIdAsc(List.of(r.getId())).stream()
                .reduce((a, b) -> b).orElseThrow();
    }

    private String key(Runnable action) {
        return assertThrows(BusinessException.class, action::run).getKey();
    }

    private List<Notification> notificationsOf(User u) {
        return notificationRepo.findByUserIdOrderByCreatedAtDescIdDesc(u.getId(), PageRequest.of(0, 100)).getContent();
    }

    private boolean hasNotification(User u, String fragment) {
        return notificationsOf(u).stream().anyMatch(n -> n.getText().contains(fragment));
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---------- оплата персональной тренировки ----------

    @Test
    void acceptedTrainingIsPaidOnlyAfterProviderConfirmation() {
        User client = newUser(Role.CLIENT);
        TrainerProfile trainer = newTrainer();
        PersonalRequest r = accepted(client, trainer, newHall(), at(10, 10));

        String ref = paymentService.createForPersonal(client.getId(), r.getId());
        Payment p = payments.findByProviderRef(ref).orElseThrow();
        assertEquals(PaymentStatus.CREATED, p.getStatus());
        assertEquals(0, personalType().getPersonalPrice().compareTo(p.getAmount()));
        assertEquals(PersonalRequestStatus.ACCEPTED, reload(r).getStatus(), "без подтверждения провайдера не оплачено");
        // повторное нажатие «Оплатить» не создаёт второй платёж
        assertEquals(ref, paymentService.createForPersonal(client.getId(), r.getId()));

        callback(ref, "PAID");
        PersonalRequest after = reload(r);
        assertEquals(PersonalRequestStatus.PAID, after.getStatus());
        assertNotNull(after.getPaidAt());
        assertEquals(after.getStartAt().minus(Duration.ofHours(settings.cancelHours())), after.getCancelDeadline());
        assertEquals(PaymentStatus.PAID, payments.findByProviderRef(ref).orElseThrow().getStatus());
        assertTrue(hasNotification(client, "Оплата подтверждена"));
        assertTrue(hasNotification(trainer.getUser(), "оплатил"));

        // повторное уведомление провайдера ничего не меняет
        callback(ref, "PAID");
        assertEquals(PersonalRequestStatus.PAID, reload(r).getStatus());
    }

    @Test
    void failedPaymentCanBeRetried() {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = accepted(client, newTrainer(), newHall(), at(11, 10));
        String first = paymentService.createForPersonal(client.getId(), r.getId());
        callback(first, "FAILED");
        assertEquals(PaymentStatus.FAILED, payments.findByProviderRef(first).orElseThrow().getStatus());
        assertEquals(PersonalRequestStatus.ACCEPTED, reload(r).getStatus());

        String second = paymentService.createForPersonal(client.getId(), r.getId());
        assertNotEquals(first, second);
        callback(second, "PAID");
        assertEquals(PersonalRequestStatus.PAID, reload(r).getStatus());
    }

    @Test
    void paymentIsRestrictedToOwnAcceptedUnexpiredRequest() {
        User client = newUser(Role.CLIENT);
        User stranger = newUser(Role.CLIENT);
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();

        PersonalRequest sent = personal.create(as(client), trainer.getId(),
                new RequestData(personalType().getId(), at(12, 10), null));
        assertEquals("personal.error.notAccepted", key(() -> paymentService.createForPersonal(client.getId(), sent.getId())));

        PersonalRequest r = accepted(client, trainer, hall, at(13, 10));
        ResponseStatusException foreign = assertThrows(ResponseStatusException.class,
                () -> paymentService.createForPersonal(stranger.getId(), r.getId()));
        assertEquals(HttpStatus.FORBIDDEN.value(), foreign.getStatusCode().value());

        PersonalRequest expired = reload(r);
        expired.setPayDeadline(Instant.now().minusSeconds(60));
        requests.save(expired);
        assertEquals("personal.error.payExpired", key(() -> paymentService.createForPersonal(client.getId(), r.getId())));
    }

    // ---------- отмена и возврат ----------

    @Test
    void cancelBeforeDeadlineRefundsFullAmountExactlyOnce() {
        User client = newUser(Role.CLIENT);
        TrainerProfile trainer = newTrainer();
        PersonalRequest r = paid(client, trainer, newHall(), at(14, 10));

        RefundOutcome outcome = personal.cancelByClient(as(client), r.getId());
        assertEquals(RefundOutcome.REFUNDED, outcome);
        assertEquals(PersonalRequestStatus.CANCELLED, reload(r).getStatus());
        Payment p = paymentOf(r);
        assertEquals(PaymentStatus.REFUNDED, p.getStatus());
        assertNotNull(p.getRefundedAt());
        assertFalse(p.isManualRefund());
        assertTrue(hasNotification(client, "возвращены"));
        assertTrue(hasNotification(trainer.getUser(), "отменил"));

        // повторная отмена не проходит и второго возврата не создаёт
        assertEquals("personal.error.cannotCancel", key(() -> personal.cancelByClient(as(client), r.getId())));
        assertEquals(PaymentStatus.REFUNDED, paymentOf(r).getStatus());
        assertEquals(1, payments.findByPersonalRequestIdInOrderByIdAsc(List.of(r.getId())).size());
    }

    @Test
    void cancelAfterDeadlineIsRejectedAndMoneyStays() {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = paid(client, newTrainer(), newHall(), at(15, 10));
        PersonalRequest late = reload(r);
        late.setCancelDeadline(Instant.now().minusSeconds(60)); // срок бесплатной отмены уже прошёл
        requests.save(late);

        assertEquals("personal.error.cancelTooLate", key(() -> personal.cancelByClient(as(client), r.getId())));
        assertEquals(PersonalRequestStatus.PAID, reload(r).getStatus());
        assertEquals(PaymentStatus.PAID, paymentOf(r).getStatus());
    }

    @Test
    void cancelDeadlineBoundaryIsInclusive() {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = paid(client, newTrainer(), newHall(), at(16, 10));
        PersonalRequest edge = reload(r);
        edge.setCancelDeadline(Instant.now().plusSeconds(120)); // ещё две минуты — успеваем
        requests.save(edge);
        assertEquals(RefundOutcome.REFUNDED, personal.cancelByClient(as(client), r.getId()));
    }

    @Test
    void failedRefundKeepsCancellationAndMarksPaymentForManualHandling() {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = paid(client, newTrainer(), newHall(), at(17, 10));
        gateway.setFailRefunds(true);
        try {
            assertEquals(RefundOutcome.MANUAL, personal.cancelByClient(as(client), r.getId()));
        } finally {
            gateway.setFailRefunds(false);
        }
        assertEquals(PersonalRequestStatus.CANCELLED, reload(r).getStatus(), "отмена сохраняется");
        Payment p = paymentOf(r);
        assertEquals(PaymentStatus.PAID, p.getStatus());
        assertTrue(p.isManualRefund());
        User admin = users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();
        assertTrue(hasNotification(admin, "ручной обработки"), "администратор уведомлён");
        assertTrue(hasNotification(client, "вручную"));
    }

    @Test
    void cancellingUnpaidRequestNeedsNoRefund() {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = accepted(client, newTrainer(), newHall(), at(18, 10));
        assertEquals(RefundOutcome.NONE, personal.cancelByClient(as(client), r.getId()));
        assertEquals(PersonalRequestStatus.CANCELLED, reload(r).getStatus());
    }

    @Test
    void paymentConfirmedAfterCancellationIsRefundedImmediately() {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = accepted(client, newTrainer(), newHall(), at(19, 10));
        String ref = paymentService.createForPersonal(client.getId(), r.getId());
        personal.cancelByClient(as(client), r.getId()); // клиент ушёл со страницы оплаты и отменил запрос
        callback(ref, "PAID");

        assertEquals(PersonalRequestStatus.CANCELLED, reload(r).getStatus());
        assertEquals(PaymentStatus.REFUNDED, payments.findByProviderRef(ref).orElseThrow().getStatus());
        assertTrue(hasNotification(client, "возвращены"));
    }

    // ---------- автоотмена неоплаченных ----------

    @Test
    void unpaidRequestIsCancelledAutomaticallyAfterPayDeadline() {
        User client = newUser(Role.CLIENT);
        TrainerProfile trainer = newTrainer();
        Hall hall = newHall();
        PersonalRequest overdue = accepted(client, trainer, hall, at(20, 10));
        PersonalRequest fresh = accepted(newUser(Role.CLIENT), trainer, hall, at(21, 10));
        PersonalRequest alreadyPaid = paid(newUser(Role.CLIENT), trainer, hall, at(22, 10));

        PersonalRequest o = reload(overdue);
        o.setPayDeadline(Instant.now().minusSeconds(60));
        requests.save(o);
        PersonalRequest p = reload(alreadyPaid);
        p.setPayDeadline(Instant.now().minusSeconds(60)); // оплаченный запрос трогать нельзя
        requests.save(p);

        assertTrue(personal.cancelUnpaid() >= 1);
        assertEquals(PersonalRequestStatus.CANCELLED, reload(overdue).getStatus());
        assertEquals(PersonalRequestStatus.ACCEPTED, reload(fresh).getStatus());
        assertEquals(PersonalRequestStatus.PAID, reload(alreadyPaid).getStatus());
        assertTrue(hasNotification(client, "оплата не поступила"));
        assertTrue(hasNotification(trainer.getUser(), "не оплатил"));
        assertEquals(0, personal.cancelUnpaid(), "повторный запуск ничего не отменяет");
    }

    // ---------- напоминания и окончание абонемента ----------

    @Test
    void remindersAreSentOnceBeforeSessionAndBeforeCancelDeadline() {
        User client = newUser(Role.CLIENT);
        TrainerProfile trainer = newTrainer();
        PersonalRequest r = paid(client, trainer, newHall(), at(23, 10));
        PersonalRequest soon = reload(r);
        soon.setStartAt(Instant.now().plus(Duration.ofHours(2)));          // до тренировки меньше «за сколько напоминать»
        soon.setCancelDeadline(Instant.now().plus(Duration.ofHours(1)));   // срок отмены наступит через час
        requests.save(soon);

        assertTrue(reminders.sendReminders() >= 3);
        assertTrue(notificationRepo.existsByUserIdAndDedupeKey(client.getId(), "REMIND:P:" + r.getId()));
        assertTrue(notificationRepo.existsByUserIdAndDedupeKey(client.getId(), "REMIND:C:" + r.getId()));
        assertTrue(notificationRepo.existsByUserIdAndDedupeKey(trainer.getUser().getId(), "REMIND:P:" + r.getId()));
        int clientCount = notificationsOf(client).size();

        reminders.sendReminders(); // повторный запуск не дублирует напоминания
        assertEquals(clientCount, notificationsOf(client).size());
    }

    @Test
    void membershipExpiryNoticeIsSentOnce() {
        User client = newUser(Role.CLIENT);
        MembershipType type = membershipTypes.findByActiveTrueAndForClientIsNullOrderBySortOrderAsc().get(0);
        String ref = paymentService.create(client.getId(), type.getId());
        callback(ref, "PAID");
        UserMembership m = payments.findByProviderRef(ref).orElseThrow().getMembership();
        m.setExpiresAt(Instant.now().plus(Duration.ofDays(1)));
        userMemberships.save(m);

        reminders.sendReminders();
        assertTrue(notificationRepo.existsByUserIdAndDedupeKey(client.getId(), "EXPIRY:" + m.getId()));
        int count = notificationsOf(client).size();
        reminders.sendReminders();
        assertEquals(count, notificationsOf(client).size());
    }

    @Test
    void emailIsNotQueuedWithoutMailServer() {
        User client = newUser(Role.CLIENT);
        notifications.send(client, "TEST", null, "notif.expiry", "Тест", "01.01.2030 10:00");
        Notification n = notificationsOf(client).get(0);
        assertEquals(EmailStatus.NONE, n.getEmailStatus());
        assertEquals(0, notifications.deliverEmails());
    }

    // ---------- индивидуальный абонемент ----------

    @Test
    void customMembershipFlowFromRequestToPurchase() throws Exception {
        User client = newUser(Role.CLIENT);
        User other = newUser(Role.CLIENT);
        User adminUser = users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();

        assertEquals("custom.error.short", key(() -> custom.submit(as(client), "хм")));
        CustomMembershipRequest req = custom.submit(as(client), "10 занятий на 2 месяца, только утренние группы");
        assertEquals(CustomRequestStatus.NEW, req.getStatus());
        assertEquals("custom.error.open", key(() -> custom.submit(as(client), "Ещё один запрос подряд")));
        assertTrue(hasNotification(adminUser, client.getFullName()));

        MembershipType type = custom.offer(as(adminUser), req.getId(), new CustomMembershipService.OfferData(
                "Утренний 10", MembershipKind.PACKAGE, 10, 2, new java.math.BigDecimal("4200"), "Согласовано"));
        assertEquals(client.getId(), type.getForClient().getId());
        assertEquals(CustomRequestStatus.OFFERED, customRequests.findById(req.getId()).orElseThrow().getStatus());
        assertTrue(hasNotification(client, "Утренний 10"));
        assertEquals("custom.error.handled", key(() -> custom.reject(as(adminUser), req.getId(), "поздно")));

        // персональный тип не виден в общем каталоге и недоступен чужому клиенту
        assertTrue(catalog.memberships().stream().noneMatch(m -> m.id().equals(type.getId())));
        assertEquals("membership.error.unavailable", key(() -> paymentService.create(other.getId(), type.getId())));
        mvc.perform(get("/prices/" + type.getId() + "/buy").with(user(as(other)))).andExpect(status().isNotFound());
        mvc.perform(get("/prices/" + type.getId() + "/buy").with(user(as(client)))).andExpect(status().isOk());

        // владелец оплачивает как обычный абонемент; запрос получает статус «оплачен»
        String ref = paymentService.create(client.getId(), type.getId());
        callback(ref, "PAID");
        assertEquals(CustomRequestStatus.PURCHASED, customRequests.findById(req.getId()).orElseThrow().getStatus());
        assertNotNull(payments.findByProviderRef(ref).orElseThrow().getMembership());
    }

    @Test
    void rejectedCustomRequestShowsReasonAndAllowsNewRequest() {
        User client = newUser(Role.CLIENT);
        User adminUser = users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();
        CustomMembershipRequest req = custom.submit(as(client), "Нужен абонемент с бассейном");
        custom.reject(as(adminUser), req.getId(), "Бассейна в клубе нет");
        assertEquals(CustomRequestStatus.REJECTED, customRequests.findById(req.getId()).orElseThrow().getStatus());
        assertTrue(hasNotification(client, "Бассейна в клубе нет"));
        assertNotNull(custom.submit(as(client), "Тогда абонемент только на силовые"));
    }

    // ---------- настройки N и T ----------

    @Test
    void settingsAreStoredInDatabaseAndValidated() {
        User adminUser = users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();
        int oldPay = settings.payHours();
        int oldCancel = settings.cancelHours();
        try {
            settings.set(SettingsService.PAY_HOURS, 48, as(adminUser));
            settings.set(SettingsService.CANCEL_HOURS, 12, as(adminUser));
            assertEquals(48, personal.payHours());
            assertEquals(12, personal.cancelHours());
            assertEquals("settings.error.range", key(() -> settings.set(SettingsService.PAY_HOURS, 0, as(adminUser))));
            assertEquals("settings.error.range", key(() -> settings.set(SettingsService.CANCEL_HOURS, -1, as(adminUser))));
            assertEquals("settings.error.unknown", key(() -> settings.set("nope", 5, as(adminUser))));

            // новый срок T действует для принятия запроса, новый N — для следующих оплат
            User client = newUser(Role.CLIENT);
            PersonalRequest r = accepted(client, newTrainer(), newHall(), at(24, 10));
            long hours = Duration.between(Instant.now(), r.getPayDeadline()).toHours();
            assertTrue(hours >= 47 && hours <= 48);
            callback(paymentService.createForPersonal(client.getId(), r.getId()), "PAID");
            PersonalRequest paidRequest = reload(r);
            assertEquals(paidRequest.getStartAt().minus(Duration.ofHours(12)), paidRequest.getCancelDeadline());
        } finally {
            settings.set(SettingsService.PAY_HOURS, oldPay, as(adminUser));
            settings.set(SettingsService.CANCEL_HOURS, oldCancel, as(adminUser));
        }
    }

    // ---------- страницы ----------

    @Test
    void paidTrainingAppearsInMyScheduleWithCancelDeadline() throws Exception {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = paid(client, newTrainer(), newHall(), at(25, 10));
        assertTrue(schedule.upcoming(client.getId()).stream().anyMatch(b -> b.personal() && !b.cancelClosed()));
        String page = body(mvc.perform(get("/account/schedule").with(user(as(client))))
                .andExpect(status().isOk()).andReturn());
        assertTrue(page.contains("Бесплатная отмена до"));
        String personalPage = body(mvc.perform(get("/account/personal").with(user(as(client))))
                .andExpect(status().isOk()).andReturn());
        assertTrue(personalPage.contains("Бесплатная отмена с полным возвратом"));
        assertNotNull(r);
    }

    @Test
    void payAndCancelWorkThroughHttp() throws Exception {
        User client = newUser(Role.CLIENT);
        PersonalRequest r = accepted(client, newTrainer(), newHall(), at(26, 10));
        var asClient = user(as(client));

        String location = mvc.perform(post("/account/personal/" + r.getId() + "/pay").with(asClient).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getHeader("Location");
        assertNotNull(location);
        assertTrue(location.startsWith("/sandbox-pay/"));
        callback(location.substring("/sandbox-pay/".length()), "PAID");

        mvc.perform(post("/account/personal/" + r.getId() + "/cancel").with(asClient).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(PersonalRequestStatus.CANCELLED, reload(r).getStatus());
        assertEquals(PaymentStatus.REFUNDED, paymentOf(r).getStatus());
        String payments = body(mvc.perform(get("/account/payments").with(asClient)).andExpect(status().isOk()).andReturn());
        assertTrue(payments.contains("Возврат"));
    }

    @Test
    void notificationsPageShowsOwnItemsAndProtectsForeignOnes() throws Exception {
        User client = newUser(Role.CLIENT);
        User stranger = newUser(Role.CLIENT);
        notifications.send(client, "TEST", "/account", "notif.expiry", "Мой абонемент", "01.01.2030 10:00");
        Notification n = notificationsOf(client).get(0);

        String page = body(mvc.perform(get("/notifications").with(user(as(client)))).andExpect(status().isOk()).andReturn());
        assertTrue(page.contains("Мой абонемент"));
        assertFalse(body(mvc.perform(get("/notifications").with(user(as(stranger)))).andReturn()).contains("Мой абонемент"));

        mvc.perform(post("/notifications/" + n.getId() + "/read").with(user(as(stranger))).with(csrf()))
                .andExpect(status().isForbidden());
        assertEquals(1, notifications.unread(client.getId()));
        mvc.perform(post("/notifications/read-all").with(user(as(client))).with(csrf())).andExpect(status().is3xxRedirection());
        assertEquals(0, notifications.unread(client.getId()));
    }

    @Test
    void customMembershipPageIsForClientsOnly() throws Exception {
        User client = newUser(Role.CLIENT);
        User adminUser = users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();
        mvc.perform(get("/account/custom-membership").with(user(as(client)))).andExpect(status().isOk());
        mvc.perform(get("/account/custom-membership").with(user(as(adminUser)))).andExpect(status().isForbidden());
        mvc.perform(get("/account/custom-membership")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/account/custom-membership").with(user(as(client))).with(csrf())
                .param("description", "Хочу абонемент на утренние занятия")).andExpect(status().is3xxRedirection());
        assertEquals(1, customRequests.findByClientIdOrderByCreatedAtDesc(client.getId()).size());
    }
}
