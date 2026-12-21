package kg.abfit.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import kg.abfit.repo.UserRepository;

/**
 * Права доступа проверяются на сервере для каждой страницы и действия (ТЗ 7.1).
 * Гость видит только публичный каталог, расписание, регистрацию и вход.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, UserRepository users) throws Exception {
        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET,
                        "/", "/trainings", "/trainers", "/trainers/*", "/trainers/*/photo", "/halls", "/prices", "/schedule").permitAll()
                .requestMatchers("/login", "/register", "/forgot-password", "/reset-password", "/error", "/css/**", "/js/**", "/img/**", "/favicon.ico").permitAll()
                // уведомление платёжной системы приходит без входа в систему, его защищает подпись (PaymentSignature)
                .requestMatchers(HttpMethod.POST, "/payments/callback").permitAll()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                .requestMatchers("/trainer/**").hasRole("TRAINER")
                // запись на занятие, покупка и оплата абонемента, «Моё расписание», абонементы, платежи
                // и заявка тренера — функции клиента
                .requestMatchers("/prices/*/buy", "/schedule/*/book", "/account/schedule", "/account/memberships",
                        "/account/payments", "/payments/*", "/sandbox-pay/*",
                        "/account/trainer-application").hasRole("CLIENT")
                // этап 60%: запрос персональной тренировки, «Мои персональные», цель тренировок, «Написать тренеру»
                .requestMatchers("/trainers/*/request", "/account/personal", "/account/personal/**", "/account/goal",
                        "/chat/start/*").hasRole("CLIENT")
                // этап 80%: запрос индивидуального абонемента — функция клиента
                .requestMatchers("/account/custom-membership", "/account/custom-membership/**").hasRole("CLIENT")
                // этап 80%: отзыв и оценка тренеру — функция клиента (кабинет тренера и админ-панель закрыты правилами выше)
                .requestMatchers("/account/reviews").hasRole("CLIENT")
                // чат — только клиенту и тренеру; администратор переписку без жалобы не читает (ТЗ 7.4)
                .requestMatchers("/chat", "/chat/**").hasAnyRole("CLIENT", "TRAINER")
                // запись, покупка, чат, отзывы и всё остальное — только после входа
                .anyRequest().authenticated())
            // этап 100%: заблокированный или сменивший роль пользователь проверяется на каждом запросе
            .addFilterBefore(new ActiveUserFilter(users), AuthorizationFilter.class)
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("email")
                .passwordParameter("password")
                .defaultSuccessUrl("/account")
                .failureHandler((request, response, exception) -> {
                    String reason = exception instanceof LockedException ? "locked"
                            : exception instanceof DisabledException ? "blocked" : "error";
                    response.sendRedirect(request.getContextPath() + "/login?" + reason);
                }))
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/?logout")
                .deleteCookies("JSESSIONID"));
        // CSRF включён по умолчанию; Thymeleaf добавляет токен во все формы с th:action.
        // Исключение — только server-to-server уведомление платёжной системы: у провайдера нет нашего токена.
        http.csrf(csrf -> csrf.ignoringRequestMatchers("/payments/callback"));
        return http.build();
    }
}
