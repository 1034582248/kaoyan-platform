package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 用户报考意向 */
@Data
@TableName("user_intent")
public class UserIntent {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** 目标专业代码，如 081200 */
    private String majorCode;
    /** 目标专业方向名称 */
    private String majorName;
    /** 本科院校 */
    private String undergradSchool;
    /** 预估初试成绩 */
    private Integer predictScore;
    /** 目标地区（省份），可为空 */
    private String targetRegion;
    /** 期望院校层次，可为空 */
    private String preferLevel;
    /** 期望初试科目，如 408 计算机学科专业基础 */
    private String expectExam;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
