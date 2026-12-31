package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;


/**
 * 招生专业（考研信息主表）：唯一键 = 招生年度 + 培养单位 + 专业代码
 */
@Data
@TableName("major_enrollment")
public class MajorEnrollment {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 招生年度 */
    private Integer year;
    private Long schoolId;
    /** 专业代码，如 081200 */
    private String majorCode;
    private String majorName;
    /** 初试科目，如 408 计算机学科专业基础 */
    private String initialExam;
    /** 复试科目，如 548 计算机综合（上机） */
    private String retestExam;
    /** 考纲/参考书说明（官方未公布时标注） */
    private String retestNote;
    /** 拟招生人数 */
    private Integer planNum;
    /** 学费 元/年 */
    private Integer tuition;
    /** 数据来源标注 */
    private String dataSource;

    public String uniqueKey() {
        return year + "+" + schoolId + "+" + majorCode;
    }
}
