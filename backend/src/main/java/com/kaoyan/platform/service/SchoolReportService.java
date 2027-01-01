package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.config.RecommendProperties;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.mapper.AdmissionDataMapper;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblBorders;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 单校择校报告导出（Word .docx，POI XWPF，复用已有 poi-ooxml 依赖）。
 *
 * 报告结构：
 * 1. 院校概况（层次 / 类型 / 地区 / 学科评估 / 官网与简章入口）
 * 2. 招生专业目录（按门类分节；传入意向专业代码时优先列示同专业类的相关专业，每门类最多列示 {@link #CATALOG_LIMIT} 条）
 * 3. 历年录取数据（复试线 / 单科线 / 报考与录取人数 / 报录比；只列示有录取数据的专业，最多
 *    {@code report-admission-limit} 条子表，其余计数注明，审查 P3-1）
 * 4. 报考建议（传入预估分时输出加权复试线、录取概率与梯度，最多 {@code report-advice-limit} 行，其余计数注明）
 *
 * 数据缺失处如实留空，不做任何编造；无官方口径的数据在文中注明来源限制。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SchoolReportService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    /** 专业目录按门类分节后，每个门类最多列示的专业条数 */
    private static final int CATALOG_LIMIT = 10;

    private final SchoolInfoMapper schoolMapper;
    private final MajorEnrollmentMapper enrollmentMapper;
    private final AdmissionDataMapper admissionMapper;
    private final RecommendProperties props;

    /** 报告产物：文件名（不含扩展名）+ docx 内容 */
    public record Report(String schoolName, byte[] content) {
    }

    public Report report(Long schoolId, Integer predictScore) {
        return report(schoolId, predictScore, null);
    }

    public Report report(Long schoolId, Integer predictScore, String majorCode) {
        SchoolInfo school = schoolMapper.selectById(schoolId);
        if (school == null) {
            throw new BizException("院校不存在");
        }
        List<MajorEnrollment> enrollments = enrollmentMapper.selectList(
                new LambdaQueryWrapper<MajorEnrollment>()
                        .eq(MajorEnrollment::getSchoolId, schoolId)
                        .orderByDesc(MajorEnrollment::getYear, MajorEnrollment::getMajorCode));
        List<AdmissionData> admissions = admissionMapper.selectList(
                new LambdaQueryWrapper<AdmissionData>()
                        .in(!enrollments.isEmpty(), AdmissionData::getEnrollmentId,
                                enrollments.stream().map(MajorEnrollment::getId).toList())
                        .orderByAsc(AdmissionData::getYear));
        var byEnrollment = admissions.stream()
                .collect(java.util.stream.Collectors.groupingBy(AdmissionData::getEnrollmentId));

        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            title(doc, school.getName() + " 择校报告");
            meta(doc, "生成时间：" + LocalDateTime.now().format(TS)
                    + "　|　数据来源：研招网专业目录、院校研究生院官方公开数据"
                    + (majorCode != null && !majorCode.isBlank() ? "　|　参考意向专业：" + majorCode.trim() : "")
                    + (predictScore != null && predictScore > 0 ? "　|　参考预估分：" + predictScore + " 分" : ""));

            // 一、院校概况
            heading(doc, "一、院校概况");
            String[][] profile = {
                    {"学校名称", school.getName()},
                    {"院校层次", orDash(school.getLevel())},
                    {"院校类型", orDash(school.getType())},
                    {"所在地区", joinProvinceCity(school)},
                    {"学科评估（第四轮）", formatDisciplineEval(school.getDisciplineEval())},
                    {"学校官网", orDash(school.getOfficialSite())},
                    {"招生简章入口", orDash(school.getAdmissionSite())},
            };
            XWPFTable profileTable = doc.createTable(profile.length, 2);
            setBorders(profileTable);
            profileTable.setWidth("100%");
            fillTable(profileTable, profile, 2200);

            // 二、招生专业目录（按门类分节 + 意向专业相关优先，每门类最多 CATALOG_LIMIT 条）
            heading(doc, "二、招生专业目录");
            if (enrollments.isEmpty()) {
                body(doc, "暂无招生专业数据。");
            } else {
                String relatePrefix = relatedPrefix(majorCode);
                if (relatePrefix != null) {
                    boolean anyRelated = enrollments.stream().anyMatch(e -> isRelatedMajor(e, relatePrefix));
                    if (anyRelated) {
                        body(doc, "已按意向专业 " + majorCode.trim() + " 优先列示同专业类（代码前缀 " + relatePrefix
                                + "）的相关专业，每个门类最多列示 " + CATALOG_LIMIT + " 条。");
                    } else {
                        body(doc, "未在目录中找到与意向专业 " + majorCode.trim() + " 同专业类（前缀 " + relatePrefix
                                + "）的专业，以下按门类列示各门类专业（每个门类最多列示 " + CATALOG_LIMIT + " 条）。");
                    }
                }
                final String relate = relatePrefix != null
                        && enrollments.stream().anyMatch(e -> isRelatedMajor(e, relatePrefix)) ? relatePrefix : null;
                // 按门类分组（门类升序；组内年度倒序、专业代码升序）
                Map<String, List<MajorEnrollment>> groups = new TreeMap<>();
                for (MajorEnrollment e : enrollments) {
                    String gate = e.getMldm() == null || e.getMldm().isBlank() ? "ZZ" : e.getMldm();
                    groups.computeIfAbsent(gate, k -> new ArrayList<>()).add(e);
                }
                int omitted = 0;
                for (Map.Entry<String, List<MajorEnrollment>> entry : groups.entrySet()) {
                    List<MajorEnrollment> all = new ArrayList<>(entry.getValue());
                    all.sort(Comparator.comparing(MajorEnrollment::getYear, Comparator.reverseOrder())
                            .thenComparing(MajorEnrollment::getMajorCode));
                    String gateLabel = gateLabel(entry.getKey(), all.get(0).getMlmc());
                    List<MajorEnrollment> rows;
                    if (relate != null) {
                        rows = all.stream().filter(e -> isRelatedMajor(e, relate)).limit(CATALOG_LIMIT).toList();
                        if (rows.isEmpty()) {
                            omitted += all.size();
                            continue; // 该门类下无意向相关专业，不列示
                        }
                    } else {
                        rows = all.stream().limit(CATALOG_LIMIT).toList();
                    }
                    subHeading(doc, gateLabel + "（共 " + all.size() + " 条"
                            + (rows.size() < all.size() ? "，列示 " + rows.size() + " 条" : "") + "）");
                    String[] catalogHeader = {"年度", "专业代码", "专业名称", "初试科目", "复试科目", "拟招生人数", "学费(元/年)"};
                    String[][] catalog = new String[rows.size() + 1][];
                    catalog[0] = catalogHeader;
                    for (int i = 0; i < rows.size(); i++) {
                        MajorEnrollment e = rows.get(i);
                        catalog[i + 1] = new String[]{
                                String.valueOf(e.getYear()),
                                e.getMajorCode(),
                                e.getMajorName(),
                                e.getInitialExam(),
                                orDash(e.getRetestExam()),
                                e.getPlanNum() == null ? "—" : e.getPlanNum() + " 人",
                                e.getTuition() == null ? "—" : String.valueOf(e.getTuition()),
                        };
                    }
                    XWPFTable catalogTable = doc.createTable(catalog.length, catalogHeader.length);
                    setBorders(catalogTable);
                    catalogTable.setWidth("100%");
                    fillTable(catalogTable, catalog, 800);
                    omitted += all.size() - rows.size();
                }
                if (omitted > 0) {
                    body(doc, "注：其余 " + omitted + " 条专业未在报告中列示，完整目录以院校研究生院与研招网公布为准。");
                }
            }

            // 三、历年录取数据（审查 P3-1：只列示有录取数据的专业，子表数量设上限，其余计数注明）
            heading(doc, "三、历年录取数据");
            int admissionLimit = Math.max(1, props.getReportAdmissionLimit());
            List<MajorEnrollment> withAdmission = enrollments.stream()
                    .filter(e -> !byEnrollment.getOrDefault(e.getId(), List.of()).isEmpty())
                    .toList();
            int admissionOmitted = 0;
            if (withAdmission.isEmpty()) {
                body(doc, "暂无历年录取数据。");
            } else {
                // 优先列示意向同专业类，其次按目录顺序（年度倒序、专业代码升序）
                String relateForAdmission = relatedPrefix(majorCode);
                List<MajorEnrollment> ordered = new ArrayList<>(withAdmission);
                if (relateForAdmission != null) {
                    String rp = relateForAdmission;
                    ordered.sort(Comparator.comparing((MajorEnrollment e) -> !isRelatedMajor(e, rp)));
                }
                int shown = 0;
                for (MajorEnrollment e : ordered) {
                    if (shown >= admissionLimit) {
                        admissionOmitted = ordered.size() - shown;
                        break;
                    }
                    List<AdmissionData> list = byEnrollment.get(e.getId());
                    shown++;
                    subHeading(doc, e.getYear() + " 年 · " + e.getMajorCode() + " " + e.getMajorName());
                String[] header = {"年份", "复试线", "政治", "外语", "业务课", "报考人数", "实际录取", "报录比"};
                String[][] rows = new String[list.size() + 1][];
                rows[0] = header;
                for (int i = 0; i < list.size(); i++) {
                    AdmissionData a = list.get(i);
                    rows[i + 1] = new String[]{
                            String.valueOf(a.getYear()),
                            orDash(a.getScoreLine()),
                            orDash(a.getPoliticsLine()),
                            orDash(a.getEnglishLine()),
                            orDash(a.getMajorLine()),
                            orDash(a.getApplyNum()),
                            orDash(a.getActualNum()),
                            ratioText(a),
                    };
                }
                    XWPFTable t = doc.createTable(rows.length, header.length);
                    setBorders(t);
                    t.setWidth("100%");
                    fillTable(t, rows, 900);
                }
                if (admissionOmitted > 0) {
                    body(doc, "注：该校共 " + ordered.size() + " 个专业有历年录取数据，本报告列示前 " + shown
                            + " 个（优先意向同专业类），其余 " + admissionOmitted
                            + " 个专业的录取数据未在报告中列示，完整数据以院校研究生院官方公布为准。");
                }
            }

            // 四、报考建议（审查 P3-1：输出行数设上限，其余计数注明）
            heading(doc, "四、报考建议");
            if (predictScore != null && predictScore > 0) {
                boolean anyProb = false;
                String[] header = {"年度", "专业", "加权复试线", "预估分", "录取概率", "梯度"};
                java.util.List<String[]> rows = new java.util.ArrayList<>();
                rows.add(header);
                int adviceLimit = Math.max(1, props.getReportAdviceLimit());
                int adviceOmitted = 0;
                for (MajorEnrollment e : enrollments) {
                    List<AdmissionData> list = byEnrollment.getOrDefault(e.getId(), List.of());
                    double wLine = RecommendService.weightedLine(list);
                    if (wLine <= 0) {
                        continue;
                    }
                    if (rows.size() > adviceLimit) {
                        adviceOmitted++;
                        continue;
                    }
                    Double avgRatio = avgRatio(list);
                    Integer prob = RecommendService.admitProb(predictScore, wLine, avgRatio == null ? 0 : avgRatio);
                    anyProb = true;
                    rows.add(new String[]{
                            String.valueOf(e.getYear()),
                            e.getMajorCode() + " " + e.getMajorName(),
                            String.valueOf(Math.round(wLine)),
                            predictScore + " 分",
                            prob == null ? "—" : prob + "%",
                            RecommendService.tierOf(prob) == null ? "—" : RecommendService.tierOf(prob),
                    });
                }
                if (anyProb) {
                    XWPFTable t = doc.createTable(rows.size(), header.length);
                    setBorders(t);
                    t.setWidth("100%");
                    fillTable(t, rows.toArray(new String[0][]), 1200);
                    if (adviceOmitted > 0) {
                        body(doc, "注：另有 " + adviceOmitted + " 个有复试线数据的专业未在报考建议表中列示（每表最多 "
                                + adviceLimit + " 行）。");
                    }
                    body(doc, "口径说明：加权复试线按近三年复试线 0.5/0.3/0.2 加权（越近权重越大）；"
                            + "录取概率 = 50 +（预估分 − 加权复试线）× 1.8，再按平均报录比修正 ±12，限 3%~97%；"
                            + "梯度：≥80% 为「保」、60%~79% 为「稳」、<60% 为「冲」。该概率为规则启发式估算，仅供择校参考，不构成录取承诺。");
                } else {
                    body(doc, "该校暂无复试线数据，无法估算录取概率；建议结合国家线与历年公开数据自行评估。");
                }
            } else {
                body(doc, "未提供预估分，故不输出录取概率。可在推荐页填写预估分后再导出报告，"
                        + "即可获得各专业的加权复试线、录取概率与冲/稳/保梯度参考。");
                body(doc, "通用建议：① 关注招生简章入口发布的最新简章与专业目录，核对拟招人数与考试科目；"
                        + "② 结合历年录取数据中的报考与录取人数评估竞争度；"
                        + "③ 复试线为院线/校线的以官方发布为准，未公布年份按国家线执行。");
            }

            meta(doc, "免责声明：本报告数据来自研招网与院校官方公开渠道，已尽量核实但可能存在滞后或口径差异；"
                    + "报考前请以院校研究生院最新官方通知为准。");

            doc.write(out);
            return new Report(school.getName(), out.toByteArray());
        } catch (IOException e) {
            throw new BizException("生成择校报告失败：" + e.getMessage());
        }
    }

    // ==================== 文档元素辅助 ====================

    private void title(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.CENTER);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(18);
        r.setFontFamily("微软雅黑");
    }

    private void heading(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(240);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(14);
        r.setFontFamily("微软雅黑");
    }

    private void subHeading(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(11);
    }

    private void meta(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setFontSize(9);
        r.setColor("808080");
    }

    private void body(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setFontSize(10.5);
    }

    /** 填充表格：首行作为表头加粗 + 底纹，其余行常规；columnWidth 单位为 dxa（1/20 pt），仅设首列以压缩窄列 */
    private void fillTable(XWPFTable table, String[][] rows, int firstColumnWidth) {
        for (int r = 0; r < rows.length; r++) {
            XWPFTableRow row = table.getRow(r);
            for (int c = 0; c < rows[r].length; c++) {
                XWPFTableCell cell = row.getCell(c);
                cell.setText(rows[r][c] == null || rows[r][c].isBlank() ? "—" : rows[r][c]);
                if (r == 0) {
                    cell.setColor("EAF0F8");
                    cell.getParagraphs().get(0).getRuns().forEach(run -> run.setBold(true));
                }
                cell.setVerticalAlignment(XWPFTableCell.XWPFVertAlign.CENTER);
            }
        }
        table.getRow(0).getCell(0).getCTTc().addNewTcPr().addNewTcW().setW(firstColumnWidth);
    }

    /** 表格全边框（XWPF 默认无边框） */
    private void setBorders(XWPFTable table) {
        CTTblPr tblPr = table.getCTTbl().getTblPr();
        CTTblBorders borders = tblPr.isSetTblBorders() ? tblPr.getTblBorders() : tblPr.addNewTblBorders();
        for (var b : new org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBorder[]{
                borders.addNewTop(), borders.addNewBottom(), borders.addNewLeft(), borders.addNewRight(),
                borders.addNewInsideH(), borders.addNewInsideV()}) {
            b.setVal(STBorder.SINGLE);
            b.setSz(java.math.BigInteger.valueOf(4));
            b.setColor("BFC9D9");
        }
    }

    // ==================== 数据辅助 ====================

    private String orDash(Object v) {
        return v == null || String.valueOf(v).isBlank() ? "—" : String.valueOf(v);
    }

    /** 学科评估展示：0812 保持「计算机科学与技术（0812）：档位」口径，其余学科通用展示 */
    private String formatDisciplineEval(String raw) {
        if (raw == null || raw.isBlank()) {
            return "—";
        }
        List<String> parts = new ArrayList<>();
        for (String seg : raw.split(";")) {
            String t = seg.trim();
            if (t.isEmpty()) {
                continue;
            }
            int idx = t.indexOf(':');
            if (idx < 0) {
                // 审查 P3-3：无学科代码的历史纯档位不再一律归为 0812，按通用档位展示
                parts.add("学科评估：" + t);
                continue;
            }
            String code = t.substring(0, idx).trim();
            String grade = t.substring(idx + 1).trim();
            parts.add("0812".equals(code) ? "计算机科学与技术（0812）：" + grade : "学科 " + code + "：" + grade);
        }
        return parts.isEmpty() ? "—" : String.join("；", parts);
    }

    /** 意向专业代码的专业类前缀（取前 4 位，如 081200→0812、085404→0854） */
    private String relatedPrefix(String majorCode) {
        if (majorCode == null || majorCode.isBlank()) {
            return null;
        }
        String t = majorCode.trim();
        return t.length() >= 4 ? t.substring(0, 4) : t;
    }

    private boolean isRelatedMajor(MajorEnrollment e, String relate) {
        return e.getMajorCode() != null && e.getMajorCode().startsWith(relate);
    }

    private String gateLabel(String gate, String mlmc) {
        if ("ZZ".equals(gate)) {
            return "其他";
        }
        return mlmc == null || mlmc.isBlank() ? gate : gate + " " + mlmc.trim();
    }

    private String joinProvinceCity(SchoolInfo s) {
        String province = s.getProvince() == null ? "" : s.getProvince();
        String city = s.getCity() == null || s.getCity().equals(s.getProvince()) ? "" : s.getCity();
        if (province.isBlank() && city.isBlank()) {
            return "—";
        }
        return city.isBlank() ? province : province + " · " + city;
    }

    /** 报录比文本：报考与录取人数齐备时输出 x.x:1，否则 — */
    private String ratioText(AdmissionData a) {
        if (a.getApplyNum() != null && a.getActualNum() != null && a.getActualNum() > 0) {
            return String.format("%.1f:1", a.getApplyNum() / (double) a.getActualNum());
        }
        return "—";
    }

    /** 平均报录比（报考与录取人数齐备的年份均值） */
    private Double avgRatio(List<AdmissionData> list) {
        List<AdmissionData> valid = list.stream()
                .filter(a -> a.getApplyNum() != null && a.getApplyNum() > 0
                        && a.getActualNum() != null && a.getActualNum() > 0)
                .sorted(Comparator.comparing(AdmissionData::getYear))
                .toList();
        if (valid.isEmpty()) {
            return null;
        }
        return valid.stream()
                .mapToDouble(a -> a.getApplyNum() / (double) a.getActualNum())
                .average().orElse(0);
    }
}
