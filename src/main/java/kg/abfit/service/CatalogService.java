package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.service.Views.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.stream.Collectors;

/** Публичный каталог клуба: направления, тренеры, залы, инвентарь, абонементы. */
@Service
@Transactional(readOnly = true)
public class CatalogService {

    private final TrainingCategoryRepository categories;
    private final TrainingTypeRepository types;
    private final TrainerProfileRepository trainers;
    private final HallRepository halls;
    private final EquipmentRepository equipment;
    private final MembershipTypeRepository memberships;
    private final PricingService pricing;

    public CatalogService(TrainingCategoryRepository categories, TrainingTypeRepository types,
                          TrainerProfileRepository trainers, HallRepository halls,
                          EquipmentRepository equipment, MembershipTypeRepository memberships,
                          PricingService pricing) {
        this.categories = categories;
        this.types = types;
        this.trainers = trainers;
        this.halls = halls;
        this.equipment = equipment;
        this.memberships = memberships;
        this.pricing = pricing;
    }

    public List<CategoryView> categoriesWithTypes() {
        Map<Long, List<TypeView>> byCategory = new HashMap<>();
        for (TrainingType t : types.findAllByOrderByNameAsc()) {
            byCategory.computeIfAbsent(t.getCategory().getId(), k -> new ArrayList<>())
                    .add(new TypeView(t.getId(), t.getName(), t.getDescription(), t.getIconClass(), t.isGroupClass()));
        }
        List<CategoryView> result = new ArrayList<>();
        for (TrainingCategory c : categories.findAllByOrderBySortOrderAsc()) {
            result.add(new CategoryView(c.getId(), c.getName(), c.getDescription(),
                    byCategory.getOrDefault(c.getId(), List.of())));
        }
        return result;
    }

    /** Типы групповых занятий — для фильтра расписания. */
    public List<TypeView> groupTypes() {
        return types.findByGroupClassTrueOrderByNameAsc().stream()
                .map(t -> new TypeView(t.getId(), t.getName(), t.getDescription(), t.getIconClass(), true))
                .toList();
    }

    public List<TrainerCard> trainers() {
        return trainers.findAllByOrderByUserFullNameAsc().stream().map(CatalogService::toCard).toList();
    }

    public TrainerCard trainer(Long id) {
        return trainers.findById(id).map(CatalogService::toCard)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public List<HallView> hallsWithEquipment() {
        Map<Long, List<EquipmentView>> byHall = new HashMap<>();
        for (Equipment e : equipment.findAllByOrderByNameAsc()) {
            byHall.computeIfAbsent(e.getHall().getId(), k -> new ArrayList<>())
                    .add(new EquipmentView(e.getName(), e.getDescription(), e.getQuantity(), e.getIconClass()));
        }
        List<HallView> result = new ArrayList<>();
        for (Hall h : halls.findAllByOrderByNameAsc()) {
            result.add(new HallView(h.getId(), h.getName(), h.getDescription(), h.getCapacity(),
                    byHall.getOrDefault(h.getId(), List.of())));
        }
        return result;
    }

    /** Действующие типы абонементов с ценой по скидке (скидка рассчитывается автоматически). */
    public List<MembershipView> memberships() {
        List<MembershipType> active = memberships.findByActiveTrueAndForClientIsNullOrderBySortOrderAsc();
        return toViews(active);
    }

    /**
     * Тип абонемента для страницы оформления покупки: общий тип из каталога или индивидуальный тип этого клиента
     * (ТЗ 4.2). Чужой индивидуальный тип недоступен — как будто его нет.
     */
    public MembershipView membershipFor(Long id, Long clientId) {
        MembershipType m = memberships.findById(id)
                .filter(MembershipType::isActive)
                .filter(t -> t.getForClient() == null || t.getForClient().getId().equals(clientId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return toViews(List.of(m)).get(0);
    }

    private List<MembershipView> toViews(List<MembershipType> list) {
        Map<Long, PricingService.Quote> quotes = pricing.quoteAll(list);
        return list.stream()
                .map(m -> {
                    PricingService.Quote q = quotes.get(m.getId());
                    return new MembershipView(m.getId(), m.getName(), m.getDescription(), m.getKind(),
                            m.getSessionsCount(), m.getDurationMonths(), m.getPrice(),
                            q.finalPrice(), q.discountPercent());
                })
                .toList();
    }

    private static TrainerCard toCard(TrainerProfile p) {
        String name = p.getUser().getFullName();
        List<String> certs = p.getCertificates() == null || p.getCertificates().isBlank()
                ? List.of()
                : Arrays.stream(p.getCertificates().split(";")).map(String::trim)
                        .filter(s -> !s.isEmpty()).collect(Collectors.toList());
        return new TrainerCard(p.getId(), name, initials(name), p.getSpecialization(),
                p.getExperienceYears(), p.getAbout(), certs,
                p.getPhotoFile() == null ? null : p.getPhotoFile().substring(0, 8));
    }

    static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String part : name.trim().split("\\s+")) {
            if (!part.isEmpty() && sb.length() < 2) {
                sb.append(Character.toUpperCase(part.charAt(0)));
            }
        }
        return sb.toString();
    }
}
