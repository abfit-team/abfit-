package kg.abfit.repo;

import kg.abfit.domain.EmailStatus;
import kg.abfit.domain.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    Page<Notification> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);

    long countByUserIdAndReadAtIsNull(Long userId);

    long countByUserId(Long userId);

    /** Уведомления пользователя с необязательными фильтрами: вид (пустая строка — любой) и «только непрочитанные». */
    @Query("select n from Notification n where n.user.id = :userId and (:kind = '' or n.kind = :kind) "
            + "and (:unreadOnly = false or n.readAt is null) order by n.createdAt desc, n.id desc")
    Page<Notification> filtered(@Param("userId") Long userId, @Param("kind") String kind,
                                @Param("unreadOnly") boolean unreadOnly, Pageable pageable);

    /** Виды уведомлений, которые есть у пользователя, — для списка фильтра. */
    @Query("select distinct n.kind from Notification n where n.user.id = :userId order by n.kind")
    List<String> kindsOf(@Param("userId") Long userId);

    /** Есть ли непрочитанное уведомление пользователя с этой ссылкой (чат: одно уведомление на диалог). */
    boolean existsByUserIdAndKindAndLinkAndReadAtIsNull(Long userId, String kind, String link);

    /** Отмечает прочитанными уведомления пользователя, ведущие на страницу {@code link} (открыли диалог). */
    @Modifying
    @Query("update Notification n set n.readAt = :now where n.user.id = :userId and n.link = :link and n.readAt is null")
    int markLinkRead(@Param("userId") Long userId, @Param("link") String link, @Param("now") Instant now);

    /** Удаляет уведомления старше срока хранения. */
    @Modifying
    @Query("delete from Notification n where n.createdAt < :before")
    int deleteOlderThan(@Param("before") Instant before);

    boolean existsByUserIdAndDedupeKey(Long userId, String dedupeKey);

    /** Письма, ждущие отправки (первая отправка или повтор после сбоя). */
    List<Notification> findTop50ByEmailStatusOrderByIdAsc(EmailStatus status);

    @Modifying
    @Query("update Notification n set n.readAt = :now where n.user.id = :userId and n.readAt is null")
    int markAllRead(@Param("userId") Long userId, @Param("now") Instant now);
}
