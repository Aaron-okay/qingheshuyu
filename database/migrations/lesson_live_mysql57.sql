CREATE TABLE IF NOT EXISTS lesson_live_signals (
  participant_id BIGINT NOT NULL PRIMARY KEY,
  seen_at DATETIME(3) NULL,
  raised_at DATETIME(3) NULL,
  helping TINYINT NOT NULL DEFAULT 0,
  done TINYINT NOT NULL DEFAULT 0,
  revision BIGINT NOT NULL DEFAULT 0,
  seat_of BIGINT NULL, KEY idx_live_seat(seat_of),
  CONSTRAINT fk_live_participant FOREIGN KEY(participant_id) REFERENCES lesson_students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS score_wall_rooms(
  id BIGINT PRIMARY KEY AUTO_INCREMENT, owner_id BIGINT NOT NULL, label VARCHAR(64) NOT NULL,
  token_hash VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE, INDEX owner_rooms(owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS score_projection_codes(
 code CHAR(6) PRIMARY KEY, slot VARCHAR(64) UNIQUE, generation CHAR(36) NOT NULL UNIQUE,
 owner_id BIGINT NOT NULL, publication_id BIGINT NOT NULL, expires_ms BIGINT NOT NULL,
 token_hash VARCHAR(128) UNIQUE, masked TINYINT NOT NULL DEFAULT 1, paused TINYINT NOT NULL DEFAULT 0,
 INDEX expiry(expires_ms)) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
