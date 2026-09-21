package com.slowscape.service;

import com.slowscape.entity.CommentEntity;
import com.slowscape.entity.UserEntity;
import com.slowscape.model.GenerationTask;
import com.slowscape.model.VideoAsset;
import com.slowscape.repo.CommentRepo;
import com.slowscape.repo.GenerationTaskRepo;
import com.slowscape.repo.MediaCleanupRepo;
import com.slowscape.repo.VideoAssetRepo;
import com.slowscape.repo.UserRepo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
@Import(GenerationPersistenceService.class)
class GenerationPersistenceServiceTest {
    @Autowired GenerationPersistenceService persistence;
    @Autowired GenerationTaskRepo taskRepo;
    @Autowired VideoAssetRepo assetRepo;
    @Autowired CommentRepo commentRepo;
    @Autowired UserRepo userRepo;
    @Autowired MediaCleanupRepo cleanupRepo;

    @Test
    void idempotencyReplayConflictAndActiveLimit() {
        userRepo.saveAndFlush(new UserEntity("owner-idempotent", "idem-user", "idem@example.test", "hash"));
        var first = persistence.createLimited(task("task-idem-1"), "owner-idempotent", "request-1", "hash-1", 1);
        var replay = persistence.createLimited(task("task-idem-2"), "owner-idempotent", "request-1", "hash-1", 1);
        var conflict = persistence.createLimited(task("task-idem-3"), "owner-idempotent", "request-1", "hash-2", 1);
        var limited = persistence.createLimited(task("task-idem-4"), "owner-idempotent", "request-2", "hash-2", 1);

        assertThat(first.status()).isEqualTo(GenerationPersistenceService.CreationStatus.CREATED);
        assertThat(replay.status()).isEqualTo(GenerationPersistenceService.CreationStatus.REPLAYED);
        assertThat(replay.taskId()).isEqualTo(first.taskId());
        assertThat(conflict.status()).isEqualTo(GenerationPersistenceService.CreationStatus.CONFLICT);
        assertThat(limited.status()).isEqualTo(GenerationPersistenceService.CreationStatus.LIMIT_REACHED);
        assertThat(taskRepo.countByOwnerIdAndStatusIn("owner-idempotent", List.of("queued"))).isEqualTo(1);
    }

    @Test
    void anotherInstanceOnlyReapsExpiredLeases() {
        userRepo.saveAndFlush(new UserEntity("owner-leases", "lease-user", "lease@example.test", "hash"));
        var anotherInstance = new GenerationPersistenceService(taskRepo, assetRepo, commentRepo, userRepo, cleanupRepo);
        persistence.createLimited(task("task-lease-1"), "owner-leases", null, "hash-1", 3);

        assertThat(anotherInstance.failExpiredTasks()).isZero();
        var active = taskRepo.findById("task-lease-1").orElseThrow();
        active.setLeaseExpiresAt(Instant.now().minusSeconds(1));
        taskRepo.saveAndFlush(active);
        assertThat(persistence.renewOwnLeases()).isEqualTo(1);
        assertThat(anotherInstance.failExpiredTasks()).isZero();

        active.setLeaseExpiresAt(Instant.now().minusSeconds(1));
        taskRepo.saveAndFlush(active);
        assertThat(anotherInstance.failExpiredTasks()).isEqualTo(1);
        assertThat(taskRepo.findById("task-lease-1").orElseThrow().getStatus()).isEqualTo("failed");

        anotherInstance.createLimited(task("task-lease-2"), "owner-leases", null, "hash-2", 3);
        assertThat(persistence.failOwnTasks()).isZero();
        assertThat(taskRepo.findById("task-lease-2").orElseThrow().getStatus()).isEqualTo("queued");
    }

    @Test
    void cancellationWinsAgainstLateSuccessCallback() {
        GenerationTask task = task("task-cancel");
        persistence.create(task, "owner-1");
        task.setStatus("processing");
        task.setProvider("happyhorse");
        task.setProvider_task_id("provider-1");
        task.setUpdated_at(Instant.now().toString());

        assertThat(persistence.markProcessing(task)).isTrue();
        assertThat(persistence.cancel(task.getTask_id(), "owner-1", Instant.now().toString())).isTrue();

        VideoAsset lateAsset = asset("asset-late");
        task.setStatus("succeeded");
        task.setUpdated_at(Instant.now().toString());
        assertThat(persistence.complete(task, lateAsset)).isFalse();
        assertThat(assetRepo.findById(lateAsset.getVideo_id())).isEmpty();
        assertThat(taskRepo.findById(task.getTask_id()).orElseThrow().getStatus()).isEqualTo("cancelled");
    }

    @Test
    void completionPersistsOwnerAndDeleteCleansRelations() {
        GenerationTask task = task("task-success");
        persistence.create(task, "owner-2");
        VideoAsset asset = asset("asset-success");
        asset.setMaster("s3://slowscape-generated/generated/asset-success.mp4");
        task.setStatus("succeeded");
        task.setUpdated_at(Instant.now().toString());

        assertThat(persistence.complete(task, asset)).isTrue();
        assertThat(assetRepo.findById(asset.getVideo_id()).orElseThrow().getOwnerId()).isEqualTo("owner-2");

        commentRepo.save(new CommentEntity(asset.getVideo_id(), "owner-2", "tester", "很好", Instant.now().toString()));
        assertThat(persistence.removeGeneratedAsset(asset.getVideo_id(), "owner-2")).isNotNull();
        assertThat(assetRepo.findById(asset.getVideo_id())).isEmpty();
        assertThat(commentRepo.findByVideoIdOrderByCreatedAtAsc(asset.getVideo_id())).isEmpty();
        assertThat(taskRepo.findById(task.getTask_id()).orElseThrow().getAssetVideoId()).isNull();
        assertThat(cleanupRepo.findById(asset.getVideo_id()).orElseThrow().getStoredObject())
                .isEqualTo(asset.getMaster());
    }

    private static GenerationTask task(String id) {
        GenerationTask task = new GenerationTask(id, "一片安静的森林");
        task.setUpdated_at(task.getCreated_at());
        return task;
    }

    private static VideoAsset asset(String id) {
        VideoAsset asset = new VideoAsset();
        asset.setVideo_id(id);
        asset.setTitle("测试风景");
        asset.setDuration(10);
        asset.setWidth(1280);
        asset.setHeight(720);
        asset.setResolution("720p");
        asset.setLoop(false);
        asset.setScene_tags(List.of("ai_generated"));
        asset.setKey_elements(List.of("森林"));
        asset.setReferences(List.of());
        asset.setSource("happyhorse");
        asset.setCreated_at(Instant.now().toString());
        return asset;
    }
}
