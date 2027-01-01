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
-- 覆盖索引升级（审查 P2-8）：单列索引被 (列, school_id) 覆盖索引取代，旧库删除冗余单列索引与 (mldm) 索引，
-- 避免优化器选中需回表的旧索引（MySQL 存量库同理需手工 DROP INDEX 旧索引名，见 README 迁移说明）
DROP INDEX IF EXISTS idx_enrollment_major;
DROP INDEX IF EXISTS idx_enrollment_mldm;
DROP INDEX IF EXISTS idx_enrollment_major_name;
DROP INDEX IF EXISTS idx_enrollment_initial_exam;
-- [/H2-ONLY]

-- 学科评估字段为「学科代码:档位」结构，多学科分号分隔（如 0812:A+；纯档位历史值由 migrations/V002 白名单补前缀），
-- 历史数据校正一律走 migrations/ 版本化迁移，schema.sql 只保留 DDL 与幂等补列，不写业务 UPDATE（审查 P4-3）。
CREATE TABLE IF NOT EXISTS sys_meta (
    meta_key   VARCHAR(64) PRIMARY KEY,
    meta_value VARCHAR(500),
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sys_migration (
    version     VARCHAR(64) PRIMARY KEY,
    description VARCHAR(200),
    applied_at  DATETIME DEFAULT CURRENT_TIMESTAMP
);

-- 目录版本号（推荐缓存 / 专业字典快照共用）：管理端写入、导入、录取数据变更时显式自增，见 CatalogVersionService
CREATE TABLE IF NOT EXISTS catalog_version (
    id      INT PRIMARY KEY,
    version BIGINT NOT NULL
);

-- 学科评估通用化：历史纯档位值（如 A+）补学科前缀 0812:（第四轮评估计算机科学与技术），已成为 0812:X/多学科格式的行跳过
-- 存量库数据校正已收编到 migrations/V002；新建空库的纯档位种子同样由迁移补齐（见 MigrationRunner）。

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
-- 院校名称索引（2027-01-01 MySQL 8 全量实测）：列表分页统一 ORDER BY name ASC, id ASC LIMIT n，
-- 无该索引时 MySQL 需对 school_info 全表 filesort（14 万行目录下 18ms）；InnoDB 二级索引隐含主键，
-- 索引顺序即 (name, id)，按序扫描并在 EXISTS 半连接上提前终止（同页 0.5ms）。
CREATE INDEX IF NOT EXISTS idx_school_name ON school_info (name);
-- 覆盖索引（审查 P2-8，14 万行多年度压测暴露）：
--   列表筛选 / 推荐召回都按「索引列等值或前缀 + 只取 school_id / 主键」访问；
--   单列索引 (major_code) / (major_name) / (initial_exam) 会为每条命中回表取 school_id，
--   改为 (列, school_id) 覆盖索引后 DISTINCT school_id 免回表（14 万行下 122ms → 5~7ms）。
CREATE INDEX IF NOT EXISTS idx_enrollment_major_code_school ON major_enrollment (major_code, school_id);
-- 门类+院校覆盖索引：列表按门类筛选只取 DISTINCT school_id 时免回表（12 万行回表 ~560ms → 索引扫描 ~78ms）
CREATE INDEX IF NOT EXISTS idx_enrollment_mldm_school ON major_enrollment (mldm, school_id);
-- 门类+学习方式+院校覆盖索引：组合筛选「门类 08 + 非全日制」索引扫描免回表（14 万行 505ms → 25ms）
CREATE INDEX IF NOT EXISTS idx_enrollment_mldm_xxfs_school ON major_enrollment (mldm, xxfs, school_id);
-- 专业名称覆盖索引：支撑「专业名称模糊搜索」改写（先在应用侧专业名称字典过滤，再 IN 回表），避免全表扫描
CREATE INDEX IF NOT EXISTS idx_enrollment_major_name_school ON major_enrollment (major_name, school_id);
-- 学习方式覆盖索引（审查 P1-5 / 方案一-1 要求）：列表按学习方式筛选时 DISTINCT school_id 免回表
CREATE INDEX IF NOT EXISTS idx_enrollment_xxfs_school ON major_enrollment (xxfs, school_id);
-- 初试科目覆盖索引：筛选「初试科目包含 408」先经字典过滤出命中科目文本，再 IN 回表（见 MajorDictService.matchExamNames）
CREATE INDEX IF NOT EXISTS idx_enrollment_initial_exam_school ON major_enrollment (initial_exam, school_id);
-- 列表页「每校展示行 + 命中专业数」覆盖索引（2027-01-01 MySQL 8 全量实测）：
--   pickForSchools 逐校按 (school_id, mldm) 过滤、按 year/major_code 取 Top-1，并按校 COUNT(DISTINCT major_code)；
--   (school_id, mldm, major_code, year) 覆盖两个子查询的过滤与取数列（InnoDB 二级索引隐含主键 id），免回表。
CREATE INDEX IF NOT EXISTS idx_enrollment_school_mldm_major ON major_enrollment (school_id, mldm, major_code, year);
-- 「专业代码前缀 + 年度」预筛覆盖索引（2027-01-01 MySQL 8 全量实测）：
--   selectSchoolIdsByEnrollment 的 majorCode LIKE 'xxxx%' AND year=? 预筛原先走 (major_code, school_id) 需回表取 year 过滤
--   （14 万行下扫 7,675 行、30.7ms）；年度等值在前 + 专业代码前缀范围 + school_id 覆盖，只扫当年命中行（3,318 行）免回表 → 2.8ms。
--   列顺序不按 majorCode 在前：前缀 LIKE 是范围条件，若 majorCode 在前则年度无法收窄扫描范围（实测 8.9ms，仍扫全部年度 7,675 行）。
--   仅 majorCode 无年度的查询继续走 (major_code, school_id)（6.7ms）；仅年度走 idx_enrollment_school_year 覆盖跳跃扫描。
CREATE INDEX IF NOT EXISTS idx_enrollment_year_major_code_school ON major_enrollment (year, major_code, school_id);
CREATE INDEX IF NOT EXISTS idx_admission_enrollment ON admission_data (enrollment_id);
CREATE INDEX IF NOT EXISTS idx_behavior_user_type ON user_behavior (user_id, behavior_type);
CREATE INDEX IF NOT EXISTS idx_behavior_school ON user_behavior (school_id);
CREATE INDEX IF NOT EXISTS idx_behavior_type_time ON user_behavior (behavior_type, create_time);
-- 用户行为唯一约束（2027-01-01）：同一 (user_id, school_id, behavior_type) 只允许一行。
--   收藏 toggle 原子化（BehaviorService.toggleFavorite：先按唯一键删除，删不到再插入，并发撞唯一键视为已收藏），
--   根治旧实现 select-then-insert 在并发双点同一院校时产生重复收藏行的问题；
--   浏览/对比改为 upsert 单行（record：存在则刷新 create_time），history 本就按院校去重展示最近一次，对外语义不变。
-- 存量库升级前幂等去重（保留每组最新一条：create_time 最大，并列取 id 最大；空库/无重复时不影响数据）。
DELETE FROM user_behavior WHERE id IN (
    SELECT id FROM (
        SELECT id, ROW_NUMBER() OVER (PARTITION BY user_id, school_id, behavior_type
                                      ORDER BY create_time DESC, id DESC) AS rn
        FROM user_behavior
    ) t WHERE t.rn > 1
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_behavior_user_school_type ON user_behavior (user_id, school_id, behavior_type);
CREATE INDEX IF NOT EXISTS idx_record_user_time ON recommend_record (user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_log_time ON sys_operation_log (create_time);
