package kg.abfit.service;

import kg.abfit.domain.Role;
import kg.abfit.domain.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Данные пользователя для Spring Security. */
public class AppUserDetails implements UserDetails {

    private final Long id;
    private final String fullName;
    private final String email;
    private final String passwordHash;
    private final Role role;
    private final boolean blocked;
    private final Instant lockUntil;

    public AppUserDetails(User u) {
        this.id = u.getId();
        this.fullName = u.getFullName();
        this.email = u.getEmail();
        this.passwordHash = u.getPasswordHash();
        this.role = u.getRole();
        this.blocked = u.isBlocked();
        this.lockUntil = u.getLockUntil();
    }

    public Long getId() { return id; }
    public String getFullName() { return fullName; }
    public Role getRole() { return role; }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override public String getPassword() { return passwordHash; }
    @Override public String getUsername() { return email; }

    /** Вход временно заблокирован после серии неверных паролей. */
    @Override public boolean isAccountNonLocked() {
        return lockUntil == null || !lockUntil.isAfter(Instant.now());
    }

    /** Заблокированный администратором пользователь войти не может. */
    @Override public boolean isEnabled() { return !blocked; }
}
