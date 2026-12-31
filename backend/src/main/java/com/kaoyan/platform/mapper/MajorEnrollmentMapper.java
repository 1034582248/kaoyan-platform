package com.kaoyan.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kaoyan.platform.dto.MajorOption;
import com.kaoyan.platform.entity.MajorEnrollment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface MajorEnrollmentMapper extends BaseMapper<MajorEnrollment> {

    /**
     * 专业选项搜索（意向页专业搜索选择器）：在 SQL 侧按专业代码/名称模糊过滤、按门类过滤，
     * 按专业代码去重后按覆盖院校数降序返回，避免把全量专业行加载进内存。
     *
     * @param keyword 专业代码或名称关键词，可为空
     * @param mldm    门类代码（如 08），可为空
     * @param limit   返回上限
     */
    @Select("""
            <script>
            SELECT major_code, MIN(major_name) AS major_name, MIN(mldm) AS mldm, MIN(mlmc) AS mlmc,
                   COUNT(DISTINCT school_id) AS school_count
            FROM major_enrollment
            <where>
              <if test="keyword != null and keyword != ''">
                AND (major_code LIKE CONCAT('%', CONCAT(#{keyword}, '%'))
                     OR major_name LIKE CONCAT('%', CONCAT(#{keyword}, '%')))
              </if>
              <if test="mldm != null and mldm != ''">
                AND mldm = #{mldm}
              </if>
            </where>
            GROUP BY major_code
            ORDER BY school_count DESC, major_code ASC
            LIMIT #{limit}
            </script>
            """)
    List<MajorOption> searchMajorOptions(@Param("keyword") String keyword, @Param("mldm") String mldm,
                                          @Param("limit") int limit);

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
