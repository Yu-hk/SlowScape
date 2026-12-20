package com.slowscape.repo;
import com.slowscape.entity.FavoriteEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.*;
public interface FavoriteRepo extends JpaRepository<FavoriteEntity,String> {
    Page<FavoriteEntity> findByOwnerId(String ownerId,Pageable page);
    boolean existsByOwnerIdAndVideoId(String ownerId,String videoId);
    void deleteByOwnerIdAndVideoId(String ownerId,String videoId);
    void deleteByVideoId(String videoId);
}
