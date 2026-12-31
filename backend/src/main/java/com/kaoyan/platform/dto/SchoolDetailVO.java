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

    @Data
    public static class EnrollmentVO {
        private Long id;
        private Integer year;
        private String majorCode;
        private String majorName;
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
