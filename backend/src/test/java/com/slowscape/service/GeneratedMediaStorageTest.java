package com.slowscape.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeneratedMediaStorageTest {
    @Test
    void disabledStorageNeverPersistsTemporaryProviderUrl() {
        var storage = new GeneratedMediaStorage(false, "", "", "us-east-1", "test", "", "", false, "");
        assertThat(storage.playbackUrl("https://legacy.example/video.mp4"))
                .isEqualTo("https://legacy.example/video.mp4");
        assertThatThrownBy(() -> storage.archive("video-1", "https://example.com/video.mp4"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void privateObjectGetsShortLivedSignedPlaybackUrl() {
        var storage = new GeneratedMediaStorage(true, "http://media:9000", "http://127.0.0.1:9000",
                "us-east-1", "test-bucket", "access", "secret-secret", false, "example.com");
        try {
            String url = storage.playbackUrl("s3://test-bucket/generated/video-1.mp4");
            assertThat(url).startsWith("http://127.0.0.1:9000/test-bucket/generated/video-1.mp4?")
                    .contains("X-Amz-Signature=");
            assertThatThrownBy(() -> storage.archive("video-1", "https://untrusted.test/video.mp4"))
                    .isInstanceOf(IOException.class);
            assertThatThrownBy(() -> storage.playbackUrl("s3://different-bucket/generated/video.mp4"))
                    .isInstanceOf(IllegalArgumentException.class);
        } finally {
            storage.close();
        }
    }
}
