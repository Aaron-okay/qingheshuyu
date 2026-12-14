-- Complete fresh-install schema: V1 + V2 + V3.
-- 机房管理系统 / Java 17 + Spring Boot + MyBatis-Plus
-- MySQL 5.7.8+ only: InnoDB, JSON, STORED generated columns.
-- Execute once in an EMPTY selected schema. Never drops databases/tables or row data.
-- MySQL 5.7 does NOT enforce CHECK; scalar/temporal rules require service validation.
-- Every application connection must use UTC and STRICT_TRANS_TABLES.
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';
SET SESSION sql_mode = 'STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_ZERO_DATE,NO_ZERO_IN_DATE,NO_ENGINE_SUBSTITUTION';

-- 学生基础身份，不存特殊标记
CREATE TABLE `students` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `student_no` VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '答题编号：自动分配六位数字，或自定义学号，保留前导零',
  `name` VARCHAR(80) NOT NULL COMMENT '姓名，允许同名',
  `status` ENUM('active','inactive','archived') NOT NULL DEFAULT 'active' COMMENT '状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_students_no` (`student_no`),
  KEY `idx_students_name` (`name`)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生基础身份，不存特殊标记';

-- 教师、管理员及后期学生账号
CREATE TABLE `users` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `username` VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登录账号，区分大小写',
  `password_hash` VARCHAR(255) NOT NULL COMMENT 'BCrypt 等密码散列，不存明文',
  `must_change_password` TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '临时密码必须在进入工作台前修改',
  `display_name` VARCHAR(80) NOT NULL COMMENT '显示名称',
  `role` ENUM('admin','teacher','student') NOT NULL DEFAULT 'teacher' COMMENT '账号角色',
  `status` ENUM('active','disabled','archived') NOT NULL DEFAULT 'active' COMMENT '账号状态',
  `student_id` BIGINT NULL COMMENT '学生账号关联学生；角色一致性由服务层校验',
  `can_manage_support` TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '全局关怀权限开关，0/1；仍需负责班级权限',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_users_username` (`username`),
  UNIQUE KEY `uk_users_student` (`student_id`),
  CONSTRAINT `fk_users_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教师、管理员及后期学生账号';

-- 学期及课表生成基准；排课事务可锁定本行
CREATE TABLE `terms` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `code` VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '学期唯一编码',
  `name` VARCHAR(80) NOT NULL COMMENT '学期名称',
  `starts_on` DATE NOT NULL COMMENT '学期开始日期，学校本地日期',
  `ends_on` DATE NOT NULL COMMENT '学期结束日期',
  `first_week_monday` DATE NOT NULL COMMENT '教学第 1 周的周一',
  `timezone` VARCHAR(64) NOT NULL DEFAULT 'Asia/Shanghai' COMMENT '学校 IANA 时区',
  `status` ENUM('draft','active','archived') NOT NULL DEFAULT 'draft' COMMENT '学期状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_terms_code` (`code`)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学期及课表生成基准；排课事务可锁定本行';

-- 按学期管理的行政班级
CREATE TABLE `classes` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `term_id` BIGINT NOT NULL COMMENT '所属学期',
  `code` VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '班级编码',
  `name` VARCHAR(80) NOT NULL COMMENT '班级名称',
  `grade` VARCHAR(40) NULL COMMENT '年级',
  `status` ENUM('active','inactive','archived') NOT NULL DEFAULT 'active' COMMENT '班级状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_classes_term_code` (`term_id`, `code`),
  UNIQUE KEY `uk_classes_scope` (`id`, `term_id`),
  CONSTRAINT `fk_classes_term` FOREIGN KEY (`term_id`) REFERENCES `terms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='按学期管理的行政班级';

-- 学生入班与转班历史
CREATE TABLE `class_enrollments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `term_id` BIGINT NOT NULL COMMENT '冗余学期用于有效行政班唯一性',
  `student_id` BIGINT NOT NULL COMMENT '学生',
  `class_number` VARCHAR(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '班内序号，可空',
  `joined_at` DATETIME(3) NOT NULL COMMENT '入班时间；UTC',
  `left_at` DATETIME(3) NULL COMMENT '退出时间；UTC',
  `active_slot` TINYINT GENERATED ALWAYS AS (CASE WHEN `left_at` IS NULL THEN 1 ELSE NULL END) STORED COMMENT '只有未退出记录占用有效槽；生成列，MyBatis-Plus 禁止写入',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_enroll_class_active` (`class_id`, `student_id`, `active_slot`),
  UNIQUE KEY `uk_enroll_term_active` (`term_id`, `student_id`, `active_slot`),
  KEY `idx_enroll_class_left` (`class_id`, `left_at`),
  KEY `idx_enroll_student_history` (`student_id`, `joined_at`),
  CONSTRAINT `fk_enroll_class_term` FOREIGN KEY (`class_id`, `term_id`) REFERENCES `classes` (`id`, `term_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_enroll_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生入班与转班历史';

-- 教师负责班级与关怀档案访问权限
CREATE TABLE `teacher_classes` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `user_id` BIGINT NOT NULL COMMENT '教师账号',
  `class_id` BIGINT NOT NULL COMMENT '负责班级',
  `can_manage_support` TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '班级关怀权限 0/1，与账号开关同时生效',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_teacher_class` (`user_id`, `class_id`),
  CONSTRAINT `fk_tc_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_tc_class` FOREIGN KEY (`class_id`) REFERENCES `classes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教师负责班级与关怀档案访问权限';

-- 课程基础资料
CREATE TABLE `courses` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `code` VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '课程编码',
  `name` VARCHAR(80) NOT NULL COMMENT '课程名称',
  `status` ENUM('active','inactive','archived') NOT NULL DEFAULT 'active' COMMENT '状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_courses_code` (`code`)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='课程基础资料';

-- 机房和普通教室
CREATE TABLE `rooms` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `code` VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '地点编码',
  `name` VARCHAR(80) NOT NULL COMMENT '地点名称',
  `location` VARCHAR(120) NULL COMMENT '位置说明',
  `kind` ENUM('lab','classroom') NOT NULL DEFAULT 'lab' COMMENT '地点类型',
  `status` ENUM('active','unavailable','archived') NOT NULL DEFAULT 'active' COMMENT '状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rooms_code` (`code`)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='机房和普通教室';

-- 名单和课表导入批次，不保存长期原始名单
CREATE TABLE `import_batches` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `kind` ENUM('classes','students','timetable','support') NOT NULL DEFAULT 'students' COMMENT '导入类型',
  `file_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '文件 SHA256',
  `idempotency_key` VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '提交幂等键',
  `status` ENUM('preview','processing','completed','failed','cancelled') NOT NULL DEFAULT 'preview' COMMENT '批次状态',
  `summary` JSON NULL COMMENT '新增、更新、冲突统计',
  `error_rows` JSON NULL COMMENT '必要错误行号与消息，需限期清理',
  `source_filename` VARCHAR(255) NULL COMMENT '原文件显示名，不作为路径',
  `expires_at` DATETIME(3) NULL COMMENT '原文件与错误详情过期时间；UTC',
  `created_by` BIGINT NOT NULL COMMENT '导入人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_import_request` (`idempotency_key`),
  KEY `idx_import_creator_time` (`created_by`, `created_at`),
  CONSTRAINT `fk_import_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='名单和课表导入批次，不保存长期原始名单';

-- 受限关怀档案；不供排座或投屏直接查询
CREATE TABLE `student_support_profiles` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `student_id` BIGINT NOT NULL COMMENT '学生',
  `payload_ciphertext` MEDIUMBLOB NOT NULL COMMENT 'AES-GCM 加密标记和说明',
  `nonce` BINARY(12) NOT NULL COMMENT '加密随机 nonce',
  `auth_tag` BINARY(16) NOT NULL COMMENT '认证标签',
  `key_version` VARCHAR(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '密钥版本，密钥本身不入库',
  `valid_from` DATE NOT NULL COMMENT '生效日期',
  `valid_until` DATE NULL COMMENT '截止日期',
  `review_on` DATE NULL COMMENT '复查日期',
  `updated_by` BIGINT NOT NULL COMMENT '最后维护人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_support_student` (`student_id`),
  CONSTRAINT `fk_support_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_support_user` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='受限关怀档案；不供排座或投屏直接查询';

-- 机房布局版本；已发布不可原地修改
CREATE TABLE `room_layout_versions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `room_id` BIGINT NOT NULL COMMENT '地点',
  `version` INT UNSIGNED NOT NULL COMMENT '布局版本，从 1 开始',
  `width` DECIMAL(10,2) UNSIGNED NOT NULL COMMENT '画布宽度',
  `height` DECIMAL(10,2) UNSIGNED NOT NULL COMMENT '画布高度',
  `status` ENUM('draft','published','archived') NOT NULL DEFAULT 'draft' COMMENT '状态',
  `published_at` DATETIME(3) NULL COMMENT '发布时间；UTC',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_layout_version` (`room_id`, `version`),
  UNIQUE KEY `uk_layout_room_scope` (`id`, `room_id`),
  CONSTRAINT `fk_layout_room` FOREIGN KEY (`room_id`) REFERENCES `rooms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_layout_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='机房布局版本；已发布不可原地修改';

-- 座位、讲台、门、走道和布局对象
CREATE TABLE `layout_items` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `layout_version_id` BIGINT NOT NULL COMMENT '布局版本',
  `item_key` VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '版本内稳定对象键',
  `kind` ENUM('seat','desk','door','wall','aisle','text','zone') NOT NULL DEFAULT 'seat' COMMENT '对象类型',
  `label` VARCHAR(80) NOT NULL COMMENT '公开显示标签',
  `device_code` VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '机位编号，非座位可空',
  `x` DECIMAL(10,2) NOT NULL COMMENT '横坐标',
  `y` DECIMAL(10,2) NOT NULL COMMENT '纵坐标',
  `width` DECIMAL(10,2) UNSIGNED NOT NULL COMMENT '对象宽度',
  `height` DECIMAL(10,2) UNSIGNED NOT NULL COMMENT '对象高度',
  `rotation` DECIMAL(7,2) NOT NULL DEFAULT 0 COMMENT '角度',
  `usable` TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '是否可用 0/1',
  `props` JSON NULL COMMENT '普通布局附加信息，禁止放关怀档案',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_item_key` (`layout_version_id`, `item_key`),
  UNIQUE KEY `uk_item_device` (`layout_version_id`, `device_code`),
  UNIQUE KEY `uk_item_layout_scope` (`id`, `layout_version_id`),
  CONSTRAINT `fk_item_layout` FOREIGN KEY (`layout_version_id`) REFERENCES `room_layout_versions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='座位、讲台、门、走道和布局对象';

-- 服务端受限排座约束
CREATE TABLE `seating_rules` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `student_id` BIGINT NULL COMMENT '规则主体学生',
  `other_student_id` BIGINT NULL COMMENT '配对学生',
  `kind` ENUM('fixed_seat','allowed_zone','prefer_front','min_distance','avoid_adjacent','prefer_partner','rotation') NOT NULL DEFAULT 'rotation' COMMENT '规则类型',
  `strength` ENUM('hard','soft') NOT NULL DEFAULT 'soft' COMMENT '硬约束或软偏好',
  `params_ciphertext` MEDIUMBLOB NOT NULL COMMENT '加密的座位、区域或距离参数',
  `nonce` BINARY(12) NOT NULL COMMENT '随机 nonce',
  `auth_tag` BINARY(16) NOT NULL COMMENT '认证标签',
  `key_version` VARCHAR(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '密钥版本',
  `valid_from` DATE NOT NULL COMMENT '生效日期',
  `valid_until` DATE NULL COMMENT '截止日期',
  `enabled` TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '启用 0/1',
  `created_by` BIGINT NOT NULL COMMENT '维护人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  KEY `idx_rule_class_enabled` (`class_id`, `enabled`),
  CONSTRAINT `fk_rule_class` FOREIGN KEY (`class_id`) REFERENCES `classes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_rule_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_rule_other` FOREIGN KEY (`other_student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_rule_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='服务端受限排座约束';

-- 班级座位方案版本
CREATE TABLE `seating_plans` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `layout_version_id` BIGINT NOT NULL COMMENT '布局版本',
  `version` INT UNSIGNED NOT NULL COMMENT '方案版本，从 1 开始',
  `status` ENUM('draft','published','archived') NOT NULL DEFAULT 'draft' COMMENT '状态',
  `algorithm_version` VARCHAR(40) NOT NULL COMMENT '排座算法版本',
  `rule_set_digest` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '规则集合摘要，不含可读原因',
  `published_at` DATETIME(3) NULL COMMENT '发布时间；UTC',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_plan_version` (`class_id`, `layout_version_id`, `version`),
  UNIQUE KEY `uk_plan_class_scope` (`id`, `class_id`),
  UNIQUE KEY `uk_plan_layout_scope` (`id`, `class_id`, `layout_version_id`),
  CONSTRAINT `fk_plan_class` FOREIGN KEY (`class_id`) REFERENCES `classes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_plan_layout` FOREIGN KEY (`layout_version_id`) REFERENCES `room_layout_versions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_plan_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='班级座位方案版本';

-- 方案内的学生与座位对应
CREATE TABLE `seating_assignments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `plan_id` BIGINT NOT NULL COMMENT '方案',
  `class_id` BIGINT NOT NULL COMMENT '冗余班级用于组合外键',
  `layout_version_id` BIGINT NOT NULL COMMENT '冗余布局用于跨版本校验',
  `layout_item_id` BIGINT NOT NULL COMMENT '座位对象',
  `student_id` BIGINT NOT NULL COMMENT '学生',
  `locked` TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '编辑固定标记 0/1，不投屏',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_seat_student` (`plan_id`, `student_id`),
  UNIQUE KEY `uk_seat_item` (`plan_id`, `layout_item_id`),
  CONSTRAINT `fk_assign_plan_scope` FOREIGN KEY (`plan_id`, `class_id`, `layout_version_id`) REFERENCES `seating_plans` (`id`, `class_id`, `layout_version_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_assign_item_scope` FOREIGN KEY (`layout_item_id`, `layout_version_id`) REFERENCES `layout_items` (`id`, `layout_version_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_assign_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='方案内的学生与座位对应';

-- 学期作息节次，时间为学校本地时间
CREATE TABLE `time_periods` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `term_id` BIGINT NOT NULL COMMENT '学期',
  `period_no` SMALLINT UNSIGNED NOT NULL COMMENT '节次编号，从 1 开始',
  `label` VARCHAR(40) NOT NULL COMMENT '节次显示名',
  `starts_at` TIME NOT NULL COMMENT '开始时间',
  `ends_at` TIME NOT NULL COMMENT '结束时间',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_period_number` (`term_id`, `period_no`),
  UNIQUE KEY `uk_period_scope` (`id`, `term_id`),
  CONSTRAINT `fk_period_term` FOREIGN KEY (`term_id`) REFERENCES `terms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学期作息节次，时间为学校本地时间';

-- 学期固定课表发布版本
CREATE TABLE `timetable_versions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `term_id` BIGINT NOT NULL COMMENT '学期',
  `version` INT UNSIGNED NOT NULL COMMENT '版本，从 1 开始',
  `status` ENUM('draft','published','superseded','archived') NOT NULL DEFAULT 'draft' COMMENT '状态',
  `effective_from` DATE NOT NULL COMMENT '生效日期',
  `import_batch_id` BIGINT NULL COMMENT '来源导入批次',
  `published_at` DATETIME(3) NULL COMMENT '发布时间；UTC',
  `created_by` BIGINT NOT NULL COMMENT '发布人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_timetable_version` (`term_id`, `version`),
  UNIQUE KEY `uk_tt_version_scope` (`id`, `term_id`),
  CONSTRAINT `fk_tt_term` FOREIGN KEY (`term_id`) REFERENCES `terms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_tt_import` FOREIGN KEY (`import_batch_id`) REFERENCES `import_batches` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_tt_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学期固定课表发布版本';

-- 一条每周周期排课规则
CREATE TABLE `timetable_entries` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `version_id` BIGINT NOT NULL COMMENT '课表版本',
  `term_id` BIGINT NOT NULL COMMENT '冗余学期用于范围校验',
  `stable_key` VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '跨版本匹配键',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `course_id` BIGINT NOT NULL COMMENT '课程',
  `teacher_id` BIGINT NOT NULL COMMENT '任课教师',
  `weekday` TINYINT UNSIGNED NOT NULL COMMENT '星期 1–7，服务层校验',
  `period_id` BIGINT NOT NULL COMMENT '节次',
  `room_id` BIGINT NULL COMMENT '预定地点',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tt_entry_key` (`version_id`, `stable_key`),
  UNIQUE KEY `uk_tt_entry_class` (`id`, `class_id`),
  KEY `idx_tt_entry_class_day` (`version_id`, `class_id`, `weekday`, `period_id`),
  CONSTRAINT `fk_entry_version_term` FOREIGN KEY (`version_id`, `term_id`) REFERENCES `timetable_versions` (`id`, `term_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_entry_class_term` FOREIGN KEY (`class_id`, `term_id`) REFERENCES `classes` (`id`, `term_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_entry_period_term` FOREIGN KEY (`period_id`, `term_id`) REFERENCES `time_periods` (`id`, `term_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_entry_course` FOREIGN KEY (`course_id`) REFERENCES `courses` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_entry_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_entry_room` FOREIGN KEY (`room_id`) REFERENCES `rooms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='一条每周周期排课规则';

-- 周期排课的教学周列表
CREATE TABLE `timetable_entry_weeks` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `entry_id` BIGINT NOT NULL COMMENT '课表项',
  `week_no` SMALLINT UNSIGNED NOT NULL COMMENT '教学周，从 1 开始',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_entry_week` (`entry_id`, `week_no`),
  CONSTRAINT `fk_week_entry` FOREIGN KEY (`entry_id`) REFERENCES `timetable_entries` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='周期排课的教学周列表';

-- 学校停课和按其他日期课表上课
CREATE TABLE `calendar_exceptions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `term_id` BIGINT NOT NULL COMMENT '学期',
  `calendar_date` DATE NOT NULL COMMENT '实际日期',
  `kind` ENUM('no_class','follow_other_date') NOT NULL DEFAULT 'no_class' COMMENT '校历例外类型',
  `schedule_from_date` DATE NULL COMMENT '替代课表来源日期',
  `reason` VARCHAR(255) NOT NULL COMMENT '原因',
  `status` ENUM('active','revoked') NOT NULL DEFAULT 'active' COMMENT '状态',
  `active_slot` TINYINT GENERATED ALWAYS AS (CASE WHEN `status` = 'active' THEN 1 ELSE NULL END) STORED COMMENT '当前校历例外槽；生成列，MyBatis-Plus 禁止写入',
  `created_by` BIGINT NOT NULL COMMENT '操作人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_calendar_active` (`term_id`, `calendar_date`, `active_slot`),
  CONSTRAINT `fk_calendar_term` FOREIGN KEY (`term_id`) REFERENCES `terms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_calendar_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学校停课和按其他日期课表上课';

-- 具体日期课堂，预定和实际上课信息分开
CREATE TABLE `lesson_sessions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `course_id` BIGINT NOT NULL COMMENT '课程',
  `teacher_id` BIGINT NOT NULL COMMENT '任课教师',
  `plan_id` BIGINT NULL COMMENT '发布座位方案；普通教室可空',
  `origin_entry_id` BIGINT NULL COMMENT '基准课表来源',
  `period_id` BIGINT NULL COMMENT '节次',
  `occurrence_key` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '基准课次稳定来源 SHA256；临时课可空',
  `lesson_date` DATE NULL COMMENT '学校本地日期',
  `scheduled_at` DATETIME(3) NULL COMMENT '调整后的预定开始；UTC',
  `scheduled_ends_at` DATETIME(3) NULL COMMENT '调整后的预定结束；UTC',
  `scheduled_room_id` BIGINT NULL COMMENT '课表与调课预定地点',
  `actual_room_id` BIGINT NULL COMMENT '地点安排应用后最终地点',
  `started_at` DATETIME(3) NULL COMMENT '实际上课开始；UTC',
  `ended_at` DATETIME(3) NULL COMMENT '实际上课结束；UTC',
  `venue` ENUM('lab','classroom') NOT NULL DEFAULT 'lab' COMMENT '实际课程场所类型',
  `status` ENUM('scheduled','in_progress','completed','cancelled') NOT NULL DEFAULT 'scheduled' COMMENT '课堂状态',
  `version` INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_lesson_occurrence` (`occurrence_key`),
  UNIQUE KEY `uk_lesson_class_scope` (`id`, `class_id`),
  UNIQUE KEY `uk_lesson_course_scope` (`id`, `class_id`, `course_id`),
  KEY `idx_lesson_class_time` (`class_id`, `course_id`, `scheduled_at`),
  KEY `idx_lesson_teacher_time` (`teacher_id`, `scheduled_at`),
  KEY `idx_lesson_room_time` (`scheduled_room_id`, `scheduled_at`),
  KEY `idx_lesson_actual_room_time` (`actual_room_id`, `scheduled_at`),
  CONSTRAINT `fk_lesson_class` FOREIGN KEY (`class_id`) REFERENCES `classes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_course` FOREIGN KEY (`course_id`) REFERENCES `courses` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_teacher` FOREIGN KEY (`teacher_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_plan_class` FOREIGN KEY (`plan_id`, `class_id`) REFERENCES `seating_plans` (`id`, `class_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_entry_class` FOREIGN KEY (`origin_entry_id`, `class_id`) REFERENCES `timetable_entries` (`id`, `class_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_period` FOREIGN KEY (`period_id`) REFERENCES `time_periods` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_room` FOREIGN KEY (`scheduled_room_id`) REFERENCES `rooms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_actual_room` FOREIGN KEY (`actual_room_id`) REFERENCES `rooms` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_lesson_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='具体日期课堂，预定和实际上课信息分开';

-- 单次调课、停课、代课、补课、换地点及恢复
CREATE TABLE `timetable_adjustments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_id` BIGINT NOT NULL COMMENT '目标课堂',
  `related_lesson_id` BIGINT NULL COMMENT '互换或补课关联课堂',
  `type` ENUM('move','substitute','cancel','change_room','makeup','restore') NOT NULL DEFAULT 'move' COMMENT '调整类型',
  `before_snapshot` JSON NOT NULL COMMENT '调整前普通排课字段',
  `after_snapshot` JSON NOT NULL COMMENT '调整后普通排课字段',
  `reason` VARCHAR(255) NOT NULL COMMENT '调整原因',
  `status` ENUM('applied','revoked') NOT NULL DEFAULT 'applied' COMMENT '状态',
  `idempotency_key` VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '调整请求幂等键',
  `created_by` BIGINT NOT NULL COMMENT '操作人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_adjust_request` (`idempotency_key`),
  KEY `idx_adjust_lesson_time` (`lesson_id`, `created_at`),
  CONSTRAINT `fk_adjust_lesson` FOREIGN KEY (`lesson_id`) REFERENCES `lesson_sessions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_adjust_related` FOREIGN KEY (`related_lesson_id`) REFERENCES `lesson_sessions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_adjust_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='单次调课、停课、代课、补课、换地点及恢复';

-- 本节课名单、出勤与普通座位快照
CREATE TABLE `lesson_students` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_id` BIGINT NOT NULL COMMENT '课堂',
  `student_id` BIGINT NOT NULL COMMENT '学生',
  `display_name_snapshot` VARCHAR(80) NOT NULL COMMENT '当时姓名快照',
  `seat_snapshot` JSON NULL COMMENT '仅 seat_label/device_code/x/y 等普通展示字段',
  `attendance` ENUM('present','absent','leave','late') NOT NULL DEFAULT 'present' COMMENT '出勤状态',
  `draw_eligible` TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '是否参加抽答 0/1',
  `eligibility_reason_ciphertext` MEDIUMBLOB NULL COMMENT '如有私密参与豁免原因则加密',
  `eligibility_nonce` BINARY(12) NULL COMMENT '随机 nonce',
  `eligibility_auth_tag` BINARY(16) NULL COMMENT '认证标签',
  `eligibility_key_version` VARCHAR(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '密钥版本',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_lesson_student` (`lesson_id`, `student_id`),
  UNIQUE KEY `uk_ls_lesson_scope` (`id`, `lesson_id`),
  UNIQUE KEY `uk_ls_student_scope` (`id`, `student_id`),
  CONSTRAINT `fk_ls_lesson` FOREIGN KEY (`lesson_id`) REFERENCES `lesson_sessions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_ls_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='本节课名单、出勤与普通座位快照';

-- 服务端生成的抽答轮次
CREATE TABLE `draw_rounds` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_id` BIGINT NOT NULL COMMENT '课堂',
  `mode` ENUM('random','no_repeat','balanced') NOT NULL DEFAULT 'no_repeat' COMMENT '抽取模式',
  `requested_count` SMALLINT UNSIGNED NOT NULL COMMENT '抽取人数，必须大于零',
  `candidate_snapshot` JSON NOT NULL COMMENT '候选集合快照，不放私密排除原因',
  `policy_version` VARCHAR(40) NOT NULL COMMENT '抽取策略版本',
  `idempotency_key` VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '抽取幂等键',
  `status` ENUM('active','voided') NOT NULL DEFAULT 'active' COMMENT '轮次状态',
  `void_reason` VARCHAR(255) NULL COMMENT '重新抽取或作废原因',
  `created_by` BIGINT NOT NULL COMMENT '操作人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_draw_request` (`idempotency_key`),
  UNIQUE KEY `uk_draw_lesson_scope` (`id`, `lesson_id`),
  KEY `idx_draw_lesson_time` (`lesson_id`, `created_at`),
  CONSTRAINT `fk_draw_lesson` FOREIGN KEY (`lesson_id`) REFERENCES `lesson_sessions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_draw_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='服务端生成的抽答轮次';

-- 抽中学生与顺序，不允许跨课堂
CREATE TABLE `draw_results` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `round_id` BIGINT NOT NULL COMMENT '轮次',
  `lesson_id` BIGINT NOT NULL COMMENT '冗余课堂范围',
  `lesson_student_id` BIGINT NOT NULL COMMENT '课堂学生',
  `sequence` SMALLINT UNSIGNED NOT NULL COMMENT '中选顺序，从 1 开始',
  `status` ENUM('selected','answered','voided') NOT NULL DEFAULT 'selected' COMMENT '状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_draw_result_student` (`round_id`, `lesson_student_id`),
  UNIQUE KEY `uk_draw_result_sequence` (`round_id`, `sequence`),
  UNIQUE KEY `uk_draw_result_participant` (`id`, `lesson_student_id`),
  CONSTRAINT `fk_result_round_scope` FOREIGN KEY (`round_id`, `lesson_id`) REFERENCES `draw_rounds` (`id`, `lesson_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_result_ls_scope` FOREIGN KEY (`lesson_student_id`, `lesson_id`) REFERENCES `lesson_students` (`id`, `lesson_id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='抽中学生与顺序，不允许跨课堂';

-- 仅教师可见的本节抽答标记和备注
CREATE TABLE IF NOT EXISTS lesson_draw_notes (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  lesson_id BIGINT NOT NULL,
  lesson_student_id BIGINT NOT NULL,
  marked TINYINT UNSIGNED NOT NULL DEFAULT 0,
  note VARCHAR(1000) NULL,
  revision INT NOT NULL DEFAULT 1,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_draw_note_student(lesson_student_id),
  KEY idx_draw_note_lesson(lesson_id),
  CONSTRAINT fk_draw_note_scope FOREIGN KEY(lesson_student_id,lesson_id) REFERENCES lesson_students(id,lesson_id),
  CONSTRAINT fk_draw_note_actor FOREIGN KEY(updated_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 仅教师可见的标注变更快照；取消标记仍保留历史
CREATE TABLE IF NOT EXISTS lesson_draw_note_events (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  lesson_id BIGINT NOT NULL,
  lesson_student_id BIGINT NOT NULL,
  revision INT NOT NULL,
  marked TINYINT UNSIGNED NOT NULL,
  note VARCHAR(1000) NULL,
  event_type ENUM('marked','unmarked','updated','imported') NOT NULL,
  actor_id BIGINT NOT NULL,
  occurred_at DATETIME(3) NOT NULL,
  UNIQUE KEY uk_draw_note_event_revision(lesson_student_id,revision),
  KEY idx_draw_note_event_time(occurred_at,id),
  KEY idx_draw_note_event_lesson(lesson_id,occurred_at,id),
  CONSTRAINT fk_draw_note_event_scope FOREIGN KEY(lesson_student_id,lesson_id) REFERENCES lesson_students(id,lesson_id),
  CONSTRAINT fk_draw_note_event_actor FOREIGN KEY(actor_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 口头提问、抽答和教师指定回答
CREATE TABLE `answer_records` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_student_id` BIGINT NOT NULL COMMENT '课堂学生',
  `lesson_id` BIGINT NOT NULL COMMENT '冗余课堂范围',
  `draw_result_id` BIGINT NULL COMMENT '抽答结果；教师指定可空',
  `question_version_id` BIGINT NULL COMMENT '后期正式题目版本',
  `source` ENUM('random_draw','teacher_selected') NOT NULL DEFAULT 'teacher_selected' COMMENT '提问来源',
  `prompt_snapshot` TEXT NOT NULL COMMENT '当时题目简述',
  `response_snapshot` TEXT NULL COMMENT '学生回答简述',
  `result` ENUM('correct','partial','incorrect','no_answer','pending','unclear') NOT NULL DEFAULT 'pending' COMMENT '回答结果',
  `knowledge_point` VARCHAR(120) NULL COMMENT '知识点',
  `recorded_by` BIGINT NOT NULL COMMENT '记录教师',
  `voided_at` DATETIME(3) NULL COMMENT '撤销时间；UTC',
  `void_reason` VARCHAR(255) NULL COMMENT '撤销原因',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_answer_participant` (`id`, `lesson_student_id`),
  KEY `idx_answer_ls_time` (`lesson_student_id`, `created_at`),
  CONSTRAINT `fk_answer_ls_scope` FOREIGN KEY (`lesson_student_id`, `lesson_id`) REFERENCES `lesson_students` (`id`, `lesson_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_answer_draw_student` FOREIGN KEY (`draw_result_id`, `lesson_student_id`) REFERENCES `draw_results` (`id`, `lesson_student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_answer_user` FOREIGN KEY (`recorded_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='口头提问、抽答和教师指定回答';

-- 独立课堂级只读投屏凭证
CREATE TABLE `display_sessions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_id` BIGINT NOT NULL COMMENT '课堂',
  `token_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '展示凭证 SHA256；不存明文',
  `expires_at` DATETIME(3) NOT NULL COMMENT '到期时间；UTC',
  `revoked_at` DATETIME(3) NULL COMMENT '撤销时间；UTC',
  `published_state` JSON NOT NULL COMMENT '服务端白名单展示状态，无关怀或纪律字段',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_display_token` (`token_hash`),
  KEY `idx_display_lesson_expiry` (`lesson_id`, `expires_at`),
  CONSTRAINT `fk_display_lesson` FOREIGN KEY (`lesson_id`) REFERENCES `lesson_sessions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_display_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='独立课堂级只读投屏凭证';

-- 课堂行为事实，独立于回答正确率
CREATE TABLE `behavior_events` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_id` BIGINT NOT NULL COMMENT '课堂',
  `lesson_student_id` BIGINT NULL COMMENT '个人事件对象，班级事件可空',
  `type` ENUM('talking','disruption','off_task','device_misuse','positive','recovered','other') NOT NULL DEFAULT 'other' COMMENT '事件类型',
  `description` TEXT NOT NULL COMMENT '具体事实描述',
  `occurred_at` DATETIME(3) NOT NULL COMMENT '发生时间；UTC',
  `resolved_at` DATETIME(3) NULL COMMENT '改善确认时间；UTC',
  `recorded_by` BIGINT NOT NULL COMMENT '记录人',
  `voided_at` DATETIME(3) NULL COMMENT '撤销时间；UTC',
  `void_reason` VARCHAR(255) NULL COMMENT '误记撤销原因',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_behavior_participant` (`id`, `lesson_student_id`),
  KEY `idx_behavior_lesson_time` (`lesson_id`, `occurred_at`),
  CONSTRAINT `fk_behavior_lesson` FOREIGN KEY (`lesson_id`) REFERENCES `lesson_sessions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_behavior_ls_scope` FOREIGN KEY (`lesson_student_id`, `lesson_id`) REFERENCES `lesson_students` (`id`, `lesson_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_behavior_user` FOREIGN KEY (`recorded_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='课堂行为事实，独立于回答正确率';

-- 结课后正式纪律评价及修订
CREATE TABLE `lesson_reviews` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_id` BIGINT NOT NULL COMMENT '课堂',
  `class_id` BIGINT NOT NULL COMMENT '冗余班级范围',
  `course_id` BIGINT NOT NULL COMMENT '冗余课程范围',
  `revision` INT UNSIGNED NOT NULL COMMENT '修订号，从 1 开始',
  `result` ENUM('good','reminded','failed') NOT NULL DEFAULT 'good' COMMENT '正式评价',
  `reason` TEXT NULL COMMENT '未通过时必须填写事实原因',
  `criteria_snapshot` JSON NOT NULL COMMENT '本次评价标准快照',
  `confirmed_by` BIGINT NOT NULL COMMENT '确认人',
  `confirmed_at` DATETIME(3) NOT NULL COMMENT '确认时间；UTC',
  `superseded_at` DATETIME(3) NULL COMMENT '被新修订替代时间；UTC',
  `current_slot` TINYINT GENERATED ALWAYS AS (CASE WHEN `superseded_at` IS NULL THEN 1 ELSE NULL END) STORED COMMENT '每课堂一条当前评价；生成列，MyBatis-Plus 禁止写入',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_review_revision` (`lesson_id`, `revision`),
  UNIQUE KEY `uk_review_current` (`lesson_id`, `current_slot`),
  UNIQUE KEY `uk_review_course_scope` (`id`, `class_id`, `course_id`),
  CONSTRAINT `fk_review_lesson_scope` FOREIGN KEY (`lesson_id`, `class_id`, `course_id`) REFERENCES `lesson_sessions` (`id`, `class_id`, `course_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_review_user` FOREIGN KEY (`confirmed_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='结课后正式纪律评价及修订';

-- 下一节实际课在教室上课的安排
CREATE TABLE `venue_actions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `source_review_id` BIGINT NOT NULL COMMENT '来源评价，一份评价至多一条安排',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `course_id` BIGINT NOT NULL COMMENT '课程',
  `target_lesson_id` BIGINT NULL COMMENT '当前关联的下一节课堂',
  `required_venue` ENUM('classroom') NOT NULL DEFAULT 'classroom' COMMENT '要求场所类型',
  `status` ENUM('pending','assigned','fulfilled','revoked') NOT NULL DEFAULT 'pending' COMMENT '安排状态',
  `override_reason` TEXT NULL COMMENT '覆盖或撤销原因',
  `fulfilled_at` DATETIME(3) NULL COMMENT '实际执行时间；UTC',
  `target_slot` TINYINT GENERATED ALWAYS AS (CASE WHEN `status` = 'assigned' THEN 1 ELSE NULL END) STORED COMMENT '只限制当前已关联安排，可重分配；生成列，MyBatis-Plus 禁止写入',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_venue_source` (`source_review_id`),
  UNIQUE KEY `uk_venue_active_target` (`target_lesson_id`, `target_slot`),
  KEY `idx_venue_pending` (`class_id`, `course_id`, `status`),
  CONSTRAINT `fk_venue_source_scope` FOREIGN KEY (`source_review_id`, `class_id`, `course_id`) REFERENCES `lesson_reviews` (`id`, `class_id`, `course_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_venue_target_scope` FOREIGN KEY (`target_lesson_id`, `class_id`, `course_id`) REFERENCES `lesson_sessions` (`id`, `class_id`, `course_id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='下一节实际课在教室上课的安排';

-- 教师确认的订正与改进任务
CREATE TABLE `followup_tasks` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `lesson_student_id` BIGINT NOT NULL COMMENT '来源课堂学生',
  `student_id` BIGINT NOT NULL COMMENT '冗余学生，用于后期测评来源一致性',
  `source_answer_id` BIGINT NULL COMMENT '来源口头回答',
  `source_behavior_id` BIGINT NULL COMMENT '来源个人行为事件',
  `type` ENUM('correction','practice','reflection','communication','other') NOT NULL DEFAULT 'correction' COMMENT '任务类型',
  `content` TEXT NOT NULL COMMENT '具体处理内容',
  `workload` JSON NULL COMMENT '有限工作量说明',
  `due_at` DATETIME(3) NULL COMMENT '截止时间；UTC',
  `status` ENUM('pending_confirmation','todo','submitted','completed','cancelled','exempted') NOT NULL DEFAULT 'pending_confirmation' COMMENT '状态；逾期通过时间判断',
  `dedup_key` VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源合并幂等键',
  `version` INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '乐观锁',
  `created_by` BIGINT NOT NULL COMMENT '确认教师',
  `reviewed_by` BIGINT NULL COMMENT '复核教师',
  `reviewed_at` DATETIME(3) NULL COMMENT '复核时间；UTC',
  `review_note` TEXT NULL COMMENT '复核结论',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_dedup` (`dedup_key`),
  KEY `idx_task_due` (`status`, `due_at`),
  KEY `idx_task_student` (`student_id`, `status`),
  CONSTRAINT `fk_task_student_scope` FOREIGN KEY (`lesson_student_id`, `student_id`) REFERENCES `lesson_students` (`id`, `student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_task_answer_scope` FOREIGN KEY (`source_answer_id`, `lesson_student_id`) REFERENCES `answer_records` (`id`, `lesson_student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_task_behavior_scope` FOREIGN KEY (`source_behavior_id`, `lesson_student_id`) REFERENCES `behavior_events` (`id`, `lesson_student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_task_creator` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_task_reviewer` FOREIGN KEY (`reviewed_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教师确认的订正与改进任务';

-- 任务完成、复核、更正与豁免轨迹
CREATE TABLE `followup_task_logs` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `task_id` BIGINT NOT NULL COMMENT '任务',
  `action` ENUM('created','confirmed','submitted','reviewed','reopened','cancelled','exempted','updated') NOT NULL DEFAULT 'created' COMMENT '操作类型',
  `note` TEXT NULL COMMENT '操作说明或完成证据说明',
  `actor_id` BIGINT NOT NULL COMMENT '操作人',
  `occurred_at` DATETIME(3) NOT NULL COMMENT '操作时间；UTC',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  KEY `idx_task_log_time` (`task_id`, `occurred_at`),
  CONSTRAINT `fk_tasklog_task` FOREIGN KEY (`task_id`) REFERENCES `followup_tasks` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_tasklog_actor` FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务完成、复核、更正与豁免轨迹';

-- 审计元数据，禁止保存敏感原文和 token
CREATE TABLE `audit_logs` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `actor_id` BIGINT NULL COMMENT '操作人，系统操作可空',
  `action` VARCHAR(50) NOT NULL COMMENT '操作类型',
  `entity_type` VARCHAR(50) NOT NULL COMMENT '对象类型',
  `entity_id` BIGINT NULL COMMENT '对象 ID，非业务外键',
  `request_id` VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求追踪 ID',
  `safe_metadata` JSON NULL COMMENT '经过白名单过滤的审计信息',
  `occurred_at` DATETIME(3) NOT NULL COMMENT '发生时间；UTC',
  PRIMARY KEY (`id`),
  KEY `idx_audit_entity_time` (`entity_type`, `entity_id`, `occurred_at`),
  KEY `idx_audit_actor_time` (`actor_id`, `occurred_at`),
  CONSTRAINT `fk_audit_actor` FOREIGN KEY (`actor_id`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审计元数据，禁止保存敏感原文和 token';

-- 非秘密业务配置
CREATE TABLE `system_settings` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `setting_key` VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '配置键',
  `value` JSON NOT NULL COMMENT '非秘密配置值',
  `version` INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '乐观锁',
  `updated_by` BIGINT NULL COMMENT '最后修改人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_settings_key` (`setting_key`),
  CONSTRAINT `fk_settings_user` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='非秘密业务配置';

-- Spring Session JDBC 会话；框架管理
CREATE TABLE `SPRING_SESSION` (
  `PRIMARY_ID` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '框架内部主键',
  `SESSION_ID` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '会话 ID',
  `CREATION_TIME` BIGINT NOT NULL COMMENT '创建时间，epoch 毫秒',
  `LAST_ACCESS_TIME` BIGINT NOT NULL COMMENT '最后访问时间，epoch 毫秒',
  `MAX_INACTIVE_INTERVAL` INT NOT NULL COMMENT '空闲超时秒数',
  `EXPIRY_TIME` BIGINT NOT NULL COMMENT '过期时间，epoch 毫秒',
  `PRINCIPAL_NAME` VARCHAR(100) NULL COMMENT '登录身份名',
  PRIMARY KEY (`PRIMARY_ID`),
  UNIQUE KEY `SPRING_SESSION_IX1` (`SESSION_ID`),
  KEY `SPRING_SESSION_IX2` (`EXPIRY_TIME`),
  KEY `SPRING_SESSION_IX3` (`PRINCIPAL_NAME`)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Spring Session JDBC 会话；框架管理';

-- Spring Session JDBC 会话属性；禁止放关怀档案
CREATE TABLE `SPRING_SESSION_ATTRIBUTES` (
  `SESSION_PRIMARY_ID` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '会话内部主键',
  `ATTRIBUTE_NAME` VARCHAR(200) NOT NULL COMMENT '属性名',
  `ATTRIBUTE_BYTES` BLOB NOT NULL COMMENT '框架序列化属性',
  PRIMARY KEY (`SESSION_PRIMARY_ID`, `ATTRIBUTE_NAME`),
  CONSTRAINT `SPRING_SESSION_ATTRIBUTES_FK` FOREIGN KEY (`SESSION_PRIMARY_ID`) REFERENCES `SPRING_SESSION` (`PRIMARY_ID`) ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Spring Session JDBC 会话属性；禁止放关怀档案';

-- These views omit support flags/rules, discipline, lock markers and answer keys.
-- INVOKER prevents privilege elevation; API still must check teacher/class scope.
CREATE SQL SECURITY INVOKER VIEW `v_seating_display` AS
SELECT p.id AS plan_id, p.class_id, p.status AS plan_status,
       a.layout_item_id, i.label AS seat_label, i.device_code,
       i.x, i.y, i.width, i.height, i.rotation, s.name AS student_name
FROM seating_plans p
JOIN seating_assignments a ON a.plan_id = p.id
JOIN layout_items i ON i.id = a.layout_item_id
JOIN students s ON s.id = a.student_id
WHERE p.status = 'published';

CREATE SQL SECURITY INVOKER VIEW `v_lesson_display` AS
SELECT ls.lesson_id, ls.display_name_snapshot AS student_name,
       JSON_UNQUOTE(JSON_EXTRACT(ls.seat_snapshot, '$.seat_label')) AS seat_label,
       JSON_UNQUOTE(JSON_EXTRACT(ls.seat_snapshot, '$.device_code')) AS device_code,
       JSON_EXTRACT(ls.seat_snapshot, '$.x') AS x,
       JSON_EXTRACT(ls.seat_snapshot, '$.y') AS y
FROM lesson_students ls;

-- 机房管理系统 / Java 17 + Spring Boot + MyBatis-Plus
-- MySQL 5.7.8+ only: InnoDB, JSON, STORED generated columns.
-- Execute once in an EMPTY selected schema. Never drops databases/tables or row data.
-- MySQL 5.7 does NOT enforce CHECK; scalar/temporal rules require service validation.
-- Every application connection must use UTC and STRICT_TRANS_TABLES.
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';
SET SESSION sql_mode = 'STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_ZERO_DATE,NO_ZERO_IN_DATE,NO_ENGINE_SUBSTITUTION';

-- 题目稳定身份
CREATE TABLE `questions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `type` ENUM('single_choice','true_false','drag_match','drag_sort','drag_fill') NOT NULL DEFAULT 'single_choice' COMMENT '题型',
  `knowledge_point` VARCHAR(120) NULL COMMENT '知识点',
  `status` ENUM('draft','active','archived') NOT NULL DEFAULT 'draft' COMMENT '状态',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  KEY `idx_question_type_status` (`type`, `status`),
  CONSTRAINT `fk_question_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='题目稳定身份';

-- 不可变题目版本，答案仅用于服务器判分
CREATE TABLE `question_versions` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `question_id` BIGINT NOT NULL COMMENT '题目',
  `version` INT UNSIGNED NOT NULL COMMENT '版本，从 1 开始',
  `public_content` JSON NOT NULL COMMENT '题干、选项或拖拽对象 ID',
  `answer_key` JSON NOT NULL COMMENT '标准答案；严禁直接输出学生接口',
  `grading_rule` JSON NOT NULL COMMENT '判分规则版本',
  `explanation` TEXT NULL COMMENT '解析，按发布策略开放',
  `status` ENUM('draft','published','archived') NOT NULL DEFAULT 'draft' COMMENT '状态',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_question_version` (`question_id`, `version`),
  CONSTRAINT `fk_qv_question` FOREIGN KEY (`question_id`) REFERENCES `questions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_qv_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='不可变题目版本，答案仅用于服务器判分';

-- 发布后冻结的试卷版本
CREATE TABLE `papers` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `title` VARCHAR(160) NOT NULL COMMENT '试卷标题',
  `version` INT UNSIGNED NOT NULL DEFAULT 1 COMMENT '版本',
  `previous_paper_id` BIGINT NULL COMMENT '上一版试卷',
  `status` ENUM('draft','published','archived') NOT NULL DEFAULT 'draft' COMMENT '状态',
  `published_at` DATETIME(3) NULL COMMENT '发布时间；UTC',
  `created_by` BIGINT NOT NULL COMMENT '创建人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  CONSTRAINT `fk_paper_previous` FOREIGN KEY (`previous_paper_id`) REFERENCES `papers` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_paper_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='发布后冻结的试卷版本';

-- 试卷固定题目版本与分值
CREATE TABLE `paper_items` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `paper_id` BIGINT NOT NULL COMMENT '试卷',
  `question_version_id` BIGINT NOT NULL COMMENT '题目版本',
  `sequence` INT UNSIGNED NOT NULL COMMENT '题目顺序，从 1 开始',
  `score` DECIMAL(8,2) UNSIGNED NOT NULL COMMENT '满分，非负',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_paper_sequence` (`paper_id`, `sequence`),
  UNIQUE KEY `uk_paper_item_scope` (`id`, `paper_id`),
  CONSTRAINT `fk_pi_paper` FOREIGN KEY (`paper_id`) REFERENCES `papers` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_pi_question` FOREIGN KEY (`question_version_id`) REFERENCES `question_versions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='试卷固定题目版本与分值';

-- 班级练习或考试发布
CREATE TABLE `assessments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `paper_id` BIGINT NOT NULL COMMENT '冻结试卷',
  `class_id` BIGINT NOT NULL COMMENT '班级',
  `course_id` BIGINT NOT NULL COMMENT '课程',
  `lesson_id` BIGINT NULL COMMENT '关联课堂',
  `mode` ENUM('practice','exam') NOT NULL DEFAULT 'practice' COMMENT '模式',
  `opens_at` DATETIME(3) NULL COMMENT '开放时间；UTC',
  `closes_at` DATETIME(3) NULL COMMENT '关闭时间；UTC',
  `duration_minutes` SMALLINT UNSIGNED NULL COMMENT '单次时限，可空',
  `attempt_limit` SMALLINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '允许次数，必须大于零',
  `release_policy` JSON NOT NULL COMMENT '答案、解析、成绩发布时间策略',
  `status` ENUM('draft','published','closed','archived') NOT NULL DEFAULT 'draft' COMMENT '发布状态',
  `created_by` BIGINT NOT NULL COMMENT '发布人',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_assessment_paper_scope` (`id`, `paper_id`),
  KEY `idx_assessment_class_status` (`class_id`, `status`),
  CONSTRAINT `fk_assess_paper` FOREIGN KEY (`paper_id`) REFERENCES `papers` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_assess_class` FOREIGN KEY (`class_id`) REFERENCES `classes` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_assess_course` FOREIGN KEY (`course_id`) REFERENCES `courses` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_assess_lesson_scope` FOREIGN KEY (`lesson_id`, `class_id`, `course_id`) REFERENCES `lesson_sessions` (`id`, `class_id`, `course_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_assess_user` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='班级练习或考试发布';

-- 测评发布时冻结的参加范围
CREATE TABLE `assessment_participants` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `assessment_id` BIGINT NOT NULL COMMENT '测评',
  `student_id` BIGINT NOT NULL COMMENT '学生',
  `display_name_snapshot` VARCHAR(80) NOT NULL COMMENT '发布时姓名',
  `status` ENUM('eligible','exempted','revoked') NOT NULL DEFAULT 'eligible' COMMENT '参与状态',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_assessment_student` (`assessment_id`, `student_id`),
  UNIQUE KEY `uk_participant_scope` (`id`, `assessment_id`, `student_id`),
  CONSTRAINT `fk_participant_assessment` FOREIGN KEY (`assessment_id`) REFERENCES `assessments` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_participant_student` FOREIGN KEY (`student_id`) REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='测评发布时冻结的参加范围';

-- 测评答卷及服务端截止时间
CREATE TABLE `attempts` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `participant_id` BIGINT NOT NULL COMMENT '参与人',
  `assessment_id` BIGINT NOT NULL COMMENT '冗余测评范围',
  `paper_id` BIGINT NOT NULL COMMENT '冗余试卷范围',
  `student_id` BIGINT NOT NULL COMMENT '冗余学生范围',
  `attempt_no` SMALLINT UNSIGNED NOT NULL COMMENT '第几次作答，从 1 开始',
  `started_at` DATETIME(3) NOT NULL COMMENT '开始时间；UTC',
  `deadline_at` DATETIME(3) NULL COMMENT '服务端截止时间；UTC',
  `submitted_at` DATETIME(3) NULL COMMENT '交卷时间；UTC',
  `status` ENUM('in_progress','submitted','graded','voided') NOT NULL DEFAULT 'in_progress' COMMENT '状态',
  `total_score` DECIMAL(8,2) UNSIGNED NULL COMMENT '总分',
  `submission_key` VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '交卷幂等键',
  `version` INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '乐观锁',
  `active_slot` TINYINT GENERATED ALWAYS AS (CASE WHEN `status` = 'in_progress' THEN 1 ELSE NULL END) STORED COMMENT '每人每测评一张进行中答卷；生成列，MyBatis-Plus 禁止写入',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_attempt_no` (`participant_id`, `attempt_no`),
  UNIQUE KEY `uk_attempt_active` (`participant_id`, `active_slot`),
  UNIQUE KEY `uk_attempt_submission` (`submission_key`),
  UNIQUE KEY `uk_attempt_paper_scope` (`id`, `paper_id`),
  UNIQUE KEY `uk_attempt_student_scope` (`id`, `student_id`),
  CONSTRAINT `fk_attempt_participant_scope` FOREIGN KEY (`participant_id`, `assessment_id`, `student_id`) REFERENCES `assessment_participants` (`id`, `assessment_id`, `student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_attempt_assessment_paper` FOREIGN KEY (`assessment_id`, `paper_id`) REFERENCES `assessments` (`id`, `paper_id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='测评答卷及服务端截止时间';

-- 每题作答、保存版本和判分结果
CREATE TABLE `attempt_answers` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键，Java Long',
  `attempt_id` BIGINT NOT NULL COMMENT '答卷',
  `paper_id` BIGINT NOT NULL COMMENT '冗余试卷范围',
  `paper_item_id` BIGINT NOT NULL COMMENT '试卷题目',
  `student_id` BIGINT NOT NULL COMMENT '冗余学生范围',
  `response` JSON NOT NULL COMMENT '选项 ID、判断布尔值、拖拽稳定 ID 映射',
  `save_version` INT UNSIGNED NOT NULL DEFAULT 1 COMMENT '递增保存版本，防旧数据覆盖',
  `is_correct` TINYINT UNSIGNED NULL COMMENT '正确与否 0/1；未判分为空，部分得分由 score 表达',
  `score` DECIMAL(8,2) UNSIGNED NULL COMMENT '实得分',
  `graded_at` DATETIME(3) NULL COMMENT '判分时间；UTC',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间；连接时区必须 UTC',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间；UTC',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_attempt_item` (`attempt_id`, `paper_item_id`),
  UNIQUE KEY `uk_attempt_answer_student` (`id`, `student_id`),
  CONSTRAINT `fk_aa_attempt_paper` FOREIGN KEY (`attempt_id`, `paper_id`) REFERENCES `attempts` (`id`, `paper_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_aa_attempt_student` FOREIGN KEY (`attempt_id`, `student_id`) REFERENCES `attempts` (`id`, `student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `fk_aa_item_paper` FOREIGN KEY (`paper_item_id`, `paper_id`) REFERENCES `paper_items` (`id`, `paper_id`) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='每题作答、保存版本和判分结果';


-- 机房管理系统 / Java 17 + Spring Boot + MyBatis-Plus
-- MySQL 5.7.8+ only: InnoDB, JSON, STORED generated columns.
-- Execute once in an EMPTY selected schema. Never drops databases/tables or row data.
-- MySQL 5.7 does NOT enforce CHECK; scalar/temporal rules require service validation.
-- Every application connection must use UTC and STRICT_TRANS_TABLES.
SET NAMES utf8mb4;
SET SESSION time_zone = '+00:00';
SET SESSION sql_mode = 'STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_ZERO_DATE,NO_ZERO_IN_DATE,NO_ENGINE_SUBSTITUTION';

-- Optional second-phase links (executed after V2).
ALTER TABLE `answer_records`
  ADD CONSTRAINT `fk_answer_question_version` FOREIGN KEY (`question_version_id`)
  REFERENCES `question_versions` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- A follow-up may originate from an assessment with no classroom lesson.
ALTER TABLE `followup_tasks`
  DROP FOREIGN KEY `fk_task_student_scope`,
  DROP FOREIGN KEY `fk_task_answer_scope`,
  DROP FOREIGN KEY `fk_task_behavior_scope`;

ALTER TABLE `followup_tasks`
  MODIFY COLUMN `lesson_student_id` BIGINT NULL COMMENT '课堂学生；独立测评任务可空',
  ADD COLUMN `source_attempt_answer_id` BIGINT NULL COMMENT '来源正式测评作答' AFTER `source_behavior_id`,
  ADD KEY `idx_task_exam_source` (`source_attempt_answer_id`, `student_id`),
  ADD CONSTRAINT `fk_task_student_scope` FOREIGN KEY (`lesson_student_id`, `student_id`)
  REFERENCES `lesson_students` (`id`, `student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT `fk_task_answer_scope` FOREIGN KEY (`source_answer_id`, `lesson_student_id`)
  REFERENCES `answer_records` (`id`, `lesson_student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT `fk_task_behavior_scope` FOREIGN KEY (`source_behavior_id`, `lesson_student_id`)
  REFERENCES `behavior_events` (`id`, `lesson_student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT `fk_task_exam_student` FOREIGN KEY (`source_attempt_answer_id`, `student_id`)
  REFERENCES `attempt_answers` (`id`, `student_id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  ADD CONSTRAINT `fk_task_student` FOREIGN KEY (`student_id`)
  REFERENCES `students` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT;
-- Service MUST enforce: classroom source requires lesson_student_id;
-- exam source requires source_attempt_answer_id and excludes source_answer_id/source_behavior_id.
