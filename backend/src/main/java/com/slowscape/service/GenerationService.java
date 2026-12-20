package com.slowscape.service;

import com.slowscape.entity.VideoAssetEntity;
import com.slowscape.model.GenerationTask;
import com.slowscape.model.VideoAsset;
import com.slowscape.repo.GenerationTaskRepo;
import com.slowscape.repo.VideoAssetRepo;
import com.slowscape.service.provider.VideoProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

@Service
public class GenerationService {
    private static final Logger log = LoggerFactory.getLogger(GenerationService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ProviderRouter router;
    private final LibraryService library;
    private final ImageAnalyzerService imageAnalyzer;
    private final GenerationTaskRepo taskRepo;
    private final VideoAssetRepo assetRepo;
    private final MetricsService metrics;
    private final ConfigService config;
    private final ReferenceSelectorService refSelector;
    private final GenerationPersistenceService persistence;
    private final GeneratedMediaStorage mediaStorage;
    private final MediaCleanupService mediaCleanup;
    private final boolean mockEnabled;

    private final ScheduledThreadPoolExecutor scheduler = newScheduler(5);
    private final ScheduledThreadPoolExecutor watchdog = newScheduler(1);
    // 下载和上传视频会长时间阻塞，不能占用供应商提交与轮询线程。
    private final ThreadPoolExecutor archiveExecutor = new ThreadPoolExecutor(2, 2, 0,
            TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(8), new ThreadPoolExecutor.AbortPolicy());

    private static ScheduledThreadPoolExecutor newScheduler(int threads) {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(threads);
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    public GenerationService(ProviderRouter router, LibraryService library,
                              ImageAnalyzerService imageAnalyzer, GenerationTaskRepo taskRepo,
                              VideoAssetRepo assetRepo,
                              MetricsService metrics, ConfigService config,
                              ReferenceSelectorService refSelector,
                              GenerationPersistenceService persistence, GeneratedMediaStorage mediaStorage,
                              MediaCleanupService mediaCleanup,
                              @Value("${slowscape.mock.enabled:false}") boolean mockEnabled) {
        this.router = router; this.library = library;
        this.imageAnalyzer = imageAnalyzer; this.taskRepo = taskRepo; this.assetRepo = assetRepo;
        this.metrics = metrics;
        this.config = config; this.refSelector = refSelector;
        this.persistence = persistence;
        this.mediaStorage = mediaStorage;
        this.mediaCleanup = mediaCleanup;
        this.mockEnabled = mockEnabled;
    }

    public boolean isMockEnabled() { return mockEnabled; }

    public boolean isAvailable(String qualityTier) {
        return mockEnabled || (router.selectProvider(qualityTier) != null && mediaStorage.isReady());
    }

    /** 创建并调度生成任务。自动补全尾帧（仅对需要首尾帧的模型）。 */
    public GenerationPersistenceService.CreationResult createTask(String ownerId, String prompt, int duration,
            String resolution, String qualityTier, String aspectRatio, List<String> references,
            String idempotencyKey, int maxActive) {
        String requestHash = requestHash(prompt, duration, resolution, qualityTier, aspectRatio, references);
        String taskId = UUID.randomUUID().toString();
        GenerationTask task = new GenerationTask(taskId, prompt);
        task.setCreated_at(Instant.now().toString());

        // 先选 provider，按需决定要不要补尾帧
        VideoProvider provider = router.selectProvider(qualityTier);
        boolean needsKeyframe = provider != null && "wan".equals(provider.name());

        if (needsKeyframe && references != null && references.size() == 1) {
            String matched = imageAnalyzer.autoMatchLastFrame(references.get(0), library);
            if (matched != null) {
                List<String> enriched = new ArrayList<>(references);
                enriched.add(matched);
                references = enriched;
                log.info("[Generation] 自动补全尾帧: first={}, last={}", enriched.get(0), enriched.get(1));
            }
        }

        // r2v 自动挑选互补参考图（happyhorse + r2v 模型 + 用户未给满 2 张）
        if (provider != null && "happyhorse".equals(provider.name())) {
            String hhModel = config.get("happyhorse.model", "happyhorse-1.1-i2v");
            if (hhModel.contains("r2v") && refSelector.isEnabled()
                    && (references == null || references.size() < 2)) {
                references = refSelector.selectForR2V(prompt, references);
                log.info("[Generation] r2v 自动选参考图完成: count={}", references == null ? 0 : references.size());
            }
        }

        // 存 task 到 DB
        var result = persistence.createLimited(task, ownerId, idempotencyKey, requestHash, maxActive, duration);
        if (result.status() != GenerationPersistenceService.CreationStatus.CREATED) return result;
        metrics.recordTaskCreated();
        schedule(task, duration, resolution, qualityTier, aspectRatio, references);
        return result;
    }

    private static String requestHash(String prompt, int duration, String resolution, String qualityTier,
                                      String aspectRatio, List<String> references) {
        try {
            byte[] canonical = JSON.writeValueAsBytes(List.of(prompt, duration, resolution, qualityTier,
                    aspectRatio, references == null ? List.of() : references));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法计算生成请求指纹", e);
        }
    }

    private void schedule(GenerationTask task, int duration, String resolution,
                          String qualityTier, String aspectRatio, List<String> references) {
        VideoProvider provider = router.selectProvider(qualityTier);
        if (provider != null && provider.isConfigured()) {
            runProvider(provider, task, duration, resolution, aspectRatio, references);
        } else if (mockEnabled) {
            scheduleMock(task, duration, resolution, references);
        } else {
            failTask(task, "PROVIDER_UNAVAILABLE", "当前没有可用的视频生成服务");
        }
    }

    private void scheduleMock(GenerationTask task, int duration, String resolution, List<String> references) {
        scheduler.schedule(() -> {
            if (isTerminalInDb(task.getTask_id())) return;
            task.setStatus("processing"); task.setUpdated_at(Instant.now().toString());
            if (!persistence.markProcessing(task)) return;
            scheduler.schedule(() -> {
                if (isTerminalInDb(task.getTask_id())) return;
                VideoAsset mock = buildMockAsset(task, duration, resolution, references);
                task.setStatus("succeeded");
                task.setUpdated_at(Instant.now().toString());
                if (persistence.complete(task, mock)) {
                    task.setAsset(mock);
                    metrics.recordTaskMocked();
                    metrics.recordTaskSucceeded();
                }
            }, 3000, TimeUnit.MILLISECONDS);
        }, 1500, TimeUnit.MILLISECONDS);
    }

    private void runProvider(VideoProvider provider, GenerationTask task, int duration,
                              String resolution, String aspectRatio, List<String> references) {
        scheduler.submit(() -> {
            try {
                if (isTerminalInDb(task.getTask_id()) || !persistence.claimSubmission(task.getTask_id())) return;
                String providerTaskId = provider.submit(task.getPrompt(), references,
                        String.valueOf(duration), resolution, aspectRatio);
                task.setProvider(provider.name()); task.setProvider_task_id(providerTaskId);
                task.setStatus("processing"); task.setUpdated_at(Instant.now().toString());
                if (!persistence.markProcessing(task)) return;

                long pollInterval = provider.getPollInterval();
                long pollTimeout = provider.getPollTimeout();
                long startedAt = System.currentTimeMillis();

                AtomicReference<ScheduledFuture<?>> pollHandleRef = new AtomicReference<>();
                AtomicReference<ScheduledFuture<?>> watchdogHandleRef = new AtomicReference<>();
                AtomicBoolean stopped = new AtomicBoolean();
                Runnable stopPolling = () -> {
                    stopped.set(true);
                    cancelPoll(pollHandleRef.get());
                    cancelPoll(watchdogHandleRef.get());
                };
                ScheduledFuture<?> pollHandle = scheduler.scheduleAtFixedRate(() -> {
                    try {
                        if (isTerminalInDb(task.getTask_id())) { stopPolling.run(); return; }
                        if (System.currentTimeMillis() - startedAt > pollTimeout) {
                            fallbackToMock(task, duration, resolution, references, provider.name() + " 超时");
                            stopPolling.run();
                            return;
                        }
                        VideoProvider.PollResult pr = provider.poll(providerTaskId);
                        if ("succeeded".equals(pr.status)) {
                            if (pr.videoUrl == null || pr.videoUrl.isBlank()) {
                                fallbackToMock(task, duration, resolution, references, provider.name() + " 无视频 URL");
                                stopPolling.run();
                                return;
                            }
                            // 供应商已完成，停止其轮询计时；归档有独立的完成期限。
                            stopPolling.run();
                            ScheduledFuture<?> archiveTimeout = watchdog.schedule(() ->
                                    failTask(task, "MEDIA_ARCHIVE_TIMEOUT", "视频归档超时，请稍后重试"),
                                    5, TimeUnit.MINUTES);
                            try {
                                String videoUrl = pr.videoUrl;
                                archiveExecutor.execute(() -> archiveProviderVideo(task, duration, resolution,
                                        references, provider.name(), videoUrl, archiveTimeout));
                            } catch (RejectedExecutionException e) {
                                cancelPoll(archiveTimeout);
                                failTask(task, "MEDIA_ARCHIVE_BUSY", "视频归档繁忙，请稍后重试");
                            }
                            return;
                        } else if ("failed".equals(pr.status)) {
                            fallbackToMock(task, duration, resolution, references, provider.name() + " 任务失败");
                            stopPolling.run();
                        }
                    } catch (VideoProvider.ProviderBusinessException e) {
                        log.warn("[generation] 供应商轮询业务错误 [{}]: {}", e.getProviderCode(), e.getMessage());
                        failTask(task, "PROVIDER_BUSINESS_ERROR", e.getMessage());
                        stopPolling.run();
                    } catch (Exception e) {
                        // 网络抖动和 5xx 保持可重试，由供应商超时和独立 watchdog 最终收敛。
                        log.warn("[generation] 供应商轮询暂时失败，将重试: {}", e.getMessage());
                    }
                }, 0, pollInterval, TimeUnit.MILLISECONDS);
                pollHandleRef.set(pollHandle);
                if (stopped.get()) cancelPoll(pollHandle);
                ScheduledFuture<?> watchdogHandle = watchdog.schedule(() -> {
                    try {
                        if (!isTerminalInDb(task.getTask_id()))
                            fallbackToMock(task, duration, resolution, references, provider.name() + " 超时");
                        if (isTerminalInDb(task.getTask_id())) stopPolling.run();
                    } catch (Exception e) {
                        log.warn("[generation] watchdog error: {}", e.getMessage());
                    }
                }, pollTimeout, TimeUnit.MILLISECONDS);
                watchdogHandleRef.set(watchdogHandle);
                if (stopped.get()) cancelPoll(watchdogHandle);
            } catch (VideoProvider.ProviderBusinessException e) {
                log.warn("[generation] 供应商业务错误 [{}]: {}", e.getProviderCode(), e.getMessage());
                failTask(task, "PROVIDER_BUSINESS_ERROR", e.getMessage());
            } catch (Exception e) {
                log.warn("[generation] 提交失败: {}", e.getMessage());
                fallbackToMock(task, duration, resolution, references, provider.name() + " 提交失败");
            }
        });
    }

    private void archiveProviderVideo(GenerationTask task, int duration, String resolution,
                                      List<String> references, String providerName, String videoUrl,
                                      ScheduledFuture<?> archiveTimeout) {
        try {
            if (isTerminalInDb(task.getTask_id())) return;
            VideoAsset asset = buildAssetFromProvider(task, duration, resolution, references, providerName);
            mediaCleanup.reserve(asset.getVideo_id(), mediaStorage.objectReference(asset.getVideo_id()));
            String stored;
            try { stored = mediaStorage.archive(asset.getVideo_id(), videoUrl); }
            catch (Exception error) { mediaCleanup.cleanNow(asset.getVideo_id()); throw error; }
            asset.setPreview(stored);
            asset.setMaster(stored);
            task.setStatus("succeeded");
            task.setUpdated_at(Instant.now().toString());
            boolean completed = false;
            try {
                completed = persistence.complete(task, asset);
                if (completed) {
                    task.setAsset(asset);
                    metrics.recordTaskSucceeded();
                }
            } finally {
                if (completed) mediaCleanup.release(asset.getVideo_id());
                else mediaCleanup.cleanNow(asset.getVideo_id());
            }
        } catch (Exception e) {
            log.warn("[generation] 视频归档失败: {}", e.getMessage());
            failTask(task, "MEDIA_ARCHIVE_FAILED", "视频归档失败，请稍后重试");
        } finally {
            cancelPoll(archiveTimeout);
        }
    }

    // ---- fallback / fail ----
    private void fallbackToMock(GenerationTask task, int duration, String resolution, List<String> references, String reason) {
        if (isTerminalInDb(task.getTask_id())) return;
        if (!mockEnabled) {
            failTask(task, "PROVIDER_FAILED", reason);
            return;
        }
        log.warn("[generation] 开发演示回退 Mock: {}", reason);
        VideoAsset mock = buildMockAsset(task, duration, resolution, references);
        task.setStatus("succeeded"); task.setUpdated_at(Instant.now().toString());
        if (persistence.complete(task, mock)) {
            task.setAsset(mock);
            metrics.recordTaskMocked();
            metrics.recordTaskSucceeded();
        }
    }

    private void failTask(GenerationTask task, String code, String message) {
        if (isTerminalInDb(task.getTask_id())) return;
        task.setStatus("failed"); task.setError(new GenerationTask.TaskError(code, message));
        task.setUpdated_at(Instant.now().toString());
        if (persistence.markFailed(task)) metrics.recordTaskFailed();
    }

    // ---- asset builders ----
    private VideoAsset buildMockAsset(GenerationTask task, int duration, String resolution, List<String> references) {
        VideoAsset base = library.pickByScene(null);
        VideoAsset a = deepCopy(base);
        a.setVideo_id(UUID.randomUUID().toString());
        String title = task.getPrompt() != null ? task.getPrompt().trim() : "";
        if (title.length() > 16) title = title.substring(0, 16);
        if (title.isBlank()) title = "AI 渐变风景 #" + (assetRepo.countBySource("wan") + 1);
        a.setTitle(title);
        a.setCreated_at(Instant.now().toString());
        a.setSource("mock");
        return a;
    }

    private VideoAsset buildAssetFromProvider(GenerationTask task, int duration, String resolution,
                                                List<String> references, String providerName) {
        String title = "";
        String raw = task.getPrompt() != null ? task.getPrompt().trim() : "";
        if (!raw.isBlank()) {
            String slice = raw.substring(0, Math.min(raw.length(), 16));
            if (!slice.chars().anyMatch(c -> c == '\uFFFD')) title = slice;
        }
        if (title.isBlank()) title = "AI 渐变风景 #" + (assetRepo.countBySource(providerName) + 1);
        VideoAsset a = new VideoAsset();
        a.setVideo_id(UUID.randomUUID().toString());
        a.setTitle(title);
        // Browser cards display a paused frame from the actual video, not a reference photo.
        a.setPoster(null);
        a.setDuration(duration > 0 ? duration : 5);
        a.setWidth(1920); a.setHeight(1080);
        a.setResolution(resolution != null ? resolution : "1080p");
        a.setLoop(false);
        a.setScene_tags(List.of("ai_generated", providerName));
        a.setReferences(references != null ? references : List.of());
        a.setCreated_at(Instant.now().toString());
        a.setSource(providerName);
        if (references != null && !references.isEmpty()) {
            try {
                VideoAsset ref = library.getByPoster(references.get(0));
                if (ref != null) a.setKey_elements(ref.getKey_elements());
            } catch (Exception ex) {
                log.warn("[generation] 参考图元数据查询失败（忽略，不影响成片）: {}", ex.getMessage());
            }
        }
        return a;
    }

    // ---- query ----
    public boolean renameVideo(String videoId,String owner,String title) { return persistence.rename(videoId,owner,title); }
    public Map<String,Object> listTasks(String owner,int page,int limit) {
        var pg=taskRepo.findByOwnerId(owner,org.springframework.data.domain.PageRequest.of(Math.max(0,page-1),Math.max(1,Math.min(100,limit)),
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC,"createdAt")));
        return Map.of("items",pg.getContent().stream().map(e->getTask(e.getTaskId(),owner)).toList(),"has_more",pg.hasNext(),"page",pg.getNumber()+1,"total",pg.getTotalElements());
    }

    public GenerationTask getTask(String taskId, String ownerId) {
        return taskRepo.findByTaskIdAndOwnerId(taskId, ownerId).map(e -> {
            GenerationTask t = e.toModel();
            if (e.getAssetVideoId() != null) {
                assetRepo.findById(e.getAssetVideoId()).ifPresent(ae -> t.setAsset(playable(ae.toModel())));
            }
            return t;
        }).orElse(null);
    }

    public GenerationTask cancelTask(String taskId, String ownerId) {
        GenerationTask t = getTask(taskId, ownerId);
        if (t == null) return null;
        if (!List.of("queued", "processing").contains(t.getStatus())) return t;
        persistence.cancel(taskId, ownerId, Instant.now().toString());
        return getTask(taskId, ownerId);
    }

    /** 预览 r2v 自动选图结果（供前端在生成前展示 AI 将使用的起止参考图）。 */
    public Map<String, Object> suggestReferences(String prompt) {
        return refSelector.preview(prompt);
    }

    public VideoAsset getVideo(String videoId, String ownerId) {
        return assetRepo.findById(videoId)
                .filter(e -> "library".equals(e.getSource()) || (ownerId != null && Objects.equals(ownerId, e.getOwnerId())))
                .map(VideoAssetEntity::toModel).map(this::playable).orElse(null);
    }

    public VideoAsset removeFromFeed(String videoId, String ownerId) {
        VideoAsset removed = persistence.removeGeneratedAsset(videoId, ownerId);
        if (removed != null && removed.getMaster() != null && removed.getMaster().startsWith("s3://"))
            mediaCleanup.cleanNow(videoId);
        return removed;
    }

    public Map<String, Object> listFeed(String ownerId, int page, int limit) {
        int safePage = Math.max(1, page);
        int safeLimit = Math.min(100, Math.max(1, limit));
        var pageable = org.springframework.data.domain.PageRequest.of(safePage - 1, safeLimit,
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"));
        var pg = assetRepo.findByOwnerId(ownerId, pageable);
        List<VideoAsset> items = pg.getContent().stream().map(VideoAssetEntity::toModel)
                .map(this::playable).collect(Collectors.toList());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("items", items); r.put("total", pg.getTotalElements());
        r.put("page", safePage); r.put("limit", safeLimit);
        r.put("has_more", pg.hasNext());
        return r;
    }

    public int activeCount(String ownerId) {
        return (int) taskRepo.countByOwnerIdAndStatusIn(ownerId, List.of("queued", "processing"));
    }

    private VideoAsset playable(VideoAsset asset) {
        asset.setPreview(mediaStorage.playbackUrl(asset.getPreview()));
        asset.setMaster(mediaStorage.playbackUrl(asset.getMaster()));
        return asset;
    }

    private boolean isTerminalInDb(String taskId) {
        return taskRepo.findById(taskId).map(e -> isTerminalStatus(e.getStatus())).orElse(true);
    }

    private static boolean isTerminalStatus(String status) {
        return status != null && List.of("succeeded", "failed", "cancelled").contains(status);
    }

    /** 仅清理租约已过期的任务；其他实例仍在续租的任务不能误判为失败。 */
    @EventListener(ApplicationReadyEvent.class)
    public void startLeaseMaintenance() {
        reapExpiredTasks();
        watchdog.scheduleWithFixedDelay(() -> {
            try { persistence.renewOwnLeases(); }
            catch (Exception e) { log.warn("[generation] 任务租约续期失败: {}", e.getMessage()); }
        }, 30, 30, TimeUnit.SECONDS);
        watchdog.scheduleWithFixedDelay(this::reapExpiredTasks, 60, 60, TimeUnit.SECONDS);
    }

    private void reapExpiredTasks() {
        try {
            int interrupted = persistence.failExpiredTasks();
            if (interrupted > 0) log.warn("[generation] 已将 {} 个租约过期任务标记为失败", interrupted);
        } catch (Exception e) {
            log.warn("[generation] 清理过期任务失败: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void shutdownScheduler() {
        scheduler.shutdownNow();
        watchdog.shutdownNow();
        archiveExecutor.shutdownNow();
        try { persistence.failOwnTasks(); }
        catch (Exception e) { log.warn("[generation] 关闭时清理本实例任务失败: {}", e.getMessage()); }
    }

    /** 取消轮询调度，避免任务已终态后仍持续空转至超时。 */
    private static void cancelPoll(ScheduledFuture<?> handle) {
        if (handle != null && !handle.isDone()) handle.cancel(false);
    }

    private static VideoAsset deepCopy(VideoAsset src) {
        VideoAsset a = new VideoAsset();
        a.setVideo_id(src.getVideo_id()); a.setTitle(src.getTitle());
        a.setPoster(src.getPoster()); a.setPreview(src.getPreview()); a.setMaster(src.getMaster());
        a.setDuration(src.getDuration()); a.setWidth(src.getWidth()); a.setHeight(src.getHeight());
        a.setResolution(src.getResolution()); a.setLoop(src.isLoop());
        a.setScene_tags(new ArrayList<>(src.getScene_tags() != null ? src.getScene_tags() : List.of()));
        a.setReferences(new ArrayList<>(src.getReferences() != null ? src.getReferences() : List.of()));
        a.setCreated_at(src.getCreated_at()); a.setSource(src.getSource());
        a.setKey_elements(src.getKey_elements() != null ? new ArrayList<>(src.getKey_elements()) : null);
        return a;
    }
}
