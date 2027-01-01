package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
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
    /** 培养单位/院系（全量目录中同一专业代码可分属多学院；存量行为空串） */
    private String dwzymc;
    /** 学习方式：全日制/非全日制 */
    private String xxfs;
    /** 门类代码，如 08 工学 */
    private String mldm;
    /** 门类名称，如 工学 */
    private String mlmc;
    /** 一级学科代码，如 0812 */
    private String yjxkdm;
    /** 一级学科名称，如 计算机科学与技术 */
    private String yjxkmc;
    /** 数据来源标注 */
    private String dataSource;

    /** 非表字段：列表页统计「当前筛选条件下该校命中的相关专业数」（pickForSchools 窗口查询附带） */
    @TableField(exist = false)
    private Integer majorCount;

    /** 研招网学科门类（代码→名称） */
    private static final java.util.Map<String, String> GATE_NAMES = java.util.Map.ofEntries(
            java.util.Map.entry("01", "哲学"), java.util.Map.entry("02", "经济学"),
            java.util.Map.entry("03", "法学"), java.util.Map.entry("04", "教育学"),
            java.util.Map.entry("05", "文学"), java.util.Map.entry("06", "历史学"),
            java.util.Map.entry("07", "理学"), java.util.Map.entry("08", "工学"),
            java.util.Map.entry("09", "农学"), java.util.Map.entry("10", "医学"),
            java.util.Map.entry("11", "军事学"), java.util.Map.entry("12", "管理学"),
            java.util.Map.entry("13", "艺术学"), java.util.Map.entry("14", "交叉学科"));

    /** 按专业代码前 2 位推导门类代码（如 081200→08）；非标准门类返回 null */
    public static String gateOf(String majorCode) {
        if (majorCode == null || majorCode.length() < 2) {
            return null;
        }
        String gate = majorCode.substring(0, 2);
        return GATE_NAMES.containsKey(gate) ? gate : null;
    }

    /** 门类代码→名称（如 08→工学） */
    public static String gateName(String gate) {
        return gate == null ? null : GATE_NAMES.get(gate);
    }

    public String uniqueKey() {
        return year + "+" + schoolId + "+" + majorCode + "+" + (dwzymc == null ? "" : dwzymc)
                + "+" + (xxfs == null || xxfs.isEmpty() ? "全日制" : xxfs);
    }
}
