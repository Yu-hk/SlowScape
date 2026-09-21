package com.slowscape.repo;

import com.slowscape.entity.VideoAssetEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface VideoAssetRepo extends JpaRepository<VideoAssetEntity, String> {
    List<VideoAssetEntity> findBySourceOrderByCreatedAtDesc(String source, Pageable pageable);
    List<VideoAssetEntity> findBySourceOrderByCreatedAtDesc(String source);
    List<VideoAssetEntity> findBySource(String source);
    Optional<VideoAssetEntity> findTop1ByPosterAndSource(String posterUrl, String source);
    Optional<VideoAssetEntity> findByVideoIdAndOwnerId(String videoId, String ownerId);
    Page<VideoAssetEntity> findByOwnerId(String ownerId, Pageable pageable);
    long countBySource(String source);
}
