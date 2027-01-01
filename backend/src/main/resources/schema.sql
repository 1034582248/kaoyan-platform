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
    -- 学科评估「学科代码:档位」结构，多学科分号分隔（如 0812:A+；兼容历史纯档位值）
    discipline_eval VARCHAR(200),
    official_site VARCHAR(200),
    admission_site VARCHAR(200),
    type        VARCHAR(30),
    description VARCHAR(500),
    data_source VARCHAR(100) DEFAULT '研招网公开数据'
);

-- 全量化改造阶段一：扩为全门类专业目录（D1=A 专业行粒度）
-- dwzymc 培养单位：研招网目录同一专业代码可分属多学院，纳入唯一键
-- xxfs 学习方式：全日制/非全日制，研招网目录分行列出，纳入唯一键
CREATE TABLE IF NOT EXISTS major_enrollment (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    year  INT NOT NULL,
    school_id    BIGINT NOT NULL,
    major_code   VARCHAR(20) NOT NULL,
    major_name   VARCHAR(60) NOT NULL,
    initial_exam VARCHAR(100) NOT NULL,
    retest_exam  VARCHAR(100),
    retest_note  VARCHAR(500),
    plan_num     INT,
    tuition      INT,
    dwzymc       VARCHAR(60) NOT NULL DEFAULT '',
    xxfs         VARCHAR(10)  NOT NULL DEFAULT '全日制',
    mldm         VARCHAR(4),
    mlmc         VARCHAR(30),
    yjxkdm       VARCHAR(6),
    yjxkmc       VARCHAR(50),
    data_source  VARCHAR(100) DEFAULT '研招网公开数据',
    UNIQUE KEY uk_enrollment (year, school_id, major_code, dwzymc, xxfs)
);

-- [H2-ONLY] 存量文件库自迁移（SeedDataInitializer 每次启动幂等执行；MySQL 空库由 init-mysql.sql 重建，无需此段）
ALTER TABLE major_enrollment ADD COLUMN IF NOT EXISTS dwzymc VARCHAR(60) NOT NULL DEFAULT '';
ALTER TABLE major_enrollment ADD COLUMN IF NOT EXISTS xxfs VARCHAR(10) NOT NULL DEFAULT '全日制';
ALTER TABLE major_enrollment ADD COLUMN IF NOT EXISTS mldm VARCHAR(4);
ALTER TABLE major_enrollment ADD COLUMN IF NOT EXISTS mlmc VARCHAR(30);
ALTER TABLE major_enrollment ADD COLUMN IF NOT EXISTS yjxkdm VARCHAR(6);
ALTER TABLE major_enrollment ADD COLUMN IF NOT EXISTS yjxkmc VARCHAR(50);
ALTER TABLE major_enrollment ALTER COLUMN retest_note SET DATA TYPE VARCHAR(500);
ALTER TABLE major_enrollment DROP CONSTRAINT IF EXISTS uk_enrollment;
ALTER TABLE major_enrollment ADD CONSTRAINT IF NOT EXISTS uk_enrollment UNIQUE (year, school_id, major_code, dwzymc, xxfs);
-- 阶段三：学科评估字段通用化——加宽列并补 0812: 学科前缀（幂等，见下方通用 UPDATE）
ALTER TABLE school_info ALTER COLUMN discipline_eval SET DATA TYPE VARCHAR(200);
-- [/H2-ONLY]

-- 学科评估通用化：历史纯档位值（如 A+）补学科前缀 0812:（第四轮评估计算机科学与技术），已成为 0812:X/多学科格式的行跳过
UPDATE school_info SET discipline_eval = CONCAT('0812:', discipline_eval)
WHERE discipline_eval IS NOT NULL AND discipline_eval <> '' AND discipline_eval NOT LIKE '%:%';

-- 门类回填：按专业代码前缀映射（幂等，仅补 NULL；存量计算机类行与历史补录行适用）
UPDATE major_enrollment SET mldm='08', mlmc='工学' WHERE mldm IS NULL AND major_code LIKE '08%';
UPDATE major_enrollment SET mldm='01', mlmc='哲学' WHERE mldm IS NULL AND major_code LIKE '01%';
UPDATE major_enrollment SET mldm='03', mlmc='法学' WHERE mldm IS NULL AND major_code LIKE '03%';
UPDATE major_enrollment SET mldm='04', mlmc='教育学' WHERE mldm IS NULL AND major_code LIKE '04%';
UPDATE major_enrollment SET mldm='05', mlmc='文学' WHERE mldm IS NULL AND major_code LIKE '05%';
UPDATE major_enrollment SET mldm='07', mlmc='理学' WHERE mldm IS NULL AND major_code LIKE '07%';
UPDATE major_enrollment SET mldm='10', mlmc='医学' WHERE mldm IS NULL AND major_code LIKE '10%';
UPDATE major_enrollment SET mldm='12', mlmc='管理学' WHERE mldm IS NULL AND major_code LIKE '12%';
UPDATE major_enrollment SET mldm='13', mlmc='艺术学' WHERE mldm IS NULL AND major_code LIKE '13%';
UPDATE major_enrollment SET mldm='14', mlmc='交叉学科' WHERE mldm IS NULL AND major_code LIKE '14%';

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
CREATE INDEX IF NOT EXISTS idx_enrollment_school_year ON major_enrollment (school_id, year);
CREATE INDEX IF NOT EXISTS idx_enrollment_major ON major_enrollment (major_code);
CREATE INDEX IF NOT EXISTS idx_enrollment_mldm ON major_enrollment (mldm);
-- 门类+院校覆盖索引：列表按门类筛选只取 DISTINCT school_id 时免回表（12 万行回表 ~560ms → 索引扫描 ~78ms）
CREATE INDEX IF NOT EXISTS idx_enrollment_mldm_school ON major_enrollment (mldm, school_id);
-- 专业名称索引：支撑「专业名称模糊搜索」改写（先对去重专业名 LIKE 过滤，再 IN 回表），避免全表扫描
CREATE INDEX IF NOT EXISTS idx_enrollment_major_name ON major_enrollment (major_name);
CREATE INDEX IF NOT EXISTS idx_admission_enrollment ON admission_data (enrollment_id);
CREATE INDEX IF NOT EXISTS idx_behavior_user_type ON user_behavior (user_id, behavior_type);
CREATE INDEX IF NOT EXISTS idx_behavior_school ON user_behavior (school_id);
CREATE INDEX IF NOT EXISTS idx_behavior_type_time ON user_behavior (behavior_type, create_time);
CREATE INDEX IF NOT EXISTS idx_record_user_time ON recommend_record (user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_log_time ON sys_operation_log (create_time);
