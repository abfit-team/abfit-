package kg.abfit.repo;

import kg.abfit.domain.ChatMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /** Сообщения диалога постранично, сначала новые (в шаблоне показываются в обратном порядке). */
    Page<ChatMessage> findByConversationIdOrderByCreatedAtDescIdDesc(Long conversationId, Pageable pageable);

    Optional<ChatMessage> findFirstByConversationIdOrderByCreatedAtDescIdDesc(Long conversationId);

    /** Непрочитанные в одном диалоге, если пользователь ещё ни разу его не открывал: все сообщения другой стороны. */
    long countByConversationIdAndSenderIdNot(Long conversationId, Long userId);

    /** Непрочитанные в одном диалоге: сообщения другой стороны после момента прочтения. */
    long countByConversationIdAndSenderIdNotAndCreatedAtAfter(Long conversationId, Long userId, Instant readAt);

    /** Все непрочитанные сообщения пользователя (клиента или тренера) — для значка в меню. */
    @Query("select count(m) from ChatMessage m join m.conversation c where m.sender.id <> :userId and ("
            + "(c.client.id = :userId and (c.clientReadAt is null or m.createdAt > c.clientReadAt)) or "
            + "(c.trainer.user.id = :userId and (c.trainerReadAt is null or m.createdAt > c.trainerReadAt)))")
    long countUnreadForUser(@Param("userId") Long userId);
}
