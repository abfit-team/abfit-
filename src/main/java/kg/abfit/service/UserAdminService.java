package kg.abfit.service;

import kg.abfit.domain.*;
import jakarta.persistence.criteria.Predicate;
import kg.abfit.repo.TrainerApplicationRepository;
import kg.abfit.repo.TrainerProfileRepository;
import kg.abfit.repo.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Администратор: пользователи (блокировка) и заявки тренеров. Все действия пишутся в журнал. */
@Service
public class UserAdminService {

    private final UserRepository users;
    private final TrainerApplicationRepository applications;
    private final TrainerProfileRepository profiles;
    private final FileStorageService files;
    private final AuditService audit;
    private final NotificationService notifications;

    public UserAdminService(UserRepository users, TrainerApplicationRepository applications,
                            TrainerProfileRepository profiles, FileStorageService files, AuditService audit,
                            NotificationService notifications) {
        this.notifications = notifications;
        this.users = users;
        this.applications = applications;
        this.profiles = profiles;
        this.files = files;
        this.audit = audit;
    }

    // ---------- пользователи ----------

    /** Список пользователей с необязательным поиском по имени и email, постранично. */
    @Transactional(readOnly = true)
    public Page<User> search(String query, int page, int size) {
        return search(query, null, null, page, size);
    }

    /**
     * Таблица пользователей: поиск по имени, email и телефону, фильтры по роли и по состоянию
     * ({@code ACTIVE} — активные, {@code BLOCKED} — заблокированные; иное значение — все), постранично.
     */
    @Transactional(readOnly = true)
    public Page<User> search(String query, Role role, String state, int page, int size) {
        String pattern = Filters.like(query);
        Specification<User> spec = (root, cq, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (pattern != null) {
                ps.add(cb.or(cb.like(cb.lower(root.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(root.get("phone"), pattern)));
            }
            if (role != null) {
                ps.add(cb.equal(root.get("role"), role));
            }
            if ("BLOCKED".equals(state)) {
                ps.add(cb.isTrue(root.get("blocked")));
            } else if ("ACTIVE".equals(state)) {
                ps.add(cb.isFalse(root.get("blocked")));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
        PageRequest pageable = PageRequest.of(Math.max(page, 0), size, Sort.by("id").ascending());
        return users.findAll(spec, pageable);
    }

    /**
     * Смена роли администратором (ТЗ 4.4). Роль «тренер» выдаётся только через одобрение заявки (нужен профиль,
     * публичная страница и документы), а у тренера роль не меняется: у него есть расписание, запросы и отзывы.
     * Свою роль менять нельзя. Новая роль применяется сразу — при следующем запросе пользователя.
     */
    @Transactional
    public void changeRole(Long userId, Role role, AppUserDetails actor) {
        if (actor.getId().equals(userId)) {
            throw new BusinessException("admin.users.error.selfRole");
        }
        if (role != Role.CLIENT && role != Role.ADMIN) {
            throw new BusinessException("admin.users.error.roleTrainer");
        }
        User u = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (u.getRole() == role) {
            return;
        }
        if (u.getRole() == Role.TRAINER) {
            throw new BusinessException("admin.users.error.fromTrainer");
        }
        Role before = u.getRole();
        u.setRole(role);
        audit.log(actor, "USER_ROLE_CHANGE", u.getEmail() + ": " + before + " → " + role);
        notifications.send(u, "ACCOUNT", "/account", "notif.account.roleChanged",
                role == Role.ADMIN ? "администратор" : "клиент");
    }

    @Transactional
    public void setBlocked(Long userId, boolean blocked, AppUserDetails actor) {
        if (actor.getId().equals(userId)) {
            throw new BusinessException("admin.users.error.self");
        }
        User u = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (u.isBlocked() == blocked) {
            return;
        }
        u.setBlocked(blocked);
        audit.log(actor, blocked ? "USER_BLOCK" : "USER_UNBLOCK", u.getEmail());
    }

    // ---------- заявки тренеров ----------

    @Transactional(readOnly = true)
    public List<TrainerApplication> allApplications() {
        return applications.findAllByOrderByCreatedAtDesc();
    }

    /** Заявки тренеров постранично, сначала новые (ТЗ 5.2). */
    @Transactional(readOnly = true)
    public Page<TrainerApplication> applicationsPage(int page, int size) {
        return applications.findAllByOrderByCreatedAtDesc(PageRequest.of(Math.max(page, 0), size));
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return applications.countByStatus(ApplicationStatus.PENDING);
    }

    /** Одобрение: создаётся публичный профиль тренера, роль пользователя меняется на «тренер». */
    @Transactional
    public void approve(Long applicationId, AppUserDetails actor) {
        TrainerApplication app = pendingApplication(applicationId);
        User user = app.getUser();
        if (profiles.findByUserId(user.getId()).isEmpty()) {
            TrainerProfile p = new TrainerProfile();
            p.setUser(user);
            p.setSpecialization(app.getSpecialization());
            p.setExperienceYears(app.getExperienceYears());
            p.setAbout(app.getAbout());
            profiles.save(p);
        }
        user.setRole(Role.TRAINER);
        app.setStatus(ApplicationStatus.APPROVED);
        app.setRejectReason(null);
        audit.log(actor, "TRAINER_APPROVE", user.getEmail());
        notifications.send(user, "ACCOUNT", "/trainer", "notif.trainer.approved");
    }

    /** Отклонение с обязательной причиной (она показывается пользователю в кабинете). */
    @Transactional
    public void reject(Long applicationId, String reason, AppUserDetails actor) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("admin.applications.error.reason");
        }
        TrainerApplication app = pendingApplication(applicationId);
        String trimmed = reason.trim();
        app.setRejectReason(trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed);
        app.setStatus(ApplicationStatus.REJECTED);
        audit.log(actor, "TRAINER_REJECT", app.getUser().getEmail());
        notifications.send(app.getUser(), "ACCOUNT", "/account", "notif.trainer.rejected", app.getRejectReason());
    }

    /** Документ заявки — только для администратора (по HTTP каталог загрузок не раздаётся). */
    @Transactional(readOnly = true)
    public TrainerApplication application(Long id) {
        return applications.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public Path documentPath(TrainerApplication app) {
        return files.resolveStored(app.getDocumentPath());
    }

    private TrainerApplication pendingApplication(Long id) {
        TrainerApplication app = applications.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (app.getStatus() != ApplicationStatus.PENDING) {
            throw new BusinessException("admin.applications.error.processed");
        }
        return app;
    }
}
