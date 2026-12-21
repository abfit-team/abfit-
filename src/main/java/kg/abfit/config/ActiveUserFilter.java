package kg.abfit.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import kg.abfit.domain.User;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.AppUserDetails;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Проверка уже вошедшего пользователя на каждом запросе (ТЗ 4.2, 7.1: заблокированный пользователь не может
 * пользоваться системой). Данные для Spring Security снимаются один раз при входе, поэтому без этого фильтра
 * администратор заблокировал бы пользователя, а тот продолжил бы работать до конца сессии.
 * <ul>
 *   <li>пользователь заблокирован или удалён — сессия завершается, его перенаправляют на страницу входа;</li>
 *   <li>роль изменилась (администратор сменил роль, одобрена заявка тренера) — новая роль применяется сразу,
 *       без повторного входа.</li>
 * </ul>
 * Фильтр создаётся в {@link SecurityConfig} и не является отдельным бином, чтобы Spring Boot не зарегистрировал
 * его в контейнере второй раз.
 */
public class ActiveUserFilter extends OncePerRequestFilter {

    private final UserRepository users;
    private final SecurityContextRepository contextRepository = new HttpSessionSecurityContextRepository();

    public ActiveUserFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AppUserDetails principal) {
            Optional<User> fresh = users.findById(principal.getId());
            if (fresh.isEmpty() || fresh.get().isBlocked()) {
                boolean blocked = fresh.isPresent();
                SecurityContextHolder.clearContext();
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                response.sendRedirect(request.getContextPath() + (blocked ? "/login?blocked" : "/login"));
                return;
            }
            User u = fresh.get();
            if (u.getRole() != principal.getRole()) {
                AppUserDetails updated = new AppUserDetails(u);
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        updated, auth.getCredentials(), updated.getAuthorities()));
                SecurityContextHolder.setContext(context);
                contextRepository.saveContext(context, request, response);
            }
        }
        chain.doFilter(request, response);
    }
}
