CREATE TABLE reports (
  id TEXT PRIMARY KEY,
  key_id INTEGER NOT NULL,
  key_hash TEXT NOT NULL,
  -- NULL once our side has it, or after 30 days.
  sealed_report TEXT,
  -- "lost" is never written: it is a report that still waits after 30 days.
  state TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  lease_id TEXT,
  lease_until INTEGER,
  sealed_answer TEXT,
  answered_at INTEGER
);

CREATE INDEX reports_by_expiry ON reports (expires_at);
CREATE INDEX reports_to_fetch ON reports (created_at) WHERE sealed_report IS NOT NULL;

CREATE TABLE daily_counts (
  day TEXT PRIMARY KEY,
  count INTEGER NOT NULL
);

-- Numbers of reports that were taken back: our side deletes its files, and a late copy of the
-- request to leave one is refused.
CREATE TABLE taken_back (
  id TEXT PRIMARY KEY,
  expires_at INTEGER NOT NULL
);

CREATE INDEX taken_back_by_expiry ON taken_back (expires_at);
