package com.slowscape.service;

import com.slowscape.entity.GenerationTaskEntity;
import com.slowscape.entity.MediaCleanupEntity;
import com.slowscape.entity.VideoAssetEntity;
import com.slowscape.model.GenerationTask;
import com.slowscape.model.VideoAsset;
import com.slowscape.repo.CommentRepo;
import com.slowscape.repo.GenerationTaskRepo;
import com.slowscape.repo.MediaCleanupRepo;
import com.slowscape.repo.VideoAssetRepo;
import com.slowscape.repo.UserRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.time.Duration;

/**
 * 生成任务的事务边界。所有终态都通过带前置状态条件的 SQL 更新，保证成功、失败、取消只能有一个胜出。
 */
@Service
public class GenerationPersistenceService {
    private static final String RESTART_MESSAGE = "服务重启导致任务中断，请重新生成";
    private static final Duration WORKER_LEASE = Duration.ofMinutes(2);

    private final GenerationTaskRepo taskRepo;
    private final VideoAssetRepo assetRepo;
    private final CommentRepo commentRepo;
    private final UserRepo userRepo;
    private final MediaCleanupRepo cleanupRepo;
    private final String workerId = UUID.randomUUID().toString();

    public GenerationPersistenceService(GenerationTaskRepo taskRepo, VideoAssetRepo assetRepo,
                                        CommentRepo commentRepo, UserRepo userRepo, MediaCleanupRepo cleanupRepo) {
        this.taskRepo = taskRepo;
        this.assetRepo = assetRepo;
        this.commentRepo = commentRepo;
        this.userRepo = userRepo;
        this.cleanupRepo = cleanupRepo;
    }

    public enum CreationStatus { CREATED, REPLAYED, CONFLICT, LIMIT_REACHED }
    public record CreationResult(CreationStatus status, String taskId, String taskStatus) {}

    /** 用户行锁串行化同一用户的限额检查与任务创建；唯一索引再兜底幂等键。 */
    @Transactional
    public CreationResult createLimited(GenerationTask task, String ownerId, String idempotencyKey,
                                        String requestHash, int maxActive) {
        if (userRepo.lockById(ownerId).isEmpty()) throw new IllegalStateException("用户不存在");
        if (idempotencyKey != null) {
            var existing = taskRepo.findByOwnerIdAndIdempotencyKey(ownerId, idempotencyKey);
            if (existing.isPresent()) {
                var saved = existing.get();
                if (!Objects.equals(saved.getRequestHash(), requestHash))
                    return new CreationResult(CreationStatus.CONFLICT, saved.getTaskId(), saved.getStatus());
                return new CreationResult(CreationStatus.REPLAYED, saved.getTaskId(), saved.getStatus());
            }
        }
        if (taskRepo.countByOwnerIdAndStatusIn(ownerId, List.of("queued", "processing")) >= maxActive)
            return new CreationResult(CreationStatus.LIMIT_REACHED, null, null);

        GenerationTaskEntity entity = GenerationTaskEntity.fromModel(task);
        entity.setOwnerId(ownerId);
        entity.setIdempotencyKey(idempotencyKey);
        entity.setRequestHash(requestHash);
        setLease(entity);
        taskRepo.saveAndFlush(entity);
        return new CreationResult(CreationStatus.CREATED, task.getTask_id(), task.getStatus());
    }

    @Transactional
    public void create(GenerationTask task, String ownerId) {
        GenerationTaskEntity entity = GenerationTaskEntity.fromModel(task);
        entity.setOwnerId(ownerId);
        setLease(entity);
        taskRepo.save(entity);
    }

    @Transactional
    public boolean markProcessing(GenerationTask task) {
        return taskRepo.markProcessing(task.getTask_id(), task.getProvider(),
                task.getProvider_task_id(), task.getUpdated_at()) == 1;
    }

    @Transactional
    public boolean markFailed(GenerationTask task) {
        GenerationTask.TaskError error = task.getError();
        return taskRepo.markFailed(task.getTask_id(), error.getCode(), error.getMessage(), task.getUpdated_at()) == 1;
    }

    /** 成功状态和资产必须在同一个事务提交，避免取消竞态产生孤儿资产。 */
    @Transactional
    public boolean complete(GenerationTask task, VideoAsset asset) {
        GenerationTaskEntity current = taskRepo.findById(task.getTask_id()).orElse(null);
        if (current == null) return false;
        if (taskRepo.markSucceeded(task.getTask_id(), asset.getVideo_id(), task.getUpdated_at()) != 1) return false;

        VideoAssetEntity assetEntity = VideoAssetEntity.fromModel(asset);
        assetEntity.setOwnerId(current.getOwnerId());
        assetRepo.save(assetEntity);
        return true;
    }

    @Transactional
    public boolean cancel(String taskId, String ownerId, String updatedAt) {
        return taskRepo.cancelActive(taskId, ownerId, updatedAt) == 1;
    }

    @Transactional
    public int renewOwnLeases() {
        return taskRepo.renewLeases(workerId, Instant.now().plus(WORKER_LEASE));
    }

    @Transactional
    public int failExpiredTasks() {
        Instant now = Instant.now();
        return taskRepo.failExpired(RESTART_MESSAGE, now.toString(), now);
    }

    @Transactional
    public int failOwnTasks() {
        return taskRepo.failOwned(workerId, RESTART_MESSAGE, Instant.now().toString());
    }

    private void setLease(GenerationTaskEntity entity) {
        entity.setWorkerId(workerId);
        entity.setLeaseExpiresAt(Instant.now().plus(WORKER_LEASE));
    }

    /** 删除生成资产时同步清理评论和任务上的资产引用。 */
    @Transactional
    public VideoAsset removeGeneratedAsset(String videoId, String ownerId) {
        return assetRepo.findByVideoIdAndOwnerId(videoId, ownerId)
                .filter(entity -> !"library".equals(entity.getSource()))
                .map(entity -> {
                    VideoAsset asset = entity.toModel();
                    if (asset.getMaster() != null && asset.getMaster().startsWith("s3://"))
                        cleanupRepo.save(new MediaCleanupEntity(videoId, asset.getMaster()));
                    commentRepo.deleteByVideoId(videoId);
                    taskRepo.clearAssetReference(videoId);
                    assetRepo.delete(entity);
                    return asset;
                }).orElse(null);
    }
}
