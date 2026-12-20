package com.slowscape.service;
import com.slowscape.entity.FavoriteEntity;
import com.slowscape.model.VideoAsset;
import com.slowscape.repo.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.*;
import java.util.*;
@Service
public class FavoriteService {
    private final FavoriteRepo repo; private final UserRepo users; private final GenerationService generation;
    public FavoriteService(FavoriteRepo repo,UserRepo users,GenerationService generation){this.repo=repo;this.users=users;this.generation=generation;}
    @Transactional
    public boolean set(String owner,String videoId,boolean enabled){
        if(users.lockById(owner).isEmpty()) return false;
        if(generation.getVideo(videoId,owner)==null) return false;
        if(enabled) { if(!repo.existsByOwnerIdAndVideoId(owner,videoId)) repo.save(new FavoriteEntity(owner,videoId)); }
        else repo.deleteByOwnerIdAndVideoId(owner,videoId);
        return true;
    }
    @Transactional(readOnly=true)
    public Map<String,Object> list(String owner,int page,int limit){
        var pg=repo.findByOwnerId(owner,PageRequest.of(Math.max(0,page-1),Math.max(1,Math.min(100,limit)),Sort.by(Sort.Direction.DESC,"createdAt")));
        var items=pg.getContent().stream().map(f->generation.getVideo(f.getVideoId(),owner)).filter(Objects::nonNull).toList();
        return Map.of("items",items,"page",pg.getNumber()+1,"has_more",pg.hasNext(),"total",pg.getTotalElements());
    }
}
