package kg.abfit.repo;

import kg.abfit.domain.UserMembership;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import kg.abfit.domain.User;
import java.util.List;

public interface UserMembershipRepository extends JpaRepository<UserMembership, Long> {
    List<UserMembership> findByClientIdOrderByActivatedAtDesc(Long clientId);
    long countByTypeId(Long typeId);

    /** Абонементы, срок которых истекает в интервале (from, to] — для уведомления о скором окончании. */
    @Query("select m from UserMembership m join fetch m.client where m.expiresAt > :from and m.expiresAt <= :to")
    List<UserMembership> findExpiringBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Клиенты, у которых сейчас действует абонемент этого типа (срок не истёк, занятия остались или безлимит). */
    @Query("select distinct m.client from UserMembership m where m.type.id = :typeId and m.expiresAt > :now "
            + "and (m.remainingSessions is null or m.remainingSessions > 0)")
    List<User> findActiveClientsByType(@Param("typeId") Long typeId, @Param("now") Instant now);
}
