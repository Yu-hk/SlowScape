CREATE TABLE generation_budget (id VARCHAR(32) PRIMARY KEY);
INSERT INTO generation_budget(id) VALUES ('global');
ALTER TABLE generation_tasks ADD COLUMN reserved_seconds INTEGER NOT NULL DEFAULT 10;
ALTER TABLE generation_tasks ADD COLUMN budget_created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT TIMESTAMP WITH TIME ZONE '1970-01-01 00:00:00+00';
ALTER TABLE generation_tasks ALTER COLUMN budget_created_at SET DEFAULT CURRENT_TIMESTAMP;
CREATE INDEX idx_task_budget_created ON generation_tasks (budget_created_at);
CREATE INDEX idx_task_owner_budget ON generation_tasks (owner_id, budget_created_at);
