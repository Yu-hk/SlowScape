package com.slowscape.entity;

import com.slowscape.model.GenerationTask;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GenerationTaskEntityTest {
    @Test
    void modelRoundTripKeepsTaskContractFields() {
        GenerationTask model = new GenerationTask("task-1", "晨雾森林");
        model.setStatus("failed");
        model.setProvider("happyhorse");
        model.setProvider_task_id("provider-1");
        model.setError(new GenerationTask.TaskError("PROVIDER_FAILED", "生成失败"));

        GenerationTask restored = GenerationTaskEntity.fromModel(model).toModel();

        assertThat(restored.getTask_id()).isEqualTo("task-1");
        assertThat(restored.getPrompt()).isEqualTo("晨雾森林");
        assertThat(restored.getStatus()).isEqualTo("failed");
        assertThat(restored.getProvider()).isEqualTo("happyhorse");
        assertThat(restored.getProvider_task_id()).isEqualTo("provider-1");
        assertThat(restored.getError().getCode()).isEqualTo("PROVIDER_FAILED");
        assertThat(restored.getError().getMessage()).isEqualTo("生成失败");
    }
}
