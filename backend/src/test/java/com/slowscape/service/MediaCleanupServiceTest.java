package com.slowscape.service;

import com.slowscape.entity.MediaCleanupEntity;
import com.slowscape.repo.MediaCleanupRepo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MediaCleanupServiceTest {
    private final MediaCleanupRepo jobs = mock(MediaCleanupRepo.class);
    private final GeneratedMediaStorage storage = mock(GeneratedMediaStorage.class);
    private final com.slowscape.repo.VideoAssetRepo assets = mock(com.slowscape.repo.VideoAssetRepo.class);
    private final MediaCleanupService cleanup = new MediaCleanupService(jobs, storage, assets);

    @Test
    void storageFailureKeepsJobForLaterRetry() {
        var job = new MediaCleanupEntity("video-1", "s3://bucket/generated/video-1.mp4");
        when(jobs.findById("video-1")).thenReturn(Optional.of(job));
        doThrow(new IllegalStateException("storage unavailable"))
                .when(storage).delete(job.getStoredObject());

        Instant before = Instant.now();
        cleanup.cleanNow("video-1");

        verify(jobs, never()).deleteById(any());
        verify(jobs).scheduleRetry(eq("video-1"), argThat(next -> next.isAfter(before)));
    }

    @Test
    void retryRemovesJobAfterSuccessfulObjectDeletion() {
        var job = new MediaCleanupEntity("video-2", "s3://bucket/generated/video-2.mp4");
        when(jobs.findTop25ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(any()))
                .thenReturn(List.of(job));

        cleanup.retryDue();

        verify(storage).delete(job.getStoredObject());
        verify(jobs).deleteById("video-2");
        verify(jobs, never()).scheduleRetry(any(), any());
    }

    @Test
    void immediateCleanupReadFailureDoesNotTurnSuccessfulDeleteIntoApiError() {
        when(jobs.findById("video-3")).thenThrow(new IllegalStateException("database unavailable"));

        assertDoesNotThrow(() -> cleanup.cleanNow("video-3"));
    }
    @Test
    void reservedObjectReferencedBySuccessfulAssetIsNeverDeleted() {
        var job=new MediaCleanupEntity("kept","s3://bucket/generated/kept.mp4");
        var asset=new com.slowscape.entity.VideoAssetEntity();asset.setMaster(job.getStoredObject());
        when(jobs.findById("kept")).thenReturn(Optional.of(job));when(assets.findById("kept")).thenReturn(Optional.of(asset));
        cleanup.cleanNow("kept");verify(storage,never()).delete(any());verify(jobs).deleteById("kept");
    }
    @Test
    void uploadReservationIsDurableAndDelayed() {
        cleanup.reserve("pending","s3://bucket/generated/pending.mp4");
        verify(jobs).saveAndFlush(argThat(job->job.getVideoId().equals("pending") && job.getNextAttemptAt().isAfter(Instant.now().plusSeconds(3000))));
    }
}
