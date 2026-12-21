package kg.abfit.repo;

import kg.abfit.domain.CustomMembershipRequest;
import kg.abfit.domain.CustomRequestStatus;
import kg.abfit.domain.MembershipType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CustomMembershipRequestRepository extends JpaRepository<CustomMembershipRequest, Long> {

    List<CustomMembershipRequest> findByClientIdOrderByCreatedAtDesc(Long clientId);

    boolean existsByClientIdAndStatus(Long clientId, CustomRequestStatus status);

    Optional<CustomMembershipRequest> findByOfferedType(MembershipType type);

    /** Для администратора: запросы в нужном статусе, сначала старые (их нужно обработать первыми). */
    Page<CustomMembershipRequest> findByStatusOrderByCreatedAtAsc(CustomRequestStatus status, Pageable pageable);

    /** Уже обработанные запросы, сначала новые — история в админ-панели. */
    Page<CustomMembershipRequest> findByStatusNotOrderByCreatedAtDesc(CustomRequestStatus status, Pageable pageable);

    long countByStatus(CustomRequestStatus status);
}
