CREATE TABLE IF NOT EXISTS model_profiles (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, provider TEXT NOT NULL, base_url TEXT NOT NULL,
  model_name TEXT NOT NULL, api_key_encrypted TEXT NOT NULL DEFAULT '',
  temperature REAL NOT NULL DEFAULT 0.7, max_tokens INTEGER NOT NULL DEFAULT 4096,
  enabled INTEGER NOT NULL DEFAULT 1, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS agents (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
  avatar TEXT NOT NULL DEFAULT '✦', model_profile_id TEXT, system_prompt TEXT NOT NULL,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS conversations (
  id TEXT PRIMARY KEY, agent_id TEXT NOT NULL, title TEXT NOT NULL,
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS chat_messages (
  id TEXT PRIMARY KEY, conversation_id TEXT NOT NULL, role TEXT NOT NULL,
  content TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_agents_updated_at ON agents(updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_conversations_updated_at ON conversations(updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_chat_messages_conversation ON chat_messages(conversation_id, created_at);

CREATE TABLE IF NOT EXISTS extensions (id TEXT PRIMARY KEY, kind TEXT NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL, instructions TEXT NOT NULL, source TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS mcp_connections (id TEXT PRIMARY KEY, name TEXT NOT NULL, url TEXT NOT NULL, secret TEXT NOT NULL DEFAULT '');

CREATE TABLE IF NOT EXISTS library_files (
  id TEXT PRIMARY KEY, original_name TEXT NOT NULL, stored_name TEXT NOT NULL UNIQUE,
  mime_type TEXT NOT NULL, size_bytes INTEGER NOT NULL, origin TEXT NOT NULL DEFAULT 'input',
  extracted_text TEXT NOT NULL DEFAULT '', created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_library_created_at ON library_files(created_at DESC);
CREATE TABLE IF NOT EXISTS memories (
  id TEXT PRIMARY KEY, title TEXT NOT NULL, content TEXT NOT NULL, category TEXT NOT NULL DEFAULT '个人记忆',
  source TEXT NOT NULL DEFAULT '手动保存', created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_memories_updated_at ON memories(updated_at DESC);
CREATE TABLE IF NOT EXISTS app_settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
INSERT OR IGNORE INTO app_settings(key,value) VALUES('context_messages','100');
INSERT OR IGNORE INTO app_settings(key,value) VALUES('max_context_chars','80000');
INSERT OR IGNORE INTO app_settings(key,value) VALUES('computer_control_enabled','false');
INSERT OR IGNORE INTO app_settings(key,value) VALUES('computer_screen_capture_enabled','false');
INSERT OR IGNORE INTO app_settings(key,value) VALUES('computer_input_control_enabled','false');
INSERT OR IGNORE INTO app_settings(key,value) VALUES('computer_approval_mode','ask');

CREATE TABLE IF NOT EXISTS extension_packages (extension_id TEXT PRIMARY KEY,commit_sha TEXT NOT NULL,sha256 TEXT NOT NULL,file_count INTEGER NOT NULL,archive BLOB NOT NULL);

CREATE TABLE IF NOT EXISTS local_tasks(id TEXT PRIMARY KEY,title TEXT NOT NULL,prompt TEXT NOT NULL,model_id TEXT NOT NULL,next_run INTEGER NOT NULL,interval_minutes INTEGER NOT NULL DEFAULT 0,enabled INTEGER NOT NULL DEFAULT 1,created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS local_task_runs(id TEXT PRIMARY KEY,task_id TEXT NOT NULL,status TEXT NOT NULL,created_at INTEGER NOT NULL,finished_at INTEGER,artifact_id TEXT,error TEXT NOT NULL DEFAULT '');
CREATE INDEX IF NOT EXISTS idx_local_tasks_due ON local_tasks(enabled,next_run);

-- Supplementary tables avoid rewriting older local task and delivery records.
CREATE TABLE IF NOT EXISTS local_task_options(task_id TEXT PRIMARY KEY, expected_text TEXT, response_format TEXT NOT NULL DEFAULT 'TEXT' CHECK(response_format IN ('TEXT','JSON')), manual_pending INTEGER NOT NULL DEFAULT 0 CHECK(manual_pending IN (0,1)));
CREATE TABLE IF NOT EXISTS local_task_run_drafts(run_id TEXT PRIMARY KEY, content TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS local_task_run_acceptance(run_id TEXT PRIMARY KEY, verification TEXT NOT NULL CHECK(verification IN ('HUMAN_ACCEPTED','EXACT_MATCH')), note TEXT, accepted_at INTEGER NOT NULL);
