package com.slowscape.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "media_cleanup_jobs")
public class MediaCleanupEntity {
    @Id
    @Column(length = 64)
    private String videoId;

    @Column(nullable = false, length = 512)
    private String storedObject;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    protected MediaCleanupEntity() {}

    public MediaCleanupEntity(String videoId, String storedObject) {
        this.videoId = videoId;
        this.storedObject = storedObject;
        this.nextAttemptAt = Instant.now();
    }

    public void setNextAttemptAt(Instant at) { this.nextAttemptAt = at; }
    public String getVideoId() { return videoId; }
    public String getStoredObject() { return storedObject; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
}
