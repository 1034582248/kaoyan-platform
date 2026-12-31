package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 历年录取数据（关联招生专业） */
@Data
@TableName("admission_data")
public class AdmissionData {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long enrollmentId;
    /** 年度 */
    private Integer year;
    /** 复试分数线（总分） */
    private Integer scoreLine;
    private Integer politicsLine;
    private Integer englishLine;
    private Integer majorLine;
    /** 报考人数 */
    private Integer applyNum;
    /** 实际录取人数 */
    private Integer actualNum;
}
