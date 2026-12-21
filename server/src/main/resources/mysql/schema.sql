-- SafeChat / MySQL 8.0.19+ (InnoDB, utf8mb4). Select the destination database first.

CREATE TABLE IF NOT EXISTS schema_migrations (
    version BIGINT PRIMARY KEY,
    checksum VARCHAR(64) NOT NULL,
    applied_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(32) COLLATE utf8mb4_0900_as_ci NOT NULL,
    username_key VARCHAR(32) NOT NULL UNIQUE,
    password_hash VARCHAR(256) NOT NULL CHECK(length(password_hash)>0),
    salt VARCHAR(128) NOT NULL,
    hash_algorithm VARCHAR(64) NOT NULL,
    hash_iterations BIGINT NOT NULL,
    role VARCHAR(24) NOT NULL DEFAULT 'USER' CHECK(role IN('USER','ADMIN')),
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN('ACTIVE','SUSPENDED')),
    auth_version BIGINT NOT NULL DEFAULT 1,
    relationships_version BIGINT NOT NULL DEFAULT 1,
    created_at BIGINT NOT NULL,
    last_login_at BIGINT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS profiles (
    user_id BIGINT PRIMARY KEY,
    display_name VARCHAR(120) COLLATE utf8mb4_0900_as_ci NOT NULL,
    bio VARCHAR(2048) NOT NULL DEFAULT '',
    version BIGINT NOT NULL DEFAULT 1,
    updated_at BIGINT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS relationships (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    low_user_id BIGINT NOT NULL,
    high_user_id BIGINT NOT NULL,
    requester_id BIGINT NOT NULL,
    addressee_id BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL CHECK(status IN('PENDING','ACCEPTED','REJECTED','CANCELLED','REMOVED')),
    version BIGINT NOT NULL DEFAULT 1,
    requested_at BIGINT NOT NULL,
    resolved_at BIGINT,
    CHECK(low_user_id<high_user_id),
    CHECK((requester_id=low_user_id AND addressee_id=high_user_id) OR(requester_id=high_user_id AND addressee_id=low_user_id)),
    UNIQUE INDEX uq_relation_active_pair (low_user_id,high_user_id, (CASE WHEN status IN('PENDING','ACCEPTED') THEN 1 ELSE NULL END)),
    INDEX ix_relation_incoming (addressee_id,status,requested_at DESC,id DESC),
    INDEX ix_relation_low (low_user_id,status),
    INDEX ix_relation_high (high_user_id,status),
    FOREIGN KEY (low_user_id) REFERENCES users(id),
    FOREIGN KEY (high_user_id) REFERENCES users(id),
    FOREIGN KEY (requester_id) REFERENCES users(id),
    FOREIGN KEY (addressee_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS blocks (
    blocker_id BIGINT,
    blocked_id BIGINT,
    created_at BIGINT NOT NULL,
    PRIMARY KEY(blocker_id,blocked_id),
    CHECK(blocker_id<>blocked_id),
    INDEX ix_blocks_reverse (blocked_id,blocker_id),
    FOREIGN KEY (blocker_id) REFERENCES users(id),
    FOREIGN KEY (blocked_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS posts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    author_id BIGINT NOT NULL,
    content LONGTEXT NOT NULL,
    visibility VARCHAR(16) NOT NULL CHECK(visibility IN('PUBLIC','FRIENDS','ONLY_ME')),
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN('ACTIVE','DELETED','HIDDEN')),
    version BIGINT NOT NULL DEFAULT 1,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    deleted_at BIGINT,
    INDEX ix_posts_feed (status,created_at DESC,id DESC),
    INDEX ix_posts_author (author_id,status,created_at DESC,id DESC),
    FOREIGN KEY (author_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS comments (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    post_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    content LONGTEXT NOT NULL CHECK(length(content)>0),
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN('ACTIVE','DELETED','HIDDEN')),
    created_at BIGINT NOT NULL,
    deleted_at BIGINT,
    INDEX ix_comments_post (post_id,created_at,id),
    FOREIGN KEY (post_id) REFERENCES posts(id),
    FOREIGN KEY (author_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS post_likes (
    post_id BIGINT,
    user_id BIGINT,
    created_at BIGINT NOT NULL,
    PRIMARY KEY(post_id,user_id),
    INDEX ix_likes_user (user_id,post_id),
    FOREIGN KEY (post_id) REFERENCES posts(id),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS conversations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    kind VARCHAR(24) NOT NULL CHECK(kind IN('DIRECT','GROUP')),
    direct_low_id BIGINT,
    direct_high_id BIGINT,
    title LONGTEXT,
    owner_id BIGINT,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN('ACTIVE','CLOSED')),
    last_seq BIGINT NOT NULL DEFAULT 0,
    created_at BIGINT NOT NULL,
    last_activity_at BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    CHECK((kind='DIRECT' AND direct_low_id IS NOT NULL AND direct_high_id IS NOT NULL AND direct_low_id<direct_high_id AND owner_id IS NULL AND title IS NULL) OR(kind='GROUP' AND direct_low_id IS NULL AND direct_high_id IS NULL AND owner_id IS NOT NULL AND title IS NOT NULL)),
    INDEX ix_conversations_activity (status,last_activity_at DESC,id DESC),
    UNIQUE INDEX uq_direct_pair (direct_low_id,direct_high_id),
    FOREIGN KEY (direct_low_id) REFERENCES users(id),
    FOREIGN KEY (direct_high_id) REFERENCES users(id),
    FOREIGN KEY (owner_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS conversation_members (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    conversation_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    role VARCHAR(24) NOT NULL CHECK(role IN('OWNER','MEMBER')),
    joined_at BIGINT NOT NULL,
    left_at BIGINT,
    visible_from_seq BIGINT NOT NULL,
    last_delivered_seq BIGINT NOT NULL DEFAULT 0,
    last_read_seq BIGINT NOT NULL DEFAULT 0,
    CHECK(last_read_seq<=last_delivered_seq),
    UNIQUE INDEX uq_active_member (conversation_id,user_id, (CASE WHEN left_at IS NULL THEN 1 ELSE NULL END)),
    UNIQUE INDEX uq_active_owner (conversation_id, (CASE WHEN role='OWNER' AND left_at IS NULL THEN 1 ELSE NULL END)),
    INDEX ix_members_user (user_id,left_at,conversation_id),
    FOREIGN KEY (conversation_id) REFERENCES conversations(id),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS group_invites (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    conversation_id BIGINT,
    inviter_id BIGINT,
    invitee_id BIGINT,
    status VARCHAR(32) NOT NULL CHECK(status IN('PENDING','ACCEPTED','REJECTED','CANCELLED','EXPIRED')),
    expires_at BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE INDEX uq_pending_invite (conversation_id,invitee_id, (CASE WHEN status='PENDING' THEN 1 ELSE NULL END)),
    FOREIGN KEY (conversation_id) REFERENCES conversations(id),
    FOREIGN KEY (inviter_id) REFERENCES users(id),
    FOREIGN KEY (invitee_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS messages (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    conversation_id BIGINT,
    conversation_seq BIGINT NOT NULL,
    sender_id BIGINT,
    client_message_id VARCHAR(128) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    kind VARCHAR(24) NOT NULL CHECK(kind IN('TEXT','FILE')),
    content LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE(conversation_id,conversation_seq),
    UNIQUE(sender_id,client_message_id),
    FOREIGN KEY (conversation_id) REFERENCES conversations(id),
    FOREIGN KEY (sender_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS media (
    id VARCHAR(64) PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    purpose VARCHAR(32) NOT NULL CHECK(purpose IN('AVATAR','POST_IMAGE','CHAT_FILE')),
    original_name LONGTEXT NOT NULL,
    mime_type LONGTEXT NOT NULL,
    declared_size BIGINT NOT NULL CHECK(declared_size>0),
    actual_size BIGINT,
    sha256 VARCHAR(64) NOT NULL,
    storage_key VARCHAR(255) NOT NULL UNIQUE,
    state VARCHAR(24) NOT NULL CHECK(state IN('UPLOADING','VERIFYING','READY','ATTACHED','RETIRED','CANCELLED','FAILED','EXPIRED')),
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    retired_at BIGINT,
    CHECK(state NOT IN('READY','ATTACHED') OR (actual_size IS NOT NULL AND actual_size=declared_size AND length(sha256)=64)),
    INDEX ix_media_owner (owner_id,state),
    INDEX ix_media_expiry (state,expires_at),
    FOREIGN KEY (owner_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS media_bindings (
    media_id VARCHAR(64) PRIMARY KEY,
    avatar_user_id BIGINT,
    post_id BIGINT,
    message_id BIGINT,
    slot BIGINT NOT NULL DEFAULT 0 CHECK(slot BETWEEN 0 AND 3),
    bound_at BIGINT NOT NULL,
    CHECK((avatar_user_id IS NOT NULL)+(post_id IS NOT NULL)+(message_id IS NOT NULL)=1),
    UNIQUE INDEX uq_avatar_binding (avatar_user_id),
    UNIQUE INDEX uq_message_attachment (message_id),
    UNIQUE INDEX uq_post_image_slot (post_id,slot),
    FOREIGN KEY (media_id) REFERENCES media(id),
    FOREIGN KEY (avatar_user_id) REFERENCES profiles(user_id),
    FOREIGN KEY (post_id) REFERENCES posts(id),
    FOREIGN KEY (message_id) REFERENCES messages(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS file_transfers (
    id VARCHAR(64) PRIMARY KEY,
    media_id VARCHAR(64),
    user_id BIGINT,
    direction VARCHAR(16) NOT NULL CHECK(direction IN('UPLOAD','DOWNLOAD')),
    state VARCHAR(24) NOT NULL CHECK(state IN('ACTIVE','UPLOADING','DOWNLOADING','VERIFYING','READY','REPLACED','COMPLETE','COMPLETED','VERIFIED','CANCELLED','FAILED','EXPIRED')),
    acknowledged_offset BIGINT NOT NULL DEFAULT 0 CHECK(acknowledged_offset>=0),
    failure_code LONGTEXT,
    session_id LONGTEXT,
    expires_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    INDEX ix_transfer_expiry (state,expires_at),
    FOREIGN KEY (media_id) REFERENCES media(id),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS reports (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    reporter_id BIGINT,
    target_type VARCHAR(32) NOT NULL CHECK(target_type IN('USER','POST','COMMENT')),
    target_id BIGINT NOT NULL,
    reason LONGTEXT NOT NULL,
    description LONGTEXT NOT NULL,
    snapshot_json LONGTEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN' CHECK(status IN('OPEN','IN_REVIEW','RESOLVED','DISMISSED')),
    version BIGINT NOT NULL DEFAULT 1,
    assigned_admin_id BIGINT,
    resolution LONGTEXT,
    created_at BIGINT NOT NULL,
    resolved_at BIGINT,
    UNIQUE INDEX uq_active_report (reporter_id,target_type,target_id, (CASE WHEN status IN('OPEN','IN_REVIEW') THEN 1 ELSE NULL END)),
    INDEX ix_reports_queue (status,created_at DESC,id DESC),
    FOREIGN KEY (reporter_id) REFERENCES users(id),
    FOREIGN KEY (assigned_admin_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS notifications (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    recipient_id BIGINT,
    actor_id BIGINT,
    type VARCHAR(64) NOT NULL,
    source_key VARCHAR(255) NOT NULL,
    post_id BIGINT,
    comment_id BIGINT,
    relation_id BIGINT,
    conversation_id BIGINT,
    group_invite_id BIGINT,
    target_user_id BIGINT,
    report_id BIGINT,
    latest_seq BIGINT,
    is_read BIGINT NOT NULL DEFAULT 0 CHECK(is_read IN(0,1)),
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    UNIQUE(recipient_id,source_key),
    INDEX ix_notifications_recipient (recipient_id,is_read,created_at DESC,id DESC),
    FOREIGN KEY (recipient_id) REFERENCES users(id),
    FOREIGN KEY (actor_id) REFERENCES users(id),
    FOREIGN KEY (post_id) REFERENCES posts(id),
    FOREIGN KEY (comment_id) REFERENCES comments(id),
    FOREIGN KEY (relation_id) REFERENCES relationships(id),
    FOREIGN KEY (conversation_id) REFERENCES conversations(id),
    FOREIGN KEY (group_invite_id) REFERENCES group_invites(id),
    FOREIGN KEY (target_user_id) REFERENCES users(id),
    FOREIGN KEY (report_id) REFERENCES reports(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    admin_id BIGINT,
    report_id BIGINT,
    action LONGTEXT NOT NULL,
    target_type VARCHAR(32),
    target_id BIGINT,
    reason LONGTEXT NOT NULL,
    before_json LONGTEXT NOT NULL,
    after_json LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    FOREIGN KEY (admin_id) REFERENCES users(id),
    FOREIGN KEY (report_id) REFERENCES reports(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS idempotency_records (
    actor_id BIGINT,
    operation VARCHAR(80) NOT NULL,
    `key` VARCHAR(255) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    result_json LONGTEXT NOT NULL,
    resource_id BIGINT,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    PRIMARY KEY(actor_id,operation,`key`),
    FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS outbox_events (
    event_id VARCHAR(64) PRIMARY KEY,
    type VARCHAR(64) NOT NULL,
    aggregate_type LONGTEXT NOT NULL,
    aggregate_id BIGINT NOT NULL,
    aggregate_version BIGINT NOT NULL,
    audience_json LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    dispatched_at BIGINT,
    attempts BIGINT NOT NULL DEFAULT 0,
    INDEX ix_outbox_dispatch (dispatched_at,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS image_moderations (
    media_id VARCHAR(64) PRIMARY KEY,
    sha256 VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK(status IN('CHECKING','CLEAR','WARNING','BLOCKED','UNAVAILABLE')),
    violence_score DOUBLE NOT NULL DEFAULT 0,
    graphic_score DOUBLE NOT NULL DEFAULT 0,
    provider LONGTEXT NOT NULL,
    model LONGTEXT NOT NULL,
    reason LONGTEXT NOT NULL,
    policy_version LONGTEXT NOT NULL,
    sender_confirmed BIGINT NOT NULL DEFAULT 0 CHECK(sender_confirmed IN(0,1)),
    checked_at BIGINT NOT NULL,
    FOREIGN KEY (media_id) REFERENCES media(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
