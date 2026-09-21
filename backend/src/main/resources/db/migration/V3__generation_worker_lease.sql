ALTER TABLE generation_tasks ADD COLUMN IF NOT EXISTS worker_id VARCHAR(64);
-- 旧版本在滚动部署期间新增的任务也会自动获得宽限期。
ALTER TABLE generation_tasks ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMP WITH TIME ZONE
    DEFAULT (CURRENT_TIMESTAMP + INTERVAL '900' SECOND);

-- 滚动升级时为旧实例留出足够的宽限期（旧版本无法续租）。
UPDATE generation_tasks
   SET lease_expires_at = CURRENT_TIMESTAMP + INTERVAL '900' SECOND
 WHERE status IN ('queued', 'processing') AND lease_expires_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_generation_active_lease
    ON generation_tasks (status, lease_expires_at);
