package com.kaoyan.platform.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** 报考意向提交 */
public record IntentRequest(@NotBlank(message = "目标专业不能为空") String majorCode,
                            String majorName,
                            String undergradSchool,
                            @NotNull(message = "预估初试成绩不能为空")
                            @Min(value = 0, message = "成绩不能小于 0")
                            @Max(value = 500, message = "成绩不能大于 500") Integer predictScore,
                            String targetRegion,
                            String preferLevel,
                            String expectExam) {
}
