package com.kaoyan.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.kaoyan.platform.entity.SchoolInfo;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface SchoolInfoMapper extends BaseMapper<SchoolInfo> {

    /**
     * 院校分页查询（含院校自身筛选与招生条件筛选）。招生条件有两条执行路径：
     *
     * <ul>
     *   <li><b>useExists = true</b>：把招生条件下推为相关 EXISTS 子查询。school_info 只有 1000 行左右，
     *       每校用 (mldm, school_id) / (school_id) 索引点查是否存在命中行即可，不再对全表 DISTINCT school_id
     *       （120k 行扫描 40~50ms）。仅用于门类 / 年度（及其组合）这类等值条件（实测 14 万行下 20~30ms）。</li>
     *   <li><b>useExists = false</b>：招生条件由调用方先用 {@code selectSchoolIdsByEnrollment} 在 SQL 侧
     *       DISTINCT 出命中院校 ID（专业代码前缀 / 专业名称 / 初试科目 / 学习方式分别走
     *       (major_code, school_id) / (major_name, school_id) / (initial_exam, school_id) / (xxfs, mldm, school_id)
     *       覆盖索引，5~10ms），再以 {@code id IN (...)} 分页。适用于专业代码前缀与其余非等值/低选择性条件
     *       ——相关 EXISTS 会逐校扫完该校全部招生行再判定不存在（审查 P2-8 实测 majorCode=9999 空结果 1.2s）。</li>
     * </ul>
     */
    @Select("""
            <script>
            SELECT * FROM school_info
            <where>
              <if test="keyword != null and keyword != ''">
                AND name LIKE CONCAT('%', CONCAT(#{keyword}, '%'))
              </if>
              <if test="province != null and province != ''">
                AND province = #{province}
              </if>
              <if test="level != null and level != ''">
                AND level = #{level}
              </if>
              <if test="eval != null and eval != ''">
                AND (discipline_eval = #{eval}
                     OR CONCAT(';', CONCAT(discipline_eval, ';')) LIKE CONCAT('%:', CONCAT(#{eval}, ';%')))
              </if>
              <if test="useExists">
                AND EXISTS (
                  SELECT 1 FROM major_enrollment e
                  WHERE e.school_id = school_info.id
                  <if test="majorCode != null and majorCode != ''">
                    AND e.major_code LIKE CONCAT(#{majorCode}, '%')
                  </if>
                  <if test="year != null">
                    AND e.year = #{year}
                  </if>
                  <if test="mldm != null and mldm != ''">
                    AND e.mldm = #{mldm}
                  </if>
                )
              </if>
              <if test="schoolIds != null and schoolIds.size() > 0">
                AND id IN
                <foreach collection="schoolIds" item="sid" open="(" separator="," close=")">#{sid}</foreach>
              </if>
            </where>
            ORDER BY name ASC, id ASC
            </script>
            """)
    IPage<SchoolInfo> selectSchoolPage(IPage<SchoolInfo> page,
                                       @Param("keyword") String keyword,
                                       @Param("province") String province,
                                       @Param("level") String level,
                                       @Param("eval") String eval,
                                       @Param("majorCode") String majorCode,
                                       @Param("year") Integer year,
                                       @Param("mldm") String mldm,
                                       @Param("useExists") boolean useExists,
                                       @Param("schoolIds") List<Long> schoolIds);
}
