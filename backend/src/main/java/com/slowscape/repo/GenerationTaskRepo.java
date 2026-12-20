package com.slowscape.repo;

import com.slowscape.entity.GenerationTaskEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;
import java.time.Instant;

public interface GenerationTaskRepo extends JpaRepository<GenerationTaskEntity, String> {
    org.springframework.data.domain.Page<GenerationTaskEntity> findByOwnerId(String ownerId, org.springframework.data.domain.Pageable pageable);
    long countByOwnerIdAndBudgetCreatedAtAfter(String ownerId, Instant after);
    long countByStatusIn(Collection<String> statuses);
    @Query("select coalesce(sum(t.reservedSeconds),0) from GenerationTaskEntity t where t.budgetCreatedAt >= :since and (:owner is null or t.ownerId = :owner)")
    long reservedSince(@Param("owner") String owner, @Param("since") Instant since);
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update GenerationTaskEntity t set t.status = 'processing' where t.taskId = :id and t.status = 'queued'")
    int claimSubmission(@Param("id") String id);
    long countByOwnerIdAndStatusIn(String ownerId, Collection<String> statuses);
    Optional<GenerationTaskEntity> findByTaskIdAndOwnerId(String taskId, String ownerId);
    Optional<GenerationTaskEntity> findByOwnerIdAndIdempotencyKey(String ownerId, String idempotencyKey);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.status = 'processing', t.provider = :provider,
                   t.providerTaskId = :providerTaskId, t.updatedAt = :updatedAt
             where t.taskId = :taskId and (t.status = 'queued' or (t.status = 'processing' and t.providerTaskId is null))
            """)
    int markProcessing(@Param("taskId") String taskId,
                       @Param("provider") String provider,
                       @Param("providerTaskId") String providerTaskId,
                       @Param("updatedAt") String updatedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.status = 'failed', t.errorCode = :errorCode,
                   t.errorMessage = :errorMessage, t.updatedAt = :updatedAt
             where t.taskId = :taskId and t.status in ('queued', 'processing')
            """)
    int markFailed(@Param("taskId") String taskId,
                   @Param("errorCode") String errorCode,
                   @Param("errorMessage") String errorMessage,
                   @Param("updatedAt") String updatedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.status = 'succeeded', t.assetVideoId = :assetVideoId,
                   t.errorCode = null, t.errorMessage = null, t.updatedAt = :updatedAt
             where t.taskId = :taskId and t.status in ('queued', 'processing')
            """)
    int markSucceeded(@Param("taskId") String taskId,
                      @Param("assetVideoId") String assetVideoId,
                      @Param("updatedAt") String updatedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.status = 'cancelled', t.updatedAt = :updatedAt
             where t.taskId = :taskId and t.ownerId = :ownerId
               and t.status in ('queued', 'processing')
            """)
    int cancelActive(@Param("taskId") String taskId,
                     @Param("ownerId") String ownerId,
                     @Param("updatedAt") String updatedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.leaseExpiresAt = :expiresAt
             where t.workerId = :workerId and t.status in ('queued', 'processing')
            """)
    int renewLeases(@Param("workerId") String workerId, @Param("expiresAt") Instant expiresAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.status = 'failed', t.errorCode = 'INTERRUPTED_RESTART',
                   t.errorMessage = :message, t.updatedAt = :updatedAt
             where t.status in ('queued', 'processing')
               and (t.leaseExpiresAt is null or t.leaseExpiresAt < :now)
            """)
    int failExpired(@Param("message") String message, @Param("updatedAt") String updatedAt,
                    @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update GenerationTaskEntity t
               set t.status = 'failed', t.errorCode = 'INTERRUPTED_RESTART',
                   t.errorMessage = :message, t.updatedAt = :updatedAt
             where t.workerId = :workerId and t.status in ('queued', 'processing')
            """)
    int failOwned(@Param("workerId") String workerId, @Param("message") String message,
                  @Param("updatedAt") String updatedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update GenerationTaskEntity t set t.assetVideoId = null where t.assetVideoId = :videoId")
    int clearAssetReference(@Param("videoId") String videoId);
}
