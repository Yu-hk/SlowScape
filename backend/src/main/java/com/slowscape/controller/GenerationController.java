package com.slowscape.controller;

import com.slowscape.model.ApiResponse;
import com.slowscape.model.GenerateRequest;
import com.slowscape.model.GenerationTask;
import com.slowscape.service.AuthService;
import com.slowscape.service.GenerationService;
import com.slowscape.service.LibraryService;
import com.slowscape.service.GenerationPersistenceService;
import com.slowscape.service.PromptSafetyService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.List;

/** 生成任务提交 + 状态轮询 + 取消。 */
@RestController
@RequestMapping("/api/v1/videos")
public class GenerationController {
    private static final int MAX_CONCURRENT_PER_USER = 3;
    private static final List<Map<String, String>> PRESETS = List.of(
            Map.of("id", "forest_rain", "name", "雨后森林小径", "prompt", "雨后森林小径，水珠从叶尖滑落，光线柔和", "style_preset", "rainy_forest"),
            Map.of("id", "dusk_coast", "name", "黄昏的海岸线", "prompt", "黄昏时分的海岸线，浪很轻，天色暖", "style_preset", "dusk_coast"),
            Map.of("id", "snowy_pine", "name", "飘雪的松林", "prompt", "飘雪的松林，雪落得很慢，安静", "style_preset", "snowy_pine"),
            Map.of("id", "misty_wheat", "name", "晨雾里的麦田", "prompt", "晨雾里的麦田，风很轻，光线朦胧", "style_preset", "misty_wheat")
    );

    private final GenerationService generation;
    private final LibraryService library;
    private final PromptSafetyService promptSafety;

    public GenerationController(GenerationService generation, LibraryService library, PromptSafetyService promptSafety) {
        this.generation = generation;
        this.library = library;
        this.promptSafety = promptSafety;
    }

    @GetMapping("/presets")
    public ResponseEntity<ApiResponse<Map<String, Object>>> presets() {
        return ResponseEntity.ok(ApiResponse.ok(Map.of("presets", PRESETS)));
    }

    @GetMapping("/generation-capability")
    public ResponseEntity<ApiResponse<Map<String, Object>>> generationCapability() {
        return ResponseEntity.ok(ApiResponse.ok(Map.of("available", generation.isAvailable("standard"), "demo", generation.isMockEnabled())));
    }

    @PostMapping("/generate")
    public ResponseEntity<ApiResponse<Map<String, Object>>> generate(
            @Valid @RequestBody GenerateRequest body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        String prompt = body.getPrompt().trim();
        if (promptSafety.isBlocked(prompt)) {
            return ResponseEntity.unprocessableEntity().body(ApiResponse.fail(2003, "内容未通过安全审核"));
        }
        if (idempotencyKey != null && (idempotencyKey.isBlank() || idempotencyKey.length() > 128))
            return ResponseEntity.badRequest().body(ApiResponse.fail(4005, "Idempotency-Key 长度需为 1～128 字符"));
        boolean invalidReference = body.getReferences().stream().anyMatch(ref -> library.getByPoster(ref) == null);
        if (invalidReference) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(2004, "参考图必须来自素材库"));
        }
        if (!generation.isAvailable(body.getQualityTier())) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.fail(2503, "当前未配置视频生成服务，请联系管理员后再试"));
        }

        var result = generation.createTask(profile.id(), prompt, body.getDuration(), body.getResolution(),
                body.getQualityTier(), body.getAspectRatio(), body.getReferences(), idempotencyKey,
                MAX_CONCURRENT_PER_USER);
        if (result.status() == GenerationPersistenceService.CreationStatus.LIMIT_REACHED)
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(ApiResponse.fail(2409, "同时进行中的任务过多，请稍候"));
        if (result.status() == GenerationPersistenceService.CreationStatus.BUDGET_REACHED)
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(ApiResponse.fail(2410, "提交频率、每日生成预算或全站容量已达到上限，请稍后再试"));
        if (result.status() == GenerationPersistenceService.CreationStatus.CONFLICT)
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.fail(2408, "Idempotency-Key 已用于不同的生成请求"));
        return ResponseEntity.status(result.status() == GenerationPersistenceService.CreationStatus.CREATED
                        ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(ApiResponse.ok(Map.of("task_id", result.taskId(), "status", result.taskStatus())));
    }

    @PostMapping("/suggest-references")
    public ResponseEntity<ApiResponse<Map<String, Object>>> suggestReferences(@RequestBody Map<String, Object> body) {
        String prompt = body.get("prompt") instanceof String s ? s.trim() : "";
        if (prompt.length() > 200) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(2001, "景色描述过长（最多 200 字）"));
        }
        if (promptSafety.isBlocked(prompt)) {
            return ResponseEntity.unprocessableEntity().body(ApiResponse.fail(2003, "内容未通过安全审核"));
        }
        return ResponseEntity.ok(ApiResponse.ok(generation.suggestReferences(prompt)));
    }

    @GetMapping("/tasks")
    public ResponseEntity<ApiResponse<Map<String,Object>>> tasks(@AuthenticationPrincipal AuthService.UserProfile profile,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int limit) {
        return ResponseEntity.ok(ApiResponse.ok(generation.listTasks(profile.id(),page,limit)));
    }

    @GetMapping("/tasks/{taskId}")
    public ResponseEntity<ApiResponse<GenerationTask>> getTask(
            @PathVariable String taskId,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        GenerationTask task = generation.getTask(taskId, profile.id());
        if (task == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(4040, "任务不存在"));
        return ResponseEntity.ok(ApiResponse.ok(task));
    }

    @DeleteMapping("/tasks/{taskId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancelTask(
            @PathVariable String taskId,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        GenerationTask task = generation.cancelTask(taskId, profile.id());
        if (task == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(4040, "任务不存在"));
        return ResponseEntity.ok(ApiResponse.ok(Map.of("task_id", task.getTask_id(), "status", task.getStatus())));
    }
}
