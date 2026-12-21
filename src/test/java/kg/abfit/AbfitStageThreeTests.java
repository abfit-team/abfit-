package kg.abfit;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Проверки этапа 60% (Торобаева Б.Т.): запись на групповое занятие (места, абонемент, пересечения,
 * предупреждение об отмене) и оплата через платёжную систему со статусами платежа.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageThreeTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired MembershipTypeRepository membershipTypes;
    @Autowired UserMembershipRepository userMemberships;
    @Autowired HallRepository halls;
    @Autowired TrainerProfileRepository trainers;
    @Autowired TrainingTypeRepository trainingTypes;
    @Autowired ClassSessionRepository sessions;
    @Autowired BookingRepository bookings;
    @Autowired PaymentRepository payments;
    @Autowired BookingService bookingService;
    @Autowired PaymentService paymentService;
    @Autowired PaymentSignature signature;

    // ---------- вспомогательные методы ----------

    private User newClient() {
        User u = new User();
        String id = UUID.randomUUID().toString().substring(0, 8);
        u.setFullName("Клиент " + id);
        u.setEmail(id + "@test.kg");
        u.setPhone("+996 555 000 000");
        u.setPasswordHash("x");
        u.setRole(Role.CLIENT);
        return users.save(u);
    }

    private MembershipType type(MembershipKind kind) {
        return membershipTypes.findAll().stream()
                .filter(t -> t.getKind() == kind && t.isActive()).findFirst().orElseThrow();
    }

    /** Платёж → подписанное уведомление «PAID» → абонемент. Так абонементы появляются в системе с этапа 60%. */
    private UserMembership buy(User client, MembershipKind kind) {
        String ref = paymentService.create(client.getId(), type(kind).getId());
        Payment p = payments.findByProviderRef(ref).orElseThrow();
        paymentService.handleCallback(ref, "PAID", p.getAmount(), signature.sign(ref, "PAID", p.getAmount()));
        return payments.findByProviderRef(ref).orElseThrow().getMembership();
    }

    private ClassSession session(Instant start, int minutes, int capacity, SessionStatus status) {
        ClassSession s = new ClassSession();
        s.setTrainingType(trainingTypes.findAll().stream().filter(TrainingType::isGroupClass).findFirst().orElseThrow());
        s.setTrainer(trainers.findAll().get(0));
        s.setHall(halls.findAll().get(0));
        s.setStartAt(start);
        s.setDurationMinutes(minutes);
        s.setLevel(Level.BEGINNER);
        s.setCapacity(capacity);
        s.setStatus(status);
        return sessions.save(s);
    }

    private ClassSession futureSession(int hoursFromNow, int minutes, int capacity) {
        return session(Instant.now().plus(5, ChronoUnit.DAYS).plus(hoursFromNow, ChronoUnit.HOURS),
                minutes, capacity, SessionStatus.SCHEDULED);
    }

    private int remaining(UserMembership m) {
        return userMemberships.findById(m.getId()).orElseThrow().getRemainingSessions();
    }

    private String key(Runnable action) {
        return assertThrows(BusinessException.class, action::run).getKey();
    }

    private static String body(org.springframework.test.web.servlet.MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---------- запись на групповое занятие ----------

    @Test
    void bookingTakesSeatAndConsumesOneSessionFromMembership() {
        User client = newClient();
        UserMembership m = buy(client, MembershipKind.PACKAGE);
        int before = remaining(m);
        ClassSession s = futureSession(0, 60, 5);

        Booking b = bookingService.book(client.getId(), s.getId());

        assertEquals(BookingStatus.ACTIVE, b.getStatus());
        assertEquals(m.getId(), b.getMembership().getId());
        assertEquals(before - 1, remaining(m));
        assertEquals(1, bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE));
    }

    @Test
    void unlimitedMembershipAllowsBookingWithoutCountingSessions() {
        User client = newClient();
        UserMembership m = buy(client, MembershipKind.UNLIMITED);
        bookingService.book(client.getId(), futureSession(0, 60, 5).getId());
        assertNull(userMemberships.findById(m.getId()).orElseThrow().getRemainingSessions());
    }

    @Test
    void cannotBookTheSameSessionTwice() {
        User client = newClient();
        UserMembership m = buy(client, MembershipKind.PACKAGE);
        ClassSession s = futureSession(0, 60, 5);
        bookingService.book(client.getId(), s.getId());
        int afterFirst = remaining(m);

        assertEquals("booking.error.already", key(() -> bookingService.book(client.getId(), s.getId())));
        assertEquals(afterFirst, remaining(m));
        assertEquals(1, bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE));
    }

    @Test
    void cannotBookWithoutActiveMembership() {
        User client = newClient();
        ClassSession s = futureSession(0, 60, 5);
        assertEquals("booking.error.noMembership", key(() -> bookingService.book(client.getId(), s.getId())));
        assertEquals(0, bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE));
    }

    @Test
    void membershipThatExpiresBeforeTheSessionDoesNotCount() {
        User client = newClient();
        MembershipType t = type(MembershipKind.PACKAGE);
        UserMembership m = new UserMembership();
        m.setClient(client);
        m.setType(t);
        m.setName(t.getName());
        m.setKind(MembershipKind.PACKAGE);
        m.setTotalSessions(4);
        m.setRemainingSessions(4);
        m.setActivatedAt(Instant.now().minus(1, ChronoUnit.DAYS));
        m.setExpiresAt(Instant.now().plus(2, ChronoUnit.DAYS));   // истекает раньше занятия (+5 дней)
        m.setBasePrice(t.getPrice());
        m.setPricePaid(t.getPrice());
        userMemberships.save(m);

        ClassSession s = futureSession(0, 60, 5);
        assertEquals("booking.error.noMembership", key(() -> bookingService.book(client.getId(), s.getId())));
        assertEquals(4, remaining(m));
    }

    @Test
    void membershipWithNoSessionsLeftIsNotUsable() {
        User client = newClient();
        UserMembership m = buy(client, MembershipKind.SINGLE);   // одно занятие
        bookingService.book(client.getId(), futureSession(0, 60, 5).getId());
        assertEquals(0, remaining(m));
        ClassSession another = futureSession(3, 60, 5);
        assertEquals("booking.error.noMembership", key(() -> bookingService.book(client.getId(), another.getId())));
    }

    @Test
    void fullSessionRejectsNextClientAndDoesNotChargeThem() {
        User first = newClient();
        User second = newClient();
        buy(first, MembershipKind.PACKAGE);
        UserMembership secondTicket = buy(second, MembershipKind.PACKAGE);
        int before = remaining(secondTicket);
        ClassSession s = futureSession(0, 60, 1);

        bookingService.book(first.getId(), s.getId());
        assertEquals("booking.error.full", key(() -> bookingService.book(second.getId(), s.getId())));
        assertEquals(before, remaining(secondTicket));
    }

    @Test
    void overlappingSessionsAreRejectedButBackToBackAreAllowed() {
        User client = newClient();
        buy(client, MembershipKind.PACKAGE);
        ClassSession a = futureSession(0, 60, 5);                                  // 00:00–01:00
        ClassSession overlapping = session(a.getStartAt().plus(30, ChronoUnit.MINUTES), 60, 5, SessionStatus.SCHEDULED);
        ClassSession backToBack = session(a.getStartAt().plus(60, ChronoUnit.MINUTES), 60, 5, SessionStatus.SCHEDULED);

        bookingService.book(client.getId(), a.getId());
        assertEquals("booking.error.overlap", key(() -> bookingService.book(client.getId(), overlapping.getId())));
        assertDoesNotThrow(() -> bookingService.book(client.getId(), backToBack.getId()));
    }

    @Test
    void cancelledAndPastSessionsCannotBeBooked() {
        User client = newClient();
        buy(client, MembershipKind.PACKAGE);
        ClassSession cancelled = session(Instant.now().plus(5, ChronoUnit.DAYS), 60, 5, SessionStatus.CANCELLED);
        ClassSession past = session(Instant.now().minus(2, ChronoUnit.HOURS), 60, 5, SessionStatus.SCHEDULED);
        assertEquals("booking.error.unavailable", key(() -> bookingService.book(client.getId(), cancelled.getId())));
        assertEquals("booking.error.unavailable", key(() -> bookingService.book(client.getId(), past.getId())));
    }

    @Test
    void blockedClientCannotBookOrPay() {
        User client = newClient();
        buy(client, MembershipKind.PACKAGE);
        client.setBlocked(true);
        users.save(client);
        ClassSession s = futureSession(0, 60, 5);
        assertEquals("booking.error.blocked", key(() -> bookingService.book(client.getId(), s.getId())));
        assertEquals("payment.error.blocked",
                key(() -> paymentService.create(client.getId(), type(MembershipKind.PACKAGE).getId())));
    }

    /** Атомарность записи: на последнее место одновременно претендуют несколько клиентов — запишется ровно один. */
    @Test
    void lastSeatIsTakenByExactlyOneOfManyConcurrentClients() throws Exception {
        int contenders = 6;
        ClassSession s = futureSession(0, 60, 1);
        List<User> clients = new ArrayList<>();
        for (int i = 0; i < contenders; i++) {
            User c = newClient();
            buy(c, MembershipKind.PACKAGE);
            clients.add(c);
        }
        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (User c : clients) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    bookingService.book(c.getId(), s.getId());
                    success.incrementAndGet();
                } catch (RuntimeException expected) {
                    // место занято (или блокировка не получена) — это ожидаемый исход для остальных
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(1, success.get());
        assertEquals(1, bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE));
    }

    // ---------- запись через сайт: роли, предупреждение, CSRF ----------

    @Test
    void bookingPagesRequireClientRoleAndShowNoCancelWarning() throws Exception {
        User client = newClient();
        buy(client, MembershipKind.PACKAGE);
        ClassSession s = futureSession(0, 60, 5);
        var asClient = user(new AppUserDetails(client));

        // гость уходит на вход, тренер получает 403
        mvc.perform(get("/schedule/" + s.getId() + "/book")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/schedule/" + s.getId() + "/book").with(user(new AppUserDetails(
                users.findByEmailIgnoreCase("trainer1@abfit.kg").orElseThrow())))).andExpect(status().isForbidden());

        // страница подтверждения предупреждает, что запись отменить нельзя
        String page = body(mvc.perform(get("/schedule/" + s.getId() + "/book").with(asClient))
                .andExpect(status().isOk()).andReturn());
        assertTrue(page.contains("отменить нельзя"));

        // без CSRF-токена запись не проходит
        mvc.perform(post("/schedule/" + s.getId() + "/book").with(asClient)).andExpect(status().isForbidden());
        assertEquals(0, bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE));

        // запись с токеном: редирект в «Моё расписание», там видно занятие
        mvc.perform(post("/schedule/" + s.getId() + "/book").with(asClient).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/account/schedule"));
        assertEquals(1, bookings.countBySessionIdAndStatus(s.getId(), BookingStatus.ACTIVE));
        String mySchedule = body(mvc.perform(get("/account/schedule").with(asClient))
                .andExpect(status().isOk()).andReturn());
        assertTrue(mySchedule.contains(s.getTrainingType().getName()));

        // повторная запись: подтверждение уже показывает причину отказа
        String again = body(mvc.perform(get("/schedule/" + s.getId() + "/book").with(asClient))
                .andExpect(status().isOk()).andReturn());
        assertTrue(again.contains("уже записаны"));
    }

    @Test
    void scheduleShowsBookedStateToClient() throws Exception {
        User client = newClient();
        buy(client, MembershipKind.PACKAGE);
        ClassSession s = futureSession(0, 60, 5);
        bookingService.book(client.getId(), s.getId());
        var date = s.getStartAt().atZone(java.time.ZoneId.of(s.getHall().getZoneId())).toLocalDate();
        // фильтры по дате и тренеру: занятие гарантированно попадает на первую страницу выдачи
        String page = body(mvc.perform(get("/schedule").param("date", date.toString())
                .param("trainer", s.getTrainer().getId().toString())
                .with(user(new AppUserDetails(client)))).andExpect(status().isOk()).andReturn());
        assertTrue(page.contains("Вы записаны"));
    }

    // ---------- оплата и статусы платежа ----------

    @Test
    void paymentIsCreatedThenPaidAndOnlyThenMembershipAppears() {
        User client = newClient();
        MembershipType t = type(MembershipKind.PACKAGE);
        String ref = paymentService.create(client.getId(), t.getId());

        Payment created = payments.findByProviderRef(ref).orElseThrow();
        assertEquals(PaymentStatus.CREATED, created.getStatus());
        assertNull(created.getMembership());
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());

        PaymentStatus result = paymentService.handleCallback(ref, "PAID", created.getAmount(),
                signature.sign(ref, "PAID", created.getAmount()));

        assertEquals(PaymentStatus.PAID, result);
        Payment paid = payments.findByProviderRef(ref).orElseThrow();
        UserMembership m = paid.getMembership();
        assertNotNull(m);
        assertEquals(paid.getAmount(), m.getPricePaid());
        // срок действия отсчитывается с момента подтверждения оплаты
        assertTrue(Duration.between(paid.getPaidAt(), m.getActivatedAt()).abs().toSeconds() < 1);
        assertTrue(m.getExpiresAt().isAfter(m.getActivatedAt()));
    }

    @Test
    void discountIsFixedInPaymentWhenItIsCreated() {
        User client = newClient();
        MembershipType pack8 = membershipTypes.findAll().stream()
                .filter(t -> t.getName().equals("Пакет 8 занятий")).findFirst().orElseThrow();
        String ref = paymentService.create(client.getId(), pack8.getId());
        Payment p = payments.findByProviderRef(ref).orElseThrow();
        assertEquals(10, p.getDiscountPercent());
        assertEquals(PricingService.applyDiscount(pack8.getPrice(), 10), p.getAmount());
    }

    @Test
    void repeatedCallbackDoesNotCreateSecondMembership() {
        User client = newClient();
        String ref = paymentService.create(client.getId(), type(MembershipKind.PACKAGE).getId());
        BigDecimal amount = payments.findByProviderRef(ref).orElseThrow().getAmount();
        String sign = signature.sign(ref, "PAID", amount);

        paymentService.handleCallback(ref, "PAID", amount, sign);
        assertEquals(PaymentStatus.PAID, paymentService.handleCallback(ref, "PAID", amount, sign));

        assertEquals(1, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());
    }

    @Test
    void failedPaymentDoesNotActivateAndLaterPaidNotificationIsIgnored() {
        User client = newClient();
        String ref = paymentService.create(client.getId(), type(MembershipKind.PACKAGE).getId());
        BigDecimal amount = payments.findByProviderRef(ref).orElseThrow().getAmount();

        assertEquals(PaymentStatus.FAILED,
                paymentService.handleCallback(ref, "FAILED", amount, signature.sign(ref, "FAILED", amount)));
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());

        // итоговый статус уже получен: поздний «PAID» ничего не меняет
        assertEquals(PaymentStatus.FAILED,
                paymentService.handleCallback(ref, "PAID", amount, signature.sign(ref, "PAID", amount)));
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());
    }

    @Test
    void notificationWithWrongSignatureOrAmountIsRejected() {
        User client = newClient();
        String ref = paymentService.create(client.getId(), type(MembershipKind.PACKAGE).getId());
        BigDecimal amount = payments.findByProviderRef(ref).orElseThrow().getAmount();

        assertEquals("payment.error.signature",
                key(() -> paymentService.handleCallback(ref, "PAID", amount, "deadbeef")));
        // подпись верна, но сумма не та, что в платеже
        BigDecimal cheaper = amount.subtract(BigDecimal.ONE);
        assertEquals("payment.error.amount",
                key(() -> paymentService.handleCallback(ref, "PAID", cheaper, signature.sign(ref, "PAID", cheaper))));
        // подпись «PAID» нельзя подменить на другой статус
        assertEquals("payment.error.signature",
                key(() -> paymentService.handleCallback(ref, "FAILED", amount, signature.sign(ref, "PAID", amount))));

        assertEquals(PaymentStatus.CREATED, payments.findByProviderRef(ref).orElseThrow().getStatus());
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());
    }

    @Test
    void callbackEndpointIsOpenWithoutLoginButProtectedBySignature() throws Exception {
        User client = newClient();
        String ref = paymentService.create(client.getId(), type(MembershipKind.PACKAGE).getId());
        BigDecimal amount = payments.findByProviderRef(ref).orElseThrow().getAmount();

        mvc.perform(post("/payments/callback").param("ref", ref).param("status", "PAID")
                        .param("amount", amount.toPlainString()).param("signature", "bad"))
                .andExpect(status().isBadRequest());
        assertEquals(PaymentStatus.CREATED, payments.findByProviderRef(ref).orElseThrow().getStatus());

        mvc.perform(post("/payments/callback").param("ref", ref).param("status", "PAID")
                        .param("amount", amount.toPlainString())
                        .param("signature", signature.sign(ref, "PAID", amount)))
                .andExpect(status().isOk());
        assertEquals(PaymentStatus.PAID, payments.findByProviderRef(ref).orElseThrow().getStatus());
    }

    @Test
    void fullPurchaseFlowThroughSandboxProviderPage() throws Exception {
        User client = newClient();
        var asClient = user(new AppUserDetails(client));
        Long typeId = type(MembershipKind.PACKAGE).getId();

        // 1. «Оплатить» на странице оформления → перенаправление на страницу провайдера
        String redirect = mvc.perform(post("/prices/" + typeId + "/buy").with(asClient).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(redirect.startsWith("/sandbox-pay/"));
        String ref = redirect.substring("/sandbox-pay/".length());
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());

        // 2. страница провайдера, платёж «создан»
        mvc.perform(get(redirect).with(asClient)).andExpect(status().isOk());
        String created = body(mvc.perform(get("/account/payments").with(asClient)).andExpect(status().isOk()).andReturn());
        assertTrue(created.contains("Создан"));

        // 3. клиент оплатил → результат и абонемент
        mvc.perform(post(redirect).param("outcome", "PAID").with(asClient).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/payments/" + ref));
        String result = body(mvc.perform(get("/payments/" + ref).with(asClient)).andExpect(status().isOk()).andReturn());
        assertTrue(result.contains("Оплата подтверждена"));
        assertEquals(1, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());
        String history = body(mvc.perform(get("/account/payments").with(asClient)).andExpect(status().isOk()).andReturn());
        assertTrue(history.contains("Оплачен"));

        // 4. после оплаты страница провайдера уже не открывается, а ведёт на результат
        mvc.perform(get(redirect).with(asClient)).andExpect(status().is3xxRedirection());
    }

    @Test
    void failedPaymentThroughSandboxShowsErrorAndNoMembership() throws Exception {
        User client = newClient();
        var asClient = user(new AppUserDetails(client));
        String redirect = mvc.perform(post("/prices/" + type(MembershipKind.PACKAGE).getId() + "/buy")
                        .with(asClient).with(csrf())).andReturn().getResponse().getRedirectedUrl();
        String ref = redirect.substring("/sandbox-pay/".length());

        mvc.perform(post(redirect).param("outcome", "FAILED").with(asClient).with(csrf()))
                .andExpect(status().is3xxRedirection());
        String result = body(mvc.perform(get("/payments/" + ref).with(asClient)).andExpect(status().isOk()).andReturn());
        assertTrue(result.contains("Оплата не прошла"));
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());
    }

    @Test
    void clientCannotSeeSomeoneElsesPayment() throws Exception {
        User owner = newClient();
        User stranger = newClient();
        String ref = paymentService.create(owner.getId(), type(MembershipKind.PACKAGE).getId());
        var asStranger = user(new AppUserDetails(stranger));
        mvc.perform(get("/payments/" + ref).with(asStranger)).andExpect(status().isNotFound());
        mvc.perform(get("/sandbox-pay/" + ref).with(asStranger)).andExpect(status().isNotFound());
        mvc.perform(post("/sandbox-pay/" + ref).param("outcome", "PAID").with(asStranger).with(csrf()))
                .andExpect(status().isNotFound());
        assertEquals(PaymentStatus.CREATED, payments.findByProviderRef(ref).orElseThrow().getStatus());
    }

    @Test
    void paymentPagesAreForClientsOnly() throws Exception {
        mvc.perform(get("/account/payments")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/account/payments").with(user(new AppUserDetails(
                users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow())))).andExpect(status().isForbidden());
        mvc.perform(get("/account/payments").with(user(new AppUserDetails(
                users.findByEmailIgnoreCase("client@abfit.kg").orElseThrow())))).andExpect(status().isOk());
    }
}
