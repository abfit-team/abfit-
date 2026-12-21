package kg.abfit.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Подпись уведомлений платёжной системы (ТЗ 4.5: «проверка подписи»). HMAC-SHA256 от строки
 * {@code ref|status|amount} общим секретом. Секрет задаётся переменной окружения PAYMENT_SECRET (ТЗ 7.3).
 */
@Component
public class PaymentSignature {

    private final byte[] secret;

    public PaymentSignature(@Value("${app.payment.secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String sign(String ref, String status, BigDecimal amount) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            String payload = ref + "|" + status + "|" + amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    /** Сравнение за постоянное время, чтобы подпись нельзя было подобрать по времени ответа. */
    public boolean verify(String ref, String status, BigDecimal amount, String signature) {
        if (signature == null) {
            return false;
        }
        byte[] expected = sign(ref, status, amount).getBytes(StandardCharsets.UTF_8);
        byte[] actual = signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }
}
