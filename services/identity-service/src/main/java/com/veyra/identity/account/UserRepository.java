package com.veyra.identity.account;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    @Query("select count(u) > 0 from User u where :role member of u.roles")
    boolean existsByRole(Role role);

    @Query("""
            select u from User u
            where :role member of u.roles
              and (u.email like concat('%', :search, '%') or lower(u.fullName) like concat('%', :search, '%'))
            """)
    Page<User> findByRole(Role role, String search, Pageable pageable);

    /** One statement, so that simultaneous attempts are all counted. Locking restarts the count. */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update users
               set locked_until  = case when failed_logins + 1 >= :max then :lockUntil else locked_until end,
                   failed_logins = case when failed_logins + 1 >= :max then 0 else failed_logins + 1 end
             where id = :id
            """)
    void recordFailedLogin(UUID id, int max, Instant lockUntil);

    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update users set failed_logins = 0, locked_until = null where id = :id
            """)
    void clearFailedLogins(UUID id);
}
