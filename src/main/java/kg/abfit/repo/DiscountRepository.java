package kg.abfit.repo;

import kg.abfit.domain.Discount;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface DiscountRepository extends JpaRepository<Discount, Long> {
    List<Discount> findByActiveTrue();
    List<Discount> findAllByOrderByIdDesc();
}
