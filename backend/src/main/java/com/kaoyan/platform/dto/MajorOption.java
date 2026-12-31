package com.kaoyan.platform.dto;

import lombok.Data;

/** 专业选项（意向页专业搜索选择器用）：按专业代码去重，附带覆盖院校数 */
@Data
public class MajorOption {
    private String majorCode;
    private String majorName;
    private String mldm;
    private String mlmc;
    /** 开设该专业（当前目录）的院校数 */
    private Integer schoolCount;
}
