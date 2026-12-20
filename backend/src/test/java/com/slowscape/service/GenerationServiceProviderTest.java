package com.slowscape.service;

import com.slowscape.entity.GenerationTaskEntity;
import com.slowscape.model.GenerationTask;
import com.slowscape.repo.GenerationTaskRepo;
import com.slowscape.repo.VideoAssetRepo;
import com.slowscape.service.provider.VideoProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GenerationServiceProviderTest {
    private final ProviderRouter router = mock(ProviderRouter.class);
    private final LibraryService library = mock(LibraryService.class);
    private final ImageAnalyzerService analyzer = mock(ImageAnalyzerService.class);
    private final GenerationTaskRepo taskRepo = mock(GenerationTaskRepo.class);
    private final VideoAssetRepo assetRepo = mock(VideoAssetRepo.class);
    private final MetricsService metrics = mock(MetricsService.class);
    private final ConfigService config = mock(ConfigService.class);
    private final ReferenceSelectorService refs = mock(ReferenceSelectorService.class);
    private final GenerationPersistenceService persistence = mock(GenerationPersistenceService.class);
    private final GeneratedMediaStorage mediaStorage = mock(GeneratedMediaStorage.class);
    private final MediaCleanupService mediaCleanup = mock(MediaCleanupService.class);
    private final VideoProvider provider = mock(VideoProvider.class);
    private final GenerationService generation = new GenerationService(router, library, analyzer, taskRepo,
            assetRepo, metrics, config, refs, persistence, mediaStorage, mediaCleanup, false);

    @AfterEach
    void shutdown() { generation.shutdownScheduler(); }

    @Test
    void watchdogFailsTaskEvenWhenPollBlocksPastDeadline() throws Exception {
        setupProvider();
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString())).thenReturn("upstream-1");
        when(provider.getPollInterval()).thenReturn(20L);
        when(provider.getPollTimeout()).thenReturn(80L);
        when(provider.poll("upstream-1")).thenAnswer(invocation -> {
            Thread.sleep(400);
            return new VideoProvider.PollResult("processing", null);
        });
        GenerationTaskEntity dbTask = new GenerationTaskEntity();
        dbTask.setStatus("processing");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(dbTask));

        generation.createTask("owner-1", "山间晨雾", 10, "720p", "standard", "16:9", List.of(), null, 3);

        verify(persistence, timeout(1500)).markFailed(argThat(task ->
                "failed".equals(task.getStatus()) && "PROVIDER_FAILED".equals(task.getError().getCode())));
    }

    @Test
    void providerBusinessErrorUsesTypeRatherThanMessageText() throws Exception {
        setupProvider();
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString()))
                .thenThrow(new VideoProvider.ProviderBusinessException("QuotaExceeded", "配额不足"));
        GenerationTaskEntity dbTask = new GenerationTaskEntity();
        dbTask.setStatus("queued");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(dbTask));

        generation.createTask("owner-1", "山间晨雾", 10, "720p", "standard", "16:9", List.of(), null, 3);

        verify(persistence, timeout(1500)).markFailed(argThat(task ->
                "PROVIDER_BUSINESS_ERROR".equals(task.getError().getCode())));
    }

    @Test
    void terminalBusinessErrorDuringPollingFailsImmediately() throws Exception {
        setupProvider();
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString())).thenReturn("upstream-terminal");
        when(provider.getPollInterval()).thenReturn(20L);
        when(provider.getPollTimeout()).thenReturn(60_000L);
        when(provider.poll("upstream-terminal"))
                .thenThrow(new VideoProvider.ProviderBusinessException("InvalidTask", "任务已失效"));
        GenerationTaskEntity dbTask = new GenerationTaskEntity();
        dbTask.setStatus("processing");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(dbTask));

        generation.createTask("owner-1", "山间晨雾", 10, "720p", "standard", "16:9", List.of(), null, 3);

        verify(persistence, timeout(1500)).markFailed(argThat(task ->
                "PROVIDER_BUSINESS_ERROR".equals(task.getError().getCode()) &&
                        "任务已失效".equals(task.getError().getMessage())));
    }

    @Test
    void successfulPollRemovesPendingWatchdog() throws Exception {
        setupProvider();
        when(mediaStorage.archive(anyString(), anyString())).thenReturn("s3://test/generated/video.mp4");
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString())).thenReturn("upstream-2");
        when(provider.getPollInterval()).thenReturn(50L);
        when(provider.getPollTimeout()).thenReturn(60_000L);
        when(provider.poll("upstream-2"))
                .thenReturn(new VideoProvider.PollResult("succeeded", "https://example.test/video.mp4"));
        AtomicBoolean completed = new AtomicBoolean();
        when(taskRepo.findById(anyString())).thenAnswer(invocation -> {
            GenerationTaskEntity dbTask = new GenerationTaskEntity();
            dbTask.setStatus(completed.get() ? "succeeded" : "processing");
            return Optional.of(dbTask);
        });
        when(persistence.complete(any(), any())).thenAnswer(invocation -> {
            completed.set(true);
            return true;
        });

        generation.createTask("owner-1", "山间晨雾", 10, "720p", "standard", "16:9", List.of(), null, 3);

        verify(persistence, timeout(1500)).complete(any(), any());
        verify(mediaStorage).archive(anyString(), eq("https://example.test/video.mp4"));
        verify(persistence).complete(any(), argThat(asset ->
                "s3://test/generated/video.mp4".equals(asset.getMaster())));
        Thread.sleep(100); // allow the submit thread to register and cancel the watchdog
        ScheduledThreadPoolExecutor executor = (ScheduledThreadPoolExecutor)
                ReflectionTestUtils.getField(generation, "watchdog");
        long deadline = System.nanoTime() + 1_000_000_000L;
        while (!executor.getQueue().isEmpty() && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(executor.getQueue()).isEmpty();
    }

    @Test
    void archiveFailureFailsTaskInsteadOfPublishingTemporaryUrl() throws Exception {
        setupProvider();
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString())).thenReturn("upstream-3");
        when(provider.getPollInterval()).thenReturn(50L);
        when(provider.getPollTimeout()).thenReturn(1000L);
        when(provider.poll("upstream-3"))
                .thenReturn(new VideoProvider.PollResult("succeeded", "https://example.test/video.mp4"));
        when(mediaStorage.archive(anyString(), anyString())).thenThrow(new IOException("storage unavailable"));
        GenerationTaskEntity dbTask = new GenerationTaskEntity();
        dbTask.setStatus("processing");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(dbTask));

        generation.createTask("owner-1", "山间晨雾", 10, "720p", "standard", "16:9", List.of(), null, 3);

        verify(persistence, timeout(1500)).markFailed(argThat(task ->
                "MEDIA_ARCHIVE_FAILED".equals(task.getError().getCode())));
        verify(persistence, never()).complete(any(), any());
    }

    @Test
    void providerTimeoutDoesNotFailAnArchiveAlreadyInProgress() throws Exception {
        setupProvider();
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString())).thenReturn("upstream-4");
        when(provider.getPollInterval()).thenReturn(20L);
        when(provider.getPollTimeout()).thenReturn(80L);
        when(provider.poll("upstream-4"))
                .thenReturn(new VideoProvider.PollResult("succeeded", "https://example.test/video.mp4"));
        when(mediaStorage.archive(anyString(), anyString())).thenAnswer(invocation -> {
            Thread.sleep(250);
            return "s3://test/generated/video.mp4";
        });
        GenerationTaskEntity dbTask = new GenerationTaskEntity();
        dbTask.setStatus("processing");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(dbTask));
        when(persistence.complete(any(), any())).thenReturn(true);

        generation.createTask("owner-1", "山间晨雾", 10, "720p", "standard", "16:9", List.of(), null, 3);

        verify(persistence, timeout(1500)).complete(any(), any());
        verify(persistence, never()).markFailed(any());
    }

    @Test
    void blockedArchivesDoNotStarveProviderPolling() throws Exception {
        setupProvider();
        AtomicInteger submitted = new AtomicInteger();
        CountDownLatch archivesStarted = new CountDownLatch(2);
        CountDownLatch releaseArchives = new CountDownLatch(1);
        when(provider.submit(anyString(), anyList(), anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> "upstream-" + submitted.incrementAndGet());
        when(provider.getPollInterval()).thenReturn(20L);
        when(provider.getPollTimeout()).thenReturn(60_000L);
        when(provider.poll(anyString()))
                .thenReturn(new VideoProvider.PollResult("succeeded", "https://example.test/video.mp4"));
        when(mediaStorage.archive(anyString(), anyString())).thenAnswer(invocation -> {
            archivesStarted.countDown();
            releaseArchives.await(5, TimeUnit.SECONDS);
            return "s3://test/generated/video.mp4";
        });
        GenerationTaskEntity dbTask = new GenerationTaskEntity();
        dbTask.setStatus("processing");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(dbTask));

        try {
            for (int i = 0; i < 6; i++)
                generation.createTask("owner-" + i, "山间晨雾", 10, "720p", "standard", "16:9",
                        List.of(), null, 3);

            assertThat(archivesStarted.await(3, TimeUnit.SECONDS)).isTrue();
            verify(provider, timeout(3000).times(6)).poll(anyString());
        } finally {
            releaseArchives.countDown();
        }
    }

    @Test
    void capabilityRequiresArchiveAsWellAsProvider() {
        setupProvider();
        assertThat(generation.isAvailable("standard")).isFalse();
        when(mediaStorage.isReady()).thenReturn(true);
        assertThat(generation.isAvailable("standard")).isTrue();
    }
    @Test
    void cancelledQueueNeverSubmitsToProvider() throws Exception {
        setupProvider();
        GenerationTaskEntity task=new GenerationTaskEntity();task.setStatus("cancelled");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(task));
        generation.createTask("owner","森林",10,"720p","standard","16:9",List.of(),null,3);
        ScheduledThreadPoolExecutor scheduler=(ScheduledThreadPoolExecutor)ReflectionTestUtils.getField(generation,"scheduler");
        scheduler.submit(()->{}).get(1,TimeUnit.SECONDS);
        verify(provider,after(100).never()).submit(anyString(),anyList(),anyString(),anyString(),anyString());
    }
    @Test
    void lostCompletionUsesDurableCleanupInsteadOfBestEffortDelete() throws Exception {
        setupProvider();
        GenerationTaskEntity task=new GenerationTaskEntity();task.setStatus("processing");
        when(taskRepo.findById(anyString())).thenReturn(Optional.of(task));
        when(provider.submit(anyString(),anyList(),anyString(),anyString(),anyString())).thenReturn("upstream");
        when(provider.getPollInterval()).thenReturn(20L);when(provider.getPollTimeout()).thenReturn(60000L);
        when(provider.poll("upstream")).thenReturn(new VideoProvider.PollResult("succeeded","https://example.test/video.mp4"));
        when(mediaStorage.archive(anyString(),anyString())).thenReturn("s3://test/generated/x.mp4");
        when(persistence.complete(any(),any())).thenReturn(false);
        generation.createTask("owner","森林",10,"720p","standard","16:9",List.of(),null,3);
        verify(mediaCleanup,timeout(1500)).cleanNow(anyString());
        var order=inOrder(mediaCleanup,mediaStorage);order.verify(mediaCleanup).reserve(anyString(),nullable(String.class));order.verify(mediaStorage).archive(anyString(),anyString());
        verify(mediaStorage,never()).delete(anyString());
    }

    @Test
    void anonymousCannotReadLegacyUnownedGeneratedAssets() {
        var asset=new com.slowscape.entity.VideoAssetEntity();asset.setVideoId("legacy");asset.setSource("happyhorse");
        when(assetRepo.findById("legacy")).thenReturn(Optional.of(asset));
        assertThat(generation.getVideo("legacy",null)).isNull();
        assertThat(generation.getVideo("legacy","alice")).isNull();
        asset.setSource("library");assertThat(generation.getVideo("legacy",null)).isNotNull();
    }

    private void setupProvider() {
        when(router.selectProvider("standard")).thenReturn(provider);
        when(provider.name()).thenReturn("happyhorse");
        when(provider.isConfigured()).thenReturn(true);
        when(config.get("happyhorse.model", "happyhorse-1.1-i2v")).thenReturn("happyhorse-1.1-i2v");
        when(persistence.createLimited(any(GenerationTask.class), anyString(), nullable(String.class),
                anyString(), anyInt(), anyInt())).thenAnswer(invocation -> {
            GenerationTask task = invocation.getArgument(0);
            return new GenerationPersistenceService.CreationResult(
                    GenerationPersistenceService.CreationStatus.CREATED, task.getTask_id(), task.getStatus());
        });
        when(persistence.claimSubmission(anyString())).thenReturn(true);
        when(persistence.markProcessing(any())).thenReturn(true);
        when(persistence.markFailed(any())).thenReturn(true);
    }
}
