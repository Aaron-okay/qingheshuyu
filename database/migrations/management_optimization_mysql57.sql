CREATE TABLE IF NOT EXISTS room_devices (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  room_id BIGINT NOT NULL,
  item_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  device_code VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  fault_status ENUM('normal','fault') NOT NULL DEFAULT 'normal',
  fault_type VARCHAR(40) NULL,
  fault_reason VARCHAR(500) NULL,
  revision INT NOT NULL DEFAULT 0,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_device_key(room_id,item_key),
  UNIQUE KEY uk_device_code(room_id,device_code),
  CONSTRAINT fk_device_room FOREIGN KEY(room_id) REFERENCES rooms(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS layout_drafts (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  room_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  base_layout_id BIGINT NULL,
  revision INT NOT NULL DEFAULT 1,
  payload JSON NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_layout_draft_owner(room_id,user_id),
  CONSTRAINT fk_draft_room FOREIGN KEY(room_id) REFERENCES rooms(id),
  CONSTRAINT fk_draft_owner FOREIGN KEY(user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS room_device_events (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  device_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  status ENUM('normal','fault') NOT NULL,
  fault_type VARCHAR(40) NULL,
  reason VARCHAR(500) NULL,
  occurred_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT fk_device_event FOREIGN KEY(device_id) REFERENCES room_devices(id),
  CONSTRAINT fk_device_actor FOREIGN KEY(actor_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
