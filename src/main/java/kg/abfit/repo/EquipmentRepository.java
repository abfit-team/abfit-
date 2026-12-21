package kg.abfit.repo;

import kg.abfit.domain.Equipment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface EquipmentRepository extends JpaRepository<Equipment, Long> {
    List<Equipment> findAllByOrderByNameAsc();
    boolean existsByHallId(Long hallId);
}
