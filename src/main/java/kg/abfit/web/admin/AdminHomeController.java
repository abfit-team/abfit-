package kg.abfit.web.admin;

import kg.abfit.domain.AuditLog;
import kg.abfit.domain.TrainerApplication;
import kg.abfit.domain.ComplaintStatus;
import kg.abfit.domain.Role;
import kg.abfit.repo.AuditLogRepository;
import kg.abfit.repo.MessageComplaintRepository;
import kg.abfit.repo.ClassSessionRepository;
import kg.abfit.repo.UserMembershipRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.AuditService;
import kg.abfit.service.BusinessException;
import kg.abfit.service.CustomMembershipService;
import kg.abfit.service.Filters;
import kg.abfit.service.Fmt;
import kg.abfit.service.ReviewService;
import kg.abfit.service.UserAdminService;
import kg.abfit.web.Flash;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;

/** Админ-панель: обзор, пользователи (блокировка), заявки тренеров, журнал действий. */
@Controller
@RequestMapping("/admin")
public class AdminHomeController {

    private static final int PAGE_SIZE = 15;

    private final UserAdminService admin;
    private final UserRepository users;
    private final ClassSessionRepository sessions;
    private final UserMembershipRepository purchases;
    private final AuditLogRepository auditLogs;
    private final AuditService audit;
    private final MessageComplaintRepository complaints;
    private final ReviewService reviews;
    private final CustomMembershipService custom;
    private final ZoneId clubZone;

    public AdminHomeController(UserAdminService admin, UserRepository users, ClassSessionRepository sessions,
                               UserMembershipRepository purchases, AuditLogRepository auditLogs, AuditService audit,
                               MessageComplaintRepository complaints, ReviewService reviews,
                               CustomMembershipService custom, @Value("${app.club-zone}") String clubZone) {
        this.reviews = reviews;
        this.custom = custom;
        this.admin = admin;
        this.users = users;
        this.sessions = sessions;
        this.purchases = purchases;
        this.auditLogs = auditLogs;
        this.audit = audit;
        this.complaints = complaints;
        this.clubZone = ZoneId.of(clubZone);
    }

    @GetMapping
    public String home(Model model) {
        model.addAttribute("pendingApplications", admin.pendingCount());
        model.addAttribute("usersCount", users.count());
        model.addAttribute("upcomingSessions", sessions.countByStartAtAfter(Instant.now()));
        model.addAttribute("purchasesCount", purchases.count());
        model.addAttribute("pendingComplaints", complaints.countByStatus(ComplaintStatus.PENDING));
        model.addAttribute("pendingReviews", reviews.pendingCount());
        model.addAttribute("pendingCustom", custom.pendingCount());
        return "admin/index";
    }

    // ---------- пользователи ----------

    @GetMapping("/users")
    public String users(@RequestParam(required = false, defaultValue = "") String q,
                        @RequestParam(required = false, defaultValue = "") String role,
                        @RequestParam(required = false, defaultValue = "") String state,
                        @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        Role r = Filters.enumOf(Role.class, role);
        String st = "ACTIVE".equals(state) || "BLOCKED".equals(state) ? state : "";
        model.addAttribute("users", admin.search(q, r, st, page, PAGE_SIZE));
        model.addAttribute("q", q);
        model.addAttribute("role", r == null ? "" : r.name());
        model.addAttribute("state", st);
        model.addAttribute("roles", Role.values());
        return "admin/users";
    }

    @PostMapping("/users/{id}/role")
    public String changeRole(@PathVariable Long id, @RequestParam(required = false) Role role,
                             @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            if (role == null) {
                throw new BusinessException("admin.users.error.roleTrainer");
            }
            admin.changeRole(id, role, user);
            Flash.success(ra, "flash.user.roleChanged");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/users";
    }

    @PostMapping("/users/{id}/block")
    public String block(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return setBlocked(id, true, user, ra);
    }

    @PostMapping("/users/{id}/unblock")
    public String unblock(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return setBlocked(id, false, user, ra);
    }

    private String setBlocked(Long id, boolean blocked, AppUserDetails user, RedirectAttributes ra) {
        try {
            admin.setBlocked(id, blocked, user);
            Flash.success(ra, blocked ? "flash.user.blocked" : "flash.user.unblocked");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/users";
    }

    // ---------- заявки тренеров ----------

    @GetMapping("/applications")
    public String applications(@RequestParam(required = false, defaultValue = "0") int page, Model model) {
        model.addAttribute("applications", admin.applicationsPage(page, PAGE_SIZE));
        return "admin/applications";
    }

    @PostMapping("/applications/{id}/approve")
    public String approve(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            admin.approve(id, user);
            Flash.success(ra, "flash.application.approved");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/applications";
    }

    @PostMapping("/applications/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String reason,
                         @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            admin.reject(id, reason, user);
            Flash.success(ra, "flash.application.rejected");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/admin/applications";
    }

    /** Документ заявки отдаётся только администратору, как вложение; тип определяется по сохранённому имени. */
    @GetMapping("/applications/{id}/document")
    public ResponseEntity<Resource> document(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user) {
        TrainerApplication app = admin.application(id);
        Path file;
        try {
            file = admin.documentPath(app);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String stored = app.getDocumentPath();
        MediaType type = stored.endsWith(".pdf") ? MediaType.APPLICATION_PDF
                : stored.endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG;
        audit.log(user, "APPLICATION_DOCUMENT_VIEW", "заявка #" + app.getId());
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(app.getDocumentName(), StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(file));
    }

    // ---------- журнал действий ----------

    /** Строка журнала для шаблона: время показывается во времени клуба. */
    public record AuditRow(String when, String actor, String action, String details) {}

    @GetMapping("/audit")
    public String auditLog(@RequestParam(required = false, defaultValue = "0") int page, Model model) {
        Page<AuditLog> logs = auditLogs.findAllByOrderByCreatedAtDesc(PageRequest.of(Math.max(page, 0), 30));
        model.addAttribute("logs", logs.map(l -> new AuditRow(Fmt.dateTime(l.getCreatedAt(), clubZone),
                l.getActorName() == null ? "—" : l.getActorName(), l.getActionCode(),
                l.getDetails() == null ? "" : l.getDetails())));
        return "admin/audit";
    }
}
