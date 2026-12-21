package kg.abfit;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.*;
import kg.abfit.service.Views.NotificationView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Проверки этапа 100%: заблокированный пользователь, просмотр уведомлений, таблицы админа с фильтрами, отчёты,
 * смена ролей, восстановление пароля, срок хранения журнала.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageFiveTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired AuditLogRepository auditLogs;
    @Autowired NotificationRepository notificationRepo;
    @Autowired NotificationService notifications;
    @Autowired UserAdminService userAdmin;
    @Autowired ReportService reports;
    @Autowired AdminPaymentService adminPayments;
    @Autowired PasswordResetService passwordReset;
    @Autowired AuditService audit;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;

    private User newUser(Role role, String name) {
        User u = new User();
        String id = UUID.randomUUID().toString().substring(0, 8);
        u.setFullName(name);
        u.setEmail(id + "@test.kg");
        u.setPhone("+996 555 " + id.substring(0, 3) + " 000");
        u.setPasswordHash(encoder.encode("Start2026a"));
        u.setRole(role);
        return users.save(u);
    }

    private User admin() {
        return users.findByEmailIgnoreCase("admin@abfit.kg").orElseThrow();
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---------- заблокированный пользователь ----------

    /** Сессия уже вошедшего пользователя: после блокировки следующий запрос отправляет его на страницу входа. */
    @Test
    void blockedUserIsLoggedOutOnNextRequest() throws Exception {
        User client = newUser(Role.CLIENT, "Клиент Блок");
        AppUserDetails principal = new AppUserDetails(client);
        MockHttpSession session = new MockHttpSession();
        SecurityContextImpl context = new SecurityContextImpl(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        mvc.perform(get("/account").session(session)).andExpect(status().isOk());

        client.setBlocked(true);
        users.save(client);
        mvc.perform(get("/account").session(session)).andExpect(redirectedUrl("/login?blocked"));
        assertTrue(session.isInvalid());

        client.setBlocked(false);
        users.save(client);
    }

    /** Роль, изменённая администратором, применяется сразу, без повторного входа. */
    @Test
    void roleChangeAppliesImmediately() throws Exception {
        User client = newUser(Role.CLIENT, "Клиент Роль");
        AppUserDetails principal = new AppUserDetails(client);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities())));
        mvc.perform(get("/admin").session(session)).andExpect(status().isForbidden());

        userAdmin.changeRole(client.getId(), Role.ADMIN, new AppUserDetails(admin()));
        mvc.perform(get("/admin").session(session)).andExpect(status().isOk());
        assertTrue(auditLogs.findAll().stream().anyMatch(l -> "USER_ROLE_CHANGE".equals(l.getActionCode())));
    }

    @Test
    void roleChangeRules() {
        AppUserDetails me = new AppUserDetails(admin());
        User trainerUser = newUser(Role.TRAINER, "Тренер");
        User client = newUser(Role.CLIENT, "Клиент");
        assertEquals("admin.users.error.selfRole",
                assertThrows(BusinessException.class, () -> userAdmin.changeRole(me.getId(), Role.CLIENT, me)).getKey());
        assertEquals("admin.users.error.roleTrainer",
                assertThrows(BusinessException.class, () -> userAdmin.changeRole(client.getId(), Role.TRAINER, me)).getKey());
        assertEquals("admin.users.error.fromTrainer",
                assertThrows(BusinessException.class, () -> userAdmin.changeRole(trainerUser.getId(), Role.CLIENT, me)).getKey());
    }

    // ---------- уведомления ----------

    @Test
    void notificationsFilterAndOpen() throws Exception {
        User client = newUser(Role.CLIENT, "Клиент Уведомления");
        notifications.send(client, "PAYMENT", "/account/payments", "notif.membership.paid", "Пакет", "3 150");
        notifications.send(client, "REMINDER", "/account/schedule", "notif.expiry", "Абонемент", "01.01.2030 10:00");
        Long reminderId = notificationRepo.findByUserIdOrderByCreatedAtDescIdDesc(client.getId(), PageRequest.of(0, 10))
                .getContent().stream().filter(n -> n.getKind().equals("REMINDER")).findFirst().orElseThrow().getId();

        Views.NotificationPage all = notifications.page(client.getId(), "", false, 0, 20);
        assertEquals(2, all.total());
        assertEquals(2, all.kinds().size());
        assertEquals(1, notifications.list(client.getId(), "PAYMENT", false, 0, 20).getTotalElements());

        String link = notifications.open(client.getId(), reminderId);
        assertEquals("/account/schedule", link);
        assertEquals(1, notifications.unread(client.getId()));
        assertEquals(0, notifications.list(client.getId(), "", true, 0, 20).stream()
                .filter(NotificationView::read).count());

        // чужое уведомление открыть нельзя
        User stranger = newUser(Role.CLIENT, "Чужой");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> notifications.open(stranger.getId(), reminderId));

        String page = body(mvc.perform(get("/notifications?filter=unread").with(user(new AppUserDetails(client))))
                .andExpect(status().isOk()).andReturn());
        assertTrue(page.contains("Оплата подтверждена"));
        assertFalse(page.contains("01.01.2030 10:00"));
    }

    @Test
    void openRedirectOnlyInsideSite() {
        User client = newUser(Role.CLIENT, "Клиент Ссылка");
        notifications.send(client, "ACCOUNT", "//evil.example", "notif.expiry", "A", "B");
        Long id = notificationRepo.findByUserIdOrderByCreatedAtDescIdDesc(client.getId(), PageRequest.of(0, 1))
                .getContent().get(0).getId();
        assertEquals("/notifications", notifications.open(client.getId(), id));
    }

    @Test
    void chatNotificationIsOnePerDialogUntilRead() {
        User client = newUser(Role.CLIENT, "Клиент Чат");
        User trainer = newUser(Role.TRAINER, "Тренер Чат");
        notifications.sendChat(trainer, "/chat/777", client.getFullName());
        notifications.sendChat(trainer, "/chat/777", client.getFullName());
        assertEquals(1, notifications.unread(trainer.getId()));
        notifications.markLinkRead(trainer.getId(), "/chat/777");
        notifications.sendChat(trainer, "/chat/777", client.getFullName());
        assertEquals(1, notifications.unread(trainer.getId()));
        assertEquals(2, notificationRepo.countByUserId(trainer.getId()));
    }

    // ---------- таблицы админа ----------

    @Test
    void adminTablesAndReportsPagesWork() throws Exception {
        var admin = user(new AppUserDetails(admin()));
        for (String url : new String[]{"/admin/users?q=admin&role=ADMIN&state=ACTIVE", "/admin/payments",
                "/admin/payments?status=PAID&kind=PERSONAL&from=2026-01-01&to=2026-12-31&manual=1&q=x",
                "/admin/reviews?q=a&rating=5", "/admin/complaints?q=a", "/admin/sessions?status=SCHEDULED&from=2026-01-01",
                "/admin/sessions?period=past", "/admin/reports", "/admin/reports?from=2026-11-01&to=2026-11-30",
                "/admin/reports?from=bad&to=bad"}) {
            mvc.perform(get(url).with(admin)).andExpect(status().isOk());
        }
        // не администратору таблицы и отчёты недоступны
        User client = newUser(Role.CLIENT, "Клиент");
        mvc.perform(get("/admin/reports").with(user(new AppUserDetails(client)))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/payments").with(user(new AppUserDetails(client)))).andExpect(status().isForbidden());
    }

    @Test
    void userSearchFiltersByRoleAndState() {
        User blocked = newUser(Role.CLIENT, "Фильтруемый Заблокированный");
        blocked.setBlocked(true);
        users.save(blocked);
        var found = userAdmin.search("фильтруемый", Role.CLIENT, "BLOCKED", 0, 10);
        assertTrue(found.getContent().stream().anyMatch(u -> u.getId().equals(blocked.getId())));
        assertTrue(userAdmin.search("фильтруемый", Role.ADMIN, "BLOCKED", 0, 10).isEmpty());
        assertTrue(userAdmin.search("фильтруемый", Role.CLIENT, "ACTIVE", 0, 10).isEmpty());
    }

    @Test
    void reportsAreConsistent() {
        LocalDate today = reports.defaultTo();
        ReportService.Report r = reports.build(today.minusDays(400), today);
        assertTrue(r.clamped());
        assertEquals(r.income().paid().subtract(r.income().refunded()), r.income().net());
        assertEquals(r.attendance().group().total() + r.attendance().personal().total(), r.attendance().all().total());
        // перепутанные даты меняются местами
        ReportService.Report swapped = reports.build(today, today.minusDays(3));
        assertEquals(today.minusDays(3), swapped.from());
        assertNotNull(adminPayments.search(null, null, "", null, null, false, 0, 10));
    }

    // ---------- повышение цены абонемента ----------

    @Autowired MembershipTypeRepository membershipTypes;
    @Autowired UserMembershipRepository purchases;
    @Autowired AdminMembershipService adminMemberships;

    @Test
    void priceIncreaseNotifiesOnlyHoldersOfActiveMembership() {
        MembershipType type = new MembershipType();
        type.setName("Тест цена " + UUID.randomUUID().toString().substring(0, 6));
        type.setKind(MembershipKind.UNLIMITED);
        type.setDurationMonths(1);
        type.setPrice(new java.math.BigDecimal("500"));
        type.setActive(true);
        type = membershipTypes.save(type);

        User holder = newUser(Role.CLIENT, "Держатель");
        User expired = newUser(Role.CLIENT, "Просрочен");
        User other = newUser(Role.CLIENT, "Посторонний");
        purchase(holder, type, Instant.now().plus(java.time.Duration.ofDays(10)));
        purchase(expired, type, Instant.now().minus(java.time.Duration.ofDays(1)));

        kg.abfit.web.forms.MembershipTypeForm form = new kg.abfit.web.forms.MembershipTypeForm();
        form.setId(type.getId());
        form.setName(type.getName());
        form.setKind(MembershipKind.UNLIMITED);
        form.setDurationMonths(1);
        form.setSortOrder(0);
        form.setActive(true);

        // цена снижена — уведомлений нет
        form.setPrice(new java.math.BigDecimal("400"));
        adminMemberships.saveType(form, new AppUserDetails(admin()));
        assertEquals(0, notificationRepo.countByUserId(holder.getId()));

        // цена повышена — уведомление получает только клиент с действующим абонементом
        form.setPrice(new java.math.BigDecimal("700"));
        adminMemberships.saveType(form, new AppUserDetails(admin()));
        assertEquals(1, notificationRepo.countByUserId(holder.getId()));
        assertEquals(0, notificationRepo.countByUserId(expired.getId()));
        assertEquals(0, notificationRepo.countByUserId(other.getId()));
        assertEquals(new java.math.BigDecimal("400"), purchases.findByClientIdOrderByActivatedAtDesc(holder.getId())
                .get(0).getPricePaid());
        String text = notificationRepo.findByUserIdOrderByCreatedAtDescIdDesc(holder.getId(), PageRequest.of(0, 1))
                .getContent().get(0).getText();
        assertTrue(text.contains("400") && text.contains("700"));
    }

    private void purchase(User client, MembershipType type, Instant expiresAt) {
        UserMembership m = new UserMembership();
        m.setClient(client);
        m.setType(type);
        m.setName(type.getName());
        m.setKind(type.getKind());
        m.setActivatedAt(Instant.now().minus(java.time.Duration.ofDays(5)));
        m.setExpiresAt(expiresAt);
        m.setBasePrice(new java.math.BigDecimal("400"));
        m.setPricePaid(new java.math.BigDecimal("400"));
        purchases.save(m);
    }

    // ---------- восстановление пароля ----------

    @Test
    void passwordResetFlow() {
        User u = newUser(Role.CLIENT, "Клиент Пароль");
        u.setFailedAttempts(3);
        users.save(u);
        String link = passwordReset.request(u.getEmail().toUpperCase()).orElseThrow();
        String token = link.substring(link.indexOf("token=") + 6);
        assertTrue(passwordReset.isValid(token));

        assertEquals("password.mismatch", assertThrows(BusinessException.class,
                () -> passwordReset.reset(token, "Newpass2026", "other")).getKey());
        assertEquals("password.invalid", assertThrows(BusinessException.class,
                () -> passwordReset.reset(token, "short", "short")).getKey());

        passwordReset.reset(token, "Newpass2026", "Newpass2026");
        User reloaded = users.findById(u.getId()).orElseThrow();
        assertTrue(encoder.matches("Newpass2026", reloaded.getPasswordHash()));
        assertEquals(0, reloaded.getFailedAttempts());
        // ссылка одноразовая
        assertFalse(passwordReset.isValid(token));
        assertEquals("reset.error.invalid", assertThrows(BusinessException.class,
                () -> passwordReset.reset(token, "Another2026", "Another2026")).getKey());
    }

    @Test
    void passwordResetDoesNotRevealOrServeBlockedUsers() throws Exception {
        assertTrue(passwordReset.request("nobody-" + UUID.randomUUID() + "@test.kg").isEmpty());
        User blocked = newUser(Role.CLIENT, "Заблокированный");
        blocked.setBlocked(true);
        users.save(blocked);
        assertTrue(passwordReset.request(blocked.getEmail()).isEmpty());
        // ответ страницы одинаков для любого адреса
        mvc.perform(post("/forgot-password").param("email", "nobody@test.kg").with(csrf()))
                .andExpect(redirectedUrl("/forgot-password"));
        mvc.perform(get("/reset-password?token=wrong")).andExpect(status().isOk());
        assertFalse(passwordReset.isValid("wrong"));
    }

    @Test
    void secondResetRequestWithinTwoMinutesIsIgnored() {
        User u = newUser(Role.CLIENT, "Клиент Повтор");
        assertTrue(passwordReset.request(u.getEmail()).isPresent());
        assertTrue(passwordReset.request(u.getEmail()).isEmpty());
    }

    // ---------- журнал ----------

    @Test
    void loginIsAuditedAndOldLogsArePurged() throws Exception {
        User u = newUser(Role.CLIENT, "Клиент Вход");
        mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders
                .formLogin("/login").user("email", u.getEmail()).password("password", "Start2026a"))
                .andExpect(redirectedUrl("/account"));
        mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders
                .formLogin("/login").user("email", u.getEmail()).password("password", "wrong"))
                .andExpect(redirectedUrl("/login?error"));
        var logs = auditLogs.findAll();
        assertTrue(logs.stream().anyMatch(l -> "LOGIN".equals(l.getActionCode()) && u.getEmail().equals(l.getDetails())));
        assertTrue(logs.stream().anyMatch(l -> "LOGIN_FAILED".equals(l.getActionCode())
                && l.getDetails().startsWith(u.getEmail())));

        // очистка журнала не трогает свежие записи
        int before = auditLogs.findAll().size();
        audit.purgeOld();
        assertEquals(before, auditLogs.findAll().size());
    }

    // ---------- фото тренера ----------

    @Autowired TrainerProfileRepository trainerProfiles;
    @Autowired TrainerService trainerService;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    @Test
    void trainerPhotoUploadValidationAndPublicAccess() throws Exception {
        User u = newUser(Role.TRAINER, "Тренер Фото");
        TrainerProfile p = new TrainerProfile();
        p.setUser(u);
        p.setSpecialization("Йога");
        p.setExperienceYears(2);
        p.setAbout("О себе");
        p = trainerProfiles.save(p);
        AppUserDetails me = new AppUserDetails(u);

        // фото нет — 404
        mvc.perform(get("/trainers/" + p.getId() + "/photo")).andExpect(status().isNotFound());

        // не картинка и пустой файл отклоняются
        assertEquals("trainer.photo.error", assertThrows(BusinessException.class, () -> trainerService.changePhoto(me,
                new org.springframework.mock.web.MockMultipartFile("photo", "a.png", "image/png", "not an image".getBytes()))).getKey());
        assertEquals("trainer.photo.error", assertThrows(BusinessException.class, () -> trainerService.changePhoto(me,
                new org.springframework.mock.web.MockMultipartFile("photo", "a.png", "image/png", new byte[0]))).getKey());
        // PDF как фото не годится
        assertEquals("trainer.photo.error", assertThrows(BusinessException.class, () -> trainerService.changePhoto(me,
                new org.springframework.mock.web.MockMultipartFile("photo", "a.pdf", "application/pdf", "%PDF-1.4 x".getBytes()))).getKey());

        trainerService.changePhoto(me, new org.springframework.mock.web.MockMultipartFile("photo", "me.png", "image/png", PNG));
        // фото видно без входа, тип определён по содержимому
        mvc.perform(get("/trainers/" + p.getId() + "/photo")).andExpect(status().isOk());
        String page = body(mvc.perform(get("/trainers/" + p.getId())).andExpect(status().isOk()).andReturn());
        assertTrue(page.contains("/trainers/" + p.getId() + "/photo?v="));

        trainerService.removePhoto(me);
        mvc.perform(get("/trainers/" + p.getId() + "/photo")).andExpect(status().isNotFound());
    }
}
