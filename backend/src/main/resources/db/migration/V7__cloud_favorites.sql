CREATE TABLE favorites (
 id VARCHAR(64) PRIMARY KEY,
 owner_id VARCHAR(64) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
 video_id VARCHAR(64) NOT NULL REFERENCES video_assets(video_id) ON DELETE CASCADE,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL,
 CONSTRAINT uq_favorite_owner_video UNIQUE(owner_id,video_id)
);
CREATE INDEX idx_favorite_owner_created ON favorites(owner_id,created_at);
