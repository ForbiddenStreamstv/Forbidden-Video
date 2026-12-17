-- Forbidden Video account website (Cloudflare D1). Safe to run on every deploy.
CREATE TABLE IF NOT EXISTS users (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT NOT NULL UNIQUE,
  pass_hash TEXT NOT NULL,
  salt TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  disabled INTEGER NOT NULL DEFAULT 0,
  paid_until INTEGER  -- NULL = not turned on yet, -1 = Unlimited, else end time (ms); set on /owner
);
CREATE TABLE IF NOT EXISTS sessions (
  token_hash TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS sessions_user ON sessions(user_id);
CREATE TABLE IF NOT EXISTS addons (
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  position INTEGER NOT NULL,
  url TEXT NOT NULL,
  name TEXT NOT NULL DEFAULT '',
  PRIMARY KEY (user_id, position)
);
CREATE TABLE IF NOT EXISTS login_attempts (
  username TEXT PRIMARY KEY,
  fails INTEGER NOT NULL,
  last_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS ratings (
  id TEXT PRIMARY KEY,
  rating TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);

-- TMDB title -> IMDb id and US rating, used by the catalogs (kept 30 days).
CREATE TABLE IF NOT EXISTS titles (
  kind TEXT NOT NULL,
  tmdb_id INTEGER NOT NULL,
  imdb TEXT,
  cert TEXT,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (kind, tmdb_id)
);

-- Profile backup from the TV app (profiles, settings, library, watch progress), one row per store.
CREATE TABLE IF NOT EXISTS backups (
  user_id INTEGER NOT NULL,
  name TEXT NOT NULL,
  hash TEXT NOT NULL,
  data TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, name)
);

-- Existing databases made before the account on/off switch need this once:
--   ALTER TABLE users ADD COLUMN disabled INTEGER NOT NULL DEFAULT 0;
--   ALTER TABLE users ADD COLUMN paid_until INTEGER;
