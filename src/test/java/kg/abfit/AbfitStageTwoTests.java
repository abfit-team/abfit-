package kg.abfit;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.*;
import kg.abfit.service.SessionService.SessionData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Проверки этапа 40%: абонементы и скидки, кабинеты, занятия без пересечений, админ-панель. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageTwoTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired MembershipTypeRepository membershipTypes;
    @Autowired UserMembershipRepository userMemberships;
    @Autowired HallRepository halls;
    @Autowired TrainerProfileRepository trainers;
    @Autowired TrainingTypeRepository trainingTypes;
    @Autowired ClassSessionRepository sessions;
    @Autowired TrainerApplicationRepository applications;
    @Autowired MembershipService membershipService;
    @Autowired SessionService sessionService;
    @Autowired UserAdminService userAdminService;
    @Autowired PaymentService paymentService;
    @Autowired PaymentSignature paymentSignature;
    @Autowired PaymentRepository payments;

    private AppUserDetails login(String email) {
        return new AppUserDetails(users.findByEmailIgnoreCase(email).orElseThrow());
    }

    private User newUser(Role role) {
        User u = new User();
        String id = UUID.randomUUID().toString().substring(0, 8);
        u.setFullName("Тест " + id);
        u.setEmail(id + "@test.kg");
        u.setPhone("+996 555 000 000");
        u.setPasswordHash("x");
        u.setRole(role);
        return users.save(u);
    }

    /** С этапа 60% абонемент появляется только после подтверждённой оплаты: создаём платёж и подтверждаем его. */
    private UserMembership buy(Long clientId, Long typeId) {
        String ref = paymentService.create(clientId, typeId);
        Payment p = payments.findByProviderRef(ref).orElseThrow();
        paymentService.handleCallback(ref, "PAID", p.getAmount(), paymentSignature.sign(ref, "PAID", p.getAmount()));
        return payments.findByProviderRef(ref).orElseThrow().getMembership();
    }

    // ---------- доступ по ролям ----------

    @Test
    void rolesSeeOnlyTheirOwnCabinets() throws Exception {
        var admin = user(login("admin@abfit.kg"));
        var trainer = user(login("trainer1@abfit.kg"));
        var client = user(login("client@abfit.kg"));

        mvc.perform(get("/admin").with(client)).andExpect(status().isForbidden());
        mvc.perform(get("/admin").with(trainer)).andExpect(status().isForbidden());
        mvc.perform(get("/trainer").with(client)).andExpect(status().isForbidden());
        mvc.perform(get("/trainer").with(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/account/schedule").with(trainer)).andExpect(status().isForbidden());
        mvc.perform(get("/prices/1/buy").with(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/admin")).andExpect(status().is3xxRedirection());
    }

    @Test
    void cabinetPagesOpen() throws Exception {
        var admin = user(login("admin@abfit.kg"));
        for (String url : new String[]{"/admin", "/admin/users", "/admin/applications", "/admin/sessions",
                "/admin/sessions/new", "/admin/halls", "/admin/equipment", "/admin/categories", "/admin/types",
                "/admin/memberships", "/admin/discounts", "/admin/audit", "/account"}) {
            mvc.perform(get(url).with(admin)).andExpect(status().isOk());
        }
        var trainer = user(login("trainer1@abfit.kg"));
        for (String url : new String[]{"/trainer", "/trainer/profile", "/trainer/sessions", "/trainer/sessions/new"}) {
            mvc.perform(get(url).with(trainer)).andExpect(status().isOk());
        }
        var client = user(login("client@abfit.kg"));
        for (String url : new String[]{"/account", "/account/schedule", "/account/memberships",
                "/account/trainer-application"}) {
            mvc.perform(get(url).with(client)).andExpect(status().isOk());
        }
    }

    // ---------- Торобаева: абонементы, скидки, личный кабинет ----------

    @Test
    void demoClientSeesMembershipAndSchedule() throws Exception {
        var client = user(login("client@abfit.kg"));
        String page = mvc.perform(get("/account/memberships").with(client)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(page.contains("Пакет 12 занятий"));
        mvc.perform(get("/account/schedule").with(client)).andExpect(status().isOk());
    }

    @Test
    void discountIsAppliedAutomatically() {
        assertEquals(new BigDecimal("3150.00"), PricingService.applyDiscount(new BigDecimal("3500"), 10));
        Discount d = new Discount();
        d.setName("Тест");
        d.setDiscountPercent(20);
        d.setActive(true);
        Discount weaker = new Discount();
        weaker.setName("Слабее");
        weaker.setDiscountPercent(5);
        weaker.setActive(true);
        MembershipType type = membershipTypes.findAll().get(0);
        PricingService.Quote q = PricingService.quoteFor(type, java.time.LocalDate.now(), List.of(weaker, d));
        assertEquals(20, q.discountPercent());
        assertEquals("Тест", q.discountName());
        assertEquals(PricingService.applyDiscount(type.getPrice(), 20), q.finalPrice());
    }

    @Test
    void purchaseSetsTermAndConsumeRestoreWork() throws Exception {
        User client = newUser(Role.CLIENT);
        MembershipType pack = membershipTypes.findAll().stream()
                .filter(t -> t.getKind() == MembershipKind.PACKAGE && t.isActive()).findFirst().orElseThrow();

        UserMembership m = buy(client.getId(), pack.getId());
        assertEquals(pack.getSessionsCount(), m.getRemainingSessions());
        assertTrue(m.getExpiresAt().isAfter(m.getActivatedAt()));

        UserMembership used = membershipService.consumeSession(client.getId());
        assertEquals(pack.getSessionsCount() - 1, used.getRemainingSessions());
        membershipService.restoreSession(used);
        assertEquals(pack.getSessionsCount(), userMemberships.findById(used.getId()).orElseThrow().getRemainingSessions());

        User nobody = newUser(Role.CLIENT);
        assertThrows(BusinessException.class, () -> membershipService.consumeSession(nobody.getId()));
    }

    @Test
    void buyEndpointSendsClientToPaymentAndDoesNotActivateWithoutPayment() throws Exception {
        User client = newUser(Role.CLIENT);
        Long typeId = membershipTypes.findByActiveTrueOrderBySortOrderAsc().get(0).getId();
        var result = mvc.perform(post("/prices/" + typeId + "/buy").with(user(new AppUserDetails(client))).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertTrue(result.getResponse().getRedirectedUrl().startsWith("/sandbox-pay/"));
        // пока оплата не подтверждена, абонемента нет
        assertEquals(0, userMemberships.findByClientIdOrderByActivatedAtDesc(client.getId()).size());
    }

    // ---------- Болотбекова: занятия без пересечений, отмена, заявки, блокировка ----------

    @Test
    void sessionsInSameHallOrOfSameTrainerCannotOverlap() {
        List<Hall> allHalls = halls.findAll();
        List<TrainerProfile> allTrainers = trainers.findAll();
        TrainingType type = trainingTypes.findByGroupClassTrueOrderByNameAsc().get(0);
        AppUserDetails admin = login("admin@abfit.kg");
        LocalDateTime start = LocalDateTime.now().plusDays(90).withHour(3).withMinute(0).withSecond(0).withNano(0);
        Hall hall = allHalls.get(0);
        Hall otherHall = allHalls.get(1);
        TrainerProfile t1 = allTrainers.get(0);
        TrainerProfile t2 = allTrainers.get(1);

        SessionData data = new SessionData(type.getId(), hall.getId(), start, 60, Level.BEGINNER, 5);
        ClassSession created = sessionService.create(data, t1.getId(), admin);

        // тот же зал, другой тренер, пересечение по времени
        SessionData sameHall = new SessionData(type.getId(), hall.getId(), start.plusMinutes(30), 60, Level.BEGINNER, 5);
        BusinessException e1 = assertThrows(BusinessException.class, () -> sessionService.create(sameHall, t2.getId(), admin));
        assertEquals("session.error.hallBusy", e1.getKey());

        // другой зал, тот же тренер
        SessionData sameTrainer = new SessionData(type.getId(), otherHall.getId(), start.plusMinutes(30), 60, Level.BEGINNER, 5);
        BusinessException e2 = assertThrows(BusinessException.class, () -> sessionService.create(sameTrainer, t1.getId(), admin));
        assertEquals("session.error.trainerBusy", e2.getKey());

        // встык (сразу после окончания) — можно
        SessionData adjacent = new SessionData(type.getId(), hall.getId(), start.plusMinutes(60), 60, Level.BEGINNER, 5);
        ClassSession next = sessionService.create(adjacent, t1.getId(), admin);

        // отмена освобождает время
        sessionService.cancel(created.getId(), admin);
        assertEquals(SessionStatus.CANCELLED, sessions.findById(created.getId()).orElseThrow().getStatus());
        ClassSession again = sessionService.create(data, t2.getId(), admin);
        assertNotNull(again.getId());
        assertNotNull(next.getId());
    }

    @Test
    void trainerCannotTouchSomeoneElsesSession() throws Exception {
        List<TrainerProfile> all = trainers.findAll();
        ClassSession foreign = sessions.findAll().stream()
                .filter(s -> s.getStartAt().isAfter(java.time.Instant.now()))
                .filter(s -> !s.getTrainer().getUser().getEmail().equals("trainer1@abfit.kg"))
                .findFirst().orElseThrow();
        assertFalse(all.isEmpty());
        mvc.perform(post("/trainer/sessions/" + foreign.getId() + "/cancel")
                        .with(user(login("trainer1@abfit.kg"))).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminApprovesApplicationAndBlocksUser() {
        AppUserDetails admin = login("admin@abfit.kg");
        User applicant = newUser(Role.CLIENT);
        TrainerApplication app = new TrainerApplication();
        app.setUser(applicant);
        app.setSpecialization("Йога");
        app.setExperienceYears(3);
        app.setAbout("Преподаю йогу уже три года, провожу групповые занятия.");
        app.setDocumentPath(UUID.randomUUID() + ".pdf");
        app.setDocumentName("diploma.pdf");
        app.setStatus(ApplicationStatus.PENDING);
        applications.save(app);

        userAdminService.approve(app.getId(), admin);
        assertEquals(Role.TRAINER, users.findById(applicant.getId()).orElseThrow().getRole());
        assertTrue(trainers.findByUserId(applicant.getId()).isPresent());
        assertThrows(BusinessException.class, () -> userAdminService.approve(app.getId(), admin));

        userAdminService.setBlocked(applicant.getId(), true, admin);
        assertTrue(users.findById(applicant.getId()).orElseThrow().isBlocked());
        userAdminService.setBlocked(applicant.getId(), false, admin);
        assertFalse(users.findById(applicant.getId()).orElseThrow().isBlocked());
        assertThrows(BusinessException.class, () -> userAdminService.setBlocked(admin.getId(), true, admin));
    }
}
