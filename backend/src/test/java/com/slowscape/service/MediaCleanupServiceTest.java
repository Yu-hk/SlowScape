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
    private final MediaCleanupService cleanup = new MediaCleanupService(jobs, storage);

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
}
