package kg.abfit.service;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import kg.abfit.domain.ChatMessage;
import kg.abfit.domain.ComplaintStatus;
import kg.abfit.domain.Conversation;
import kg.abfit.domain.MessageComplaint;
import kg.abfit.domain.User;
import kg.abfit.repo.ChatMessageRepository;
import kg.abfit.repo.MessageComplaintRepository;
import kg.abfit.service.Views.ComplaintDialog;
import kg.abfit.service.Views.ComplaintView;
import kg.abfit.service.Views.DialogMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Модерация жалоб на сообщения чата (ТЗ 4.4, 7.4), этап 80%.
 * Переписки без жалобы администратор не читает: диалог открывается только по конкретной жалобе,
 * и каждое открытие пишется в журнал действий (CHAT_OPEN_BY_ADMIN).
 */
@Service
public class ComplaintService {

    /** Сколько последних сообщений диалога показывается администратору. */
    public static final int DIALOG_LIMIT = 100;

    private final MessageComplaintRepository complaints;
    private final ChatMessageRepository messages;
    private final NotificationService notifications;
    private final AuditService audit;
    private final ZoneId clubZone;

    public ComplaintService(MessageComplaintRepository complaints, ChatMessageRepository messages,
                            NotificationService notifications, AuditService audit,
                            @Value("${app.club-zone}") String clubZone) {
        this.complaints = complaints;
        this.messages = messages;
        this.notifications = notifications;
        this.audit = audit;
        this.clubZone = ZoneId.of(clubZone);
    }

    /** Жалобы в статусе (null — все): ожидающие — сначала старые, остальные — сначала новые. */
    @Transactional(readOnly = true)
    public Page<ComplaintView> list(ComplaintStatus status, int page, int size) {
        return list(status, null, page, size);
    }

    /**
     * Таблица жалоб с поиском по имени заявителя, имени автора сообщения и причине (текст переписки не ищется:
     * администратор не читает переписки без необходимости, ТЗ 7.4) и фильтром по статусу.
     */
    @Transactional(readOnly = true)
    public Page<ComplaintView> list(ComplaintStatus status, String query, int page, int size) {
        String pattern = Filters.like(query);
        Specification<MessageComplaint> spec = (root, cq, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (status != null) {
                ps.add(cb.equal(root.get("status"), status));
            }
            if (pattern != null) {
                Join<MessageComplaint, User> reporter = root.join("reporter", JoinType.LEFT);
                Join<MessageComplaint, ChatMessage> message = root.join("message", JoinType.LEFT);
                Join<ChatMessage, User> author = message.join("sender", JoinType.LEFT);
                ps.add(cb.or(cb.like(cb.lower(reporter.get("fullName")), pattern),
                        cb.like(cb.lower(author.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("reason")), pattern)));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
        Sort sort = status == ComplaintStatus.PENDING
                ? Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"))
                : Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        return complaints.findAll(spec, PageRequest.of(Math.max(page, 0), size, sort)).map(this::toView);
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return complaints.countByStatus(ComplaintStatus.PENDING);
    }

    /**
     * Открывает диалог по жалобе: последние сообщения, сообщение с жалобой выделено. Открытие фиксируется в журнале.
     */
    @Transactional
    public ComplaintDialog openDialog(AppUserDetails admin, Long complaintId) {
        MessageComplaint c = complaints.findById(complaintId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Conversation conv = c.getMessage().getConversation();
        audit.log(admin, "CHAT_OPEN_BY_ADMIN", "жалоба #" + c.getId() + ", диалог #" + conv.getId());
        List<ChatMessage> last = new ArrayList<>(messages.findByConversationIdOrderByCreatedAtDescIdDesc(
                conv.getId(), PageRequest.of(0, DIALOG_LIMIT)).getContent());
        Collections.reverse(last);
        List<DialogMessage> view = last.stream()
                .map(m -> new DialogMessage(m.getSender().getFullName(), m.getText(),
                        Fmt.dateTime(m.getCreatedAt(), clubZone), m.getId().equals(c.getMessage().getId())))
                .toList();
        return new ComplaintDialog(toView(c), conv.getClient().getFullName(),
                conv.getTrainer().getUser().getFullName(), view);
    }

    /**
     * Решение по жалобе: «принята» (нарушение подтверждено) или «отклонена». Обработать можно только ожидающую жалобу.
     * Заявитель получает уведомление о решении; автор сообщения при принятой жалобе — предупреждение.
     */
    @Transactional
    public void resolve(AppUserDetails admin, Long complaintId, boolean accept) {
        MessageComplaint c = complaints.findById(complaintId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (c.getStatus() != ComplaintStatus.PENDING) {
            throw new BusinessException("complaint.error.handled");
        }
        c.setStatus(accept ? ComplaintStatus.ACCEPTED : ComplaintStatus.REJECTED);
        audit.log(admin, accept ? "COMPLAINT_ACCEPT" : "COMPLAINT_REJECT", "жалоба #" + c.getId());
        notifications.send(c.getReporter(), "COMPLAINT", "/chat",
                accept ? "notif.complaint.accepted" : "notif.complaint.rejected");
        if (accept) {
            notifications.send(c.getMessage().getSender(), "COMPLAINT", "/chat", "notif.complaint.violation");
        }
    }

    private ComplaintView toView(MessageComplaint c) {
        ChatMessage m = c.getMessage();
        return new ComplaintView(c.getId(), m.getConversation().getId(), m.getText(), m.getSender().getFullName(),
                c.getReporter().getFullName(), c.getReason(), Fmt.dateTime(c.getCreatedAt(), clubZone), c.getStatus());
    }
}
