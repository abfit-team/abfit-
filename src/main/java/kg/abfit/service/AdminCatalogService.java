package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.*;
import kg.abfit.web.forms.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;

/**
 * Администратор: залы, инвентарь, категории программ и типы тренировок (ТЗ 4.4, 5.4).
 * Всё добавляется и правится через панель без изменения кода. Нельзя удалить то, что уже используется.
 */
@Service
public class AdminCatalogService {

    private final HallRepository halls;
    private final EquipmentRepository equipment;
    private final TrainingCategoryRepository categories;
    private final TrainingTypeRepository types;
    private final ClassSessionRepository sessions;
    private final AuditService audit;

    public AdminCatalogService(HallRepository halls, EquipmentRepository equipment,
                               TrainingCategoryRepository categories, TrainingTypeRepository types,
                               ClassSessionRepository sessions, AuditService audit) {
        this.halls = halls;
        this.equipment = equipment;
        this.categories = categories;
        this.types = types;
        this.sessions = sessions;
        this.audit = audit;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    // ---------- залы ----------

    @Transactional(readOnly = true)
    public List<Hall> halls() { return halls.findAllByOrderByNameAsc(); }

    @Transactional(readOnly = true)
    public HallForm hallForm(Long id) {
        Hall h = halls.findById(id).orElseThrow(AdminCatalogService::notFound);
        HallForm f = new HallForm();
        f.setId(h.getId());
        f.setName(h.getName());
        f.setDescription(h.getDescription());
        f.setCapacity(h.getCapacity());
        f.setZoneId(h.getZoneId());
        return f;
    }

    @Transactional
    public void saveHall(HallForm f, AppUserDetails actor) {
        String name = f.getName().trim();
        halls.findByNameIgnoreCase(name).filter(h -> !h.getId().equals(f.getId())).ifPresent(h -> {
            throw new BusinessException("catalog.error.nameTaken");
        });
        try {
            ZoneId.of(f.getZoneId().trim());
        } catch (DateTimeException e) {
            throw new BusinessException("catalog.error.zone");
        }
        Hall h = f.getId() == null ? new Hall() : halls.findById(f.getId()).orElseThrow(AdminCatalogService::notFound);
        h.setName(name);
        h.setDescription(blankToNull(f.getDescription()));
        h.setCapacity(f.getCapacity());
        h.setZoneId(f.getZoneId().trim());
        halls.save(h);
        audit.log(actor, f.getId() == null ? "HALL_CREATE" : "HALL_UPDATE", name);
    }

    @Transactional
    public void deleteHall(Long id, AppUserDetails actor) {
        Hall h = halls.findById(id).orElseThrow(AdminCatalogService::notFound);
        if (equipment.existsByHallId(id) || sessions.existsByHallId(id)) {
            throw new BusinessException("catalog.error.inUse");
        }
        halls.delete(h);
        audit.log(actor, "HALL_DELETE", h.getName());
    }

    // ---------- инвентарь ----------

    @Transactional(readOnly = true)
    public List<Equipment> equipment() { return equipment.findAllByOrderByNameAsc(); }

    @Transactional(readOnly = true)
    public EquipmentForm equipmentForm(Long id) {
        Equipment e = equipment.findById(id).orElseThrow(AdminCatalogService::notFound);
        EquipmentForm f = new EquipmentForm();
        f.setId(e.getId());
        f.setName(e.getName());
        f.setDescription(e.getDescription());
        f.setQuantity(e.getQuantity());
        f.setIconClass(e.getIconClass());
        f.setHallId(e.getHall().getId());
        return f;
    }

    @Transactional
    public void saveEquipment(EquipmentForm f, AppUserDetails actor) {
        Hall hall = halls.findById(f.getHallId()).orElseThrow(() -> new BusinessException("catalog.error.hall"));
        Equipment e = f.getId() == null ? new Equipment()
                : equipment.findById(f.getId()).orElseThrow(AdminCatalogService::notFound);
        e.setName(f.getName().trim());
        e.setDescription(blankToNull(f.getDescription()));
        e.setQuantity(f.getQuantity());
        e.setIconClass(blankToNull(f.getIconClass()) == null ? "bi-box" : f.getIconClass().trim());
        e.setHall(hall);
        equipment.save(e);
        audit.log(actor, f.getId() == null ? "EQUIPMENT_CREATE" : "EQUIPMENT_UPDATE", e.getName());
    }

    @Transactional
    public void deleteEquipment(Long id, AppUserDetails actor) {
        Equipment e = equipment.findById(id).orElseThrow(AdminCatalogService::notFound);
        equipment.delete(e);
        audit.log(actor, "EQUIPMENT_DELETE", e.getName());
    }

    // ---------- категории ----------

    @Transactional(readOnly = true)
    public List<TrainingCategory> categories() { return categories.findAllByOrderBySortOrderAsc(); }

    @Transactional(readOnly = true)
    public CategoryForm categoryForm(Long id) {
        TrainingCategory c = categories.findById(id).orElseThrow(AdminCatalogService::notFound);
        CategoryForm f = new CategoryForm();
        f.setId(c.getId());
        f.setName(c.getName());
        f.setDescription(c.getDescription());
        f.setSortOrder(c.getSortOrder());
        return f;
    }

    @Transactional
    public void saveCategory(CategoryForm f, AppUserDetails actor) {
        String name = f.getName().trim();
        categories.findByNameIgnoreCase(name).filter(c -> !c.getId().equals(f.getId())).ifPresent(c -> {
            throw new BusinessException("catalog.error.nameTaken");
        });
        TrainingCategory c = f.getId() == null ? new TrainingCategory()
                : categories.findById(f.getId()).orElseThrow(AdminCatalogService::notFound);
        c.setName(name);
        c.setDescription(blankToNull(f.getDescription()));
        c.setSortOrder(f.getSortOrder());
        categories.save(c);
        audit.log(actor, f.getId() == null ? "CATEGORY_CREATE" : "CATEGORY_UPDATE", name);
    }

    @Transactional
    public void deleteCategory(Long id, AppUserDetails actor) {
        TrainingCategory c = categories.findById(id).orElseThrow(AdminCatalogService::notFound);
        if (types.existsByCategoryId(id)) {
            throw new BusinessException("catalog.error.inUse");
        }
        categories.delete(c);
        audit.log(actor, "CATEGORY_DELETE", c.getName());
    }

    // ---------- типы тренировок ----------

    @Transactional(readOnly = true)
    public List<TrainingType> types() { return types.findAllByOrderByNameAsc(); }

    @Transactional(readOnly = true)
    public TypeForm typeForm(Long id) {
        TrainingType t = types.findById(id).orElseThrow(AdminCatalogService::notFound);
        TypeForm f = new TypeForm();
        f.setId(t.getId());
        f.setName(t.getName());
        f.setDescription(t.getDescription());
        f.setIconClass(t.getIconClass());
        f.setCategoryId(t.getCategory().getId());
        f.setGroupClass(t.isGroupClass());
        f.setPersonalPrice(t.getPersonalPrice());
        return f;
    }

    @Transactional
    public void saveType(TypeForm f, AppUserDetails actor) {
        String name = f.getName().trim();
        types.findByNameIgnoreCase(name).filter(t -> !t.getId().equals(f.getId())).ifPresent(t -> {
            throw new BusinessException("catalog.error.nameTaken");
        });
        TrainingCategory category = categories.findById(f.getCategoryId())
                .orElseThrow(() -> new BusinessException("catalog.error.category"));
        // персональная тренировка оплачивается отдельно, поэтому ей нужна цена; групповые идут по абонементу
        if (!f.isGroupClass() && (f.getPersonalPrice() == null || f.getPersonalPrice().signum() <= 0)) {
            throw new BusinessException("catalog.error.price");
        }
        TrainingType t = f.getId() == null ? new TrainingType()
                : types.findById(f.getId()).orElseThrow(AdminCatalogService::notFound);
        t.setName(name);
        t.setDescription(blankToNull(f.getDescription()));
        t.setIconClass(blankToNull(f.getIconClass()) == null ? "bi-stars" : f.getIconClass().trim());
        t.setCategory(category);
        t.setGroupClass(f.isGroupClass());
        t.setPersonalPrice(f.isGroupClass() ? null : f.getPersonalPrice());
        types.save(t);
        audit.log(actor, f.getId() == null ? "TYPE_CREATE" : "TYPE_UPDATE", name);
    }

    @Transactional
    public void deleteType(Long id, AppUserDetails actor) {
        TrainingType t = types.findById(id).orElseThrow(AdminCatalogService::notFound);
        if (sessions.existsByTrainingTypeId(id)) {
            throw new BusinessException("catalog.error.inUse");
        }
        types.delete(t);
        audit.log(actor, "TYPE_DELETE", t.getName());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
