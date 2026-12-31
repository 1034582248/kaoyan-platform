package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 院校信息 */
@Data
@TableName("school_info")
public class SchoolInfo {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String province;
    private String city;
    /** 985 / 211 / 双一流 / 普通 */
    private String level;
    private String type;
    private String description;
    /** 数据来源标注（如：研招网公开数据） */
    private String dataSource;
    /** 计算机科学与技术学科评估等级（教育部第四轮，如 A+；未参评学科为 null） */
    private String disciplineEval;
    /** 学校官网地址 */
    private String officialSite;
    /** 招生简章入口（研究生院/研招资讯页，暂未补录为 null） */
    private String admissionSite;
}
