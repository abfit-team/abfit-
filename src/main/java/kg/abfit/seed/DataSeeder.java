package kg.abfit.seed;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

/**
 * Демо-данные для разработки и защиты этапа. Включается свойством app.seed.enabled=true.
 * Данные добавляются только в пустые таблицы, расписание — на 14 дней вперёд, если будущих занятий нет.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
public class DataSeeder implements ApplicationRunner {

    private final TrainingCategoryRepository categories;
    private final TrainingTypeRepository types;
    private final HallRepository halls;
    private final EquipmentRepository equipment;
    private final MembershipTypeRepository memberships;
    private final UserRepository users;
    private final TrainerProfileRepository trainers;
    private final ClassSessionRepository sessions;
    private final BookingRepository bookings;
    private final UserMembershipRepository userMemberships;
    private final DiscountRepository discounts;
    private final PaymentRepository payments;
    private final PersonalRequestRepository personalRequests;
    private final ConversationRepository conversations;
    private final ChatMessageRepository chatMessages;
    private final PasswordEncoder encoder;
    private final ZoneId clubZone;
    private final String demoPassword;

    public DataSeeder(TrainingCategoryRepository categories, TrainingTypeRepository types, HallRepository halls,
                      EquipmentRepository equipment, MembershipTypeRepository memberships, UserRepository users,
                      TrainerProfileRepository trainers, ClassSessionRepository sessions,
                      BookingRepository bookings, UserMembershipRepository userMemberships,
                      DiscountRepository discounts, PaymentRepository payments,
                      PersonalRequestRepository personalRequests, ConversationRepository conversations,
                      ChatMessageRepository chatMessages, PasswordEncoder encoder,
                      @Value("${app.club-zone}") String clubZone,
                      @Value("${app.seed.demo-password}") String demoPassword) {
        this.categories = categories;
        this.types = types;
        this.halls = halls;
        this.equipment = equipment;
        this.memberships = memberships;
        this.users = users;
        this.trainers = trainers;
        this.sessions = sessions;
        this.bookings = bookings;
        this.userMemberships = userMemberships;
        this.discounts = discounts;
        this.payments = payments;
        this.personalRequests = personalRequests;
        this.conversations = conversations;
        this.chatMessages = chatMessages;
        this.encoder = encoder;
        this.clubZone = ZoneId.of(clubZone);
        this.demoPassword = demoPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (categories.count() == 0) {
            seedCatalog();
        }
        if (users.count() == 0) {
            seedPeople();
        }
        if (sessions.countByStartAtAfter(Instant.now()) == 0) {
            seedSessions();
        }
        if (discounts.count() == 0) {
            seedDiscount();
        }
        if (userMemberships.count() == 0) {
            seedDemoClient();
        }
        // этап 60%: прошедшие занятия (для отметки посещаемости), цели клиентов, персональные запросы и чат
        Instant startOfToday = LocalDate.now(clubZone).atStartOfDay(clubZone).toInstant();
        if (sessions.countByStartAtBefore(startOfToday) == 0) {
            seedPastSessions();
        }
        // этап 80%: у персональных типов должна быть цена — иначе тренировку нельзя оплатить
        for (TrainingType t : types.findAll()) {
            if (!t.isGroupClass() && t.getPersonalPrice() == null) {
                t.setPersonalPrice(new java.math.BigDecimal("1500.00"));
                types.save(t);
            }
        }
        if (personalRequests.count() == 0) {
            seedPersonalAndChat();
        }
    }

    // ---------- этап 60%: посещаемость, персональные тренировки, чат ----------

    /**
     * Занятия за три прошедших дня с записями (в том числе демо-клиента): тренер может открыть «Прошедшие»
     * и отметить посещаемость. Создаются только в новой базе.
     */
    private void seedPastSessions() {
        Map<String, TrainingType> typeByName = new HashMap<>();
        types.findAll().forEach(t -> typeByName.put(t.getName(), t));
        Map<String, Hall> hallByName = new HashMap<>();
        halls.findAll().forEach(h -> hallByName.put(h.getName(), h));
        Map<String, TrainerProfile> trainerByName = new HashMap<>();
        trainers.findAll().forEach(t -> trainerByName.put(t.getUser().getFullName(), t));
        User demoClient = users.findByEmailIgnoreCase("client@abfit.kg").orElse(null);
        List<User> clients = new ArrayList<>(users.findAll().stream()
                .filter(u -> u.getEmail().startsWith("demo")).sorted(Comparator.comparing(User::getEmail)).limit(5).toList());
        if (demoClient != null) {
            clients.add(0, demoClient);
        }
        record PastSlot(LocalTime time, String type, String hall, String trainer, int minutes) {}
        List<PastSlot> slots = List.of(
                new PastSlot(LocalTime.of(8, 0), "Йога", "Студия йоги", "Айгерим Сатыбалдиева", 60),
                new PastSlot(LocalTime.of(10, 0), "Силовая тренировка", "Большой зал", "Данияр Кадыров", 60),
                new PastSlot(LocalTime.of(19, 30), "Пилатес", "Малый зал", "Эльвира Токтогулова", 55));
        LocalDate today = LocalDate.now(clubZone);
        List<Booking> toSave = new ArrayList<>();
        for (int d = 3; d >= 1; d--) {
            for (PastSlot slot : slots) {
                TrainingType type = typeByName.get(slot.type());
                Hall hall = hallByName.get(slot.hall());
                TrainerProfile trainer = trainerByName.get(slot.trainer());
                if (type == null || hall == null || trainer == null) {
                    continue;
                }
                ClassSession cs = new ClassSession();
                cs.setTrainingType(type);
                cs.setTrainer(trainer);
                cs.setHall(hall);
                cs.setStartAt(ZonedDateTime.of(today.minusDays(d), slot.time(), clubZone).toInstant());
                cs.setDurationMinutes(slot.minutes());
                cs.setLevel(Level.BEGINNER);
                cs.setCapacity(hall.getCapacity());
                sessions.save(cs);
                for (User c : clients) {
                    Booking b = new Booking();
                    b.setSession(cs);
                    b.setClient(c);
                    toSave.add(b);
                }
            }
        }
        bookings.saveAll(toSave);
    }

    /** Цели тренировок, запросы персональных тренировок во всех основных статусах и пара диалогов в чате. */
    private void seedPersonalAndChat() {
        User client = users.findByEmailIgnoreCase("client@abfit.kg").orElse(null);
        User demo1 = users.findByEmailIgnoreCase("demo01@abfit.kg").orElse(null);
        User demo2 = users.findByEmailIgnoreCase("demo02@abfit.kg").orElse(null);
        TrainerProfile yoga = trainerByEmail("trainer1@abfit.kg");
        TrainerProfile strength = trainerByEmail("trainer2@abfit.kg");
        TrainingType personalType = types.findAll().stream().filter(t -> !t.isGroupClass()).findFirst().orElse(null);
        Hall yogaHall = halls.findByNameIgnoreCase("Студия йоги").orElse(null);
        Hall smallHall = halls.findByNameIgnoreCase("Малый зал").orElse(null);
        if (client == null || demo1 == null || demo2 == null || yoga == null || strength == null
                || personalType == null || yogaHall == null || smallHall == null) {
            return;
        }
        client.setTrainingGoal("Укрепить спину и подтянуть форму к лету");
        demo1.setTrainingGoal("Научиться правильно дышать и расслабляться");
        demo2.setTrainingGoal("Набрать мышечную массу");
        users.saveAll(List.of(client, demo1, demo2));

        LocalDate today = LocalDate.now(clubZone);
        Instant now = Instant.now();
        // новый запрос демо-клиента силовому тренеру — его можно принять или отклонить под trainer2
        personal(client, strength, personalType, today.plusDays(2), LocalTime.of(15, 0), null,
                PersonalRequestStatus.SENT, "Хочу поставить технику приседа и становой тяги.", null);
        // новый запрос к тренеру по йоге от другого клиента
        personal(demo1, yoga, personalType, today.plusDays(3), LocalTime.of(14, 0), null,
                PersonalRequestStatus.SENT, "Нужна мягкая практика после рабочего дня.", null);
        // принятый тренером и ждущий оплаты
        PersonalRequest accepted = personal(demo2, strength, personalType, today.plusDays(4), LocalTime.of(14, 0), smallHall,
                PersonalRequestStatus.ACCEPTED, "Программа на массу.", null);
        accepted.setDecidedAt(now);
        accepted.setPayDeadline(now.plusSeconds(24 * 3600L));
        // вчерашняя оплаченная тренировка демо-клиента — тренер по йоге может отметить посещаемость
        // (демо-данные: оплата персональных тренировок через платёжную систему — этап 80%)
        PersonalRequest paid = personal(client, yoga, personalType, today.minusDays(1), LocalTime.of(15, 0), yogaHall,
                PersonalRequestStatus.PAID, "Растяжка для спины.", null);
        paid.setDecidedAt(paid.getStartAt().minusSeconds(3 * 24 * 3600L));
        // отклонённый запрос — видна причина
        personal(client, strength, personalType, today.plusDays(1), LocalTime.of(7, 0), null,
                PersonalRequestStatus.DECLINED, "Рано утром перед работой.", "В 7:00 я не работаю, предложите время после 9:00.");
        personalRequests.saveAll(List.of(accepted, paid));

        // этап 80%: демо оплаты и отмены с возвратом
        // 1) принятый запрос демо-клиента — можно нажать «Оплатить» (срок T ещё не вышел)
        PersonalRequest toPay = personal(client, strength, personalType, today.plusDays(5), LocalTime.of(13, 0), smallHall,
                PersonalRequestStatus.ACCEPTED, "Разбор техники жима.", null);
        toPay.setDecidedAt(now);
        toPay.setPayDeadline(now.plusSeconds(24 * 3600L));
        // 2) оплаченная тренировка через 3 дня — можно отменить, деньги вернутся полностью
        PersonalRequest paidFar = personal(client, yoga, personalType, today.plusDays(3), LocalTime.of(16, 0), yogaHall,
                PersonalRequestStatus.PAID, "Растяжка и дыхание.", null);
        markPaid(paidFar, now);
        // 3) оплаченная тренировка уже в ближайшие часы — срок бесплатной отмены прошёл, отмена недоступна
        java.time.LocalDateTime soon = java.time.LocalDateTime.now(clubZone).plusHours(6)
                .withMinute(0).withSecond(0).withNano(0);
        PersonalRequest paidSoon = personal(demo1, strength, personalType, soon.toLocalDate(), soon.toLocalTime(), smallHall,
                PersonalRequestStatus.PAID, "Разминка и круговая.", null);
        markPaid(paidSoon, now);
        personalRequests.saveAll(List.of(toPay, paidFar, paidSoon));

        Conversation withStrength = conversation(client, strength);
        message(withStrength, client, "Здравствуйте! Отправил запрос на персональную тренировку, посмотрите, пожалуйста.", now.minusSeconds(3 * 3600L));
        message(withStrength, strength.getUser(), "Добрый день! Посмотрю сегодня вечером. Возьмите удобную обувь.", now.minusSeconds(2 * 3600L));
        Conversation withYoga = conversation(client, yoga);
        message(withYoga, yoga.getUser(), "Спасибо за тренировку! Не забывайте про дыхательные упражнения дома.", now.minusSeconds(20 * 3600L));
        conversation(demo1, yoga);
        conversation(demo2, strength);
    }

    /** Оплаченная демо-тренировка: статус PAID, срок отмены «начало − 24 ч» и платёж PAID на сумму цены типа. */
    private void markPaid(PersonalRequest r, Instant now) {
        r.setDecidedAt(now.minusSeconds(3600L));
        r.setPaidAt(now);
        r.setCancelDeadline(r.getStartAt().minusSeconds(24 * 3600L));
        Payment p = new Payment();
        p.setProviderRef(java.util.UUID.randomUUID().toString().replace("-", ""));
        p.setClient(r.getClient());
        p.setPersonalRequest(r);
        p.setDescription("Персональная: " + r.getTrainingType().getName());
        p.setBasePrice(r.getTrainingType().getPersonalPrice());
        p.setDiscountPercent(0);
        p.setAmount(r.getTrainingType().getPersonalPrice());
        p.setStatus(PaymentStatus.PAID);
        p.setPaidAt(now);
        payments.save(p);
    }

    private TrainerProfile trainerByEmail(String email) {
        return users.findByEmailIgnoreCase(email).flatMap(u -> trainers.findByUserId(u.getId())).orElse(null);
    }

    private PersonalRequest personal(User client, TrainerProfile trainer, TrainingType type, LocalDate date, LocalTime time,
                                     Hall hall, PersonalRequestStatus status, String comment, String declineReason) {
        PersonalRequest r = new PersonalRequest();
        r.setClient(client);
        r.setTrainer(trainer);
        r.setTrainingType(type);
        r.setStartAt(ZonedDateTime.of(date, time, clubZone).toInstant());
        r.setDurationMinutes(60);
        r.setHall(hall);
        r.setStatus(status);
        r.setComment(comment);
        r.setDeclineReason(declineReason);
        if (declineReason != null) {
            r.setDecidedAt(Instant.now());
        }
        return personalRequests.save(r);
    }

    private Conversation conversation(User client, TrainerProfile trainer) {
        Conversation c = new Conversation();
        c.setClient(client);
        c.setTrainer(trainer);
        return conversations.save(c);
    }

    private void message(Conversation c, User sender, String text, Instant at) {
        ChatMessage m = new ChatMessage();
        m.setConversation(c);
        m.setSender(sender);
        m.setText(text);
        m.setCreatedAt(at);
        chatMessages.save(m);
        c.setLastMessageAt(at); // сообщения добавляются по порядку времени
        if (sender.getId().equals(c.getClient().getId())) {
            c.setClientReadAt(at);
        } else {
            c.setTrainerReadAt(at);
        }
        conversations.save(c);
    }

    // ---------- этап 40%: скидка и абонемент демо-клиента ----------

    /** Скидка 10% на пакеты на месяц: показывает автоматический расчёт цены на странице «Цены». */
    private void seedDiscount() {
        memberships.findAll().stream().filter(m -> m.getName().equals("Пакет 8 занятий")).findFirst().ifPresent(type -> {
            Discount d = new Discount();
            d.setName("Скидка на пакет 8 занятий");
            d.setDiscountPercent(10);
            d.setMembershipType(type);
            d.setActive(true);
            discounts.save(d);
        });
    }

    /** У демо-клиента есть действующий абонемент и три записи — «Моё расписание» не пустое. */
    private void seedDemoClient() {
        User client = users.findByEmailIgnoreCase("client@abfit.kg").orElse(null);
        MembershipType type = memberships.findAll().stream()
                .filter(m -> m.getName().equals("Пакет 12 занятий")).findFirst().orElse(null);
        if (client == null || type == null) {
            return;
        }
        Instant now = Instant.now();
        UserMembership m = new UserMembership();
        m.setClient(client);
        m.setType(type);
        m.setName(type.getName());
        m.setKind(type.getKind());
        m.setTotalSessions(type.getSessionsCount());
        m.setRemainingSessions(type.getSessionsCount());
        m.setActivatedAt(now.minusSeconds(3L * 24 * 3600));
        m.setExpiresAt(now.atZone(clubZone).plusMonths(1).toInstant());
        m.setBasePrice(type.getPrice());
        m.setDiscountPercent(0);
        m.setPricePaid(type.getPrice());

        List<ClassSession> future = sessions.findAll(org.springframework.data.domain.Sort.by("startAt")).stream()
                .filter(s -> s.getStartAt().isAfter(now.plusSeconds(3600)) && s.getStatus() == SessionStatus.SCHEDULED)
                .toList();
        Map<Long, Integer> booked = new HashMap<>();
        if (!future.isEmpty()) {
            for (Object[] row : bookings.countBySessionIds(future.stream().map(ClassSession::getId).toList())) {
                booked.put((Long) row[0], ((Number) row[1]).intValue());
            }
        }
        List<Booking> demo = new ArrayList<>();
        for (ClassSession s : future) {
            if (demo.size() == 3) {
                break;
            }
            // берём занятия с разных дней и со свободными местами
            boolean newDay = demo.isEmpty()
                    || !demo.get(demo.size() - 1).getSession().getStartAt().atZone(clubZone).toLocalDate()
                            .equals(s.getStartAt().atZone(clubZone).toLocalDate());
            if (newDay && booked.getOrDefault(s.getId(), 0) < s.getCapacity()) {
                Booking b = new Booking();
                b.setSession(s);
                b.setClient(client);
                b.setMembership(m);
                demo.add(b);
            }
        }
        m.setRemainingSessions(type.getSessionsCount() - demo.size());
        userMemberships.save(m);
        bookings.saveAll(demo);
        seedDemoPayment(client, type, m);
    }

    /** Оплаченный платёж демо-клиента: страница «Платежи» не пустая и видно статус «Оплачен». */
    private void seedDemoPayment(User client, MembershipType type, UserMembership m) {
        Payment p = new Payment();
        p.setProviderRef(java.util.UUID.randomUUID().toString().replace("-", ""));
        p.setClient(client);
        p.setType(type);
        p.setDescription(type.getName());
        p.setBasePrice(type.getPrice());
        p.setDiscountPercent(0);
        p.setAmount(type.getPrice());
        p.setStatus(PaymentStatus.PAID);
        p.setPaidAt(m.getActivatedAt());
        p.setMembership(m);
        payments.save(p);
    }

    // ---------- каталог ----------

    private void seedCatalog() {
        TrainingCategory strength = category("Сила и форма", "Работа с весом для рельефа, силы и тонуса.", 1);
        TrainingCategory mind = category("Тело и разум", "Мягкие практики: гибкость, дыхание, контроль тела.", 2);
        TrainingCategory cardio = category("Кардио", "Выносливость, пульс и энергия на весь день.", 3);
        TrainingCategory health = category("Здоровье и осанка", "Забота о позвоночнике и суставах.", 4);
        TrainingCategory personal = category("Персональные", "Индивидуальная работа с тренером под вашу цель.", 5);

        type("Силовая тренировка", "Круговая работа с гантелями и штангой для всего тела.", "bi-lightning-charge", strength, true);
        type("Йога", "Асаны, дыхание и расслабление. Подходит для любого уровня.", "bi-flower1", mind, true);
        type("Пилатес", "Контроль корпуса, глубокие мышцы и красивая осанка.", "bi-heart-pulse", mind, true);
        type("Кардио", "Интервальная тренировка для выносливости и сжигания калорий.", "bi-activity", cardio, true);
        type("Здоровая спина и осанка", "Укрепление мышц спины и профилактика болей в позвоночнике.", "bi-person-standing", health, true);
        type("Персональная тренировка", "Занятие один на один: программа, техника, контроль прогресса.", "bi-stars", personal, false);

        Hall big = hall("Большой зал", "Просторный зал для силовых и кардио-тренировок.", 25);
        Hall yoga = hall("Студия йоги", "Тёплый свет, деревянный пол и тишина для практики.", 15);
        Hall small = hall("Малый зал", "Камерная студия для пилатеса и занятий по осанке.", 12);

        item("Гантели 2–20 кг", "Наборы гантелей разного веса.", 30, "bi-dribbble", big);
        item("Штанги и блины", "Олимпийские штанги со стойками.", 8, "bi-bar-chart-steps", big);
        item("Беговые дорожки", "С регулировкой наклона и пульсометром.", 6, "bi-speedometer2", big);
        item("Степ-платформы", "Регулируемая высота.", 25, "bi-layers", big);
        item("Коврики для йоги", "Нескользящие, 6 мм.", 20, "bi-border-style", yoga);
        item("Блоки и ремни", "Помогают глубже и безопаснее выполнять асаны.", 30, "bi-box", yoga);
        item("Болстеры и пледы", "Для расслабления и медитации.", 15, "bi-moon-stars", yoga);
        item("Пилатес-реформеры", "Профессиональные тренажёры для пилатеса.", 6, "bi-grip-horizontal", small);
        item("Фитболы", "Диаметр 55–75 см.", 15, "bi-circle", small);
        item("Эспандеры и ленты", "Разное сопротивление.", 30, "bi-link-45deg", small);
        item("TRX-петли", "Подвесные тренажёры для работы с собственным весом.", 10, "bi-share", small);

        membership("Разовое посещение", "Одно групповое занятие без обязательств.", MembershipKind.SINGLE, 1, null, "400", 1);
        membership("Пакет 4 занятия", "4 групповых занятия в течение 1 месяца.", MembershipKind.PACKAGE, 4, 1, "1400", 2);
        membership("Пакет 8 занятий", "8 групповых занятий в течение 1 месяца.", MembershipKind.PACKAGE, 8, 1, "2400", 3);
        membership("Пакет 12 занятий", "12 групповых занятий в течение 1 месяца.", MembershipKind.PACKAGE, 12, 1, "3200", 4);
        membership("Безлимит 1 месяц", "Любое число групповых занятий в течение месяца.", MembershipKind.UNLIMITED, null, 1, "3500", 5);
        membership("Безлимит 3 месяца", "Безлимитные занятия на 3 месяца.", MembershipKind.UNLIMITED, null, 3, "9000", 6);
        membership("Безлимит 6 месяцев", "Безлимитные занятия на полгода.", MembershipKind.UNLIMITED, null, 6, "16000", 7);
        membership("Безлимит 12 месяцев", "Безлимитные занятия на год — самая выгодная цена.", MembershipKind.UNLIMITED, null, 12, "28000", 8);
    }

    private TrainingCategory category(String name, String description, int order) {
        TrainingCategory c = new TrainingCategory();
        c.setName(name);
        c.setDescription(description);
        c.setSortOrder(order);
        return categories.save(c);
    }

    private void type(String name, String description, String icon, TrainingCategory category, boolean group) {
        TrainingType t = new TrainingType();
        t.setName(name);
        t.setDescription(description);
        t.setIconClass(icon);
        t.setCategory(category);
        t.setGroupClass(group);
        types.save(t);
    }

    private Hall hall(String name, String description, int capacity) {
        Hall h = new Hall();
        h.setName(name);
        h.setDescription(description);
        h.setCapacity(capacity);
        h.setZoneId(clubZone.getId());
        return halls.save(h);
    }

    private void item(String name, String description, int quantity, String icon, Hall hall) {
        Equipment e = new Equipment();
        e.setName(name);
        e.setDescription(description);
        e.setQuantity(quantity);
        e.setIconClass(icon);
        e.setHall(hall);
        equipment.save(e);
    }

    private void membership(String name, String description, MembershipKind kind, Integer count,
                            Integer months, String price, int order) {
        MembershipType m = new MembershipType();
        m.setName(name);
        m.setDescription(description);
        m.setKind(kind);
        m.setSessionsCount(count);
        m.setDurationMonths(months);
        m.setPrice(new BigDecimal(price));
        m.setSortOrder(order);
        memberships.save(m);
    }

    // ---------- люди ----------

    private void seedPeople() {
        String hash = encoder.encode(demoPassword);

        user("Администратор ABFit", "admin@abfit.kg", "+996 555 000 001", Role.ADMIN, hash);
        user("Демо Клиент", "client@abfit.kg", "+996 555 000 002", Role.CLIENT, hash);

        trainer("Айгерим Сатыбалдиева", "trainer1@abfit.kg", "+996 555 100 001", hash,
                "Йога и растяжка", 8,
                "Преподаю хатха- и динамическую йогу. Помогаю новичкам почувствовать тело и спокойно начать практику.",
                "RYT-200 Yoga Alliance; Курс «Йога для спины»");
        trainer("Данияр Кадыров", "trainer2@abfit.kg", "+996 555 100 002", hash,
                "Силовые тренировки", 10,
                "Мастер спорта по тяжёлой атлетике. Строю безопасную силовую базу и работаю над техникой.",
                "Мастер спорта по тяжёлой атлетике; Сертификат NASM-CPT");
        trainer("Алина Петрова", "trainer3@abfit.kg", "+996 555 100 003", hash,
                "Кардио и HIIT", 6,
                "Энергичные интервальные тренировки, которые заряжают на весь день и дают результат.",
                "Сертификат ACE Group Fitness; Курс по функциональному тренингу");
        trainer("Нурлан Асанов", "trainer4@abfit.kg", "+996 555 100 004", hash,
                "Здоровая спина и осанка", 12,
                "Врач ЛФК. Занимаюсь реабилитацией и профилактикой болей в спине, подбираю мягкие нагрузки.",
                "Диплом врача ЛФК; Сертификат по кинезиотерапии");
        trainer("Эльвира Токтогулова", "trainer5@abfit.kg", "+996 555 100 005", hash,
                "Пилатес", 7,
                "Работаю на матах и реформерах. Люблю точность движений и внимательную технику.",
                "Polestar Pilates Mat; Reformer Level 1");

        // демо-клиенты, чтобы в расписании были заполненные места
        for (int i = 1; i <= 26; i++) {
            user("Демо Клиент " + i, String.format("demo%02d@abfit.kg", i),
                    "+996 700 000 " + String.format("%03d", i), Role.CLIENT, hash);
        }
    }

    private User user(String name, String email, String phone, Role role, String hash) {
        User u = new User();
        u.setFullName(name);
        u.setEmail(email);
        u.setPhone(phone);
        u.setRole(role);
        u.setPasswordHash(hash);
        return users.save(u);
    }

    private void trainer(String name, String email, String phone, String hash,
                         String specialization, int years, String about, String certificates) {
        User u = user(name, email, phone, Role.TRAINER, hash);
        TrainerProfile p = new TrainerProfile();
        p.setUser(u);
        p.setSpecialization(specialization);
        p.setExperienceYears(years);
        p.setAbout(about);
        p.setCertificates(certificates);
        trainers.save(p);
    }

    // ---------- расписание ----------

    private record Slot(LocalTime time, String type, String hall, String trainer, Level level, int minutes) {}

    private void seedSessions() {
        Map<String, TrainingType> typeByName = new HashMap<>();
        types.findAll().forEach(t -> typeByName.put(t.getName(), t));
        Map<String, Hall> hallByName = new HashMap<>();
        halls.findAll().forEach(h -> hallByName.put(h.getName(), h));
        Map<String, TrainerProfile> trainerByName = new HashMap<>();
        trainers.findAll().forEach(t -> trainerByName.put(t.getUser().getFullName(), t));
        List<User> clients = users.findAll().stream()
                .filter(u -> u.getEmail().startsWith("demo")).sorted(Comparator.comparing(User::getEmail)).toList();

        List<Slot> slots = List.of(
                new Slot(LocalTime.of(8, 0), "Йога", "Студия йоги", "Айгерим Сатыбалдиева", Level.BEGINNER, 60),
                new Slot(LocalTime.of(10, 0), "Силовая тренировка", "Большой зал", "Данияр Кадыров", Level.INTERMEDIATE, 60),
                new Slot(LocalTime.of(12, 0), "Здоровая спина и осанка", "Малый зал", "Нурлан Асанов", Level.BEGINNER, 50),
                new Slot(LocalTime.of(18, 30), "Кардио", "Большой зал", "Алина Петрова", Level.INTERMEDIATE, 45),
                new Slot(LocalTime.of(19, 30), "Пилатес", "Малый зал", "Эльвира Токтогулова", Level.BEGINNER, 55),
                new Slot(LocalTime.of(20, 0), "Йога", "Студия йоги", "Айгерим Сатыбалдиева", Level.ADVANCED, 75));

        LocalDate today = LocalDate.now(clubZone);
        int counter = 0;
        List<Booking> toSave = new ArrayList<>();
        for (int d = 0; d < 14; d++) {
            LocalDate date = today.plusDays(d);
            for (int s = 0; s < slots.size(); s++) {
                Slot slot = slots.get(s);
                // поздняя йога — только пн, ср, пт
                if (s == 5 && date.getDayOfWeek().getValue() % 2 == 0) {
                    continue;
                }
                ZonedDateTime start = ZonedDateTime.of(date, slot.time(), clubZone);
                Hall hall = hallByName.get(slot.hall());

                ClassSession cs = new ClassSession();
                cs.setTrainingType(typeByName.get(slot.type()));
                cs.setTrainer(trainerByName.get(slot.trainer()));
                cs.setHall(hall);
                cs.setStartAt(start.toInstant());
                cs.setDurationMinutes(slot.minutes());
                cs.setLevel(d % 3 == 0 && slot.level() == Level.INTERMEDIATE ? Level.ADVANCED : slot.level());
                cs.setCapacity(hall.getCapacity());
                sessions.save(cs);

                // псевдослучайное, но детерминированное заполнение мест
                int filled = Math.min((counter * 5 + 3) % (cs.getCapacity() + 1), clients.size());
                for (int i = 0; i < filled; i++) {
                    Booking b = new Booking();
                    b.setSession(cs);
                    b.setClient(clients.get(i));
                    toSave.add(b);
                }
                counter++;
            }
        }
        bookings.saveAll(toSave);
    }
}
