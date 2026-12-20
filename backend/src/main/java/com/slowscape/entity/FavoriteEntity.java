package com.slowscape.entity;
import jakarta.persistence.*;
import java.time.Instant;
@Entity @Table(name="favorites", uniqueConstraints=@UniqueConstraint(columnNames={"owner_id","video_id"}))
public class FavoriteEntity {
    @Id @Column(length=64) private String id;
    @Column(name="owner_id",nullable=false,length=64) private String ownerId;
    @Column(name="video_id",nullable=false,length=64) private String videoId;
    @Column(nullable=false) private Instant createdAt;
    protected FavoriteEntity() {}
    public FavoriteEntity(String ownerId,String videoId) {
        this.id=java.util.UUID.nameUUIDFromBytes((ownerId+"/"+videoId).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        this.ownerId=ownerId; this.videoId=videoId; this.createdAt=Instant.now();
    }
    public String getVideoId(){return videoId;}
}
