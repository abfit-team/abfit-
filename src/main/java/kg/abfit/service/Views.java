package kg.abfit.service;

import kg.abfit.domain.Attendance;
import kg.abfit.domain.BookingStatus;
import kg.abfit.domain.Level;
import kg.abfit.domain.MembershipKind;
import kg.abfit.domain.PaymentStatus;
import kg.abfit.domain.PersonalRequestStatus;
import kg.abfit.domain.ComplaintStatus;
import kg.abfit.domain.CustomRequestStatus;
import kg.abfit.domain.ReviewStatus;
import org.springframework.data.domain.Page;

import java.math.BigDecimal;
import java.util.List;

/**
 * Модели представления для шаблонов. Намеренно не содержат контактов тренеров
 * (телефон, email): гостю они недоступны (ТЗ 4.1, 7.4).
 */
public final class Views {
    private Views() {}

    public record TrainerCard(Long id, String name, String initials, String specialization,
                              int experienceYears, String about, List<String> certificates,
                              String photoVersion) {}

    public record TypeView(Long id, String name, String description, String icon, boolean groupClass) {}

    public record CategoryView(Long id, String name, String description, List<TypeView> types) {}

    public record EquipmentView(String name, String description, int quantity, String icon) {}

    public record HallView(Long id, String name, String description, int capacity, List<EquipmentView> equipment) {}

    /** Тип абонемента для каталога: price — базовая цена, finalPrice — с учётом действующей скидки. */
    public record MembershipView(Long id, String name, String description, MembershipKind kind,
                                 Integer sessions, Integer months, BigDecimal price,
                                 BigDecimal finalPrice, int discountPercent) {}

    public record SessionView(Long id, String typeName, String typeIcon, String categoryName,
                              Long trainerId, String trainerName, String hallName,
                              String dateLabel, String timeLabel, int durationMinutes,
                              Level level, int capacity, int free) {}

    /** Абонемент клиента. state: ACTIVE, EXPIRED (истёк срок) или USED_UP (занятия закончились). */
    public record TicketView(Long id, String name, MembershipKind kind, Integer total, Integer remaining,
                             String activatedLabel, String expiresLabel, String state,
                             int discountPercent, BigDecimal pricePaid) {}

    /** Запись клиента на занятие для страницы «Моё расписание». */
    public record BookingView(Long id, String typeName, String typeIcon, Long trainerId, String trainerName,
                              String hallName, String dateLabel, String timeLabel, BookingStatus status,
                              boolean personal, String cancelNote, boolean cancelClosed) {}

    /** Занятие в кабинете тренера и администратора. */
    public record ManagedSession(Long id, String typeName, String typeIcon, String trainerName, String hallName,
                                 String dateLabel, String timeLabel, int booked, int capacity, boolean cancelled) {}

    /** Платёж клиента: ref — идентификатор для адресов страниц, typeId — чтобы повторить оплату при ошибке. */
    public record PaymentView(String ref, Long typeId, String description, BigDecimal amount, int discountPercent,
                              PaymentStatus status, String createdLabel, String paidLabel,
                              Long requestId, String refundedLabel, boolean manualRefund) {}

    /**
     * Данные страницы подтверждения записи. problem — код сообщения, если записаться нельзя (иначе null);
     * remainingAfter — остаток занятий после записи (null для безлимита).
     */
    public record BookingPreview(SessionView session, String ticketName, boolean unlimited,
                                 Integer remainingAfter, String problem) {}

    // ===== Этап 60% (Болотбекова А.Р.): персональные тренировки, посещаемость, чат =====

    /**
     * Запрос персональной тренировки. Клиенту показывается тренер, тренеру — имя и цель клиента (без контактов, ТЗ 7.4).
     * canCancel / canAccept / canMark — какие кнопки доступны смотрящему; chatId — диалог этой пары (может быть null).
     */
    public record PersonalView(Long id, Long trainerId, String trainerName, String clientName, String clientGoal,
                               String typeName, String typeIcon, String dateLabel, String timeLabel, String hallName,
                               String comment, PersonalRequestStatus status, String declineReason,
                               String payDeadlineLabel, Attendance attendance,
                               boolean canCancel, boolean canAccept, boolean canMark, Long chatId,
                               // этап 80% (Торобаева Б.Т.): цена, оплата, срок бесплатной отмены, возврат
                               BigDecimal price, boolean canPay, String cancelDeadlineLabel, boolean cancelClosed,
                               String refundState,
                               // предложение тренера другого времени: подпись, зал, кнопки «согласен / отказаться» и «предложить»
                               String proposalLabel, String proposalHall, boolean canAnswerProposal,
                               boolean canPropose) {}

    /** Записавшийся на групповое занятие: тренер видит только имя и цель тренировок (ТЗ 4.3, 7.4). */
    public record RosterEntry(Long bookingId, String clientName, String goal, Attendance attendance) {}

    /** Список записавшихся. started — занятие уже началось; canMark — смотрящий может отметить посещаемость сейчас. */
    public record SessionRoster(ManagedSession session, boolean started, boolean canMark, List<RosterEntry> clients) {}

    /** Диалог в списке чатов. unread — непрочитанные сообщения другой стороны. */
    public record ConversationView(Long id, String otherName, String initials, String subtitle,
                                   String lastText, String lastLabel, long unread) {}

    /** Сообщение в диалоге. complained — смотрящий уже пожаловался на это сообщение. */
    public record MessageView(Long id, boolean mine, String text, String timeLabel, boolean complained) {}

    /**
     * Страница диалога: сообщения по возрастанию времени (последняя страница — самые новые).
     * trainerProfileId — для ссылки на публичный профиль; canWrite — заблокированный пользователь писать не может.
     */
    public record ChatPage(Long id, String otherName, String initials, String subtitle, Long trainerProfileId,
                           boolean viewerIsClient, List<MessageView> messages, int page, boolean hasOlder,
                           boolean canWrite) {}

    // ===== Этап 80% (Торобаева Б.Т.): уведомления и индивидуальные абонементы =====

    /** Уведомление в списке «колокольчика». */
    public record NotificationView(Long id, String kind, String text, String link, String timeLabel, boolean read,
                                   String kindLabel, String icon) {}

    /** Пункт выпадающего списка фильтра (тренер, тип, зал). */
    public record Option(Long id, String name) {}

    /** Вид уведомления для фильтра на странице «Уведомления». */
    public record NotificationKind(String code, String label) {}

    /** Страница уведомлений: список, число непрочитанных и всего, виды для фильтра. */
    public record NotificationPage(Page<NotificationView> items, long unread, long total, List<NotificationKind> kinds) {}

    /**
     * Запрос клиента на индивидуальный абонемент. Если администратор согласовал условия (status = OFFERED),
     * заполнены данные созданного для клиента типа: его можно оплатить по ссылке /prices/{typeId}/buy.
     */
    public record CustomRequestView(Long id, String description, CustomRequestStatus status, String createdLabel,
                                    String adminComment, Long typeId, String typeName, MembershipKind kind,
                                    Integer sessions, Integer months, BigDecimal price) {}

    // ===== Этап 80% (Болотбекова А.Р.): отзывы, жалобы, исправление посещаемости =====

    /** Средняя оценка тренера по опубликованным отзывам; count == 0 — отзывов ещё нет. */
    public record RatingStats(double average, long count) {
        /** Средняя оценка с одним знаком после запятой («4,7»). */
        public String averageLabel() {
            return String.format(java.util.Locale.forLanguageTag("ru"), "%.1f", average);
        }
        /** Целое число закрашенных звёзд (округление до ближайшего). */
        public int stars() { return (int) Math.round(average); }
    }

    /** Опубликованный отзыв: автор показывается коротко («Айгерим К.»). */
    public record ReviewView(Long id, String authorName, int rating, String text, String dateLabel) {}

    /** Посещённое занятие, по которому ещё нет отзыва. kind: «B» — групповая запись, «P» — персональная. */
    public record ReviewableLesson(String kind, Long id, String title, String trainerName, String dateLabel) {}

    /** Свой отзыв клиента со статусом модерации. */
    public record MyReviewView(Long id, String trainerName, int rating, String text, ReviewStatus status,
                               String moderationNote, String dateLabel) {}

    /** Отзыв в таблице модерации администратора. */
    public record AdminReviewView(Long id, String clientName, String trainerName, String lesson, int rating, String text,
                                  ReviewStatus status, String moderationNote, String dateLabel) {}

    /** Страница отзывов тренера: рейтинг и опубликованные отзывы. */
    public record TrainerReviews(RatingStats stats, Page<ReviewView> reviews) {}

    /** Жалоба на сообщение в таблице администратора. */
    public record ComplaintView(Long id, Long conversationId, String messageText, String senderName, String reporterName,
                                String reason, String dateLabel, ComplaintStatus status) {}

    /** Сообщение в открытом по жалобе диалоге; highlighted — сообщение, на которое пожаловались. */
    public record DialogMessage(String senderName, String text, String dateLabel, boolean highlighted) {}

    /** Диалог, открытый администратором по жалобе (ТЗ 7.4). */
    public record ComplaintDialog(ComplaintView complaint, String clientName, String trainerName,
                                  List<DialogMessage> messages) {}

    /** Персональная тренировка в списке исправления посещаемости. */
    public record AdminPersonalView(Long id, String clientName, String trainerName, String typeName,
                                    String dateLabel, Attendance attendance) {}
}
