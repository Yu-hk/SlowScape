package com.slowscape.service;

import com.slowscape.entity.MediaCleanupEntity;
import com.slowscape.repo.MediaCleanupRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;

/** 重试删除已从数据库移除、但仍留在对象存储中的生成视频。 */
@Service
public class MediaCleanupService {
    private static final Logger log = LoggerFactory.getLogger(MediaCleanupService.class);

    private final MediaCleanupRepo jobs;
    private final GeneratedMediaStorage storage;
    private final com.slowscape.repo.VideoAssetRepo assets;

    public MediaCleanupService(MediaCleanupRepo jobs, GeneratedMediaStorage storage, com.slowscape.repo.VideoAssetRepo assets) {
        this.jobs = jobs;
        this.storage = storage;
        this.assets = assets;
    }

    /** Persist before uploading so a crash or failed compensation retains an auditable object. */
    public void reserve(String videoId,String stored) {
        var job=new MediaCleanupEntity(videoId,stored);
        job.setNextAttemptAt(Instant.now().plusSeconds(3600));
        jobs.saveAndFlush(job);
    }
    public void release(String videoId) { try { jobs.deleteById(videoId); } catch (Exception e) { log.warn("[media] 清理预留记录稍后对账: {}",e.getMessage()); } }

    public void cleanNow(String videoId) {
        try {
            jobs.findById(videoId).ifPresent(this::clean);
        } catch (Exception e) {
            log.warn("[media] 读取待清理视频失败 [{}]，后台将重试: {}", videoId, e.getMessage());
        }
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 60_000)
    public void retryDue() {
        try {
            for (MediaCleanupEntity job : jobs.findTop25ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(Instant.now()))
                clean(job);
        } catch (Exception e) {
            log.warn("[media] 查询待清理视频失败: {}", e.getMessage());
        }
    }

    private void clean(MediaCleanupEntity job) {
        try {
            var asset=assets.findById(job.getVideoId());
            if(asset.isPresent() && job.getStoredObject().equals(asset.get().getMaster())) {
                jobs.deleteById(job.getVideoId()); return;
            }
            storage.delete(job.getStoredObject());
            jobs.deleteById(job.getVideoId());
        } catch (Exception e) {
            long delaySeconds = Math.min(3600, 30L << Math.min(job.getAttempts(), 7));
            try {
                jobs.scheduleRetry(job.getVideoId(), Instant.now().plusSeconds(delaySeconds));
            } catch (Exception retryError) {
                log.warn("[media] 记录清理重试失败 [{}]: {}", job.getVideoId(), retryError.getMessage());
            }
            log.warn("[media] 删除归档视频失败 [{}]，稍后重试: {}", job.getVideoId(), e.getMessage());
        }
    }
}
