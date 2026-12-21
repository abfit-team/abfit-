package kg.abfit.service;

/**
 * Нарушение бизнес-правила (пересечение занятий, занятое имя, неверные условия и т. п.).
 * Ключ — это код сообщения из messages.properties, аргументы подставляются в {0}, {1}.
 */
public class BusinessException extends RuntimeException {

    private final String key;
    private final Object[] args;

    public BusinessException(String key, Object... args) {
        super(key);
        this.key = key;
        this.args = args;
    }

    public String getKey() { return key; }
    public Object[] getArgs() { return args; }
}
