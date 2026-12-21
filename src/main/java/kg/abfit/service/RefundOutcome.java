package kg.abfit.service;

/**
 * Итог возврата денег при отмене: NONE — возвращать было нечего (платежа нет или он уже возвращён),
 * REFUNDED — деньги возвращены автоматически, MANUAL — возврат не удался и помечен для ручной обработки (ТЗ 5.1).
 */
public enum RefundOutcome { NONE, REFUNDED, MANUAL }
