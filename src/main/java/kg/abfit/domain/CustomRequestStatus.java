package kg.abfit.domain;

/**
 * Статусы запроса на индивидуальный абонемент (ТЗ 4.2, 4.4): NEW — отправлен, ждёт администратора;
 * OFFERED — администратор согласовал условия и создал персональный тип, клиент может оплатить;
 * REJECTED — отклонён; PURCHASED — клиент оплатил созданный тип.
 */
public enum CustomRequestStatus { NEW, OFFERED, REJECTED, PURCHASED }
