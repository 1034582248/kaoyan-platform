package com.kaoyan.platform.dto;

import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.SchoolInfo;
import lombok.Data;

import java.util.List;

/** 院校详情 */
@Data
public class SchoolDetailVO {
    private SchoolInfo school;
    private Boolean favorited;
    private List<EnrollmentVO> enrollments;
    /** 该校有招生目录的年度列表（降序），供前端年度切换 */
    private List<Integer> availableYears;
    /** 本次返回对应的招生年度（null 表示全部年度，year <= 0 时） */
    private Integer year;
    /** 是否因单次返回行数上限（detail-max-enrollments）被截断 */
    private Boolean truncated;

    @Data
    public static class EnrollmentVO {
        private Long id;
        private Integer year;
        private String majorCode;
        private String majorName;
        /** 培养单位（院系） */
        private String dwzymc;
        /** 学习方式：全日制/非全日制 */
        private String xxfs;
        /** 门类代码/名称（如 08 / 工学） */
        private String mldm;
        private String mlmc;
        /** 一级学科代码/名称（如 0812 / 计算机科学与技术） */
        private String yjxkdm;
        private String yjxkmc;
        private String initialExam;
        private String retestExam;
        private String retestNote;
        private Integer planNum;
        private Integer tuition;
        private String dataSource;
        private Integer avgScoreLine;
        private Double avgRatio;
        private List<AdmissionData> admissions;
    }
}
