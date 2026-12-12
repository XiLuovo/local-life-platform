-- Additive migration. Safe to run against an existing database; no business data is removed.
CREATE TABLE IF NOT EXISTS order_event_outbox (
  event_id varchar(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  event_type varchar(32) NOT NULL,
  order_id bigint NOT NULL,
  payload text NOT NULL,
  created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  published_at datetime(3) DEFAULT NULL,
  attempt_count int NOT NULL DEFAULT 0,
  next_attempt_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  lease_token varchar(36) DEFAULT NULL,
  lease_until datetime(3) DEFAULT NULL,
  last_error varchar(255) DEFAULT NULL,
  PRIMARY KEY (event_id),
  UNIQUE KEY uk_outbox_order_type (order_id, event_type),
  KEY idx_outbox_delivery (published_at, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS order_event_receipt (
  consumer_name varchar(64) NOT NULL,
  event_id varchar(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  processed_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (consumer_name, event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS merchant_notification (
  id bigint NOT NULL AUTO_INCREMENT,
  event_id varchar(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  order_id bigint NOT NULL,
  order_number varchar(50) NOT NULL,
  content varchar(255) NOT NULL,
  created_at datetime(3) NOT NULL,
  read_at datetime(3) DEFAULT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_notification_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Gross successful payments by payment date in Asia/Shanghai; not net revenue.
CREATE TABLE IF NOT EXISTS order_payment_daily_stat (
  stat_date date NOT NULL,
  paid_order_count bigint NOT NULL DEFAULT 0,
  paid_amount decimal(18,2) NOT NULL DEFAULT 0,
  updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (stat_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
