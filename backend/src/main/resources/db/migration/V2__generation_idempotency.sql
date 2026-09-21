ALTER TABLE generation_tasks ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);
ALTER TABLE generation_tasks ADD COLUMN IF NOT EXISTS request_hash VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_generation_owner_idempotency
    ON generation_tasks (owner_id, idempotency_key);
