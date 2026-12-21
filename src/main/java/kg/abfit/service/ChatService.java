package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.Views.ChatPage;
import kg.abfit.service.Views.ConversationView;
import kg.abfit.service.Views.MessageView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.util.*;

/**
 * Чат клиента с тренером (ТЗ 4.2, 4.3): один диалог на пару «клиент — тренер», жалобы на сообщения.
 * <ul>
 *   <li>диалог создаёт клиент — при запросе персональной тренировки или кнопкой «Написать тренеру»;</li>
 *   <li>читать и писать могут только два участника; администратор переписку без жалобы не читает (ТЗ 7.4);</li>
 *   <li>заблокированный пользователь писать не может;</li>
 *   <li>пожаловаться можно на сообщение собеседника, один раз; жалоба пишется в журнал (без текста сообщения).</li>
 * </ul>
 */
@Service
public class ChatService {

    public static final int PAGE_SIZE = 50;
    private static final int PREVIEW_LENGTH = 80;
    private static final int REASON_LENGTH = 300;

    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final MessageComplaintRepository complaints;
    private final UserRepository users;
    private final TrainerProfileRepository trainers;
    private final AuditService audit;
    private final NotificationService notifications;
    private final ZoneId clubZone;

    public ChatService(ConversationRepository conversations, ChatMessageRepository messages,
                       MessageComplaintRepository complaints, UserRepository users,
                       TrainerProfileRepository trainers, AuditService audit, NotificationService notifications,
                       @Value("${app.club-zone}") String clubZone) {
        this.notifications = notifications;
        this.conversations = conversations;
        this.messages = messages;
        this.complaints = complaints;
        this.users = users;
        this.trainers = trainers;
        this.audit = audit;
        this.clubZone = ZoneId.of(clubZone);
    }

    // ---------- создание диалога ----------

    /** Диалог пары «клиент — тренер»: существующий или новый. */
    @Transactional
    public Conversation ensureConversation(User client, TrainerProfile trainer) {
        return conversations.findByClientIdAndTrainerId(client.getId(), trainer.getId()).orElseGet(() -> {
            Conversation c = new Conversation();
            c.setClient(client);
            c.setTrainer(trainer);
            return conversations.save(c);
        });
    }

    /** Кнопка «Написать тренеру»: возвращает id диалога. */
    @Transactional
    public Long startWithTrainer(AppUserDetails actor, Long trainerProfileId) {
        User client = users.findById(actor.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (client.isBlocked()) {
            throw new BusinessException("chat.error.blocked");
        }
        TrainerProfile trainer = trainers.findById(trainerProfileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (trainer.getUser().getId().equals(client.getId())) {
            throw new BusinessException("chat.error.self");
        }
        return ensureConversation(client, trainer).getId();
    }

    // ---------- список диалогов ----------

    @Transactional(readOnly = true)
    public List<ConversationView> list(AppUserDetails actor) {
        List<Conversation> mine = switch (actor.getRole()) {
            case CLIENT -> conversations.findByClientIdOrderByLastMessageAtDesc(actor.getId());
            case TRAINER -> conversations.findByTrainerUserIdOrderByLastMessageAtDesc(actor.getId());
            default -> List.of();
        };
        List<ConversationView> result = new ArrayList<>();
        for (Conversation c : mine) {
            boolean viewerIsClient = c.getClient().getId().equals(actor.getId());
            String otherName = viewerIsClient ? c.getTrainer().getUser().getFullName() : c.getClient().getFullName();
            Optional<ChatMessage> last = messages.findFirstByConversationIdOrderByCreatedAtDescIdDesc(c.getId());
            String lastText = last.map(m -> preview(m.getText())).orElse(null);
            String lastLabel = last.map(m -> Fmt.dateTime(m.getCreatedAt(), clubZone)).orElse(null);
            result.add(new ConversationView(c.getId(), otherName, CatalogService.initials(otherName),
                    subtitle(c, viewerIsClient), lastText, lastLabel, unread(c, actor.getId(), viewerIsClient)));
        }
        return result;
    }

    /** Все непрочитанные сообщения пользователя — значок в меню. */
    @Transactional(readOnly = true)
    public long unreadTotal(Long userId) {
        return messages.countUnreadForUser(userId);
    }

    // ---------- диалог ----------

    /**
     * Открывает диалог: страница 0 — самые новые сообщения. При открытии первой страницы диалог отмечается прочитанным.
     */
    @Transactional
    public ChatPage open(AppUserDetails actor, Long conversationId, int page) {
        Conversation c = participant(actor, conversationId);
        boolean viewerIsClient = c.getClient().getId().equals(actor.getId());
        int p = Math.max(page, 0);
        if (p == 0) {
            if (viewerIsClient) {
                c.setClientReadAt(Instant.now());
            } else {
                c.setTrainerReadAt(Instant.now());
            }
            // диалог открыт — уведомления о новых сообщениях в нём прочитаны
            notifications.markLinkRead(actor.getId(), "/chat/" + c.getId());
        }
        Page<ChatMessage> slice = messages.findByConversationIdOrderByCreatedAtDescIdDesc(c.getId(),
                PageRequest.of(p, PAGE_SIZE));
        List<ChatMessage> ordered = new ArrayList<>(slice.getContent());
        Collections.reverse(ordered);

        Set<Long> complained = new HashSet<>();
        if (!ordered.isEmpty()) {
            complained.addAll(complaints.findComplainedMessageIds(actor.getId(),
                    ordered.stream().map(ChatMessage::getId).toList()));
        }
        List<MessageView> views = ordered.stream()
                .map(m -> new MessageView(m.getId(), m.getSender().getId().equals(actor.getId()), m.getText(),
                        Fmt.dateTime(m.getCreatedAt(), clubZone), complained.contains(m.getId())))
                .toList();

        String otherName = viewerIsClient ? c.getTrainer().getUser().getFullName() : c.getClient().getFullName();
        User me = viewerIsClient ? c.getClient() : c.getTrainer().getUser();
        return new ChatPage(c.getId(), otherName, CatalogService.initials(otherName), subtitle(c, viewerIsClient),
                c.getTrainer().getId(), viewerIsClient, views, p, slice.hasNext(), !me.isBlocked());
    }

    /** Отправка сообщения. Заблокированный пользователь писать не может (ТЗ 4.2). */
    @Transactional
    public ChatMessage send(AppUserDetails actor, Long conversationId, String text) {
        Conversation c = participant(actor, conversationId);
        User sender = users.findById(actor.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (sender.isBlocked()) {
            throw new BusinessException("chat.error.blocked");
        }
        String body = text == null ? "" : text.strip();
        if (body.isEmpty()) {
            throw new BusinessException("chat.error.empty");
        }
        if (body.length() > ChatMessage.MAX_LENGTH) {
            throw new BusinessException("chat.error.tooLong", ChatMessage.MAX_LENGTH);
        }
        Instant now = Instant.now();
        ChatMessage m = new ChatMessage();
        m.setConversation(c);
        m.setSender(sender);
        m.setText(body);
        m.setCreatedAt(now);
        messages.save(m);
        c.setLastMessageAt(now);
        if (c.getClient().getId().equals(sender.getId())) {
            c.setClientReadAt(now);
        } else {
            c.setTrainerReadAt(now);
        }
        // собеседник получает уведомление «новое сообщение в чате» (одно на диалог, пока не прочитано)
        User recipient = c.getClient().getId().equals(sender.getId()) ? c.getTrainer().getUser() : c.getClient();
        notifications.sendChat(recipient, "/chat/" + c.getId(), sender.getFullName());
        return m;
    }

    /**
     * Жалоба на сообщение собеседника. Возвращает id диалога (для возврата на страницу).
     * В журнал пишется только факт жалобы, без текста переписки.
     */
    @Transactional
    public Long complain(AppUserDetails actor, Long messageId, String reason) {
        ChatMessage m = messages.findById(messageId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Conversation c = participant(actor, m.getConversation().getId());
        if (m.getSender().getId().equals(actor.getId())) {
            throw new BusinessException("chat.error.ownMessage");
        }
        if (complaints.existsByMessageIdAndReporterId(m.getId(), actor.getId())) {
            throw new BusinessException("chat.error.alreadyComplained");
        }
        String r = reason == null ? "" : reason.strip();
        MessageComplaint complaint = new MessageComplaint();
        complaint.setMessage(m);
        complaint.setReporter(users.getReferenceById(actor.getId()));
        complaint.setReason(r.isEmpty() ? null : (r.length() > REASON_LENGTH ? r.substring(0, REASON_LENGTH) : r));
        complaints.save(complaint);
        audit.log(actor, "CHAT_COMPLAINT", "сообщение #" + m.getId() + ", диалог #" + c.getId());
        return c.getId();
    }

    // ---------- вспомогательное ----------

    /** Диалог, в котором actor — участник; иначе 404/403 (в том числе для администратора). */
    private Conversation participant(AppUserDetails actor, Long conversationId) {
        Conversation c = conversations.findById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        boolean isClient = c.getClient().getId().equals(actor.getId());
        boolean isTrainer = c.getTrainer().getUser().getId().equals(actor.getId());
        if (!isClient && !isTrainer) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return c;
    }

    private long unread(Conversation c, Long userId, boolean viewerIsClient) {
        Instant readAt = viewerIsClient ? c.getClientReadAt() : c.getTrainerReadAt();
        return readAt == null
                ? messages.countByConversationIdAndSenderIdNot(c.getId(), userId)
                : messages.countByConversationIdAndSenderIdNotAndCreatedAtAfter(c.getId(), userId, readAt);
    }

    /** Под именем собеседника: клиенту — специализация тренера, тренеру — цель тренировок клиента (без контактов). */
    private static String subtitle(Conversation c, boolean viewerIsClient) {
        return viewerIsClient ? c.getTrainer().getSpecialization() : c.getClient().getTrainingGoal();
    }

    private static String preview(String text) {
        String oneLine = text.replaceAll("\\s+", " ").strip();
        return oneLine.length() > PREVIEW_LENGTH ? oneLine.substring(0, PREVIEW_LENGTH) + "…" : oneLine;
    }
}
