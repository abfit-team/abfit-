package kg.abfit.repo;

import kg.abfit.domain.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import kg.abfit.domain.Role;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long>, JpaSpecificationExecutor<User> {
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);

    /** Все пользователи роли (например, администраторы — для уведомления о неудавшемся возврате). */
    List<User> findByRole(Role role);

    /** Поиск по имени или email; pattern передаётся уже в нижнем регистре вида «%текст%». */
    @Query("select u from User u where lower(u.fullName) like :pattern or lower(u.email) like :pattern")
    Page<User> search(@Param("pattern") String pattern, Pageable pageable);
}
