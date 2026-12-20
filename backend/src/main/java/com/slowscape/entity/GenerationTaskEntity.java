package com.slowscape.entity;

import com.slowscape.model.GenerationTask;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "generation_tasks", indexes = {
    @Index(name = "idx_task_owner_status", columnList = "ownerId,status")
})
public class GenerationTaskEntity {
    @Id @Column(length = 64)
    private String taskId;

    @Column(length = 64)
    private String ownerId;

    @Column(length = 128)
    private String idempotencyKey;

    @Column(length = 64)
    private String requestHash;

    @Column(length = 64)
    private String workerId;

    private Instant leaseExpiresAt;

    @Column(length = 512)
    private String prompt;

    @Column(length = 32)
    private String status;

    @Column(length = 32)
    private String provider;

    @Column(length = 128)
    private String providerTaskId;

    @Column(length = 64)
    private String errorCode;

    @Column(length = 256)
    private String errorMessage;

    @Column(nullable = false)
    private String createdAt;

    private String updatedAt;

    @Column(length = 64)
    private String assetVideoId;  // 关联 feed 视频

    @Column(nullable = false) private int reservedSeconds = 10;
    @Column(nullable = false) private java.time.Instant budgetCreatedAt = java.time.Instant.now();
    public void setReservedSeconds(int seconds) { this.reservedSeconds = seconds; }
    public java.time.Instant getBudgetCreatedAt() { return budgetCreatedAt; }

    public GenerationTaskEntity() {}

    /** 核心字段映射集中于实体，避免服务层在多条读写路径上重复维护。 */
    public static GenerationTaskEntity fromModel(GenerationTask task) {
        GenerationTaskEntity entity = new GenerationTaskEntity();
        entity.taskId = task.getTask_id();
        entity.prompt = task.getPrompt();
        entity.status = task.getStatus();
        entity.provider = task.getProvider();
        entity.providerTaskId = task.getProvider_task_id();
        entity.createdAt = task.getCreated_at();
        entity.updatedAt = task.getUpdated_at();
        if (task.getError() != null) {
            entity.errorCode = task.getError().getCode();
            entity.errorMessage = task.getError().getMessage();
        }
        if (task.getAsset() != null) entity.assetVideoId = task.getAsset().getVideo_id();
        return entity;
    }

    public GenerationTask toModel() {
        GenerationTask task = new GenerationTask();
        task.setTask_id(taskId);
        task.setPrompt(prompt);
        task.setStatus(status);
        task.setProvider(provider);
        task.setProvider_task_id(providerTaskId);
        task.setCreated_at(createdAt);
        task.setUpdated_at(updatedAt);
        if (errorCode != null || errorMessage != null)
            task.setError(new GenerationTask.TaskError(errorCode, errorMessage));
        return task;
    }

    public String getTaskId() { return taskId; }
    public void setTaskId(String v) { this.taskId = v; }
    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String v) { this.ownerId = v; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String v) { this.idempotencyKey = v; }
    public String getRequestHash() { return requestHash; }
    public void setRequestHash(String v) { this.requestHash = v; }
    public String getWorkerId() { return workerId; }
    public void setWorkerId(String v) { this.workerId = v; }
    public Instant getLeaseExpiresAt() { return leaseExpiresAt; }
    public void setLeaseExpiresAt(Instant v) { this.leaseExpiresAt = v; }
    public String getPrompt() { return prompt; }
    public void setPrompt(String v) { this.prompt = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public String getProvider() { return provider; }
    public void setProvider(String v) { this.provider = v; }
    public String getProviderTaskId() { return providerTaskId; }
    public void setProviderTaskId(String v) { this.providerTaskId = v; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String v) { this.errorCode = v; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String v) { this.errorMessage = v; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String v) { this.createdAt = v; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String v) { this.updatedAt = v; }
    public String getAssetVideoId() { return assetVideoId; }
    public void setAssetVideoId(String v) { this.assetVideoId = v; }
}
