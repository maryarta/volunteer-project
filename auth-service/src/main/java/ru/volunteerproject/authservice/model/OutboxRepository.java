package ru.volunteerproject.authservice.model;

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

    @Transactional
    @Query(value = """
    WITH claimed AS (
        SELECT id
        FROM outbox
        WHERE status = 'pending'
          AND next_attempt_at <= :now
        ORDER BY next_attempt_at, created_at, id
        LIMIT :batchSize
        FOR UPDATE SKIP LOCKED
    )
    UPDATE outbox o
    SET attempt_count = o.attempt_count + 1,
        next_attempt_at = :leaseUntil
    FROM claimed
    WHERE o.id = claimed.id
    RETURNING o.*
    """, nativeQuery = true)
    List<Outbox> claimReadyToPublish(
            @Param("now") Instant now,
            @Param("leaseUntil") Instant leaseUntil,
            @Param("batchSize") int batchSize
    );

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
