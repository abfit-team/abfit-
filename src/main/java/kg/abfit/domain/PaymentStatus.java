package kg.abfit.domain;

/** Статусы платежа (ТЗ 4.2): создан, оплачен, ошибка, возврат. */
public enum PaymentStatus { CREATED, PAID, FAILED, REFUNDED }
