-- 考研信息管理与院校智能推荐平台 - 表结构（幂等建表）
CREATE TABLE IF NOT EXISTS sys_user (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    username    VARCHAR(50)  NOT NULL UNIQUE,
    password    VARCHAR(100) NOT NULL,
    nickname    VARCHAR(50),
    role        VARCHAR(20)  NOT NULL DEFAULT 'USER',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS school_info (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(100) NOT NULL,
    province    VARCHAR(30)  NOT NULL,
    city        VARCHAR(30),
    level       VARCHAR(30)  NOT NULL,
    discipline_eval VARCHAR(8),
    official_site VARCHAR(200),
    admission_site VARCHAR(200),
    type        VARCHAR(30),
    description VARCHAR(500),
    data_source VARCHAR(100) DEFAULT '研招网公开数据（示例口径）'
);

CREATE TABLE IF NOT EXISTS major_enrollment (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    year  INT NOT NULL,
    school_id    BIGINT NOT NULL,
    major_code   VARCHAR(20) NOT NULL,
    major_name   VARCHAR(60) NOT NULL,
    initial_exam VARCHAR(100) NOT NULL,
    retest_exam  VARCHAR(100),
    retest_note  VARCHAR(200),
    plan_num     INT,
    tuition      INT,
    data_source  VARCHAR(100) DEFAULT '研招网公开数据（示例口径）',
    UNIQUE KEY uk_enrollment (year, school_id, major_code)
);

CREATE TABLE IF NOT EXISTS admission_data (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    enrollment_id BIGINT NOT NULL,
    year     INT NOT NULL,
    score_line    INT,
    politics_line INT,
    english_line  INT,
    major_line    INT,
    apply_num     INT,
    actual_num    INT,
    UNIQUE KEY uk_admission (enrollment_id, year)
);

CREATE TABLE IF NOT EXISTS user_intent (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id         BIGINT NOT NULL UNIQUE,
    major_code      VARCHAR(20),
    major_name      VARCHAR(60),
    undergrad_school VARCHAR(100),
    predict_score   INT,
    target_region   VARCHAR(30),
    prefer_level    VARCHAR(30),
    expect_exam     VARCHAR(100),
    create_time     DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS user_behavior (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id       BIGINT NOT NULL,
    school_id     BIGINT NOT NULL,
    behavior_type INT NOT NULL,
    create_time   DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS recommend_record (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT NOT NULL,
    school_id   BIGINT NOT NULL,
    score       DOUBLE,
    reasons     VARCHAR(1000),
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS news_info (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    title        VARCHAR(200) NOT NULL,
    category     VARCHAR(30),
    source       VARCHAR(60),
    content      TEXT,
    publish_time DATETIME
);

CREATE TABLE IF NOT EXISTS sys_dict (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    dict_type  VARCHAR(30) NOT NULL,
    dict_label VARCHAR(60) NOT NULL,
    dict_value VARCHAR(60) NOT NULL,
    sort       INT DEFAULT 0
);

CREATE TABLE IF NOT EXISTS sys_operation_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    username    VARCHAR(50),
    module      VARCHAR(30),
    operation   VARCHAR(30),
    detail      VARCHAR(500),
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP
);

-- 索引（高频查询路径；H2 支持 IF NOT EXISTS，MySQL 脚本由生成器转换为幂等写法）
CREATE INDEX IF NOT EXISTS idx_enrollment_school ON major_enrollment (school_id);
CREATE INDEX IF NOT EXISTS idx_enrollment_major ON major_enrollment (major_code);
CREATE INDEX IF NOT EXISTS idx_admission_enrollment ON admission_data (enrollment_id);
CREATE INDEX IF NOT EXISTS idx_behavior_user_type ON user_behavior (user_id, behavior_type);
CREATE INDEX IF NOT EXISTS idx_behavior_school ON user_behavior (school_id);
CREATE INDEX IF NOT EXISTS idx_record_user_time ON recommend_record (user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_log_time ON sys_operation_log (create_time);
