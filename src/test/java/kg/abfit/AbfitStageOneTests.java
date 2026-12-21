package kg.abfit;

import kg.abfit.domain.ApplicationStatus;
import kg.abfit.domain.Role;
import kg.abfit.domain.User;
import kg.abfit.repo.TrainerApplicationRepository;
import kg.abfit.repo.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Проверки этапа 20%: публичный каталог и расписание, регистрация, вход, ограничения гостя. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AbfitStageOneTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired TrainerApplicationRepository applications;

    // ---------- Торобаева Б.Т.: гость смотрит каталог и расписание ----------

    @Test
    void guestSeesPublicPages() throws Exception {
        for (String url : new String[]{"/", "/trainings", "/trainers", "/halls", "/prices", "/schedule", "/login", "/register"}) {
            mvc.perform(get(url)).andExpect(status().isOk());
        }
    }

    @Test
    void trainerProfileIsPublicButContactsAreHidden() throws Exception {
        String list = mvc.perform(get("/trainers")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(list.contains("trainer1@abfit.kg"), "email тренера не должен попадать на страницу");
        assertFalse(list.contains("+996 555 100 001"), "телефон тренера не должен попадать на страницу");

        Long trainerId = null;
        var m = java.util.regex.Pattern.compile("/trainers/(\\d+)").matcher(list);
        if (m.find()) trainerId = Long.valueOf(m.group(1));
        assertNotNull(trainerId);
        String page = mvc.perform(get("/trainers/" + trainerId)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(page.contains("@abfit.kg"));
    }

    @Test
    void unknownTrainerGives404() throws Exception {
        mvc.perform(get("/trainers/999999")).andExpect(status().isNotFound());
    }

    @Test
    void scheduleShowsFreeSeatsAndSupportsFilters() throws Exception {
        String html = mvc.perform(get("/schedule")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(html.contains("Свободно") || html.contains("Мест нет"));

        mvc.perform(get("/schedule").param("level", "BEGINNER").param("type", "1").param("trainer", "1")
                        .param("date", "2999-01-01"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("не найдено")));

        // некорректные значения фильтров не ломают страницу
        mvc.perform(get("/schedule").param("date", "abc").param("type", "x").param("level", "???").param("page", "-5"))
                .andExpect(status().isOk());
    }

    // ---------- Болотбекова А.Р.: регистрация, вход, заявка тренера, ограничения гостя ----------

    @Test
    void guestCannotBookBuyChatOrOpenAccount() throws Exception {
        mvc.perform(post("/schedule/1/book").with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
        mvc.perform(post("/prices/1/buy").with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
        mvc.perform(get("/chat")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/reviews")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/account")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/admin/users")).andExpect(status().is3xxRedirection());
    }

    @Test
    void postWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/register").param("email", "x@y.kg")).andExpect(status().isForbidden());
    }

    @Test
    void clientRegistrationStoresHashedPassword() throws Exception {
        mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Тест Клиент").param("email", "Test.Client@Example.com")
                        .param("phone", "+996 555 123 456")
                        .param("password", "Secret123").param("confirmPassword", "Secret123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        User u = users.findByEmailIgnoreCase("test.client@example.com").orElseThrow();
        assertEquals(Role.CLIENT, u.getRole());
        assertNotEquals("Secret123", u.getPasswordHash());
        assertTrue(u.getPasswordHash().startsWith("$2"), "ожидается BCrypt-хэш");
        assertTrue(applications.findFirstByUserIdOrderByCreatedAtDesc(u.getId()).isEmpty());
    }

    @Test
    void registrationValidatesInput() throws Exception {
        // слабый пароль, разные пароли, неверный email
        mvc.perform(post("/register").with(csrf())
                        .param("fullName", "A").param("email", "not-an-email").param("phone", "123")
                        .param("password", "short").param("confirmPassword", "other"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "email", "phone", "password"));

        // уникальность email
        mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Дубль").param("email", "client@abfit.kg")
                        .param("phone", "+996 555 123 456")
                        .param("password", "Secret123").param("confirmPassword", "Secret123"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrorCode("form", "email", "email.taken"));
    }

    @Test
    void trainerRegistrationCreatesPendingApplicationAndKeepsClientRole() throws Exception {
        MockMultipartFile doc = new MockMultipartFile("document", "diploma.pdf", "application/pdf",
                "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/register").file(doc).with(csrf())
                        .param("fullName", "Новый Тренер").param("email", "new.trainer@example.com")
                        .param("phone", "+996 700 111 222")
                        .param("password", "Secret123").param("confirmPassword", "Secret123")
                        .param("trainer", "true")
                        .param("specialization", "Йога").param("experienceYears", "4")
                        .param("about", "Провожу занятия йогой для начинающих уже четыре года."))
                .andExpect(status().is3xxRedirection());

        User u = users.findByEmailIgnoreCase("new.trainer@example.com").orElseThrow();
        assertEquals(Role.CLIENT, u.getRole(), "до одобрения пользователь — клиент");
        var app = applications.findFirstByUserIdOrderByCreatedAtDesc(u.getId()).orElseThrow();
        assertEquals(ApplicationStatus.PENDING, app.getStatus());
        assertTrue(app.getDocumentPath().endsWith(".pdf"));
    }

    @Test
    void trainerApplicationRequiresDocumentOfAllowedType() throws Exception {
        // без документа
        mvc.perform(multipart("/register").with(csrf())
                        .param("fullName", "Без Документа").param("email", "nodoc@example.com")
                        .param("phone", "+996 700 111 223")
                        .param("password", "Secret123").param("confirmPassword", "Secret123")
                        .param("trainer", "true")
                        .param("specialization", "Йога").param("experienceYears", "4")
                        .param("about", "Провожу занятия йогой для начинающих уже четыре года."))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrorCode("form", "document", "trainer.document.required"));

        // файл с расширением .pdf, но другим содержимым
        MockMultipartFile fake = new MockMultipartFile("document", "virus.pdf", "application/pdf",
                "MZ not a pdf".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/register").file(fake).with(csrf())
                        .param("fullName", "Фейк").param("email", "fake@example.com")
                        .param("phone", "+996 700 111 224")
                        .param("password", "Secret123").param("confirmPassword", "Secret123")
                        .param("trainer", "true")
                        .param("specialization", "Йога").param("experienceYears", "4")
                        .param("about", "Провожу занятия йогой для начинающих уже четыре года."))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrorCode("form", "document", "trainer.document.invalid"));
        assertTrue(users.findByEmailIgnoreCase("fake@example.com").isEmpty());
    }

    @Test
    void loginWorksAndShowsAccount() throws Exception {
        mvc.perform(formLogin("/login").user("email", "client@abfit.kg").password("password", "Abfit2026"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/account"));
        mvc.perform(formLogin("/login").user("email", "client@abfit.kg").password("password", "wrong"))
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void fiveWrongPasswordsLockLoginEvenForCorrectPassword() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(formLogin("/login").user("email", "demo05@abfit.kg").password("password", "wrong" + i))
                    .andExpect(redirectedUrl("/login?error"));
        }
        // шестая попытка с верным паролем — вход заблокирован на 15 минут
        mvc.perform(formLogin("/login").user("email", "demo05@abfit.kg").password("password", "Abfit2026"))
                .andExpect(redirectedUrl("/login?locked"));
        assertNotNull(users.findByEmailIgnoreCase("demo05@abfit.kg").orElseThrow().getLockUntil());
    }

    @Test
    void blockedUserCannotLogin() throws Exception {
        User u = users.findByEmailIgnoreCase("demo07@abfit.kg").orElseThrow();
        u.setBlocked(true);
        users.save(u);
        try {
            mvc.perform(formLogin("/login").user("email", "demo07@abfit.kg").password("password", "Abfit2026"))
                    .andExpect(redirectedUrl("/login?blocked"));
        } finally {
            u.setBlocked(false);
            users.save(u);
        }
    }
}
