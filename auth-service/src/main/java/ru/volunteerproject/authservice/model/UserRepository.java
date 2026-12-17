package ru.volunteerproject.authservice.model;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    User findByEmail(String email);
    Boolean existsByEmail(String email);

    @Modifying
    @Query("""
    update User u
    set status = 'active'
    where u.id = :id
    """)
    int activeUser(
            @Param("id") UUID id
    );
}
