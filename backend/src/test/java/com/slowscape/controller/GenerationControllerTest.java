package com.slowscape.controller;

import com.slowscape.config.JwtAuthenticationFilter;
import com.slowscape.config.SecurityConfig;
import com.slowscape.service.AuthService;
import com.slowscape.service.GenerationPersistenceService;
import com.slowscape.service.GenerationService;
import com.slowscape.service.LibraryService;
import com.slowscape.service.MetricsService;
import com.slowscape.service.PromptSafetyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(GenerationController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class GenerationControllerTest {
    @Autowired MockMvc mvc;
    @MockBean AuthService authService;
    @MockBean GenerationService generation;
    @MockBean LibraryService library;
    @MockBean MetricsService metricsService;
    @MockBean PromptSafetyService promptSafetyService;

    @Test
    void firstSubmissionReturnsAcceptedAndReplayReturnsSameTask() throws Exception {
        authenticate();
        when(generation.createTask(eq("user-1"), eq("清晨的森林"), eq(10), eq("720p"),
                eq("standard"), eq("16:9"), anyList(), eq("stable-key"), eq(3)))
                .thenReturn(new GenerationPersistenceService.CreationResult(
                        GenerationPersistenceService.CreationStatus.CREATED, "task-1", "queued"),
                        new GenerationPersistenceService.CreationResult(
                                GenerationPersistenceService.CreationStatus.REPLAYED, "task-1", "processing"));

        mvc.perform(generate("清晨的森林", "stable-key"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.task_id").value("task-1"));
        mvc.perform(generate("清晨的森林", "stable-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.task_id").value("task-1"))
                .andExpect(jsonPath("$.data.status").value("processing"));
        verify(generation, org.mockito.Mockito.times(2)).createTask(eq("user-1"), eq("清晨的森林"),
                eq(10), eq("720p"), eq("standard"), eq("16:9"), anyList(), eq("stable-key"), eq(3));
    }

    @Test
    void reusedKeyWithDifferentRequestReturnsConflict() throws Exception {
        authenticate();
        when(generation.createTask(anyString(), anyString(), anyInt(), anyString(), anyString(),
                anyString(), anyList(), eq("stable-key"), anyInt()))
                .thenReturn(new GenerationPersistenceService.CreationResult(
                        GenerationPersistenceService.CreationStatus.CONFLICT, "task-1", "queued"));

        mvc.perform(generate("另一片森林", "stable-key"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(2408));
    }

    @Test
    void unavailableProviderRejectsBeforeCreatingTask() throws Exception {
        authenticate();
        when(generation.isAvailable("standard")).thenReturn(false);

        mvc.perform(generate("清晨的森林", "unavailable-key"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(2503));
        verify(generation, never()).createTask(anyString(), anyString(), anyInt(), anyString(),
                anyString(), anyString(), anyList(), anyString(), anyInt());
    }

    @Test
    void obfuscatedUnsafePromptIsRejectedBeforeCreatingTask() throws Exception {
        authenticate();
        when(promptSafetyService.isBlocked("血 腥场景")).thenReturn(true);

        mvc.perform(generate("血 腥场景", "unsafe-key"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(2003));
        verify(generation, never()).createTask(anyString(), anyString(), anyInt(), anyString(),
                anyString(), anyString(), anyList(), anyString(), anyInt());
    }

    @Test
    void authenticatedUserCanLoadRealPresets() throws Exception {
        authenticate();
        mvc.perform(get("/api/v1/videos/presets").header("Authorization", "Bearer user-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.presets.length()").value(4))
                .andExpect(jsonPath("$.data.presets[0].prompt").isNotEmpty());
    }

    @Test
    void generationCapabilityReflectsConfiguredService() throws Exception {
        authenticate();
        mvc.perform(get("/api/v1/videos/generation-capability").header("Authorization", "Bearer user-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(true));
        when(generation.isAvailable("standard")).thenReturn(false);
        mvc.perform(get("/api/v1/videos/generation-capability").header("Authorization", "Bearer user-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false));
    }

    private void authenticate() {
        when(authService.verifyToken("user-token"))
                .thenReturn(new AuthService.UserProfile("user-1", "tester", "tester@example.test", "user"));
        when(generation.isAvailable("standard")).thenReturn(true);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder generate(
            String prompt, String key) {
        return post("/api/v1/videos/generate")
                .header("Authorization", "Bearer user-token")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"" + prompt + "\"}");
    }
}
