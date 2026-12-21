package kg.abfit.domain;

/**
 * Состояние письма по уведомлению (ТЗ 4.5: повторная отправка при сбое, до 3 попыток).
 * NONE — письмо не требуется (почтовый сервер не настроен), PENDING — ждёт отправки,
 * SENT — отправлено, FAILED — три попытки не удались.
 */
public enum EmailStatus { NONE, PENDING, SENT, FAILED }
