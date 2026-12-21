package kg.abfit.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Отправка писем через SMTP. Почтовый сервер включается переменными окружения (SPRING_MAIL_HOST, SPRING_MAIL_PORT,
 * SPRING_MAIL_USERNAME, SPRING_MAIL_PASSWORD — ТЗ 7.3: пароль SMTP не хранится в коде). Если сервер не настроен,
 * письма не отправляются, а уведомления остаются на сайте.
 */
@Component
public class EmailSender {

    private final ObjectProvider<JavaMailSender> sender;
    private final String from;

    public EmailSender(ObjectProvider<JavaMailSender> sender, @Value("${app.mail.from:no-reply@abfit.kg}") String from) {
        this.sender = sender;
        this.from = from;
    }

    /** Настроен ли почтовый сервер. */
    public boolean enabled() {
        return sender.getIfAvailable() != null;
    }

    /** Отправляет письмо; при сбое бросает исключение — вызывающий код повторит попытку. */
    public void send(String to, String subject, String text) {
        JavaMailSender mail = sender.getIfAvailable();
        if (mail == null) {
            throw new IllegalStateException("Mail server is not configured");
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text);
        mail.send(message);
    }
}
