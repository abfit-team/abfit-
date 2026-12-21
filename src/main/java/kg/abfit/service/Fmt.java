package kg.abfit.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Форматирование дат для интерфейса. В базе всё хранится в UTC, показываем во времени зала/клуба. */
public final class Fmt {
    private Fmt() {}

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("EEE, d MMMM", RU);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    /** «Пт, 7 ноября». */
    public static String dayLabel(ZonedDateTime start) {
        String s = DAY_LABEL.format(start);
        return s.substring(0, 1).toUpperCase(RU) + s.substring(1);
    }

    /** «18:30–19:30». */
    public static String timeRange(ZonedDateTime start, int minutes) {
        return TIME.format(start) + "–" + TIME.format(start.plusMinutes(minutes));
    }

    public static String date(Instant moment, ZoneId zone) {
        return DATE.format(moment.atZone(zone));
    }

    public static String dateTime(Instant moment, ZoneId zone) {
        return DATE_TIME.format(moment.atZone(zone));
    }

    /** Сумма без копеек с пробелом между разрядами: «3 150». Для текстов уведомлений. */
    public static String money(BigDecimal amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(RU);
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0", symbols).format(amount.setScale(0, RoundingMode.HALF_UP));
    }
}
