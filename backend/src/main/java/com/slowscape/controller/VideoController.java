package com.slowscape.controller;

import com.slowscape.entity.CommentEntity;
import com.slowscape.model.ApiResponse;
import com.slowscape.model.VideoAsset;
import com.slowscape.repo.CommentRepo;
import com.slowscape.service.AuthService;
import com.slowscape.service.GenerationService;
import com.slowscape.service.LibraryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/** 视频查询、用户生成历史与评论。 */
@RestController
@RequestMapping("/api/v1/videos")
public class VideoController {
    private final LibraryService library;
    private final GenerationService generation;
    private final CommentRepo commentRepo;
    private final com.slowscape.service.FavoriteService favorites;

    public VideoController(LibraryService library, GenerationService generation, CommentRepo commentRepo, com.slowscape.service.FavoriteService favorites) {
        this.library = library;
        this.generation = generation;
        this.commentRepo = commentRepo;
        this.favorites = favorites;
    }

    @GetMapping("/library")
    public ResponseEntity<ApiResponse<Map<String, Object>>> library(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String scene,
            @RequestParam(defaultValue = "recent") String sort) {
        return ResponseEntity.ok(ApiResponse.ok(library.list(page, Math.min(100, limit), scene, sort)));
    }

    @GetMapping("/library/{videoId}")
    public ResponseEntity<ApiResponse<VideoAsset>> publicVideo(@PathVariable String videoId) {
        VideoAsset asset = generation.getVideo(videoId, null);
        return asset == null ? ResponseEntity.status(404).body(ApiResponse.fail(4040,"视频不存在")) : ResponseEntity.ok(ApiResponse.ok(asset));
    }
    @GetMapping("/favorites")
    public ResponseEntity<ApiResponse<Map<String,Object>>> favorites(@AuthenticationPrincipal AuthService.UserProfile user,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="100") int limit) {
        return ResponseEntity.ok(ApiResponse.ok(favorites.list(user.id(),page,limit)));
    }
    @PutMapping("/{videoId}/favorite")
    public ResponseEntity<ApiResponse<Map<String,Object>>> favorite(@PathVariable String videoId,@AuthenticationPrincipal AuthService.UserProfile user) {
        return favoriteResult(favorites.set(user.id(),videoId,true),videoId,true);
    }
    @DeleteMapping("/{videoId}/favorite")
    public ResponseEntity<ApiResponse<Map<String,Object>>> unfavorite(@PathVariable String videoId,@AuthenticationPrincipal AuthService.UserProfile user) {
        return favoriteResult(favorites.set(user.id(),videoId,false),videoId,false);
    }
    private ResponseEntity<ApiResponse<Map<String,Object>>> favoriteResult(boolean found,String id,boolean enabled) {
        return found ? ResponseEntity.ok(ApiResponse.ok(Map.of("video_id",id,"favorite",enabled)))
                : ResponseEntity.status(404).body(ApiResponse.fail(4040,"视频不存在"));
    }
    @PatchMapping("/{videoId}")
    public ResponseEntity<ApiResponse<Map<String,Object>>> rename(@PathVariable String videoId,@RequestBody Map<String,String> body,
            @AuthenticationPrincipal AuthService.UserProfile user) {
        String supplied=body.get("title");
        String title=supplied==null ? "" : supplied.trim();
        if(title.isBlank() || title.length()>128) return ResponseEntity.badRequest().body(ApiResponse.fail(4001,"名称需为1～128字符"));
        return generation.renameVideo(videoId,user.id(),title) ? ResponseEntity.ok(ApiResponse.ok(Map.of("video_id",videoId,"title",title)))
                : ResponseEntity.status(404).body(ApiResponse.fail(4040,"视频不存在或无权修改"));
    }

    @GetMapping("/feed")
    public ResponseEntity<ApiResponse<Map<String, Object>>> feed(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        return ResponseEntity.ok(ApiResponse.ok(generation.listFeed(profile.id(), page, limit)));
    }

    @GetMapping("/{videoId}")
    public ResponseEntity<ApiResponse<VideoAsset>> getVideo(
            @PathVariable String videoId,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        VideoAsset asset = generation.getVideo(videoId, profile.id());
        if (asset == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(4040, "视频不存在"));
        return ResponseEntity.ok(ApiResponse.ok(asset));
    }

    @DeleteMapping("/{videoId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deleteVideo(
            @PathVariable String videoId,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        VideoAsset removed = generation.removeFromFeed(videoId, profile.id());
        if (removed == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(4040, "视频不存在或无权删除"));
        return ResponseEntity.ok(ApiResponse.ok(Map.of("video_id", videoId, "removed", true)));
    }

    @GetMapping("/{videoId}/comments")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> listComments(
            @PathVariable String videoId,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        String ownerId = profile != null ? profile.id() : null;
        if (generation.getVideo(videoId, ownerId) == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(4040, "视频不存在"));
        }
        List<Map<String, Object>> data = commentRepo.findByVideoIdOrderByCreatedAtAsc(videoId).stream().map(c -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", c.getId());
            item.put("video_id", c.getVideoId());
            item.put("user_id", c.getUserId());
            item.put("username", c.getUsername());
            item.put("content", c.getContent());
            item.put("created_at", c.getCreatedAt());
            return item;
        }).toList();
        return ResponseEntity.ok(ApiResponse.ok(data));
    }

    @PostMapping("/{videoId}/comments")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addComment(
            @PathVariable String videoId,
            @RequestBody Map<String, String> body,
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        if (generation.getVideo(videoId, profile.id()) == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(4040, "视频不存在"));
        }
        String content = body.get("content");
        if (content == null || content.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(4001, "评论内容不能为空"));
        }
        if (content.length() > 500) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(4002, "评论不能超过 500 字"));
        }
        CommentEntity comment = new CommentEntity(videoId, profile.id(), profile.username(),
                content.trim(), Instant.now().toString());
        commentRepo.save(comment);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", comment.getId());
        result.put("video_id", videoId);
        result.put("user_id", profile.id());
        result.put("username", profile.username());
        result.put("content", comment.getContent());
        result.put("created_at", comment.getCreatedAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(result));
    }
}
