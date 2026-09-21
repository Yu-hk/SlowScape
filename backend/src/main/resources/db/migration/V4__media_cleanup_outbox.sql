CREATE TABLE IF NOT EXISTS media_cleanup_jobs (
    video_id VARCHAR(64) PRIMARY KEY,
    stored_object VARCHAR(512) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_media_cleanup_due ON media_cleanup_jobs (next_attempt_at);
