package kg.abfit.repo;

import kg.abfit.domain.MembershipType;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface MembershipTypeRepository extends JpaRepository<MembershipType, Long> {
    List<MembershipType> findByActiveTrueOrderBySortOrderAsc();
    List<MembershipType> findAllByOrderBySortOrderAscIdAsc();

    /** Публичный каталог: индивидуальные абонементы конкретных клиентов сюда не попадают. */
    List<MembershipType> findByActiveTrueAndForClientIsNullOrderBySortOrderAsc();
}
