package kg.abfit.domain;

/**
 * Статусы запроса персональной тренировки (ТЗ 4.2): отправлен, принят, отклонён, оплачен, отменён, проведён.
 * <ul>
 *   <li>SENT — клиент отправил запрос, тренер ещё не ответил;</li>
 *   <li>ACCEPTED — тренер принял запрос и назначил зал, ждём оплату (срок T часов);</li>
 *   <li>DECLINED — тренер отклонил запрос;</li>
 *   <li>PAID — тренировка оплачена (оплата — этап 80%);</li>
 *   <li>CANCELLED — отменён клиентом (до оплаты) или системой (не оплачен в срок, этап 80%);</li>
 *   <li>COMPLETED — тренировка проведена, тренер отметил посещаемость.</li>
 * </ul>
 */
public enum PersonalRequestStatus {
    SENT, ACCEPTED, DECLINED, PAID, CANCELLED, COMPLETED;

    /** Запрос «держит» время тренера, зала и клиента. */
    public boolean holdsTime() {
        return this == ACCEPTED || this == PAID;
    }

    /** Запрос ещё не завершён: его видно в списке «текущих». */
    public boolean isOpen() {
        return this == SENT || this == ACCEPTED || this == PAID;
    }
}
