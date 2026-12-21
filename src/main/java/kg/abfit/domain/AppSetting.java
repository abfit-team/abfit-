package kg.abfit.domain;

import jakarta.persistence.*;

/**
 * Настройка клуба в базе данных (ТЗ 5.4: значения N, T и параметры напоминаний хранятся в БД, а не в коде).
 * Ключ — код настройки (см. {@code SettingsService}), значение — целое число в виде строки.
 */
@Entity
@Table(name = "app_settings")
public class AppSetting {

    @Id
    @Column(name = "setting_key", length = 60)
    private String key;

    @Column(name = "setting_value", nullable = false, length = 200)
    private String value;

    protected AppSetting() {}

    public AppSetting(String key, String value) {
        this.key = key;
        this.value = value;
    }

    public String getKey() { return key; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
}
