package kg.abfit.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Разбор необязательных параметров поиска и фильтров в админ-таблицах: неверное значение — «фильтра нет». */
public final class Filters {
    private Filters() {}

    /** Шаблон для like: нижний регистр, служебные символы убраны. null — поиск не задан. */
    public static String like(String query) {
        if (query == null) {
            return null;
        }
        String q = query.trim().toLowerCase(Locale.ROOT).replace("\\", "").replace("%", "").replace("_", "");
        return q.isEmpty() ? null : "%" + q + "%";
    }

    /** Дата в формате ГГГГ-ММ-ДД; пустое или неверное значение — null. */
    public static LocalDate date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Значение перечисления по имени; пустое, «ALL» или неизвестное — null. */
    public static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Начало дня в часовом поясе клуба, в UTC. */
    public static Instant startOfDay(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant();
    }

    /** Начало следующего дня: верхняя (исключаемая) граница периода «по дату включительно». */
    public static Instant endOfDay(LocalDate day, ZoneId zone) {
        return day.plusDays(1).atStartOfDay(zone).toInstant();
    }

    /** Строка для поля даты в форме (пустая, если даты нет). */
    public static String dateText(LocalDate day) {
        return day == null ? "" : day.toString();
    }
}
