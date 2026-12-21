package kg.abfit.repo;

import kg.abfit.domain.TrainingCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TrainingCategoryRepository extends JpaRepository<TrainingCategory, Long> {
    List<TrainingCategory> findAllByOrderBySortOrderAsc();
    Optional<TrainingCategory> findByNameIgnoreCase(String name);
}
