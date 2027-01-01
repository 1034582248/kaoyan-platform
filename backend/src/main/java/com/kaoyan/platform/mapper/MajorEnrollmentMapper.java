package com.kaoyan.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kaoyan.platform.dto.MajorOption;
import com.kaoyan.platform.entity.MajorEnrollment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface MajorEnrollmentMapper extends BaseMapper<MajorEnrollment> {

    /**
     * 专业选项快照（一）：按（专业代码, 专业名称）分组，门类/门类名取 MIN。
     * 同一专业代码若存在名称变体，则保留各名称分组，使关键词可按任一名称命中；
     * 展示用专业名称取组内 MIN（与原 SQL 的 MIN(major_name) 口径一致）。
     */
    @Select("""
            SELECT major_code, major_name, MIN(mldm) AS mldm, MIN(mlmc) AS mlmc
            FROM major_enrollment
            GROUP BY major_code, major_name
            """)
    List<MajorOption> majorOptionNameGroups();

    /** 专业选项快照（二）：按专业代码统计覆盖院校数（school_id 去重，同一院校多个名称只计一次） */
    @Select("""
            SELECT major_code, COUNT(DISTINCT school_id) AS school_count
            FROM major_enrollment
            GROUP BY major_code
            """)
    List<MajorOption> majorOptionSchoolCounts();

    /** 当前目录年度（最新招生年度）：推荐缓存按目录年度失效的版本号来源 */
    @Select("SELECT MAX(year) FROM major_enrollment")
    Integer latestCatalogYear();

    /**
     * 专业名称字典：去重后的全部专业名称（值域为专业名称种数，走 idx_enrollment_major_name 的松散索引扫描，约 1ms）。
     * 供列表「专业名称模糊搜索」在应用侧先过滤出命中名称，再用 IN 回表查询，避免对全量招生行做 LIKE 全表扫描。
     */
    @Select("SELECT DISTINCT major_name FROM major_enrollment WHERE major_name IS NOT NULL AND major_name <> ''")
    List<String> distinctMajorNames();

    /**
     * 初试科目字典：去重后的全部初试科目文本（值域为科目种数）。列表「初试科目包含」先在应用侧过滤命中科目，
     * 再以 {@code initial_exam IN (...)} 走 idx_enrollment_initial_exam 回表，替代无索引的 LIKE '%408%' 全表扫描。
     */
    @Select("SELECT DISTINCT initial_exam FROM major_enrollment WHERE initial_exam IS NOT NULL AND initial_exam <> ''")
    List<String> distinctInitialExams();

    /**
     * 列表筛选（专业名称/初试科目/学习方式等选择性条件路径）：按招生条件取命中院校 ID
     * （SQL 侧 DISTINCT 投影，最多返回院校数行）。只把 school_id 一列取回内存，
     * 不再把命中的全量专业行 selectList 进内存。
     *
     * <p>majorNames 为应用侧用专业名称字典模糊匹配出的命中名称集合（调用方已保证非空），
     * SQL 用 IN 走 idx_enrollment_major_name 回表，取代对全量行做 LIKE 的全表扫描：实测 12 万行下 300~700ms → 1~30ms；
     * examNames 同理（初试科目字典过滤后的命中科目文本集合，走 idx_enrollment_initial_exam 回表）。</p>
     *
     * <p>门类条件保持标准写法 {@code e.mldm = #{mldm}}（审查 P2-5：不再用 COALESCE(e.mldm,'') 包裹列——
     * 那是 H2 优化器专用补丁，会阻断 MySQL 对 (mldm, school_id) 索引的使用）。H2 下若出现 (mldm, school_id)
     * 索引误选，通过「先 DISTINCT school_id 再 IN 分页」路径选择与派生表结构规避，而不是改写列表达式。</p>
     */
    @Select("""
            <script>
            SELECT DISTINCT e.school_id
            FROM major_enrollment e
            <where>
              <if test="majorCode != null and majorCode != ''">
                AND e.major_code LIKE CONCAT(#{majorCode}, '%')
              </if>
              <if test="examNames != null and examNames.size() > 0">
                AND e.initial_exam IN
                <foreach collection="examNames" item="en" open="(" separator="," close=")">#{en}</foreach>
              </if>
              <if test="year != null">
                AND e.year = #{year}
              </if>
              <if test="mldm != null and mldm != ''">
                AND e.mldm = #{mldm}
              </if>
              <if test="xxfs != null and xxfs != ''">
                AND e.xxfs = #{xxfs}
              </if>
              <if test="majorNames != null and majorNames.size() > 0">
                AND e.major_name IN
                <foreach collection="majorNames" item="mn" open="(" separator="," close=")">#{mn}</foreach>
              </if>
            </where>
            </script>
            """)
    List<Long> selectSchoolIdsByEnrollment(@Param("majorCode") String majorCode,
                                           @Param("examNames") List<String> examNames,
                                           @Param("year") Integer year,
                                           @Param("mldm") String mldm,
                                           @Param("xxfs") String xxfs,
                                           @Param("majorNames") List<String> majorNames);

    /**
     * 列表页当前页院校的展示行：每所院校只取一行（专业代码完全命中优先、其次年度倒序、专业代码升序、id 升序），
     * 并附带该校命中专业数（按专业代码去重）。每页最多返回 pageSize 行。
     *
     * <p>实现（2027-01-01 MySQL 8 全量 14 万行实测后改写）：
     * <ul>
     *   <li>命中专业数：{@code GROUP BY school_id} 的 {@code COUNT(DISTINCT major_code)}（走
     *       (school_id, mldm, major_code, year) 覆盖索引，50 校约 4ms）；</li>
     *   <li>展示行：每校一条相关子查询按展示排序取 Top-1 主键，再按主键回表取整行（每页 50 次主键点查）。</li>
     * </ul>
     * 旧实现对本页院校全部命中行（如 50 校 × 门类 08 约 3000 行）开三个窗口函数（双向 {@code DENSE_RANK}
     * 计专业数 + {@code ROW_NUMBER} 取展示行），MySQL 每个窗口都要把整行物化进临时表并再扫一遍，
     * 3000 行约 80ms，使「size50 + 门类」分页在 MySQL 上 P95 达 115ms；改写后同页 SQL 约 13ms，结果与旧实现逐行一致
     * （已对 9 种筛选组合比对）。旧实现里 MySQL 8 不支持 {@code COUNT(DISTINCT ...) OVER (...)} 的问题也随之一并消失。</li>
     * <p>子查询在 SQL 中出现三处（计数 e3、取主键 e2、回表 e），筛选条件需保持一致；
     * 入参已限定为当前页最多 50 所院校。</p>
     */
    @Select("""
            <script>
            SELECT e.id, e.year, e.school_id, e.major_code, e.major_name, e.initial_exam, e.retest_exam,
                   e.plan_num, t.major_count
            FROM (
                SELECT mc.school_id, mc.major_count, (
                    SELECT e2.id
                    FROM major_enrollment e2
                    WHERE e2.school_id = mc.school_id
                    <if test="majorCode != null and majorCode != ''">
                      AND e2.major_code LIKE CONCAT(#{majorCode}, '%')
                    </if>
                    <if test="examNames != null and examNames.size() > 0">
                      AND e2.initial_exam IN
                      <foreach collection="examNames" item="en" open="(" separator="," close=")">#{en}</foreach>
                    </if>
                    <if test="year != null">
                      AND e2.year = #{year}
                    </if>
                    <if test="mldm != null and mldm != ''">
                      AND e2.mldm = #{mldm}
                    </if>
                    <if test="xxfs != null and xxfs != ''">
                      AND e2.xxfs = #{xxfs}
                    </if>
                    <if test="majorNames != null and majorNames.size() > 0">
                      AND e2.major_name IN
                      <foreach collection="majorNames" item="mn" open="(" separator="," close=")">#{mn}</foreach>
                    </if>
                    ORDER BY <if test="majorCode != null and majorCode != ''">
                                 CASE WHEN e2.major_code = #{majorCode} THEN 0 ELSE 1 END,</if>
                             e2.year DESC, e2.major_code ASC, e2.id ASC
                    LIMIT 1
                ) AS pick_id
                FROM (
                    SELECT e3.school_id, COUNT(DISTINCT e3.major_code) AS major_count
                    FROM major_enrollment e3
                    WHERE e3.school_id IN
                    <foreach collection="schoolIds" item="sid" open="(" separator="," close=")">#{sid}</foreach>
                    <if test="majorCode != null and majorCode != ''">
                      AND e3.major_code LIKE CONCAT(#{majorCode}, '%')
                    </if>
                    <if test="examNames != null and examNames.size() > 0">
                      AND e3.initial_exam IN
                      <foreach collection="examNames" item="en" open="(" separator="," close=")">#{en}</foreach>
                    </if>
                    <if test="year != null">
                      AND e3.year = #{year}
                    </if>
                    <if test="mldm != null and mldm != ''">
                      AND e3.mldm = #{mldm}
                    </if>
                    <if test="xxfs != null and xxfs != ''">
                      AND e3.xxfs = #{xxfs}
                    </if>
                    <if test="majorNames != null and majorNames.size() > 0">
                      AND e3.major_name IN
                      <foreach collection="majorNames" item="mn" open="(" separator="," close=")">#{mn}</foreach>
                    </if>
                    GROUP BY e3.school_id
                ) mc
            ) t
            JOIN major_enrollment e ON e.id = t.pick_id
            </script>
            """)
    List<MajorEnrollment> pickForSchools(@Param("schoolIds") List<Long> schoolIds,
                                         @Param("majorCode") String majorCode,
                                         @Param("examNames") List<String> examNames,
                                         @Param("year") Integer year,
                                         @Param("mldm") String mldm,
                                         @Param("xxfs") String xxfs,
                                         @Param("majorNames") List<String> majorNames);

    /** 招生表最大主键：导出按主键区间分块扫描的上界 */
    @Select("SELECT COALESCE(MAX(id), 0) FROM major_enrollment")
    long maxEnrollmentId();

    /**
     * 推荐召回（按专业代码前缀）：<b>每所院校只取最匹配的一行</b>——专业代码与意向代码完全一致优先，
     * 其次当前目录年度优先、年度倒序、全日制优先、专业代码升序、id 升序。
     *
     * <p>审查 P2-1：旧实现「同校同专业取最新后 ORDER BY year DESC, school_id ASC LIMIT 500」在 14 万行下
     * 500 条全落在 school_id 最小的几十所学校，其余 900 多所永不进入候选。改为按 school_id 分区取 Top-1 后，
     * 候选行数上界 = 院校总数（约 1000），{@code recall-limit} 默认 1000 可覆盖全部院校；若院校数超过上限，
     * 以 MOD(school_id × 2654435761 + 97, 10007)（黄金比例乘数）哈希顺序截断（而非按 school_id 顺序），
     * 保证截断在各院校间近似均匀，不再系统性偏向低 id 学校。</p>
     * <p>审查 P2-4：年度排序把「当前目录年度优先」放在最前，避免引用过期年度目录；全日制优先保留，
     * 仅有非全日制目录的院校仍会召回其非全日制行（不再像旧 dedup 那样一律丢弃非全日制）。</p>
     */
    @Select("""
            SELECT t.id, t.year, t.school_id, t.major_code, t.major_name, t.initial_exam, t.retest_exam, t.retest_note,
                   t.plan_num, t.tuition, t.dwzymc, t.xxfs, t.mldm, t.mlmc, t.yjxkdm, t.yjxkmc, t.data_source
            FROM (
                SELECT e.*,
                       ROW_NUMBER() OVER (
                           PARTITION BY e.school_id
                           ORDER BY CASE WHEN e.major_code = #{majorCode} THEN 0 ELSE 1 END,
                                    CASE WHEN e.year = #{latestYear} THEN 0 ELSE 1 END,
                                    e.year DESC,
                                    CASE WHEN e.xxfs = '全日制' THEN 0 ELSE 1 END,
                                    e.major_code ASC, e.id ASC
                       ) AS rn
                FROM major_enrollment e
                WHERE e.major_code LIKE CONCAT(#{prefix}, '%')
            ) t
            WHERE t.rn = 1
            ORDER BY MOD(t.school_id * 2654435761 + 97, 10007) ASC, t.school_id ASC
            LIMIT #{limit}
            """)
    List<MajorEnrollment> recallByPrefix(@Param("prefix") String prefix,
                                          @Param("majorCode") String majorCode,
                                          @Param("latestYear") Integer latestYear,
                                          @Param("limit") int limit);

    /**
     * 推荐召回（门类回退）：专业类前缀无任何命中时按学科门类（mldm）放宽召回，同样每所院校只取一行
     * （当前目录年度优先、年度倒序、全日制优先），候选规模上界 = 门类下院校数，不再对整门类开窗后按 id 截断。
     */
    @Select("""
            SELECT t.id, t.year, t.school_id, t.major_code, t.major_name, t.initial_exam, t.retest_exam, t.retest_note,
                   t.plan_num, t.tuition, t.dwzymc, t.xxfs, t.mldm, t.mlmc, t.yjxkdm, t.yjxkmc, t.data_source
            FROM (
                SELECT e.*,
                       ROW_NUMBER() OVER (
                           PARTITION BY e.school_id
                           ORDER BY CASE WHEN e.year = #{latestYear} THEN 0 ELSE 1 END,
                                    e.year DESC,
                                    CASE WHEN e.xxfs = '全日制' THEN 0 ELSE 1 END,
                                    e.major_code ASC, e.id ASC
                       ) AS rn
                FROM major_enrollment e
                WHERE e.mldm = #{gate}
            ) t
            WHERE t.rn = 1
            ORDER BY MOD(t.school_id * 2654435761 + 97, 10007) ASC, t.school_id ASC
            LIMIT #{limit}
            """)
    List<MajorEnrollment> recallByGate(@Param("gate") String gate,
                                        @Param("latestYear") Integer latestYear,
                                        @Param("limit") int limit);

    /**
     * 降级热门榜单召回（审查 P2-2）：限定在目录年度 {@code year}、仅限配置的热门门类 {@code gates}，
     * 只聚合这些招生行的报考人数；每校取热度最高的一行（同校多专业只留最热），按平均报考人数降序返回。
     * 不再对全表 major_enrollment 开窗 + 全表 admission_data 聚合（"越降级越慢"），SQL 成本与目录总量脱钩。
     */
    @Select("""
            <script>
            SELECT t.id, t.year, t.school_id, t.major_code, t.major_name, t.initial_exam, t.retest_exam, t.retest_note,
                   t.plan_num, t.tuition, t.dwzymc, t.xxfs, t.mldm, t.mlmc, t.yjxkdm, t.yjxkmc, t.data_source
            FROM (
                SELECT e.*,
                       COALESCE(a.avg_apply, 0) AS heat,
                       ROW_NUMBER() OVER (
                           PARTITION BY e.school_id
                           ORDER BY COALESCE(a.avg_apply, 0) DESC,
                                    CASE WHEN e.xxfs = '全日制' THEN 0 ELSE 1 END,
                                    e.year DESC, e.id ASC
                       ) AS rn
                FROM major_enrollment e
                LEFT JOIN (
                    SELECT ad.enrollment_id,
                           AVG(CASE WHEN ad.apply_num > 0 THEN ad.apply_num END) AS avg_apply
                    FROM admission_data ad
                    WHERE ad.enrollment_id IN (
                        SELECT id FROM major_enrollment
                        WHERE year = #{year}
                        <if test="gates != null and gates.size() > 0">
                          AND mldm IN
                          <foreach collection="gates" item="g" open="(" separator="," close=")">#{g}</foreach>
                        </if>
                    )
                    GROUP BY ad.enrollment_id
                ) a ON a.enrollment_id = e.id
                WHERE e.year = #{year}
                <if test="gates != null and gates.size() > 0">
                  AND e.mldm IN
                  <foreach collection="gates" item="g" open="(" separator="," close=")">#{g}</foreach>
                </if>
            ) t
            WHERE t.rn = 1
            ORDER BY t.heat DESC, t.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<MajorEnrollment> hotEnrollments(@Param("year") Integer year,
                                         @Param("gates") List<String> gates,
                                         @Param("limit") int limit);
}
