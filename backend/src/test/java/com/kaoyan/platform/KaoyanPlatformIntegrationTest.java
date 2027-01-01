package com.kaoyan.platform;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.dto.MajorOption;
import com.kaoyan.platform.dto.RecommendItem;
import com.kaoyan.platform.dto.SchoolListItem;
import com.kaoyan.platform.dto.SchoolDetailVO;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.service.AuthService;
import com.kaoyan.platform.service.BehaviorService;
import com.kaoyan.platform.service.EnrollmentAdminService;
import com.kaoyan.platform.service.EnrollmentExcelService;
import com.kaoyan.platform.service.RecommendEvaluator;
import com.kaoyan.platform.service.RecommendService;
import com.kaoyan.platform.service.SchoolService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.time.LocalDateTime;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * 集成测试：使用内存 H2 + 种子数据，覆盖列表筛选口径、唯一性校验、推荐依据、登录锁定与离线评测。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:kaoyan-test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
                + "CASE_INSENSITIVE_IDENTIFIERS=TRUE;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1",
        "kaoyan.jwt.secret=integration-test-secret-key-at-least-32-bytes",
        "kaoyan.security.login-max-fail=3",
        "kaoyan.security.login-lock-minutes=10",
        "kaoyan.recommend.catalog-check-seconds=0"
})
@Transactional
class KaoyanPlatformIntegrationTest {

    @Autowired
    private SchoolService schoolService;

    @Autowired
    private EnrollmentAdminService enrollmentAdminService;

    @Autowired
    private RecommendService recommendService;

    @Autowired
    private RecommendEvaluator recommendEvaluator;

    @Autowired
    private AuthService authService;

    @Autowired
    private com.kaoyan.platform.service.IntentService intentService;

    @Autowired
    private EnrollmentExcelService enrollmentExcelService;

    @Autowired
    private com.kaoyan.platform.mapper.SchoolInfoMapper schoolInfoMapper;

    @Autowired
    private com.kaoyan.platform.mapper.MajorEnrollmentMapper majorEnrollmentMapper;

    @Autowired
    private com.kaoyan.platform.mapper.AdmissionDataMapper admissionDataMapper;

    @Autowired
    private com.kaoyan.platform.service.DictLogService dictLogService;

    @Autowired
    private com.kaoyan.platform.service.BehaviorService behaviorService;

    @Autowired
    private com.kaoyan.platform.mapper.UserBehaviorMapper userBehaviorMapper;

    @Autowired
    private com.kaoyan.platform.mapper.SysUserMapper sysUserMapper;

    @Test
    @DisplayName("列表筛选：按门类与专业名称过滤，命中专业须匹配条件，majorCount 为该校命中专业数")
    void listFilterByGateAndMajorName() {
        // 门类 08 工学 + 专业名称含「计算机」：命中行名称必须含关键词，且 majorCount 至少 1
        Map<String, Object> page = schoolService.page(1, 50, null, null, null, null, null, null, null,
                "08", null, "计算机", null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> records = (List<SchoolListItem>) page.get("records");
        assertThat(records).isNotEmpty();
        for (SchoolListItem row : records) {
            assertThat(row.majorName()).contains("计算机");
            assertThat(row.majorCount()).isGreaterThanOrEqualTo(1);
        }
        // 北京科技大学 081200 计算机科学与技术 + 085404 计算机技术 → 相关专业数 2
        SchoolListItem ustb = records.stream().filter(r -> "北京科技大学".equals(r.name())).findFirst().orElse(null);
        assertThat(ustb).isNotNull();
        assertThat(ustb.majorCount()).isEqualTo(2);

        // 门类 02 经济学：种子库无该门类专业 → 空结果；门类 01 哲学：有跨门类行 → 非空
        Map<String, Object> none = schoolService.page(1, 10, null, null, null, null, null, null, null,
                "02", null, null, null);
        assertThat((List<?>) none.get("records")).isEmpty();
        Map<String, Object> phil = schoolService.page(1, 10, null, null, null, null, null, null, null,
                "01", null, null, null);
        assertThat(((Number) phil.get("total")).longValue()).isGreaterThanOrEqualTo(1);

        // 学习方式：种子库 4 条非全日制（研招网目录标注），其余 134 所院校有全日制行
        Map<String, Object> partTime = schoolService.page(1, 10, null, null, null, null, null, null, null,
                null, "非全日制", null, null);
        assertThat(((Number) partTime.get("total")).longValue()).isEqualTo(4);
        Map<String, Object> fullTime = schoolService.page(1, 10, null, null, null, null, null, null, null,
                null, "全日制", null, null);
        assertThat(((Number) fullTime.get("total")).longValue()).isEqualTo(134);
    }

    @Test
    @DisplayName("学科评估档位筛选兼容「0812:档位」新格式，可按档位命中与精确匹配口径一致")
    void evalFilterSupportsSubjectGradeFormat() {
        Map<String, Object> page = schoolService.page(1, 50, null, null, null, "A+", null, null, null,
                null, null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> records = (List<SchoolListItem>) page.get("records");
        assertThat(records).isNotEmpty();
        assertThat(records).allMatch(r -> r.disciplineEval() != null && r.disciplineEval().endsWith(":A+"));
        // A 档不应被 A+ 误命中
        Map<String, Object> pageA = schoolService.page(1, 50, null, null, null, "A", null, null, null,
                null, null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> recordsA = (List<SchoolListItem>) pageA.get("records");
        assertThat(recordsA).isNotEmpty();
        assertThat(recordsA).allMatch(r -> r.disciplineEval() != null && r.disciplineEval().endsWith(":A"));
    }

    @Test
    @DisplayName("详情 VO 携带门类/学习方式/培养单位字段，供前端按门类分组展示")
    void detailCarriesGateFields() {
        SchoolDetailVO detail = schoolService.detail(1L, null);
        assertThat(detail.getEnrollments()).isNotEmpty();
        assertThat(detail.getEnrollments()).allMatch(e -> "08".equals(e.getMldm())
                && "工学".equals(e.getMlmc()) && "全日制".equals(e.getXxfs()));
    }

    @Test
    @DisplayName("专业选项搜索：按关键词/门类过滤、按专业代码去重、按覆盖院校数降序")
    void majorOptionsSearchWorks() {
        List<MajorOption> opts = dictLogService.majorOptions("计算机", "08", 10);
        assertThat(opts).isNotEmpty();
        assertThat(opts).allMatch(o -> o.getMajorCode().startsWith("08"));
        assertThat(opts).allMatch(o -> o.getMajorName().contains("计算机") || o.getMajorCode().contains("计算机"));
        assertThat(opts.get(0).getSchoolCount()).isNotNull().isGreaterThan(0);
        // 081200 与 085404 均在结果中，且每个专业代码仅出现一次
        assertThat(opts.stream().map(MajorOption::getMajorCode).distinct().count()).isEqualTo(opts.size());
        // 按代码精确搜索
        List<MajorOption> byCode = dictLogService.majorOptions("085404", null, 10);
        assertThat(byCode).anyMatch(o -> "085404".equals(o.getMajorCode()));
        // 门类不匹配时为空
        assertThat(dictLogService.majorOptions("计算机", "09", 10)).isEmpty();
        // limit 生效
        assertThat(dictLogService.majorOptions(null, null, 1)).hasSize(1);
    }

    @Test
    @DisplayName("专业选项字典：目录版本变化后重建快照（新增专业即时可见/门类过滤/覆盖院校数/排序）；门类+院校条件走 EXISTS 路径")
    void majorOptionsDictTracksCatalogVersion() {
        // 目录新增：2 所院校开设同一新专业（门类 13）
        for (long sid : List.of(1L, 2L)) {
            MajorEnrollment e = new MajorEnrollment();
            e.setYear(2031);
            e.setSchoolId(sid);
            e.setMajorCode("T7DIC001");
            e.setMajorName("字典选项刷新验证专业");
            e.setInitialExam("测试科目");
            e.setRetestNote("官方未公布");
            e.setDataSource("字典测试");
            e.setDwzymc("");
            e.setXxfs("全日制");
            e.setMldm("13");
            e.setMlmc("艺术学");
            majorEnrollmentMapper.insert(e);
        }
        // catalog-check-seconds=0：每次请求按目录版本（最新年度+最大主键）重建快照，新增专业立即可搜
        List<MajorOption> hit = dictLogService.majorOptions("字典选项刷新", "13", 10);
        assertThat(hit).hasSize(1);
        assertThat(hit.get(0).getMajorCode()).isEqualTo("T7DIC001");
        assertThat(hit.get(0).getMajorName()).isEqualTo("字典选项刷新验证专业");
        assertThat(hit.get(0).getMldm()).isEqualTo("13");
        assertThat(hit.get(0).getSchoolCount()).isEqualTo(2);
        // 专业代码包含匹配
        assertThat(dictLogService.majorOptions("T7DIC", null, 10))
                .anyMatch(o -> "T7DIC001".equals(o.getMajorCode()));
        // 门类不匹配时为空
        assertThat(dictLogService.majorOptions("字典选项刷新", "08", 10)).isEmpty();
        // 排序口径：覆盖院校数降序，同覆盖数按专业代码升序；每个专业代码仅一条
        List<MajorOption> all = dictLogService.majorOptions(null, null, 200);
        assertThat(all).isNotEmpty();
        assertThat(all.stream().map(MajorOption::getMajorCode).distinct().count()).isEqualTo(all.size());
        for (int i = 1; i < all.size(); i++) {
            MajorOption a = all.get(i - 1);
            MajorOption b = all.get(i);
            assertThat(a.getSchoolCount()).isGreaterThanOrEqualTo(b.getSchoolCount());
            if (a.getSchoolCount().equals(b.getSchoolCount())) {
                assertThat(a.getMajorCode().compareTo(b.getMajorCode())).isLessThanOrEqualTo(0);
            }
        }

        // 列表「专业代码前缀 + 门类 + 院校名」：相关 EXISTS 下推路径，total 与 records 一致且命中行满足全部条件
        Map<String, Object> page = schoolService.page(1, 10, "北京", null, null, null, "T7DIC", null, null,
                "13", null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> rows = (List<SchoolListItem>) page.get("records");
        assertThat(((Number) page.get("total")).longValue()).isEqualTo(2);
        assertThat(rows).hasSize(2);
        for (SchoolListItem r : rows) {
            assertThat(r.name()).contains("北京");
            assertThat(r.majorCode()).startsWith("T7DIC");
            assertThat(r.majorCount()).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("列表筛选：按初试科目 408 过滤时，展示的专业必须命中筛选条件，且分数线取最新年度")
    void listFilterShowsMatchedMajorAndLatestLine() {
        Map<String, Object> page = schoolService.page(1, 50, null, null, null, null, null, "408", null, null, null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> records = (List<SchoolListItem>) page.get("records");

        assertThat(records).isNotEmpty();
        for (SchoolListItem row : records) {
            assertThat(row.initialExam()).contains("408");
        }

        // 列表中的最新复试线应与详情页最新年度一致
        SchoolListItem first = records.get(0);
        SchoolDetailVO detail = schoolService.detail(first.id(), null);
        SchoolDetailVO.EnrollmentVO matched = detail.getEnrollments().stream()
                .filter(e -> e.getMajorCode().equals(first.majorCode()))
                .findFirst().orElseThrow();
        Integer latest = matched.getAdmissions().stream()
                .max((a, b) -> a.getYear().compareTo(b.getYear()))
                .map(AdmissionData::getScoreLine).orElse(null);
        Integer latestYear = matched.getAdmissions().stream()
                .map(AdmissionData::getYear)
                .max(Integer::compareTo).orElse(null);
        assertThat(first.latestScoreLine()).isEqualTo(latest);
        assertThat(first.latestScoreYear()).isEqualTo(latestYear);
    }

    @Test
    @DisplayName("分页在 SQL 侧完成：total 与实际记录数一致，且每页不超 pageSize")
    void pagingIsConsistent() {
        Map<String, Object> p1 = schoolService.page(1, 5, null, "北京", null, null, null, null, null, null, null, null, null);
        Map<String, Object> p2 = schoolService.page(2, 5, null, "北京", null, null, null, null, null, null, null, null, null);
        long total = ((Number) p1.get("total")).longValue();
        @SuppressWarnings("unchecked")
        List<SchoolListItem> r1 = (List<SchoolListItem>) p1.get("records");
        @SuppressWarnings("unchecked")
        List<SchoolListItem> r2 = (List<SchoolListItem>) p2.get("records");

        assertThat(total).isGreaterThan(0);
        assertThat(r1.size()).isLessThanOrEqualTo(5);
        assertThat(r1.size() + r2.size()).isLessThanOrEqualTo((int) total);
        assertThat(r1).allMatch(r -> "北京".equals(r.province()));
    }

    @Test
    @DisplayName("招生记录唯一性：招生年度 + 培养单位 + 专业代码 重复时拒绝写入")
    void duplicateEnrollmentRejected() {
        MajorEnrollment form = new MajorEnrollment();
        form.setYear(2026);
        form.setSchoolId(1L);
        form.setMajorCode("081200");
        form.setMajorName("计算机科学与技术");
        form.setInitialExam("408 计算机学科专业基础");

        assertThatThrownBy(() -> enrollmentAdminService.create(form, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已存在");
    }

    @Test
    @DisplayName("推荐：输出 Top-N 及八类可解释依据（含录取梯度、招生规模），且未降级")
    void recommendProducesReasons() {
        Long userId = registerUser("rec_user", "rec12345");
        saveIntent(userId);

        List<RecommendItem> items = recommendService.recommend(userId, null);
        assertThat(items).isNotEmpty();
        assertThat(items.size()).isLessThanOrEqualTo(10);
        for (RecommendItem item : items) {
            assertThat(item.degraded()).isFalse();
            assertThat(item.reasons()).hasSize(8);
            assertThat(item.reasons().get(0)).contains("录取梯度");
            assertThat(item.reasons().get(1)).contains("分数匹配");
            assertThat(item.reasons().get(6)).contains("招生规模");
            assertThat(item.reasons().get(7)).contains("TOPSIS");
            assertThat(item.score()).isBetween(0.0, 1.0);
            if (item.admitProb() != null) {
                assertThat(item.admitProb()).isBetween(3, 97);
                assertThat(item.tier()).isIn("冲", "稳", "保");
            } else {
                assertThat(item.tier()).isNull();
            }
            // 扩缩招信号：有数据时与变化率符号一致，无数据时两者同为 null
            if (item.enrollTrend() == null) {
                assertThat(item.enrollGrowth()).isNull();
            } else {
                assertThat(item.enrollTrend()).isIn("扩招", "缩招", "持平");
                assertThat(item.enrollGrowth()).isNotNull();
                if (item.enrollTrend().equals("扩招")) {
                    assertThat(item.enrollGrowth()).isGreaterThanOrEqualTo(5.0);
                } else if (item.enrollTrend().equals("缩招")) {
                    assertThat(item.enrollGrowth()).isLessThanOrEqualTo(-5.0);
                }
            }
        }
        // 排序应按综合评分倒序
        for (int i = 1; i < items.size(); i++) {
            assertThat(items.get(i - 1).score()).isGreaterThanOrEqualTo(items.get(i).score());
        }
    }

    @Test
    @DisplayName("召回（前缀）：每校只取最匹配一行——专业代码精确优先、目录年度优先、年度降序，哈希顺序截断")
    void recallByPrefixPicksBestRowPerSchool() {
        MajorEnrollment ustbRow = majorEnrollmentMapper.selectOne(new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getMajorCode, "081200").last("LIMIT 1"));
        assertThat(ustbRow).isNotNull();
        Long ustbId = ustbRow.getSchoolId();

        // 4 位前缀 08：每校恰好一行，候选规模上界 = 院校数（不再被 LIMIT 500 系统性偏向低 school_id 院校）
        List<MajorEnrollment> all = majorEnrollmentMapper.recallByPrefix("08", "081200", 2026, 1000);
        assertThat(all).isNotEmpty();
        assertThat(all).allMatch(r -> r.getMajorCode().startsWith("08"));
        java.util.Set<Long> schoolIds = all.stream().map(MajorEnrollment::getSchoolId)
                .collect(java.util.stream.Collectors.toSet());
        assertThat(schoolIds).hasSize(all.size());
        // 专业代码精确优先：北京科技大学同时有 081200 与 085404，意向 081200 应取 081200 行
        MajorEnrollment ustb = all.stream().filter(r -> ustbId.equals(r.getSchoolId())).findFirst().orElseThrow();
        assertThat(ustb.getMajorCode()).isEqualTo("081200");
        // 覆盖 08 门类下有招生行的全部院校（未触发截断时数量等于命中院校数）
        long schoolsWith08 = majorEnrollmentMapper.selectList(new LambdaQueryWrapper<MajorEnrollment>()
                        .select(MajorEnrollment::getSchoolId).eq(MajorEnrollment::getMldm, "08")).stream()
                .map(MajorEnrollment::getSchoolId).distinct().count();
        assertThat(all).hasSize((int) Math.min(schoolsWith08, 1000));

        // 截断按哈希顺序（不是按 school_id 升序）：小 LIMIT 结果是大结果的前缀，且不等于最小的 5 所学校
        List<MajorEnrollment> limited = majorEnrollmentMapper.recallByPrefix("08", "081200", 2026, 5);
        assertThat(limited).hasSize(5);
        assertThat(limited.stream().map(MajorEnrollment::getId).toList())
                .isEqualTo(all.stream().map(MajorEnrollment::getId).limit(5).toList());
        List<Long> smallest5 = all.stream().map(MajorEnrollment::getSchoolId).sorted().limit(5).toList();
        assertThat(limited.stream().map(MajorEnrollment::getSchoolId).toList()).isNotEqualTo(smallest5);

        // 目录年度优先（审查 P2-4）：给北科大插入 2027 年 085404 行；非精确匹配时 latestYear 优先于年度降序
        MajorEnrollment next = new MajorEnrollment();
        next.setYear(2027);
        next.setSchoolId(ustbId);
        next.setMajorCode("085404");
        next.setMajorName("计算机技术");
        next.setInitialExam("408 计算机学科专业基础");
        next.setRetestNote("官方未公布");
        next.setDataSource("召回年度优先测试");
        next.setDwzymc("");
        next.setXxfs("全日制");
        next.setMldm("08");
        next.setMlmc("工学");
        majorEnrollmentMapper.insert(next);
        MajorEnrollment prefer2026 = majorEnrollmentMapper.recallByPrefix("08", "081299", 2026, 1000).stream()
                .filter(r -> ustbId.equals(r.getSchoolId())).findFirst().orElseThrow();
        assertThat(prefer2026.getYear()).isEqualTo(2026);
        assertThat(prefer2026.getMajorCode()).isEqualTo("081200");
        MajorEnrollment prefer2027 = majorEnrollmentMapper.recallByPrefix("08", "081299", 2027, 1000).stream()
                .filter(r -> ustbId.equals(r.getSchoolId())).findFirst().orElseThrow();
        assertThat(prefer2027.getYear()).isEqualTo(2027);
        assertThat(prefer2027.getMajorCode()).isEqualTo("085404");

        // 门类回退：recallByGate 同样每校一行，且与前缀召回同一口径（候选不超过院校数）
        List<MajorEnrollment> gateRows = majorEnrollmentMapper.recallByGate("08", 2026, 1000);
        assertThat(gateRows).hasSize((int) schoolsWith08);
        assertThat(gateRows).allMatch(r -> "08".equals(r.getMldm()));
        assertThat(gateRows.stream().map(MajorEnrollment::getSchoolId).distinct().count()).isEqualTo(gateRows.size());
        assertThat(majorEnrollmentMapper.recallByGate("99", 2026, 1000)).isEmpty();
    }

    @Test
    @DisplayName("降级热门榜单召回：限定目录年度与热门门类，每校一行、按平均报考人数降序、LIMIT 生效")
    void hotEnrollmentsOrderedByHeat() {
        List<MajorEnrollment> hot = majorEnrollmentMapper.hotEnrollments(2026, List.of("08"), 20);
        assertThat(hot).isNotEmpty();
        assertThat(hot.size()).isLessThanOrEqualTo(20);
        assertThat(hot).allMatch(r -> r.getYear() == 2026 && "08".equals(r.getMldm()));
        java.util.Set<Long> schools = hot.stream().map(MajorEnrollment::getSchoolId)
                .collect(java.util.stream.Collectors.toSet());
        assertThat(schools).hasSize(hot.size());
        // 首条平均报考人数不低于末条（无报考数据的记 0）
        assertThat(avgApply(hot.get(0))).isGreaterThanOrEqualTo(avgApply(hot.get(hot.size() - 1)));
        // 限定门类：02 门类在种子库无数据 → 空；限定年份无数据 → 空
        assertThat(majorEnrollmentMapper.hotEnrollments(2026, List.of("02"), 20)).isEmpty();
        assertThat(majorEnrollmentMapper.hotEnrollments(1999, List.of("08"), 20)).isEmpty();
    }

    /** 该专业行历年有效报考人数的均值（无数据记 0，与热门榜单排序口径一致） */
    private double avgApply(MajorEnrollment e) {
        List<AdmissionData> ads = admissionDataMapper.selectList(new LambdaQueryWrapper<AdmissionData>()
                .eq(AdmissionData::getEnrollmentId, e.getId()));
        return ads.stream().filter(a -> a.getApplyNum() != null && a.getApplyNum() > 0)
                .mapToInt(AdmissionData::getApplyNum).average().orElse(0);
    }

    @Test
    @DisplayName("扩缩招信号：按实际录取人数多年变化判定扩招/缩招/持平，数据不足为 null")
    void enrollTrendHeuristic() {
        // 38 → 40 → 42：+10.5% ≥ +5% → 扩招
        assertThat(RecommendService.enrollTrend(actualSeries(38, 40, 42))).isEqualTo("扩招");
        assertThat(RecommendService.enrollGrowthPct(actualSeries(38, 40, 42))).isCloseTo(10.526, within(0.01));
        // 60 → 55 → 50：-16.7% ≤ -5% → 缩招
        assertThat(RecommendService.enrollTrend(actualSeries(60, 55, 50))).isEqualTo("缩招");
        // 45 → 46：+2.2% 在 ±5% 内 → 持平
        assertThat(RecommendService.enrollTrend(actualSeries(45, 46))).isEqualTo("持平");
        // 仅 1 年或空数据：无法判断趋势
        assertThat(RecommendService.enrollTrend(actualSeries(50))).isNull();
        assertThat(RecommendService.enrollGrowthPct(actualSeries(50))).isNull();
        assertThat(RecommendService.enrollTrend(List.of())).isNull();
        assertThat(RecommendService.enrollTrend(null)).isNull();
    }

    /** 构造按年度升序的录取数据（只填 year + actualNum） */
    private List<AdmissionData> actualSeries(int... actualNums) {
        List<AdmissionData> list = new java.util.ArrayList<>();
        for (int i = 0; i < actualNums.length; i++) {
            AdmissionData a = new AdmissionData();
            a.setYear(2023 + i);
            a.setActualNum(actualNums[i]);
            list.add(a);
        }
        return list;
    }

    @Test
    @DisplayName("录取概率启发式：diff 越大概率越高，报录比修正有界，梯度分档正确")
    void admitProbHeuristic() {
        Integer p = RecommendService.admitProb(330, 320, 5.0);
        assertThat(p).isBetween(3, 97);
        Integer higher = RecommendService.admitProb(345, 320, 5.0);
        Integer lower = RecommendService.admitProb(320, 320, 5.0);
        assertThat(higher).isGreaterThan(p);
        assertThat(lower).isLessThan(p);
        // 报录比修正有界：极高报录比不至于把概率拉到 3 以下
        Integer extreme = RecommendService.admitProb(350, 320, 100.0);
        assertThat(extreme).isGreaterThanOrEqualTo(3);
        // 梯度分档
        assertThat(RecommendService.tierOf(85)).isEqualTo("保");
        assertThat(RecommendService.tierOf(70)).isEqualTo("稳");
        assertThat(RecommendService.tierOf(40)).isEqualTo("冲");
        assertThat(RecommendService.tierOf(null)).isNull();
        // 无复试线或无预估分时无法估算
        assertThat(RecommendService.admitProb(350, 0, 5.0)).isNull();
        assertThat(RecommendService.admitProb(null, 320, 5.0)).isNull();
    }

    @Test
    @DisplayName("分数覆盖试算：score 参数改变概率与梯度，但不落库不改意向")
    void recommendWithScoreOverride() {
        Long userId = registerUser("ovr_user", "ovr12345");
        saveIntent(userId); // 预估分 320
        int baseScore = 320;

        List<RecommendItem> base = recommendService.recommend(userId, null);
        List<RecommendItem> high = recommendService.recommend(userId, baseScore + 40);
        assertThat(base).isNotEmpty();
        assertThat(high).isNotEmpty();
        // 提高预估分后，概率应整体不降（至少一所院校概率上升或持平）
        boolean anyImproved = false;
        for (int i = 0; i < Math.min(base.size(), high.size()); i++) {
            if (base.get(i).admitProb() != null && high.get(i).admitProb() != null
                    && high.get(i).admitProb() >= base.get(i).admitProb()) {
                anyImproved = true;
                break;
            }
        }
        assertThat(anyImproved).isTrue();

        // 覆盖试算不写推荐历史：记录数不因 override 调用增加
        int before = recommendService.history(userId, 50).size();
        assertThat(before).isGreaterThan(0);
        recommendService.recommend(userId, baseScore + 40);
        recommendService.recommend(userId, baseScore + 20);
        assertThat(recommendService.history(userId, 50).size()).isEqualTo(before);
    }

    @Test
    @DisplayName("推荐记录会落库，且可通过历史接口查询")
    void recommendHistoryRecorded() {
        Long userId = registerUser("his_user", "his12345");
        saveIntent(userId);
        recommendService.recommend(userId, null);

        List<Map<String, Object>> history = recommendService.history(userId, 20);
        assertThat(history).isNotEmpty();
        assertThat((String) history.get(0).get("schoolName")).isNotBlank();
        assertThat((List<?>) history.get(0).get("reasons")).isNotEmpty();
    }

    @Test
    @DisplayName("离线评测：返回 Precision/Recall/NDCG/覆盖率/多样性，且消融实验有 4 组结果")
    void evaluationAndAblation() {
        Map<String, Object> metrics = recommendEvaluator.evaluate(5, true, true);
        assertThat((Integer) metrics.get("samples")).isGreaterThan(0);
        assertThat((Double) metrics.get("precisionAtK")).isBetween(0.0, 1.0);
        assertThat((Double) metrics.get("ndcgAtK")).isBetween(0.0, 1.0);
        assertThat((Double) metrics.get("coverage")).isBetween(0.0, 1.0);

        Map<String, Object> ablation = recommendEvaluator.ablation(5);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) ablation.get("rows");
        assertThat(rows).hasSize(4);
    }

    @Test
    @DisplayName("登录失败次数达到阈值后账号被临时锁定")
    void loginLockAfterMaxFail() {
        authService.register("lock_user", "lock1234", "锁定测试");
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> authService.login("lock_user", "wrong-pass"))
                    .isInstanceOf(BizException.class);
        }
        assertThatThrownBy(() -> authService.login("lock_user", "lock1234"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("锁定");
    }

    @Test
    @DisplayName("Excel 批量导入：合法行成功写入，非法行与重复行不阻断整批导入")
    void excelImportHandlesValidAndInvalidRows() throws Exception {
        byte[] xlsx;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("考研信息");
            String[] headers = {"招生年度", "培养单位", "专业代码", "专业名称", "初试科目",
                    "复试科目", "考纲说明", "拟招生人数", "学费(元/年)", "数据来源"};
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            // 第 1 行：合法新记录
            Row ok = sheet.createRow(1);
            String[] valid = {"2027", "北京科技大学", "081200", "计算机科学与技术",
                    "408 计算机学科专业基础", "548 计算机综合（上机）", "官方未公布", "45", "8000", "测试导入"};
            for (int i = 0; i < valid.length; i++) {
                ok.createCell(i).setCellValue(valid[i]);
            }
            // 第 2 行：年度非法
            Row bad = sheet.createRow(2);
            String[] invalid = {"1999", "北京科技大学", "081200", "计算机科学与技术", "408", "", "", "", "", ""};
            for (int i = 0; i < invalid.length; i++) {
                bad.createCell(i).setCellValue(invalid[i]);
            }
            // 第 3 行：院校不存在
            Row unknown = sheet.createRow(3);
            String[] noSchool = {"2027", "不存在的大学", "081200", "计算机科学与技术", "408", "", "", "", "", ""};
            for (int i = 0; i < noSchool.length; i++) {
                unknown.createCell(i).setCellValue(noSchool[i]);
            }
            wb.write(out);
            xlsx = out.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile("file", "import.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx);
        Map<String, Object> result = enrollmentExcelService.importExcel(file, "tester");

        assertThat((Integer) result.get("total")).isEqualTo(3);
        assertThat((Integer) result.get("success")).isEqualTo(1);
        assertThat((Integer) result.get("failed")).isEqualTo(2);
        @SuppressWarnings("unchecked")
        List<String> failures = (List<String>) result.get("failures");
        assertThat(failures).anyMatch(f -> f.contains("招生年度不合法"));
        assertThat(failures).anyMatch(f -> f.contains("院校不存在"));

        // 合法行确实已入库
        Map<String, Object> page = schoolService.page(1, 50, null, null, null, null, "081200", null, 2027, null, null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> records = (List<SchoolListItem>) page.get("records");
        assertThat(records).anyMatch(r -> "北京科技大学".equals(r.name()) && r.enrollYear() == 2027);
    }

    @Test
    @DisplayName("单校择校报告：生成有效 docx，含预估分时输出录取概率段落，院校不存在时报错")
    void schoolReportGeneratesDocx() throws Exception {
        com.kaoyan.platform.service.SchoolReportService reportService =
                new com.kaoyan.platform.service.SchoolReportService(
                        schoolInfoMapper, majorEnrollmentMapper, admissionDataMapper,
                        new com.kaoyan.platform.config.RecommendProperties());

        // 带预估分：docx（zip 魔数 PK）且包含概率表与口径说明
        com.kaoyan.platform.service.SchoolReportService.Report withScore = reportService.report(1L, 350);
        assertThat(withScore.content()).isNotEmpty();
        assertThat(withScore.content()[0]).isEqualTo((byte) 0x50); // 'P'
        assertThat(withScore.content()[1]).isEqualTo((byte) 0x4B); // 'K'
        assertThat(withScore.schoolName()).isNotBlank();
        String text = extractDocxText(withScore.content());
        assertThat(text).contains("择校报告").contains("院校概况").contains("录取概率").contains("口径说明");
        // 学科评估通用化展示 + 第二节按门类分节
        assertThat(text).contains("计算机科学与技术（0812）：B+").contains("二、招生专业目录").contains("08 工学");

        // 携意向专业代码：优先列示同专业类（0854）相关专业，其余省略并注明
        com.kaoyan.platform.service.SchoolReportService.Report withMajor =
                reportService.report(1L, 350, "085404");
        String majorText = extractDocxText(withMajor.content());
        assertThat(majorText).contains("同专业类").contains("0854").contains("未在报告中列示");

        // 意向专业在目录中不存在：回退为按门类列示各门类专业并如实说明
        String missText = extractDocxText(reportService.report(1L, 350, "999999").content());
        assertThat(missText).contains("未在目录中找到");

        // 不带预估分：仍能生成，且不含概率列
        com.kaoyan.platform.service.SchoolReportService.Report noScore = reportService.report(1L, null);
        assertThat(noScore.content()).isNotEmpty();
        assertThat(extractDocxText(noScore.content())).contains("未提供预估分");

        // 院校不存在
        assertThatThrownBy(() -> reportService.report(999999L, 350))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("院校不存在");
    }

    /** 解压 docx 提取 document.xml 全文（粗校验用，不校验 XML 结构） */
    private String extractDocxText(byte[] docx) throws Exception {
        try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(docx))) {
            java.util.zip.ZipEntry entry;
            StringBuilder sb = new StringBuilder();
            while ((entry = zin.getNextEntry()) != null) {
                if (!entry.getName().equals("word/document.xml")) {
                    continue;
                }
                String xml = new String(zin.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                // 去掉标签之间换行，仅保留文本节点
                java.util.regex.Matcher m = java.util.regex.Pattern.compile(">([^<>]+)<").matcher(xml);
                while (m.find()) {
                    sb.append(m.group(1));
                }
            }
            return sb.toString();
        }
    }


    @Test
    @DisplayName("列表筛选：初试科目/年度/专业代码前缀经 EXISTS 子查询下推，命中行与条件一致，无命中返回 0 条")
    void listFiltersByExamAndYearViaExists() {
        Map<String, Object> exam = schoolService.page(1, 50, null, null, null, null, null, "408", null,
                null, null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> examRows = (List<SchoolListItem>) exam.get("records");
        assertThat(examRows).isNotEmpty();
        for (SchoolListItem r : examRows) {
            assertThat(r.initialExam()).contains("408");
        }

        Map<String, Object> y2026 = schoolService.page(1, 50, null, null, null, null, null, null, 2026,
                null, null, null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> yRows = (List<SchoolListItem>) y2026.get("records");
        assertThat(yRows).isNotEmpty();
        for (SchoolListItem r : yRows) {
            assertThat(r.enrollYear()).isEqualTo(2026);
        }

        // 专业代码前缀 + 年度 + 学习方式 组合条件（多个 EXISTS 参数按序绑定）
        Map<String, Object> combo = schoolService.page(1, 50, null, null, null, null, "0854", null, 2026,
                null, "非全日制", null, null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> comboRows = (List<SchoolListItem>) combo.get("records");
        assertThat(comboRows).isNotEmpty();
        for (SchoolListItem r : comboRows) {
            assertThat(r.majorCode()).startsWith("0854");
        }

        // 无命中年份：total=0 且 records 为空（EXISTS 子查询与 count 一致，无分页空洞）
        Map<String, Object> none = schoolService.page(1, 10, null, null, null, null, null, null, 1999,
                null, null, null, null);
        assertThat(((Number) none.get("total")).longValue()).isZero();
        assertThat((List<?>) none.get("records")).isEmpty();
    }

    @Test
    @DisplayName("列表筛选：专业名称模糊走字典预过滤 + IN 回表，命中行/总数正确，无命中返回空页，新增名称即时可见")
    void listFilterByMajorNameUsesNameDict() {
        // 命中：专业名称含「计算机」
        Map<String, Object> page = schoolService.page(1, 50, null, null, null, null, null, null, null,
                null, null, "计算机", null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> rows = (List<SchoolListItem>) page.get("records");
        assertThat(rows).isNotEmpty();
        for (SchoolListItem r : rows) {
            assertThat(r.majorName()).contains("计算机");
        }
        assertThat(((Number) page.get("total")).longValue()).isGreaterThanOrEqualTo(rows.size());

        // 门类 + 专业名称组合：命中行名称仍须匹配条件
        Map<String, Object> combo = schoolService.page(1, 50, null, null, null, null, null, null, null,
                "08", null, "计算机", null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> comboRows = (List<SchoolListItem>) combo.get("records");
        assertThat(comboRows).isNotEmpty();
        for (SchoolListItem r : comboRows) {
            assertThat(r.majorName()).contains("计算机");
        }

        // 无命中的专业名称：字典过滤为空直接返回空页（total=0，records 为空）
        Map<String, Object> none = schoolService.page(1, 10, null, null, null, null, null, null, null,
                null, null, "不存在的专业名称XYZ", null);
        assertThat(((Number) none.get("total")).longValue()).isZero();
        assertThat((List<?>) none.get("records")).isEmpty();

        // 目录新增专业名称（catalog-check-seconds=0：每次请求刷新字典）→ 立即可被模糊搜索命中
        MajorEnrollment e = new MajorEnrollment();
        e.setYear(2030);
        e.setSchoolId(1L);
        e.setMajorCode("T8DICT01");
        e.setMajorName("字典刷新验证专业");
        e.setInitialExam("测试科目");
        e.setRetestNote("官方未公布");
        e.setDataSource("字典测试");
        e.setDwzymc("");
        e.setXxfs("全日制");
        e.setMldm("08");
        e.setMlmc("工学");
        majorEnrollmentMapper.insert(e);
        Map<String, Object> fresh = schoolService.page(1, 10, null, null, null, null, null, null, null,
                null, null, "字典刷新验证", null);
        @SuppressWarnings("unchecked")
        List<SchoolListItem> freshRows = (List<SchoolListItem>) fresh.get("records");
        assertThat(freshRows).hasSize(1);
        assertThat(freshRows.get(0).majorName()).isEqualTo("字典刷新验证专业");
    }

    @Test
    @DisplayName("Excel 导出：流式分页跨批（>500 行）与关键字过滤（专业名/院校名/无匹配）正确")
    void excelExportStreamsAcrossPages() throws Exception {
        for (int i = 1; i <= 520; i++) {
            MajorEnrollment e = new MajorEnrollment();
            e.setYear(2030);
            e.setSchoolId(1L);
            e.setMajorCode(String.format("T9%04d", i));
            e.setMajorName("导出测试专业" + i);
            e.setInitialExam("测试科目");
            e.setRetestNote("官方未公布");
            e.setDataSource("导出测试");
            e.setDwzymc("");
            e.setXxfs("全日制");
            e.setMldm("08");
            e.setMlmc("工学");
            majorEnrollmentMapper.insert(e);
        }

        // 520 行跨过 keyset 单批 2000 行边界前的连续导出：应导出 520 数据行 + 表头（新 14 列模板）
        byte[] all = enrollmentExcelService.export("导出测试专业", 2030);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(all))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("招生年度");
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("院校名称");
            assertThat(sheet.getRow(0).getCell(2).getStringCellValue()).isEqualTo("培养单位（院系）");
            assertThat(sheet.getRow(0).getCell(3).getStringCellValue()).isEqualTo("学习方式");
            assertThat(sheet.getLastRowNum()).isEqualTo(520);
            assertThat(sheet.getRow(520).getCell(4).getStringCellValue()).startsWith("T9");
            assertThat(sheet.getRow(520).getCell(1).getStringCellValue()).isEqualTo("北京科技大学");
            assertThat(sheet.getRow(520).getCell(5).getStringCellValue()).startsWith("导出测试专业");
            assertThat(sheet.getRow(520).getCell(3).getStringCellValue()).isEqualTo("全日制");
        }

        // 院校名关键字：结果全部为该校
        byte[] bySchool = enrollmentExcelService.export("华中师范", null);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bySchool))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isGreaterThan(0);
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                assertThat(sheet.getRow(i).getCell(1).getStringCellValue()).contains("华中师范");
            }
        }

        // 无匹配：仅表头
        byte[] none = enrollmentExcelService.export("绝对不存在的关键词xyz", null);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(none))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isZero();
        }
    }

    @Test
    @DisplayName("推荐缓存：按门类+分数段分桶、桶内精确命中；目录年度变化时整体失效并重建")
    void recommendCacheBucketsAndCatalogInvalidation() {
        recommendService.clearCache();
        Long userId = registerUser("cache_user", "cache12345");
        saveIntent(userId); // 081200 / 320 分 → 桶 (08, 320)
        Map<String, Object> before = recommendService.cacheStats();

        List<RecommendItem> first = recommendService.recommend(userId, null);
        Map<String, Object> afterFirst = recommendService.cacheStats();
        assertThat(afterFirst.get("catalogYear")).isEqualTo(2026);
        assertThat((Long) afterFirst.get("misses")).isGreaterThan((Long) before.get("misses"));
        assertThat((Integer) afterFirst.get("buckets")).isGreaterThanOrEqualTo(1);

        // 同用户同意向再次请求：命中缓存（返回同一实例，不再走计算）
        List<RecommendItem> second = recommendService.recommend(userId, null);
        Map<String, Object> afterSecond = recommendService.cacheStats();
        assertThat(second).isSameAs(first);
        assertThat((Long) afterSecond.get("hits")).isEqualTo((Long) afterFirst.get("hits") + 1);
        assertThat((Long) afterSecond.get("misses")).isEqualTo((Long) afterFirst.get("misses"));

        // 模拟次年目录发布：插入 2027 年招生行 → MAX(year) 变化 → 全部分桶失效后重建
        MajorEnrollment next = new MajorEnrollment();
        next.setYear(2027);
        next.setSchoolId(1L);
        next.setMajorCode("081200");
        next.setMajorName("计算机科学与技术");
        next.setInitialExam("408 计算机学科专业基础");
        next.setRetestNote("官方未公布");
        next.setDataSource("年度切换测试");
        next.setDwzymc("");
        next.setXxfs("全日制");
        next.setMldm("08");
        next.setMlmc("工学");
        majorEnrollmentMapper.insert(next);

        List<RecommendItem> third = recommendService.recommend(userId, null);
        Map<String, Object> afterThird = recommendService.cacheStats();
        assertThat(afterThird.get("catalogYear")).isEqualTo(2027);
        assertThat(third).isNotSameAs(first);
        assertThat((Long) afterThird.get("misses")).isEqualTo((Long) afterSecond.get("misses") + 1);
        assertThat(afterThird.get("buckets")).isEqualTo(1);
        assertThat(afterThird.get("entries")).isEqualTo(1);

        // 同一用户不同分数段（360 → 桶 (08,360)）：落到新桶，不覆盖 320 分的结果
        List<RecommendItem> high = recommendService.recommend(userId, 360);
        Map<String, Object> afterHigh = recommendService.cacheStats();
        assertThat(high).isNotSameAs(third);
        assertThat(afterHigh.get("buckets")).isEqualTo(2);
        assertThat(afterHigh.get("entries")).isEqualTo(2);
        // 原 320 分桶条目仍可命中
        assertThat(recommendService.recommend(userId, null)).isSameAs(third);
    }

    @Autowired
    private com.kaoyan.platform.service.CatalogVersionService catalogVersionService;

    @Test
    @DisplayName("招生记录唯一性（审查 P1-2）：五元组判重——同校同代码不同培养单位/学习方式可共存，同五元组被拒")
    void enrollmentUniqueKeyIsFiveTuple() {
        MajorEnrollment base = new MajorEnrollment();
        base.setYear(2028);
        base.setSchoolId(1L);
        base.setMajorCode("081200");
        base.setMajorName("计算机科学与技术");
        base.setInitialExam("408 计算机学科专业基础");
        base.setDwzymc("计算机学院");
        base.setXxfs("全日制");
        MajorEnrollment first = enrollmentAdminService.create(base, "tester");

        // 同校同代码同年度，培养单位不同：允许
        MajorEnrollment otherDept = new MajorEnrollment();
        otherDept.setYear(2028);
        otherDept.setSchoolId(1L);
        otherDept.setMajorCode("081200");
        otherDept.setMajorName("计算机科学与技术");
        otherDept.setInitialExam("408 计算机学科专业基础");
        otherDept.setDwzymc("人工智能研究院");
        otherDept.setXxfs("全日制");
        MajorEnrollment second = enrollmentAdminService.create(otherDept, "tester");
        assertThat(second.getId()).isNotEqualTo(first.getId());

        // 同校同代码同年度同培养单位，学习方式不同（非全日制）：允许
        MajorEnrollment partTime = new MajorEnrollment();
        partTime.setYear(2028);
        partTime.setSchoolId(1L);
        partTime.setMajorCode("081200");
        partTime.setMajorName("计算机科学与技术");
        partTime.setInitialExam("408 计算机学科专业基础");
        partTime.setDwzymc("计算机学院");
        partTime.setXxfs("非全日制");
        MajorEnrollment third = enrollmentAdminService.create(partTime, "tester");
        assertThat(third.getId()).isNotEqualTo(first.getId());
        assertThat(third.getMldm()).isEqualTo("08");
        assertThat(third.getMlmc()).isEqualTo("工学");

        // 完全相同的五元组：拒绝，并给出可读原因
        MajorEnrollment dup = new MajorEnrollment();
        dup.setYear(2028);
        dup.setSchoolId(1L);
        dup.setMajorCode("081200");
        dup.setMajorName("计算机科学与技术");
        dup.setInitialExam("408 计算机学科专业基础");
        dup.setDwzymc("计算机学院");
        dup.setXxfs("全日制");
        assertThatThrownBy(() -> enrollmentAdminService.create(dup, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已存在")
                .hasMessageContaining("计算机学院");

        // 学习方式空值归一为「全日制」：与已有全日制行冲突
        MajorEnrollment blankXxfs = new MajorEnrollment();
        blankXxfs.setYear(2028);
        blankXxfs.setSchoolId(1L);
        blankXxfs.setMajorCode("081200");
        blankXxfs.setMajorName("计算机科学与技术");
        blankXxfs.setInitialExam("408 计算机学科专业基础");
        blankXxfs.setDwzymc("计算机学院");
        assertThatThrownBy(() -> enrollmentAdminService.create(blankXxfs, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已存在");

        // 修改自身不与自己冲突；改成与他人冲突时拒绝
        first.setMajorName("计算机科学与技术（更新）");
        assertThat(enrollmentAdminService.update(first.getId(), first, "tester").getMajorName())
                .isEqualTo("计算机科学与技术（更新）");
        first.setDwzymc("人工智能研究院");
        first.setXxfs("全日制");
        assertThatThrownBy(() -> enrollmentAdminService.update(first.getId(), first, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已存在");
    }

    @Test
    @DisplayName("门类一致性校验（审查 P3-4）：管理端保存的门类必须与专业代码一致，非法学习方式被拒")
    void enrollmentGateMustMatchMajorCode() {
        MajorEnrollment badGate = new MajorEnrollment();
        badGate.setYear(2029);
        badGate.setSchoolId(1L);
        badGate.setMajorCode("081200");
        badGate.setMajorName("计算机科学与技术");
        badGate.setInitialExam("408 计算机学科专业基础");
        badGate.setMldm("02");
        assertThatThrownBy(() -> enrollmentAdminService.create(badGate, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("门类与专业代码不一致");

        MajorEnrollment badCode = new MajorEnrollment();
        badCode.setYear(2029);
        badCode.setSchoolId(1L);
        badCode.setMajorCode("ABC123");
        badCode.setMajorName("非法代码专业");
        badCode.setInitialExam("测试科目");
        assertThatThrownBy(() -> enrollmentAdminService.create(badCode, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("专业代码格式不正确");

        MajorEnrollment badXxfs = new MajorEnrollment();
        badXxfs.setYear(2029);
        badXxfs.setSchoolId(1L);
        badXxfs.setMajorCode("081200");
        badXxfs.setMajorName("计算机科学与技术");
        badXxfs.setInitialExam("408 计算机学科专业基础");
        badXxfs.setXxfs("半日制");
        assertThatThrownBy(() -> enrollmentAdminService.create(badXxfs, "tester"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("学习方式");
    }

    @Test
    @DisplayName("Excel 新模板导入与导出往返（审查 P2-10/P1-2）：培养单位/学习方式/门类/一级学科完整还原，重复五元组跳过")
    void excelRoundTripPreservesNewFields() throws Exception {
        // 新 14 列模板导入两行：同校同代码不同培养单位 + 非全日制
        String[] headers = {"招生年度", "院校名称", "培养单位（院系）", "学习方式", "专业代码", "专业名称",
                "门类", "一级学科", "初试科目", "复试科目", "考纲说明", "拟招生人数", "学费(元/年)", "数据来源"};
        String[] row1 = {"2032", "北京科技大学", "计算机与通信工程学院", "全日制", "085404", "计算机技术（往返测试）",
                "08", "0812 计算机科学与技术", "408 计算机学科专业基础", "548 综合", "官方未公布", "60", "8000", "往返测试"};
        String[] row2 = {"2032", "北京科技大学", "计算机与通信工程学院", "非全日制", "085404", "计算机技术（往返测试）",
                "", "0812", "408 计算机学科专业基础", "548 综合", "官方未公布", "30", "12000", "往返测试"};
        String[] row3 = {"2032", "北京科技大学", "计算机与通信工程学院", "全日制", "085404", "计算机技术（往返测试）",
                "08", "0812", "408 计算机学科专业基础", "548 综合", "官方未公布", "60", "8000", "往返测试"}; // 与 row1 五元组重复
        byte[] xlsx;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("考研信息");
            Row h = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                h.createCell(i).setCellValue(headers[i]);
            }
            String[][] data = {row1, row2, row3};
            for (int r = 0; r < data.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < data[r].length; c++) {
                    row.createCell(c).setCellValue(data[r][c]);
                }
            }
            wb.write(out);
            xlsx = out.toByteArray();
        }
        MockMultipartFile file = new MockMultipartFile("file", "import.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx);
        Map<String, Object> result = enrollmentExcelService.importExcel(file, "tester");
        assertThat((Integer) result.get("total")).isEqualTo(3);
        assertThat((Integer) result.get("success")).isEqualTo(2);
        assertThat((Integer) result.get("failed")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<String> failures = (List<String>) result.get("failures");
        assertThat(failures).anyMatch(f -> f.contains("已存在") && f.contains("非全日制") == false && f.contains("第 4 行"));

        // 导出往返：导出（带培养单位/学习方式/门类/一级学科）→ 删除 → 再导入 → 字段完整还原
        List<MajorEnrollment> imported = majorEnrollmentMapper.selectList(new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getYear, 2032).eq(MajorEnrollment::getMajorCode, "085404")
                .eq(MajorEnrollment::getSchoolId, 1L));
        assertThat(imported).hasSize(2);
        MajorEnrollment pt = imported.stream().filter(e -> "非全日制".equals(e.getXxfs())).findFirst().orElseThrow();
        assertThat(pt.getDwzymc()).isEqualTo("计算机与通信工程学院");
        assertThat(pt.getMldm()).isEqualTo("08");
        assertThat(pt.getYjxkdm()).isEqualTo("0812");
        assertThat(pt.getDataSource()).isEqualTo("往返测试");
        // 一级学科两种写法：带名称的解析出代码+名称，只写代码的仅解析代码
        MajorEnrollment ft = imported.stream().filter(e -> "全日制".equals(e.getXxfs())).findFirst().orElseThrow();
        assertThat(ft.getYjxkdm()).isEqualTo("0812");
        assertThat(ft.getYjxkmc()).isEqualTo("计算机科学与技术");

        byte[] exported = enrollmentExcelService.export("往返测试", 2032);
        org.apache.poi.ss.usermodel.DataFormatter fmt = new org.apache.poi.ss.usermodel.DataFormatter();
        int exportedDataRows = 0;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(exported))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getRow(0).getLastCellNum()).isEqualTo((short) headers.length);
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                assertThat(fmt.formatCellValue(row.getCell(4))).isEqualTo("085404");
                assertThat(fmt.formatCellValue(row.getCell(2))).isEqualTo("计算机与通信工程学院");
                exportedDataRows++;
            }
        }
        assertThat(exportedDataRows).isEqualTo(2);
        for (MajorEnrollment e : imported) {
            enrollmentAdminService.delete(e.getId(), "tester");
        }
        // 用导出的内容重新导入（同一份字节）
        Map<String, Object> reimport = enrollmentExcelService.importExcel(
                new MockMultipartFile("file", "export.xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", exported), "tester");
        assertThat((Integer) reimport.get("success")).isEqualTo(2);
        List<MajorEnrollment> restored = majorEnrollmentMapper.selectList(new LambdaQueryWrapper<MajorEnrollment>()
                .eq(MajorEnrollment::getYear, 2032).eq(MajorEnrollment::getMajorCode, "085404")
                .eq(MajorEnrollment::getSchoolId, 1L));
        assertThat(restored).hasSize(2);
        assertThat(restored).anyMatch(e -> "非全日制".equals(e.getXxfs())
                && "计算机与通信工程学院".equals(e.getDwzymc())
                && "0812".equals(e.getYjxkdm())
                && "08".equals(e.getMldm()) && e.getTuition() == 12000 && e.getPlanNum() == 30);
        assertThat(restored).anyMatch(e -> "全日制".equals(e.getXxfs()) && e.getTuition() == 8000
                && "计算机科学与技术".equals(e.getYjxkmc()) && "08".equals(e.getMldm()));
    }

    @Test
    @DisplayName("详情接口（审查 P3-1）：默认仅返回最新年度目录，可按年度/门类筛选，提供 availableYears 与截断标记")
    void schoolDetailSupportsYearGateFilterAndTruncation() {
        // 种子库学校 1 仅 2026 年度
        SchoolDetailVO base = schoolService.detail(1L, null);
        assertThat(base.getAvailableYears()).containsExactly(2026);
        assertThat(base.getYear()).isEqualTo(2026);
        assertThat(base.getTruncated()).isFalse();
        assertThat(base.getEnrollments()).isNotEmpty();

        // 追加 2033 年度行：默认只返回 2033 年度的目录；指定 year 返回历史年度；year=0 返回全部年度
        MajorEnrollment inserted = new MajorEnrollment();
        inserted.setYear(2033);
        inserted.setSchoolId(1L);
        inserted.setMajorCode("085404");
        inserted.setMajorName("计算机技术");
        inserted.setInitialExam("408 计算机学科专业基础");
        inserted.setRetestNote("官方未公布");
        inserted.setDataSource("详情年度测试");
        inserted.setDwzymc("软件学院");
        inserted.setXxfs("非全日制");
        inserted.setMldm("08");
        inserted.setMlmc("工学");
        majorEnrollmentMapper.insert(inserted);

        SchoolDetailVO latest = schoolService.detail(1L, null);
        assertThat(latest.getAvailableYears()).containsExactly(2033, 2026);
        assertThat(latest.getYear()).isEqualTo(2033);
        assertThat(latest.getEnrollments()).allMatch(en -> en.getYear() == 2033);
        SchoolDetailVO history = schoolService.detail(1L, null, 2026, null);
        assertThat(history.getYear()).isEqualTo(2026);
        assertThat(history.getEnrollments()).allMatch(en -> en.getYear() == 2026);
        SchoolDetailVO allYears = schoolService.detail(1L, null, 0, null);
        assertThat(allYears.getYear()).isNull();
        assertThat(allYears.getEnrollments().stream().map(en -> en.getYear()).distinct().toList())
                .contains(2026, 2033);
        SchoolDetailVO partTime = schoolService.detail(1L, null, 2033, "08");
        assertThat(partTime.getEnrollments()).hasSize(1);
        assertThat(partTime.getEnrollments().get(0).getXxfs()).isEqualTo("非全日制");

        // 截断保护：单年度超过 detail-max-enrollments（默认 300）时截断并标记 truncated
        for (int i = 1; i <= 305; i++) {
            MajorEnrollment bulk = new MajorEnrollment();
            bulk.setYear(2034);
            bulk.setSchoolId(1L);
            bulk.setMajorCode(String.format("T9%04d", i));
            bulk.setMajorName("详情截断测试专业" + i);
            bulk.setInitialExam("测试科目");
            bulk.setRetestNote("官方未公布");
            bulk.setDataSource("详情截断测试");
            bulk.setDwzymc("");
            bulk.setXxfs("全日制");
            bulk.setMldm("08");
            bulk.setMlmc("工学");
            majorEnrollmentMapper.insert(bulk);
        }
        SchoolDetailVO truncated = schoolService.detail(1L, null, 2034, null);
        assertThat(truncated.getTruncated()).isTrue();
        assertThat(truncated.getEnrollments()).hasSize(300);
    }

    @Test
    @DisplayName("统一目录版本（审查 P2-7/P2-16）：管理端写入 bump 即时递增版本号，DB 派生信号兜底捕获直接插入")
    void catalogVersionTracksWrites() {
        long epochBefore = catalogVersionService.epoch();
        var vBefore = catalogVersionService.current(60_000);
        MajorEnrollment e = new MajorEnrollment();
        e.setYear(2035);
        e.setSchoolId(1L);
        e.setMajorCode("081200");
        e.setMajorName("计算机科学与技术");
        e.setInitialExam("408 计算机学科专业基础");
        e.setDwzymc("");
        e.setXxfs("全日制");
        MajorEnrollment created = enrollmentAdminService.create(e, "tester");
        try {
            // 管理端新增后显式 bump：epoch 立即变化（内存即时生效，无需等待校验周期），且与 DB 记录一致
            long epochAfter = catalogVersionService.epoch();
            assertThat(epochAfter).isNotEqualTo(epochBefore);
            assertThat(catalogVersionService.current(60_000).epoch()).isEqualTo(epochAfter);
            var vAfter = catalogVersionService.current(60_000);
            assertThat(vAfter.enrollmentMaxId()).isGreaterThanOrEqualTo(created.getId());

            // 绕过应用直接插入（模拟批量 SQL 导入未 bump）：DB 派生部分（MAX(year)/MAX(id)）在下次校验时变化（throttle<=0 立即查库）
            MajorEnrollment direct = new MajorEnrollment();
            direct.setYear(2036);
            direct.setSchoolId(1L);
            direct.setMajorCode("081200");
            direct.setMajorName("计算机科学与技术");
            direct.setInitialExam("408 计算机学科专业基础");
            direct.setDwzymc("");
            direct.setXxfs("全日制");
            majorEnrollmentMapper.insert(direct);
            var vDb = catalogVersionService.current(0);
            assertThat(vDb.year()).isEqualTo(2036);
            assertThat(vDb.enrollmentMaxId()).isGreaterThan(vAfter.enrollmentMaxId());

            // 推荐缓存随版本变化失效重建
            recommendService.clearCache();
            Long userId = registerUser("ver_user", "ver12345");
            saveIntent(userId);
            recommendService.recommend(userId, null);
            assertThat((Integer) recommendService.cacheStats().get("catalogYear")).isEqualTo(2036);
            catalogVersionService.bump("测试显式失效");
            recommendService.recommend(userId, null);
            assertThat(((Number) recommendService.cacheStats().get("clears")).longValue()).isGreaterThanOrEqualTo(2);
        } finally {
            // 回退新增行，避免影响其他测试对 MAX(year) 的断言（transactions 回滚即可，但 bump 后缓存已清）
            if (created != null) {
                enrollmentAdminService.delete(created.getId(), "tester");
            }
        }
    }

    @Test
    @DisplayName("报考意向（审查 P2-3）：专业代码必须为 4 位专业类或 6 位专业代码，空值/短码被拒")
    void intentRejectsInvalidMajorCode() {
        Long userId = registerUser("badintent", "bad12345");
        for (String bad : new String[]{"", "08", "081", "08120", "abc123", "08120x"}) {
            com.kaoyan.platform.entity.UserIntent intent = new com.kaoyan.platform.entity.UserIntent();
            intent.setMajorCode(bad);
            intent.setMajorName("测试");
            intent.setPredictScore(320);
            assertThatThrownBy(() -> intentService.save(userId, intent))
                    .as("专业代码 [%s] 应被拒绝", bad)
                    .isInstanceOf(BizException.class)
                    .hasMessageContaining("专业代码");
        }
        // 4 位专业类代码允许保存
        com.kaoyan.platform.entity.UserIntent ok = new com.kaoyan.platform.entity.UserIntent();
        ok.setMajorCode(" 0812 ");
        ok.setMajorName("计算机类");
        ok.setPredictScore(320);
        assertThat(intentService.save(userId, ok).getMajorCode()).isEqualTo("0812");
    }

    @Test
    @DisplayName("推荐降级（审查 P2-14/P2-2）：超时返回热门榜单（degraded=true）且不写入缓存，恢复后立即返回正常结果")
    void degradedResultIsNotCachedAndHotFallbackWorks() {
        recommendService.clearCache();
        Long userId = registerUser("deg_user", "deg12345");
        saveIntent(userId);
        long originalTimeout = recommendProperties.getTimeoutMs();
        int originalHotTtl = recommendProperties.getHotCacheSeconds();
        try {
            recommendProperties.setTimeoutMs(0);
            recommendProperties.setHotCacheSeconds(0);
            List<RecommendItem> degraded = recommendService.recommend(userId, null);
            assertThat(degraded).isNotEmpty();
            assertThat(degraded).allMatch(RecommendItem::degraded);
            assertThat(degraded.get(0).reasons().get(0)).contains("降级说明");
            // 降级结果不写用户分桶缓存
            assertThat(recommendService.cacheStats().get("entries")).isEqualTo(0);
            // 降级榜单不落推荐历史
            assertThat(recommendService.history(userId, 20)).isEmpty();

            // 恢复正常超时：立即走正常计算，而不是命中降级结果
            recommendProperties.setTimeoutMs(originalTimeout);
            List<RecommendItem> normal = recommendService.recommend(userId, null);
            assertThat(normal).isNotEmpty();
            assertThat(normal).allMatch(i -> !i.degraded());
            assertThat((Integer) recommendService.cacheStats().get("entries")).isEqualTo(1);
            assertThat(recommendService.history(userId, 20)).isNotEmpty();
        } finally {
            recommendProperties.setTimeoutMs(originalTimeout);
            recommendProperties.setHotCacheSeconds(originalHotTtl);
        }
    }

    @Autowired
    private com.kaoyan.platform.config.RecommendProperties recommendProperties;

    @Test
    @DisplayName("用户行为唯一约束（2027-01-01）：收藏 toggle 原子往返、浏览 upsert 单行、类型互不干扰")
    void behaviorUniqueUpsertAndFavoriteToggle() {
        Long userId = registerUser("beh_user", "beh12345");
        // 收藏 toggle：未收藏 → 收藏(true) → 取消(false)，行数随之 1 → 0
        assertThat(behaviorService.toggleFavorite(userId, 1L)).isTrue();
        assertThat(behaviorService.isFavorite(userId, 1L)).isTrue();
        assertThat(countBehavior(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_FAVORITE)).isEqualTo(1L);
        assertThat(behaviorService.toggleFavorite(userId, 1L)).isFalse();
        assertThat(behaviorService.isFavorite(userId, 1L)).isFalse();
        assertThat(countBehavior(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_FAVORITE)).isEqualTo(0L);

        // 浏览重复记录只保留一行（upsert 刷新时间），history 每校一条
        behaviorService.record(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_VIEW);
        behaviorService.record(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_VIEW);
        behaviorService.record(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_VIEW);
        assertThat(countBehavior(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_VIEW)).isEqualTo(1L);
        assertThat(behaviorService.history(userId, 20)).hasSize(1);

        // 同一院校的收藏与浏览互不覆盖（唯一键含 behavior_type）
        assertThat(behaviorService.toggleFavorite(userId, 1L)).isTrue();
        assertThat(countBehavior(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_FAVORITE)).isEqualTo(1L);
        assertThat(countBehavior(userId, 1L, com.kaoyan.platform.entity.UserBehavior.TYPE_VIEW)).isEqualTo(1L);
        assertThat(behaviorService.favorites(userId)).hasSize(1);
        assertThat(behaviorService.history(userId, 20)).hasSize(1);
    }

    @Test
    @DisplayName("行为写入事务路径（2027-01-02）：写事务模板 READ COMMITTED、用户行锁可执行、唯一约束与 upsert 刷新")
    void behaviorWriteTransactionPath() throws Exception {
        // 写事务模板必须显式 READ COMMITTED：跨实例消除唯一索引 gap 死锁的关键配置（退回 REPEATABLE READ 会复现死锁）
        Field txField = BehaviorService.class.getDeclaredField("writeTxTemplate");
        txField.setAccessible(true);
        TransactionTemplate tx = (TransactionTemplate) txField.get(behaviorService);
        assertThat(tx.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);

        Long userId = registerUser("beh_tx_user", "beh12345");

        // 跨实例锁入口：事务内 SELECT id FROM sys_user WHERE id=? FOR UPDATE，存在返回主键、不存在返回 null
        assertThat(sysUserMapper.lockById(userId)).isEqualTo(userId);
        assertThat(sysUserMapper.lockById(-999L)).isNull();

        // 原子 toggle 连续多轮：返回值严格交替，任意时刻最多一行
        for (int i = 0; i < 5; i++) {
            boolean expected = (i % 2 == 0);
            assertThat(behaviorService.toggleFavorite(userId, 1L)).isEqualTo(expected);
            assertThat(behaviorService.isFavorite(userId, 1L)).isEqualTo(expected);
            assertThat(countBehavior(userId, 1L, UserBehavior.TYPE_FAVORITE)).isEqualTo(expected ? 1L : 0L);
        }
        // 第 6 次取消，恢复未收藏
        assertThat(behaviorService.toggleFavorite(userId, 1L)).isFalse();

        // record 单行 upsert：首次插入，再次写入命中 touch 分支刷新时间且不新增行
        behaviorService.record(userId, 2L, UserBehavior.TYPE_VIEW);
        LocalDateTime firstTime = behaviorTime(userId, 2L, UserBehavior.TYPE_VIEW);
        Thread.sleep(30L);
        behaviorService.record(userId, 2L, UserBehavior.TYPE_VIEW);
        LocalDateTime secondTime = behaviorTime(userId, 2L, UserBehavior.TYPE_VIEW);
        assertThat(countBehavior(userId, 2L, UserBehavior.TYPE_VIEW)).isEqualTo(1L);
        assertThat(secondTime).isAfter(firstTime);

        // 数据库层唯一约束真实存在：直接插入相同 (user, school, type) 第二行必须被拒绝
        userBehaviorMapper.insert(behaviorRow(userId, 3L, UserBehavior.TYPE_FAVORITE));
        assertThatThrownBy(() -> userBehaviorMapper.insert(behaviorRow(userId, 3L, UserBehavior.TYPE_FAVORITE)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("行为写入并发回归（2027-01-02）：8 线程同键 toggle 经写事务串行化，无异常、无重复行、严格交替")
    void behaviorConcurrentToggleRunsThroughWriteTransaction() throws Exception {
        Long userId = registerUser("beh_conc_user", "beh12345");
        int threads = 8;
        int rounds = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    int trues = 0;
                    for (int r = 0; r < rounds; r++) {
                        if (behaviorService.toggleFavorite(userId, 4L)) {
                            trues++;
                        }
                    }
                    return trues;
                }));
            }
            start.countDown();
            int totalTrue = 0;
            for (Future<Integer> f : futures) {
                totalTrue += f.get(30, TimeUnit.SECONDS);
            }
            // 64 次偶数往返严格交替（一半返回 true），最终未收藏且不留重复行
            assertThat(totalTrue).isEqualTo(threads * rounds / 2);
            assertThat(behaviorService.isFavorite(userId, 4L)).isFalse();
            assertThat(countBehavior(userId, 4L, UserBehavior.TYPE_FAVORITE)).isEqualTo(0L);
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
            userBehaviorMapper.delete(new LambdaQueryWrapper<UserBehavior>()
                    .eq(UserBehavior::getUserId, userId));
            sysUserMapper.deleteById(userId);
        }
    }

    private UserBehavior behaviorRow(Long userId, Long schoolId, int type) {
        UserBehavior row = new UserBehavior();
        row.setUserId(userId);
        row.setSchoolId(schoolId);
        row.setBehaviorType(type);
        row.setCreateTime(LocalDateTime.now());
        return row;
    }

    private LocalDateTime behaviorTime(Long userId, Long schoolId, int type) {
        UserBehavior row = userBehaviorMapper.selectOne(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getSchoolId, schoolId)
                .eq(UserBehavior::getBehaviorType, type));
        return row == null ? null : row.getCreateTime();
    }

    private Long countBehavior(Long userId, Long schoolId, int type) {
        return userBehaviorMapper.selectCount(new LambdaQueryWrapper<com.kaoyan.platform.entity.UserBehavior>()
                .eq(com.kaoyan.platform.entity.UserBehavior::getUserId, userId)
                .eq(com.kaoyan.platform.entity.UserBehavior::getSchoolId, schoolId)
                .eq(com.kaoyan.platform.entity.UserBehavior::getBehaviorType, type));
    }

    private Long registerUser(String username, String password) {
        Map<String, Object> result = authService.register(username, password, username);
        @SuppressWarnings("unchecked")
        Map<String, Object> user = (Map<String, Object>) result.get("user");
        return ((Number) user.get("id")).longValue();
    }

    private void saveIntent(Long userId) {
        com.kaoyan.platform.entity.UserIntent intent = new com.kaoyan.platform.entity.UserIntent();
        intent.setUserId(userId);
        intent.setMajorCode("081200");
        intent.setMajorName("计算机科学与技术");
        intent.setPredictScore(320);
        intent.setTargetRegion("北京");
        intent.setPreferLevel("211");
        intent.setExpectExam("408 计算机学科专业基础");
        intentService.save(userId, intent);
    }

}
