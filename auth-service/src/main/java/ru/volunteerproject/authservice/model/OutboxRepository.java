package ru.volunteerproject.authservice.model;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface OutboxRepository extends JpaRepository<Outbox, UUID> {

    @Query("""
    select o
    from Outbox o
    where o.status = :status
      and o.nextAttemptAt <= :now
    order by o.nextAttemptAt, o.createdAt, o.id
    """)
    List<Outbox> findReadyToPublish(
            @Param("status") String status,
            @Param("now") Instant now,
            Pageable pageable
    );

    @Modifying
    @Transactional
    @Query("""
    update Outbox o
    set o.attemptCount = o.attemptCount + 1
    where o.id = :id
      and o.status = 'pending'
    """)
    int incrementAttemptCount(@Param("id") UUID id);

    @Modifying
    @Transactional
    @Query("""
    update Outbox o
    set o.lastError = :error,
        o.nextAttemptAt = :nextAttemptAt
    where o.id = :id
      and o.status = 'pending'
    """)
    void recordFailure(
            @Param("id") UUID id,
            @Param("error") String error,
            @Param("nextAttemptAt") Instant nextAttemptAt
    );

    @Modifying
    @Transactional
    @Query("""
    update Outbox o
    set o.status = 'published',
        o.publishedAt = :now,
        o.lastError = null
    where o.id = :id
      and o.status = 'pending'
    """)
    void markPublished(
            @Param("id") UUID id,
            @Param("now") Instant now
    );
}
