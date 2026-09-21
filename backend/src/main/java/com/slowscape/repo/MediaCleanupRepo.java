package com.slowscape.repo;

import com.slowscape.entity.MediaCleanupEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface MediaCleanupRepo extends JpaRepository<MediaCleanupEntity, String> {
    List<MediaCleanupEntity> findTop25ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(Instant now);

    @Modifying
    @Transactional
    @Query("update MediaCleanupEntity j set j.attempts = j.attempts + 1, j.nextAttemptAt = :next where j.videoId = :videoId")
    int scheduleRetry(@Param("videoId") String videoId, @Param("next") Instant next);
}
