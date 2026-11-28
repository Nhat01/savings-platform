package vn.nvest.savings.user;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    /** Khóa dòng user cho đến hết transaction: khóa trước, đọc sau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    Page<User> findAllByOrderByIdDesc(Pageable pageable);

    Page<User> findByStatusOrderByIdDesc(UserStatus status, Pageable pageable);

    Page<User> findByEmailContainingIgnoreCaseOrderByIdDesc(String keyword, Pageable pageable);

    Page<User> findByEmailContainingIgnoreCaseAndStatusOrderByIdDesc(String keyword, UserStatus status,
                                                                     Pageable pageable);
}
