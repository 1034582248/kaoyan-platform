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
     * 列表筛选（专业名称/初试科目/学习方式等选择性条件路径）：按招生条件取命中院校 ID
     * （SQL 侧 DISTINCT 投影，最多返回院校数行）。只把 school_id 一列取回内存，
     * 不再把命中的全量专业行 selectList 进内存。
     *
     * <p>majorNames 为应用侧用专业名称字典模糊匹配出的命中名称集合（调用方已保证非空），
     * SQL 用 IN 走 idx_enrollment_major_name 回表，取代对全量行做 LIKE 的全表扫描：实测 12 万行下 300~700ms → 1~30ms。</p>
     *
     * <p>门类条件写成 {@code COALESCE(e.mldm, '') = #{mldm}}（语义与 {@code e.mldm = #{mldm}} 等价，NULL 仍不命中）：
     * 防止优化器在「门类 + 另一条件」时误选 (mldm, school_id) 索引扫描整个门类（12 万行中 08 门类占绝大多数，
     * 实测 400~500ms），裹一层表达式后由专业名称/专业代码索引驱动，降到 1~30ms。</p>
     */
    @Select("""
            <script>
            SELECT DISTINCT e.school_id
            FROM major_enrollment e
            <where>
              <if test="majorCode != null and majorCode != ''">
                AND e.major_code LIKE CONCAT(#{majorCode}, '%')
              </if>
              <if test="initialExam != null and initialExam != ''">
                AND e.initial_exam LIKE CONCAT('%', CONCAT(#{initialExam}, '%'))
              </if>
              <if test="year != null">
                AND e.year = #{year}
              </if>
              <if test="mldm != null and mldm != ''">
                AND COALESCE(e.mldm, '') = #{mldm}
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
                                           @Param("initialExam") String initialExam,
                                           @Param("year") Integer year,
                                           @Param("mldm") String mldm,
                                           @Param("xxfs") String xxfs,
                                           @Param("majorNames") List<String> majorNames);

    /**
     * 列表页当前页院校的展示行：在 SQL 侧用窗口函数对每所院校只取一行（专业代码完全命中优先、
     * 其次年度倒序、专业代码升序、id 升序），并附带该校命中专业数（按专业代码去重）。
     * 每页最多返回 pageSize 行，不再把每校全部专业行取回 Java 做挑选与分组统计。
     *
     * <p>入参已限定为当前页最多 50 所院校，最优执行方式是按 school_id IN 逐校取行（约 3ms）。
     * 门类条件同样写成 {@code COALESCE(e.mldm, '') = #{mldm}}，避免优化器改走 (mldm, school_id) 索引
     * 扫完整个门类再筛 50 所学校（12 万行 40~60ms → 2~4ms）。</p>
     */
    @Select("""
            <script>
            SELECT t.id, t.year, t.school_id, t.major_code, t.major_name, t.initial_exam, t.retest_exam,
                   t.plan_num, t.major_count
            FROM (
                SELECT e.id, e.year, e.school_id, e.major_code, e.major_name, e.initial_exam, e.retest_exam,
                       e.plan_num,
                       COUNT(DISTINCT e.major_code) OVER (PARTITION BY e.school_id) AS major_count,
                       ROW_NUMBER() OVER (
                           PARTITION BY e.school_id
                           ORDER BY <if test="majorCode != null and majorCode != ''">
                                        CASE WHEN e.major_code = #{majorCode} THEN 0 ELSE 1 END,</if>
                                    e.year DESC, e.major_code ASC, e.id ASC
                       ) AS rn
                FROM major_enrollment e
                WHERE e.school_id IN
                <foreach collection="schoolIds" item="sid" open="(" separator="," close=")">#{sid}</foreach>
                <if test="majorCode != null and majorCode != ''">
                  AND e.major_code LIKE CONCAT(#{majorCode}, '%')
                </if>
                <if test="initialExam != null and initialExam != ''">
                  AND e.initial_exam LIKE CONCAT('%', CONCAT(#{initialExam}, '%'))
                </if>
                <if test="year != null">
                  AND e.year = #{year}
                </if>
                <if test="mldm != null and mldm != ''">
                  AND COALESCE(e.mldm, '') = #{mldm}
                </if>
                <if test="xxfs != null and xxfs != ''">
                  AND e.xxfs = #{xxfs}
                </if>
                <if test="majorNames != null and majorNames.size() > 0">
                  AND e.major_name IN
                  <foreach collection="majorNames" item="mn" open="(" separator="," close=")">#{mn}</foreach>
                </if>
            ) t
            WHERE t.rn = 1
            </script>
            """)
    List<MajorEnrollment> pickForSchools(@Param("schoolIds") List<Long> schoolIds,
                                         @Param("majorCode") String majorCode,
                                         @Param("initialExam") String initialExam,
                                         @Param("year") Integer year,
                                         @Param("mldm") String mldm,
                                         @Param("xxfs") String xxfs,
                                         @Param("majorNames") List<String> majorNames);

    /** 招生表最大主键：导出按主键区间分块扫描的上界 */
    @Select("SELECT COALESCE(MAX(id), 0) FROM major_enrollment")
    long maxEnrollmentId();

    /**
     * 推荐召回：按专业代码前缀在 SQL 侧过滤，同校同专业只保留最新年度一行（同年份优先全日制、id 小者），
     * 最多返回 limit 行。全量目录（约 14 万专业行）下避免全表加载进内存。
     *
     * @param prefix 专业代码前缀（如 0812），空串表示不限定
     * @param limit  返回上限
     */
    @Select("""
            SELECT id, year, school_id, major_code, major_name, initial_exam, retest_exam, retest_note,
                   plan_num, tuition, dwzymc, xxfs, mldm, mlmc, yjxkdm, yjxkmc, data_source
            FROM (
                SELECT e.*,
                       ROW_NUMBER() OVER (
                           PARTITION BY e.school_id, e.major_code
                           ORDER BY e.year DESC,
                                    CASE WHEN e.xxfs = '全日制' THEN 0 ELSE 1 END,
                                    e.id ASC
                       ) AS rn
                FROM major_enrollment e
                WHERE e.major_code LIKE CONCAT(#{prefix}, '%')
            ) t
            WHERE t.rn = 1
            ORDER BY t.year DESC, t.school_id ASC, t.id ASC
            LIMIT #{limit}
            """)
    List<MajorEnrollment> recallLatest(@Param("prefix") String prefix, @Param("limit") int limit);

    /**
     * 降级热门榜单召回：同校同专业取最新年度一行，按历年平均报考人数降序返回（无报考数据的排后），
     * 最多返回 limit 行。不再无条件全表加载。
     */
    @Select("""
            SELECT id, year, school_id, major_code, major_name, initial_exam, retest_exam, retest_note,
                   plan_num, tuition, dwzymc, xxfs, mldm, mlmc, yjxkdm, yjxkmc, data_source
            FROM (
                SELECT e.*,
                       ROW_NUMBER() OVER (
                           PARTITION BY e.school_id, e.major_code
                           ORDER BY e.year DESC,
                                    CASE WHEN e.xxfs = '全日制' THEN 0 ELSE 1 END,
                                    e.id ASC
                       ) AS rn
                FROM major_enrollment e
            ) t
            LEFT JOIN (
                SELECT enrollment_id,
                       AVG(CASE WHEN apply_num > 0 THEN apply_num END) AS avg_apply
                FROM admission_data
                GROUP BY enrollment_id
            ) a ON a.enrollment_id = t.id
            WHERE t.rn = 1
            ORDER BY COALESCE(a.avg_apply, 0) DESC, t.id ASC
            LIMIT #{limit}
            """)
    List<MajorEnrollment> hotEnrollments(@Param("limit") int limit);
}
