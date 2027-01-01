package com.kaoyan.platform.service;

import com.kaoyan.platform.config.RecommendProperties;
import com.kaoyan.platform.dto.MajorOption;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 招生目录字典（应用侧快照）。
 *
 * <ul>
 *   <li>专业名称字典：去重专业名。列表「专业名称模糊」先在内存过滤出命中名称，再以 SQL {@code IN} 回表，
 *       不再对全量招生行做 {@code LIKE '%kw%'} 全表扫描；</li>
 *   <li>初试科目字典：去重初试科目文本，列表「初试科目包含」同样先在内存过滤再 {@code IN} 回表
 *       （替代无索引的 {@code initial_exam LIKE '%408%'} 全表扫描，审查 P1-5）；</li>
 *   <li>专业选项字典：按专业代码聚合后的（名称/门类/门类名/覆盖院校数）。专业选项搜索在内存完成
 *       关键词匹配、门类过滤、排序与截断，不再每次对全量招生行 {@code GROUP BY major_code}。</li>
 * </ul>
 *
 * <p>三者都是对全表聚合/去重的结果（12 万行直接 SQL 约 0.4~0.8s），所以按<b>统一目录版本</b>缓存
 * （{@link CatalogVersionService}：管理端写入时显式递增的 epoch + DB 派生的 (最新年度, MAX(id))）：
 * 每 {@code kaoyan.recommend.catalog-check-seconds} 秒校验一次版本，版本变化后自动重建；
 * 显式 bump 立即失效；{@code catalog-check-seconds <= 0}（测试）时每次请求重建。</p>
 */
@Service
@RequiredArgsConstructor
public class MajorDictService {

    private final MajorEnrollmentMapper enrollmentMapper;
    private final RecommendProperties props;
    private final CatalogVersionService catalogVersionService;

    private record Snapshot<T>(CatalogVersionService.Version version, long loadedAt, T data) {
    }

    private volatile Snapshot<List<String>> nameSnapshot;
    private volatile Snapshot<List<String>> examSnapshot;
    private volatile Snapshot<List<OptionEntry>> optionSnapshot;

    /**
     * 专业选项字典条目（按专业代码聚合）：names 保留该代码下的全部专业名称，关键词可命中任一名称；
     * majorName/mldm/mlmc 取 MIN（与原 SQL 聚合口径一致），schoolCount 为覆盖院校数（school_id 去重）。
     */
    private record OptionEntry(String majorCode, String majorName, String mldm, String mlmc,
                               Integer schoolCount, List<String> names) {
    }

    /**
     * 按关键词在专业名称字典中做包含匹配（等价于 SQL {@code major_name LIKE '%kw%'}，作用在去重名称集合上）。
     * 命中数量不设硬上限，调用方按 {@code major-name-max-names} 决定是否提示「关键词过于宽泛」。
     */
    public List<String> matchNames(String keyword) {
        return containsAny(nameDict(), keyword);
    }

    /** 按关键词在初试科目字典中做包含匹配（等价于 SQL {@code initial_exam LIKE '%kw%'}） */
    public List<String> matchExamNames(String keyword) {
        return containsAny(examDict(), keyword);
    }

    /**
     * 专业选项搜索：关键词匹配专业代码或名称（包含匹配）、门类等值过滤，
     * 按覆盖院校数降序、专业代码升序排序后取前 limit 条。
     */
    public List<MajorOption> searchOptions(String keyword, String mldm, int limit) {
        List<OptionEntry> all = options();
        List<MajorOption> hits = new ArrayList<>();
        for (OptionEntry o : all) {
            if (mldm != null && !mldm.equals(o.mldm())) {
                continue;
            }
            if (keyword != null && !contains(o.majorCode(), keyword) && !matchesAnyName(o.names(), keyword)) {
                continue;
            }
            MajorOption m = new MajorOption();
            m.setMajorCode(o.majorCode());
            m.setMajorName(o.majorName());
            m.setMldm(o.mldm());
            m.setMlmc(o.mlmc());
            m.setSchoolCount(o.schoolCount());
            hits.add(m);
        }
        hits.sort(Comparator.comparing((MajorOption o) -> o.getSchoolCount() == null ? 0 : o.getSchoolCount())
                .reversed()
                .thenComparing(MajorOption::getMajorCode, Comparator.nullsLast(Comparator.naturalOrder())));
        return hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : hits;
    }

    /** 专业名称字典快照：目录版本变化或校验间隔到期即重建（去重名称查询约 1~20ms） */
    private List<String> nameDict() {
        Snapshot<List<String>> snap = nameSnapshot;
        if (fresh(snap, true)) {
            return snap.data();
        }
        synchronized (this) {
            snap = nameSnapshot;
            if (fresh(snap, true)) {
                return snap.data();
            }
            CatalogVersionService.Version v = currentVersion();
            List<String> names = List.copyOf(enrollmentMapper.distinctMajorNames());
            nameSnapshot = new Snapshot<>(v, System.currentTimeMillis(), names);
            return names;
        }
    }

    /** 初试科目字典快照：同上（去重科目文本种数远小于行数） */
    private List<String> examDict() {
        Snapshot<List<String>> snap = examSnapshot;
        if (fresh(snap, true)) {
            return snap.data();
        }
        synchronized (this) {
            snap = examSnapshot;
            if (fresh(snap, true)) {
                return snap.data();
            }
            CatalogVersionService.Version v = currentVersion();
            List<String> exams = List.copyOf(enrollmentMapper.distinctInitialExams());
            examSnapshot = new Snapshot<>(v, System.currentTimeMillis(), exams);
            return exams;
        }
    }

    /**
     * 专业选项快照：仅当目录版本变化（或尚未加载 / catalog-check-seconds <= 0）时全量聚合一次。
     * 版本未变时不做周期性重建——全表 GROUP BY 在 12 万行上约 0.3~0.4s，不应每分钟白跑一次。
     */
    private List<OptionEntry> options() {
        Snapshot<List<OptionEntry>> snap = optionSnapshot;
        if (fresh(snap, false)) {
            return snap.data();
        }
        synchronized (this) {
            snap = optionSnapshot;
            if (fresh(snap, false)) {
                return snap.data();
            }
            CatalogVersionService.Version v = currentVersion();
            List<OptionEntry> opts = loadOptions();
            optionSnapshot = new Snapshot<>(v, System.currentTimeMillis(), opts);
            return opts;
        }
    }

    /**
     * 加载专业选项字典：两条聚合 SQL（按「专业代码+名称」分组取名称/门类 + 按代码统计覆盖院校数），
     * 在内存按专业代码合并。12 万行约 0.3~0.4s，仅在目录版本变化时执行。
     */
    private List<OptionEntry> loadOptions() {
        Map<String, Integer> counts = new HashMap<>();
        for (MajorOption c : enrollmentMapper.majorOptionSchoolCounts()) {
            counts.put(c.getMajorCode(), c.getSchoolCount());
        }
        Map<String, OptionEntryBuilder> byCode = new LinkedHashMap<>();
        for (MajorOption g : enrollmentMapper.majorOptionNameGroups()) {
            byCode.computeIfAbsent(g.getMajorCode(), OptionEntryBuilder::new)
                    .merge(g.getMajorName(), g.getMldm(), g.getMlmc());
        }
        List<OptionEntry> result = new ArrayList<>(byCode.size());
        for (OptionEntryBuilder b : byCode.values()) {
            result.add(b.build(counts.get(b.majorCode)));
        }
        return List.copyOf(result);
    }

    /** 合并同一专业代码下的多个名称分组：名称全量保留，展示名/门类/门类名取 MIN（忽略 NULL，同 SQL MIN） */
    private static final class OptionEntryBuilder {
        private final String majorCode;
        private final List<String> names = new ArrayList<>();
        private String minName;
        private String minMldm;
        private String minMlmc;

        private OptionEntryBuilder(String majorCode) {
            this.majorCode = majorCode;
        }

        private void merge(String name, String mldm, String mlmc) {
            names.add(name);
            minName = minOf(minName, name);
            minMldm = minOf(minMldm, mldm);
            minMlmc = minOf(minMlmc, mlmc);
        }

        private OptionEntry build(Integer schoolCount) {
            return new OptionEntry(majorCode, minName, minMldm, minMlmc, schoolCount, List.copyOf(names));
        }

        private static String minOf(String a, String b) {
            if (a == null) {
                return b;
            }
            if (b == null) {
                return a;
            }
            return a.compareTo(b) <= 0 ? a : b;
        }
    }

    /**
     * 快照是否仍可直接使用。
     *
     * @param reloadOnTtl 校验间隔到期但目录版本未变时是否也重建（名称/科目字典重建便宜，是；选项快照重建昂贵，否）
     */
    private <T> boolean fresh(Snapshot<T> snap, boolean reloadOnTtl) {
        if (snap == null) {
            return false;
        }
        long ttl = ttlMillis();
        if (ttl <= 0) {
            // 显式关闭缓存（测试/验证场景）：每次请求重建，新增/修改立即可见
            return false;
        }
        if (!currentVersion().equals(snap.version())) {
            return false;
        }
        return !reloadOnTtl || System.currentTimeMillis() - snap.loadedAt < ttl;
    }

    /** 当前目录版本：统一由 CatalogVersionService 提供（epoch 即时生效，DB 派生部分按校验间隔节流） */
    private CatalogVersionService.Version currentVersion() {
        return catalogVersionService.current(ttlMillis());
    }

    private long ttlMillis() {
        return Math.max(0, props.getCatalogCheckSeconds()) * 1000L;
    }

    private List<String> containsAny(List<String> dict, String keyword) {
        List<String> matched = new ArrayList<>();
        for (String s : dict) {
            if (s != null && s.contains(keyword)) {
                matched.add(s);
            }
        }
        return matched;
    }

    private boolean contains(String text, String keyword) {
        return text != null && text.contains(keyword);
    }

    private boolean matchesAnyName(List<String> names, String keyword) {
        for (String n : names) {
            if (contains(n, keyword)) {
                return true;
            }
        }
        return false;
    }
}
