# 考研信息管理与院校智能推荐平台

基于 Spring Boot 3 + Vue 3 的考研信息管理与院校智能推荐系统。覆盖考研信息的录入、查询、修改、删除与 Excel 批量导入导出，院校信息展示与筛选，用户报考意向/成绩输入，院校智能推荐（含可解释的推荐依据）、推荐历史、收藏、院校对比、资讯、用户与日志管理，并内置推荐算法离线评测与消融实验。

## 功能清单

| 模块 | 说明 |
| --- | --- |
| 用户认证 | 注册（密码复杂度校验）/ 登录（失败锁定）/ JWT 访问令牌 + 刷新令牌 / 修改密码与昵称 / USER·ADMIN 角色 |
| 考研信息管理（管理端） | 招生专业信息录入、查询、修改、删除；历年录取数据录入（**弹窗先回显已有年度数据，覆盖前二次确认**）；**Excel 模板下载、批量导入（非法行与重复行不阻断整批、上限 20MB）、导出**；唯一口径校验；全程操作日志 |
| 院校管理（管理端） | 院校新增 / 修改 / 删除（存在招生记录时禁止删除）、数据来源标注 |
| 资讯管理（管理端） | 资讯新增 / 修改 / 删除、按分类与标题检索 |
| 用户管理（管理端） | 用户列表、角色调整、重置密码（响应不含密码字段） |
| 推荐评测（管理端） | 留一法离线评测（Precision@K、Recall@K、NDCG@K、覆盖率、多样性）+ 四组消融实验 |
| 院校展示与筛选 | 关键词、地区、层次、专业、初试科目（408 统考/自命题）、年度组合筛选；**分页与过滤全部在 SQL 侧完成**；详情含历年分数线、报录比与 ECharts 趋势图 |
| 报考意向 | 目标专业、本科院校、预估初试成绩（0-500 校验）、目标地区、期望层次、期望初试科目 |
| 院校智能推荐 | 召回（内容过滤）→ 排序（AHP-熵权法组合赋权 + TOPSIS）→ 融合（ItemCF，β=0.2，冷启动退化为纯内容过滤）→ **六类可解释推荐依据**；结果缓存、1.5s 超时降级热门榜单、推荐记录按用户保留最近 200 条 |
| 推荐历史 | 个人中心可查看历史推荐及当时的推荐依据 |
| 收藏与浏览历史 | 收藏 toggle；浏览记录 30 分钟内去重限频；收藏状态批量查询（无 N+1） |
| 院校对比 | 2-4 所院校关键指标对比表 |
| 考研资讯 | 分类浏览、详情 |
| 操作日志 | 管理端数据变更留痕，管理员分页查询 |

## 技术栈

- **后端**：Java 17 · Spring Boot 3.5 · MyBatis-Plus · Spring Security + JWT（访问/刷新双令牌）· springdoc-openapi · Apache POI · H2（默认，零配置）/ MySQL 8（profile 切换）
- **前端**：Vue 3 · Vite · Element Plus · ECharts · Pinia · Vue Router · Axios（401 自动刷新令牌并重放请求）
- **算法**：内容过滤 + AHP（几何平均法 + CR 一致性检验）+ 熵权法 + TOPSIS + ItemCF，参数全部配置化
- **工程**：JUnit 5 + AssertJ 单元/集成测试 · Docker 多阶段构建 · docker-compose（MySQL + 后端 + Nginx）

> 说明：为保证单机开箱即用，默认使用 H2 本地文件数据库、推荐算法内置于 Spring Boot 应用中；`application-mysql.yml` 提供 MySQL 8 切换配置。考核文档中规划的 Redis 缓存、Elasticsearch 检索、FastAPI 独立推荐服务属于生产部署形态，接口与算法口径已保留（`RecommendService` 可平移为独立微服务）。

## 快速启动

### 1. 后端（端口 8080）

```bash
cd backend
# 必须先提供 JWT 密钥（无默认值；未配置或不足 32 字节时启动直接失败）
export KAOYAN_JWT_SECRET="$(openssl rand -base64 48)"
mvn spring-boot:run
# 或打包运行：
mvn package
java -jar target/kaoyan-platform-1.0.0.jar
```

- 默认使用 H2 本地文件库（`./data/kaoyan.mv.db`），首次启动自动建表、导入种子数据并创建演示账号，重启不丢数据。
- **种子数据只在"空库首次启动"时导入一次**（`SeedDataInitializer`）；之后重启一律跳过，管理员在管理端对院校/招生/录取数据做的修改不会被回滚。
- H2 控制台：默认关闭。需要本地调试时设置 `KAOYAN_H2_CONSOLE=true` 再启动，然后访问 http://localhost:8080/h2-console （控制台以 sa/空密码登录即可读写整库，切勿在生产开启）。
- 接口文档：http://localhost:8080/swagger-ui.html

**初始账号**（首次启动、用户表为空时创建；密码不再硬编码）：

| 账号 | 角色 | 密码来源 |
| --- | --- | --- |
| admin | 管理员 | 环境变量 `KAOYAN_ADMIN_PASSWORD`（需 8-30 位且含字母+数字）；未配置时随机生成，**只在启动日志打印一次** |
| demo | 普通用户 | 环境变量 `KAOYAN_DEMO_PASSWORD`；未配置时随机生成，可用管理员在"用户管理"中重置 |
| stu1 ~ stu5 | 普通用户 | 同上（示例用户，提供收藏共现数据，让协同过滤与离线评测有真实行为） |

> 启动日志中会看到类似 `初始账号已创建。以下随机密码仅在本次启动日志中打印一次，请登录后立即修改`，请及时保存并修改。

### 2. 前端（端口 5173）

```bash
cd frontend
npm install
npm run dev
```

浏览器访问 http://localhost:5173 （开发代理已指向 8080 后端）。

### 3. 使用 MySQL（可选，已在 MySQL 8.0.37 实机验证）

#### 3.1 准备数据库与账号（root 仅做建库/导入/迁移，应用使用最小权限账号）

```bash
# 1) 建库、建表、导入种子与迁移（可重复执行；由 schema.sql + seed-base.sql + seed-biz.sql + migrations/V*.sql 生成）
mysql -uroot -p < db/init-mysql.sql
# 2) 应用账号：仅 kaoyan.* 的 DML（无 DDL、无 mysql 库访问）；口令请按环境替换
mysql -uroot -p -e "CREATE USER IF NOT EXISTS 'kaoyan'@'localhost' IDENTIFIED BY 'Kaoyan@2027'; \
  GRANT SELECT, INSERT, UPDATE, DELETE ON kaoyan.* TO 'kaoyan'@'localhost'; FLUSH PRIVILEGES;"
```

| 项 | 值 |
|---|---|
| 数据库 | `kaoyan`（字符集 `utf8mb4` / 排序规则 `utf8mb4_unicode_ci`，13 张表） |
| 连接参数 | `jdbc:mysql://localhost:3306/kaoyan?useUnicode=true&characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false`（见 `application-mysql.yml`，可用 `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` 覆盖） |
| 应用账号 | `kaoyan`@`localhost`（`caching_sha2_password`），权限 `SELECT, INSERT, UPDATE, DELETE ON kaoyan.*` |
| 维护账号 | `root`@`localhost`（仅初始化/DDL/迁移使用，不写入应用配置） |

> 注意：JDBC 的 `characterEncoding` 必须写 Java 字符集名 `UTF-8`（`mysql-connector-j 9.x` 不认 `utf8mb4`，会报 `Unsupported character encoding 'utf8mb4'`）；服务端字符集为 utf8mb4，排序规则通过 `connectionCollation=utf8mb4_unicode_ci` 与库对齐。

#### 3.2 启动（mysql profile）

```bash
# 初始账号密码（sys_user 为空时创建 admin / demo / stu1~stu5；8~30 位且同时含字母与数字；留空则随机生成并只在启动日志打印一次）
export SPRING_PROFILES_ACTIVE=mysql
export KAOYAN_JWT_SECRET="$(openssl rand -base64 48)"
export KAOYAN_ADMIN_PASSWORD="Admin@2027"
export KAOYAN_DEMO_PASSWORD="Demo@2027"
mvn spring-boot:run -Dspring-boot.run.profiles=mysql
# 或打包运行：java -Xmx512m -jar backend/target/kaoyan-platform-1.0.0.jar --spring.profiles.active=mysql
```

`mysql` profile 关闭了 H2 语法的自动建表/种子/迁移（`kaoyan.seed.auto=false`、`spring.sql.init.mode=never`），表结构与数据全部由 `db/init-mysql.sql` 负责；重启不会覆盖管理端修改。

#### 3.3 维护

- 表结构或种子/迁移脚本变更后：`python db/gen-mysql.py` 重新生成 `db/init-mysql.sql`，再重放即可（DDL 幂等、种子 `INSERT IGNORE`、迁移幂等）。
- **已有 MySQL 数据卷升级**：`docker-entrypoint-initdb.d` 仅在数据卷首次创建时执行，旧卷需手工重放 `db/init-mysql.sql`；若库中已存在旧的 4 个单列索引，请先执行
  `ALTER TABLE major_enrollment DROP INDEX idx_enrollment_major, DROP INDEX idx_enrollment_mldm, DROP INDEX idx_enrollment_major_name, DROP INDEX idx_enrollment_initial_exam;`
  再重放脚本建立新的覆盖索引。重放脚本同时会自动创建「专业代码+年度」预筛覆盖索引 `idx_enrollment_year_major_code_school(year, major_code, school_id)` 与行为唯一索引 `uk_behavior_user_school_type(user_id, school_id, behavior_type)`（建唯一索引前自动按该键幂等去重、保留最新一条，无需手工清理）。
- 本地独立 MySQL 8 实例（验证用）：工作区 `E:/WorkBuddyData/2026-12-29-20-42-19/mysql-new`（MySQL 8.0.37，端口 3306，仅监听 127.0.0.1，独立 `data/` 与 `my.ini`），用 `start-mysql.cmd` / `status-mysql.cmd` / `stop-mysql.cmd` 启停；与仓库旧 `MySQL80` 服务无关。实测结论见工作区《MySQL配置与测试报告-2027-01-01.md》。

### 3.4 H2 启动期数据初始化（默认运行方式）

- `schema.sql`：幂等 DDL（建表 / 补列 / 覆盖索引 / 行为唯一约束，建唯一索引前按业务键幂等去重保留最新一条），每次启动执行，不含业务 UPDATE；
- `seed-base.sql`：基础种子（`sys_dict` 字典等），按文件头 `seed-version` 版本化重放；
- `seed-biz.sql`：业务种子（院校 / 招生 / 录取 / 资讯），仅业务表全空且 `sys_meta.seed.biz.initialized` 未置位时导入一次，之后重启不会覆盖管理端修改；
- `migrations/V*.sql`：版本化数据迁移（`V001` 门类回填、`V002` 学科评估 0812: 前缀白名单），一次性执行并记录 `sys_migration`；
- 全量招生目录导入请使用 `db/load-enrollments.py`（输入 JSON/CSV → 生成幂等 SQL，五元组 `year+school+majorCode+dwzymc+xxfs` 为幂等键，末尾递增 `catalog_version` 使推荐/字典缓存失效）；
- 推荐缓存清空（运维/压测）：`POST /api/admin/recommend/cache-clear`（管理员）。

### 4. Docker 一键启动

```bash
# 必填：JWT 密钥（compose 未检测到会直接报错；仓库里的示例值已被服务端拒绝）
export KAOYAN_JWT_SECRET="$(openssl rand -base64 48)"
# 必填：root 口令（仅初始化/维护）与应用最小权限账号口令（后端实际连接使用）
export MYSQL_ROOT_PASSWORD="改成你自己的强密码"
export KAOYAN_DB_PASSWORD="应用账号强口令（不含单引号/反斜杠）"
# 可选：指定初始管理员密码，不设置则随机生成并在 backend 日志中打印一次
export KAOYAN_ADMIN_PASSWORD=""
docker compose up -d --build
# 前端 http://localhost  后端 http://localhost:8080
```

- 后端不再使用 root：首次初始化由 `db/docker-init/zz-init-app-user.sh` 创建 `kaoyan` 账号（可用 `KAOYAN_DB_USER` 改名）并仅授予 `kaoyan.*` 的 `SELECT/INSERT/UPDATE/DELETE`；root 只负责建库、导入与维护。
- 已有 `mysql-data` 数据卷时 `docker-entrypoint-initdb.d` 不会重跑：重放表结构用 `docker compose exec -T mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < db/init-mysql.sql`；旧卷还没有应用账号时再执行一次：
  `docker compose exec -T -e KAOYAN_DB_PASSWORD="$KAOYAN_DB_PASSWORD" mysql bash /docker-entrypoint-initdb.d/zz-init-app-user.sh`

### 5. 运行测试

```bash
cd backend && mvn test
```

包含算法引擎单元测试（AHP 一致性、熵权、TOPSIS 单调性、组合赋权）与集成测试（筛选口径、分页一致性、唯一性校验、推荐依据、推荐历史、离线评测、登录锁定、行为写入事务路径）。其中行为写入回归用例（`behaviorWriteTransactionPath` / `behaviorConcurrentToggleRunsThroughWriteTransaction`）覆盖：写事务模板显式 `READ COMMITTED`、`sys_user` 行锁 SQL 可执行、同一键 toggle 严格交替且最多一行、`record` 单行 upsert 刷新时间、数据库唯一约束拒绝重复行，以及 8 线程同键并发 toggle 经写事务串行化无异常无重复行。

CI 入口有两个，二者等价：GitHub Actions 工作流 `.github/workflows/ci.yml`（push 到 `main`、PR 与手动触发时自动运行，后端测试失败会上传 surefire 报告），以及仓库根 `scripts/ci.sh`（后端 `mvn -B -ntp test`，内存 H2，不依赖外部 MySQL，含上述行为写入回归 + 前端 `npm ci && npm run build`，可接入任意 CI 平台）。

```bash
# 本地等价执行
bash scripts/ci.sh
# 已有 node_modules 时可跳过 npm ci
SKIP_NPM_CI=1 bash scripts/ci.sh
```

## 安全与配置

| 配置项 | 说明 |
| --- | --- |
| `KAOYAN_JWT_SECRET` | JWT 密钥，**必填、无默认值**；未配置、不足 32 字节或仍是仓库示例值（含 `please-change-this` / `please-override` 等）时启动直接失败 |
| `KAOYAN_ADMIN_PASSWORD` | 初始管理员密码（8-30 位且含字母+数字）；留空则随机生成并只在启动日志打印一次 |
| `KAOYAN_DEMO_PASSWORD` | 演示账号（demo/stu1~stu5）初始密码；留空则随机生成，可用管理员重置 |
| `kaoyan.jwt.access-expire-hours` / `refresh-expire-days` | 访问令牌（默认 2 小时）/ 刷新令牌（默认 7 天）有效期 |
| `KAOYAN_CORS_ORIGINS` | 允许跨域的来源白名单（逗号分隔），不再放行任意来源 |
| `kaoyan.security.login-max-fail` / `login-lock-minutes` | 登录失败锁定阈值（默认 5 次 / 10 分钟） |
| `kaoyan.seed.auto` | 是否在启动时自动执行 schema.sql / seed-base / seed-biz（仅空库）/ migrations（默认 true；MySQL profile 为 false，由 init-mysql.sql 负责） |
| `spring.servlet.multipart.max-file-size` / `max-request-size` | 上传上限（默认 20MB）；Nginx 侧 `client_max_body_size 20m` 需保持一致 |
| `kaoyan.recommend.*` | 推荐参数：`top-n`、`ahp-alpha`、`cf-beta`、`score-tolerance`、`level-step`、`recent-years`、`timeout-ms`、`cache-seconds`、`record-keep`、`calc-threads`（0=自动）、`calc-queue-size`（排队上限，队列满直接降级） |
| `KAOYAN_H2_CONSOLE` | H2 控制台开关，**默认关闭**；控制台以 sa/空密码即可读写整库，生产禁止开启 |

安全基线：CORS 白名单、密钥不落代码仓库且无默认值、全局异常不向前端暴露内部细节、刷新令牌不可用于业务接口、管理端接口强制 ADMIN、密码 BCrypt 存储、初始账号不再使用硬编码弱口令、日志与接口响应不含密码字段。

## 推荐算法说明

1. **召回**：按报考意向的目标专业代码（前 4 位，如 0812）从最新年度招生数据中召回候选，不足时放宽到学科门类（前 2 位）；同院校同专业只保留最新年度；
2. **指标矩阵**（5 个效益型指标）：分数匹配度（含低于复试线惩罚）、院校层次匹配度、地区匹配度、初试科目一致性、竞争稳定度（近 N 年录取率）；
3. **组合赋权**：AHP 几何平均权重（含 CR<0.1 一致性检验）× α + 熵权法客观权重 × (1-α)，α 默认 0.6；
4. **排序**：TOPSIS 计算各候选贴近度；
5. **融合**：存在收藏行为时按 β=0.2 融合 ItemCF 相似度（院校共现余弦），已收藏院校降权避免重复推荐；冷启动时退化为纯内容过滤；
6. **可解释输出**：每条推荐生成"分数匹配 / 科目一致性 / 地区 / 层次 / 竞争度 / 算法依据"六类理由并落库 `recommend_record`；
7. **工程保障**：结果缓存（按意向指纹 + 收藏指纹自动失效）、计算超时降级热门榜单、**计算线程池有界（线程数 + 排队上限，队列满直接降级，避免慢查询把请求堆在无界队列里拖垮全部推荐）**、记录按用户保留最近 N 条；
8. **离线评测**：`GET /api/admin/recommend/eval?k=5&useCf=true&useEntropy=true` 与 `/api/admin/recommend/ablation?k=5`，采用留一法在真实收藏行为上计算指标。

## 核心接口一览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | /api/auth/register · /login · /refresh | 注册 / 登录 / 刷新令牌 |
| GET/PUT | /api/auth/me · /password · /profile | 当前用户 / 修改密码 / 修改昵称 |
| GET | /api/schools | 院校分页筛选（keyword/province/level/majorCode/initialExam/year） |
| GET | /api/schools/{id} | 院校详情（含历年录取数据；登录用户自动记录浏览） |
| GET/POST | /api/intent | 报考意向查询 / 保存 |
| POST | /api/recommend | 生成推荐（含推荐依据） |
| GET | /api/recommend/history | 推荐历史 |
| POST | /api/behavior/favorite/{schoolId} | 收藏 toggle |
| GET | /api/behavior/favorites · /history | 我的收藏 / 浏览历史 |
| POST | /api/compare | 院校对比（2-4 所） |
| GET | /api/news · /api/news/{id} | 资讯列表 / 详情 |
| GET | /api/dicts/{type} | 字典（province/level/examType/major） |
| GET/POST/PUT/DELETE | /api/admin/enrollments | 考研信息管理（ADMIN） |
| GET | /api/admin/enrollments/{id}/admission | 查询某招生专业已录入的历年录取数据（弹窗回显） |
| POST | /api/admin/enrollments/admission | 历年录取数据录入（`overwrite=false` 默认拒绝覆盖已有年度，需显式确认） |
| GET | /api/admin/enrollments/template · /export | Excel 模板 / 导出 |
| POST | /api/admin/enrollments/import | Excel 批量导入 |
| GET/POST/PUT/DELETE | /api/admin/schools · /api/admin/news | 院校管理 / 资讯管理 |
| GET/PUT | /api/admin/users · /{id}/role · /{id}/password | 用户管理 |
| GET | /api/admin/recommend/eval · /ablation | 离线评测 / 消融实验 |
| GET | /api/admin/logs | 操作日志 |

## 数据采集（研招网目录爬虫）

`scripts/crawler/` 提供研招网硕士专业目录的抓取与校验工具（Node.js ≥ 18，无第三方依赖）：

- `crawl-zsml-full.mjs`：按学校 × 门类抓专业列表与方向，产出标准化 JSON 供 `db/load-enrollments.py` 导入。支持匿名分区模式（自动维度拆分 + 逐码枚举回补）与登录 Cookie 模式（翻页直取）；断点续爬、限流退避、STOP 停批保护。
- `analyze-zsml-truncation.mjs`：截断率统计（行级 / 专业级 / 方向级，按门类与学校分布）。

用法、参数与限速经验详见 [scripts/crawler/README.md](scripts/crawler/README.md)。

## 数据口径约定

- 招生信息唯一口径：**招生年度 + 培养单位 + 专业代码**（录入/修改/导入均做唯一性校验）；
- 初试科目（如 408 统考）与复试科目（如北科大 548 计算机综合）**分字段存储**；
- 复试考纲/参考书未公开时标注"官方未公布"，不臆造；
- 院校与招生记录均带**数据来源**字段，便于追溯；
- 分数线与报录比统计窗口统一为**近 N 年**（默认 3 年，列表页展示最新年度复试线）；
- 种子数据为 2026 年计算机类专业示例数据（14 所院校、18 条招生记录、54 条历年录取数据），正式使用请以研招网当年简章为准；**仅在空库首次启动时导入一次**，重启不会覆盖管理端的修改。

## 目录结构

```
kaoyan-platform/
├── backend/                # Spring Boot 后端
│   ├── Dockerfile
│   └── src/
│       ├── main/java/com/kaoyan/platform/
│       │   ├── config/         # 安全、MyBatis-Plus、全局异常、推荐参数、初始数据
│       │   ├── security/       # JWT 工具 / 过滤器 / 登录用户 / 登录失败限制
│       │   ├── entity/         # 10 张表实体
│       │   ├── mapper/         # MyBatis-Plus Mapper
│       │   ├── dto/            # 请求 / 响应 DTO
│       │   ├── service/        # 业务服务（推荐、评测、Excel、管理端）
│       │   ├── recommend/      # AHP / 熵权 / TOPSIS 算法引擎
│       │   └── controller/     # REST 控制器
│       └── test/java/          # 单元与集成测试
├── frontend/               # Vue 3 前端
│   ├── Dockerfile  nginx.conf
│   └── src/
│       ├── views/          # 登录/注册/首页/院校/意向/推荐/对比/个人中心 + 6 个管理端页面
│       ├── layout/ router/ store/ api/
├── scripts/
│   ├── ci.sh               # CI 统一入口（后端测试 + 前端 build）
│   └── crawler/            # 研招网目录爬虫（crawl-zsml-full.mjs 等，详见该目录 README）
├── db/
│   ├── init-mysql.sql      # MySQL 建库脚本（由 gen-mysql.py 生成）
│   ├── gen-mysql.py        # 从 schema.sql / seed-base.sql / seed-biz.sql / migrations/*.sql 生成 MySQL 脚本
│   └── load-enrollments.py # 全量招生目录导入通道（JSON/CSV → 幂等 SQL，五元组幂等键）
└── docker-compose.yml      # MySQL + 后端 + Nginx
```
