package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.entity.SchoolInfo;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SchoolInfoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 考研信息 Excel 批量导入 / 导出。
 *
 * <p>审查 P2-10：导出/导入列与全量化新增字段对齐——新增「培养单位（院系）」「学习方式」「门类」「一级学科」，
 * 原「培养单位」列更名为「院校名称」；导入按表头名称映射列，旧 10 列模板（表头「培养单位」实为院校名称）仍可导入。</p>
 * <p>审查 P1-2：导入判重与 {@link EnrollmentAdminService#countSameKey} 共用五元组
 * （招生年度 + 院校 + 专业代码 + 培养单位 + 学习方式）；已存在的记录跳过并说明原因，非法行不阻断整批导入。</p>
 * <p>审查 P2-12：导出改为 keyset 分页（{@code id > lastId ORDER BY id LIMIT N}），不再按主键区间空转；
 * 审查 P2-11：控制器先导出到临时文件、成功后再写响应头并转发，失败可返回 JSON 错误。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EnrollmentExcelService {

    /** 导出/模板列顺序（导入时按表头名称映射，不依赖列顺序） */
    private static final String[] HEADERS = {
            "招生年度", "院校名称", "培养单位（院系）", "学习方式", "专业代码", "专业名称",
            "门类", "一级学科", "初试科目", "复试科目", "考纲说明", "拟招生人数", "学费(元/年)", "数据来源"
    };

    /** 表头别名 → 字段键：兼容旧 10 列模板（旧「培养单位」列实际存放的是院校名称）与新 14 列模板 */
    private static final Map<String, String> HEADER_FIELDS = new HashMap<>();

    static {
        HEADER_FIELDS.put("招生年度", "year");
        HEADER_FIELDS.put("年度", "year");
        HEADER_FIELDS.put("院校名称", "school");
        HEADER_FIELDS.put("院校", "school");
        HEADER_FIELDS.put("培养单位", "school"); // 旧模板兼容：旧「培养单位」= 院校名称
        HEADER_FIELDS.put("培养单位（院系）", "dwzymc");
        HEADER_FIELDS.put("培养单位(院系)", "dwzymc");
        HEADER_FIELDS.put("院系", "dwzymc");
        HEADER_FIELDS.put("学习方式", "xxfs");
        HEADER_FIELDS.put("专业代码", "majorCode");
        HEADER_FIELDS.put("专业名称", "majorName");
        HEADER_FIELDS.put("门类", "gate");
        HEADER_FIELDS.put("一级学科", "yjxk");
        HEADER_FIELDS.put("初试科目", "initialExam");
        HEADER_FIELDS.put("复试科目", "retestExam");
        HEADER_FIELDS.put("考纲说明", "retestNote");
        HEADER_FIELDS.put("拟招生人数", "planNum");
        HEADER_FIELDS.put("学费(元/年)", "tuition");
        HEADER_FIELDS.put("学费（元/年）", "tuition");
        HEADER_FIELDS.put("学费", "tuition");
        HEADER_FIELDS.put("数据来源", "dataSource");
    }

    /** 新模板列对应的字段键（表头无法识别时按位置回退） */
    private static final String[] DEFAULT_FIELDS = {
            "year", "school", "dwzymc", "xxfs", "majorCode", "majorName",
            "gate", "yjxk", "initialExam", "retestExam", "retestNote", "planNum", "tuition", "dataSource"
    };

    private final MajorEnrollmentMapper enrollmentMapper;
    private final SchoolInfoMapper schoolMapper;
    private final DictLogService logService;
    private final EnrollmentAdminService adminService;
    private final CatalogVersionService catalogVersionService;

    /** 导入模板（含表头与一行示例） */
    public byte[] template() {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("考研信息");
            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                header.createCell(i).setCellValue(HEADERS[i]);
                sheet.setColumnWidth(i, 5600);
            }
            Row demo = sheet.createRow(1);
            String[] sample = {"2026", "北京科技大学", "计算机与通信工程学院", "全日制",
                    "081200", "计算机科学与技术", "08", "0812 计算机科学与技术",
                    "408 计算机学科专业基础", "548 计算机综合（上机）", "548 考纲与参考书官方未公布",
                    "45", "8000", "研招网公开数据"};
            for (int i = 0; i < sample.length; i++) {
                demo.createCell(i).setCellValue(sample[i]);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BizException("生成模板失败：" + e.getMessage());
        }
    }

    /** 导出单批 keyset 扫描行数（id > lastId ORDER BY id LIMIT N，循环到空） */
    private static final int EXPORT_CHUNK = 2000;

    /**
     * 导出当前筛选条件下的全部招生记录（内存字节数组版，供测试/小批量调用）。
     *
     * @deprecated 大表会把整份 xlsx 放进堆内存，生产接口（{@code /api/admin/enrollments/export}）
     *             已改为 {@link #exportToFile(String, Integer, Path)} + 流式转发；仅保留供测试与模板校验使用。
     */
    @Deprecated
    public byte[] export(String keyword, Integer year) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        export(keyword, year, out);
        return out.toByteArray();
    }

    /**
     * 流式导出（全量化后可达 14 万行）：SXSSFWorkbook 滑动窗口（内存只保留最近 100 行，其余刷到临时文件）
     * + keyset 分页扫描 + SQL 侧关键字过滤。输出顺序按主键升序（导入顺序）。
     */
    public void export(String keyword, Integer year, OutputStream out) {
        exportInternal(keyword, year, out);
    }

    /**
     * 导出到临时文件（审查 P2-11）：全部行写完、工作簿正常关闭后才返回，调用方（控制器）确认成功后再设置
     * 响应头并转发文件；中途失败（DB 异常/临时目录满等）抛出 {@link BizException}，此时响应尚未提交，
     * 由全局异常处理器返回 JSON 错误，客户端不会收到 200 + 截断的损坏 xlsx。
     *
     * @return 导出的数据行数（不含表头）
     */
    public int exportToFile(String keyword, Integer year, Path target) {
        long start = System.currentTimeMillis();
        int rows;
        try (OutputStream out = Files.newOutputStream(target)) {
            rows = exportInternal(keyword, year, out);
        } catch (BizException e) {
            log.warn("导出 Excel 失败（已写入临时文件将被清理）：{}", e.getMessage());
            throw e;
        } catch (IOException e) {
            log.warn("导出 Excel 写文件失败：{}", e.getMessage());
            throw new BizException("导出失败：" + e.getMessage());
        }
        log.info("导出 Excel 完成：keyword={} year={} 行数={} 耗时={}ms", keyword, year, rows,
                System.currentTimeMillis() - start);
        return rows;
    }

    /** 导出实现：返回数据行数 */
    private int exportInternal(String keyword, Integer year, OutputStream out) {
        Map<Long, String> schoolNames = new HashMap<>();
        for (SchoolInfo s : schoolMapper.selectList(new LambdaQueryWrapper<SchoolInfo>()
                .select(SchoolInfo::getId, SchoolInfo::getName))) {
            schoolNames.put(s.getId(), s.getName());
        }
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        List<Long> kwSchoolIds = kw == null ? List.of() : schoolNames.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue().contains(kw))
                .map(Map.Entry::getKey).toList();

        SXSSFWorkbook wb = new SXSSFWorkbook(100);
        wb.setCompressTempFiles(true);
        int r = 1;
        try {
            Sheet sheet = wb.createSheet("考研信息");
            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                header.createCell(i).setCellValue(HEADERS[i]);
                sheet.setColumnWidth(i, 5600);
            }
            long lastId = 0L;
            // keyset 分页（审查 P2-12）：id > lastId ORDER BY id ASC LIMIT N，循环到返回空。
            // 注意年度条件放在 Java 侧过滤：若 SQL 同时写 id 条件 + year = ?，H2 优化器会误选
            // uk_enrollment(year, ...) 索引并对每批做全表扫描 + 排序（实测 12 万行导出 120s+）。
            while (true) {
                LambdaQueryWrapper<MajorEnrollment> qw = new LambdaQueryWrapper<MajorEnrollment>()
                        .gt(MajorEnrollment::getId, lastId)
                        .orderByAsc(MajorEnrollment::getId)
                        .last("LIMIT " + EXPORT_CHUNK);
                if (kw != null) {
                    qw.and(w -> {
                        w.like(MajorEnrollment::getMajorCode, kw).or().like(MajorEnrollment::getMajorName, kw);
                        if (!kwSchoolIds.isEmpty()) {
                            w.or().in(MajorEnrollment::getSchoolId, kwSchoolIds);
                        }
                    });
                }
                List<MajorEnrollment> batch = enrollmentMapper.selectList(qw);
                if (batch.isEmpty()) {
                    break;
                }
                for (MajorEnrollment e : batch) {
                    lastId = e.getId();
                    if (year != null && !year.equals(e.getYear())) {
                        continue;
                    }
                    Row row = sheet.createRow(r++);
                    writeRow(row, schoolNames.get(e.getSchoolId()), e);
                }
                if (batch.size() < EXPORT_CHUNK) {
                    break;
                }
            }
            wb.write(out);
            out.flush();
        } catch (IOException e) {
            throw new BizException("导出失败：" + e.getMessage());
        } catch (RuntimeException e) {
            if (e instanceof BizException be) {
                throw be;
            }
            throw new BizException("导出失败：" + e.getMessage());
        } finally {
            try {
                wb.close();
            } catch (IOException ignored) {
                // 关闭失败不影响已写出的内容
            }
            wb.dispose();
        }
        return r - 1;
    }

    /** 写一行数据（列顺序与 HEADERS 一致） */
    private void writeRow(Row row, String schoolName, MajorEnrollment e) {
        if (e.getYear() != null) {
            row.createCell(0).setCellValue(e.getYear());
        } else {
            row.createCell(0).setCellValue("");
        }
        row.createCell(1).setCellValue(schoolName == null ? "" : schoolName);
        row.createCell(2).setCellValue(e.getDwzymc() == null ? "" : e.getDwzymc());
        row.createCell(3).setCellValue(EnrollmentAdminService.normalizeXxfs(e.getXxfs()));
        row.createCell(4).setCellValue(e.getMajorCode() == null ? "" : e.getMajorCode());
        row.createCell(5).setCellValue(e.getMajorName() == null ? "" : e.getMajorName());
        row.createCell(6).setCellValue(e.getMldm() == null ? "" : e.getMldm());
        row.createCell(7).setCellValue(firstLevelText(e.getYjxkdm(), e.getYjxkmc()));
        row.createCell(8).setCellValue(e.getInitialExam() == null ? "" : e.getInitialExam());
        row.createCell(9).setCellValue(e.getRetestExam() == null ? "" : e.getRetestExam());
        row.createCell(10).setCellValue(e.getRetestNote() == null ? "" : e.getRetestNote());
        if (e.getPlanNum() != null) {
            row.createCell(11).setCellValue(e.getPlanNum());
        } else {
            row.createCell(11).setCellValue("");
        }
        if (e.getTuition() != null) {
            row.createCell(12).setCellValue(e.getTuition());
        } else {
            row.createCell(12).setCellValue("");
        }
        row.createCell(13).setCellValue(e.getDataSource() == null ? "" : e.getDataSource());
    }

    /** 一级学科展示文本：代码 + 名称（如 "0812 计算机科学与技术"） */
    private String firstLevelText(String code, String name) {
        String c = code == null ? "" : code.trim();
        String n = name == null ? "" : name.trim();
        if (c.isEmpty()) {
            return n;
        }
        return n.isEmpty() ? c : c + " " + n;
    }

    /** 批量导入：返回成功/跳过/失败明细 */
    @Transactional
    public Map<String, Object> importExcel(MultipartFile file, String operator) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请选择要上传的 Excel 文件");
        }
        Map<String, Long> schoolByName = new HashMap<>();
        for (SchoolInfo s : schoolMapper.selectList(null)) {
            schoolByName.put(s.getName(), s.getId());
        }

        int total = 0;
        int success = 0;
        List<String> failures = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();

        try (InputStream in = file.getInputStream(); Workbook wb = openWorkbook(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Map<String, Integer> cols = headerColumns(sheet.getRow(0), formatter);
            int last = sheet.getLastRowNum();
            for (int i = 1; i <= last; i++) {
                Row row = sheet.getRow(i);
                if (row == null || isBlankRow(row, cols, formatter)) {
                    continue;
                }
                total++;
                int rowNo = i + 1;
                try {
                    String yearText = cell(row, cols, "year", formatter);
                    Integer year = parseInt(yearText);
                    String schoolName = cell(row, cols, "school", formatter);
                    String dwzymc = cell(row, cols, "dwzymc", formatter);
                    String xxfsRaw = cell(row, cols, "xxfs", formatter);
                    String majorCode = cell(row, cols, "majorCode", formatter);
                    String majorName = cell(row, cols, "majorName", formatter);
                    String gateText = cell(row, cols, "gate", formatter);
                    String yjxkText = cell(row, cols, "yjxk", formatter);
                    String initialExam = cell(row, cols, "initialExam", formatter);
                    String retestExam = cell(row, cols, "retestExam", formatter);
                    String note = cell(row, cols, "retestNote", formatter);
                    Integer planNum = parseInt(cell(row, cols, "planNum", formatter));
                    Integer tuition = parseInt(cell(row, cols, "tuition", formatter));
                    String source = cell(row, cols, "dataSource", formatter);

                    if (year == null || year < 2000) {
                        failures.add("第 " + rowNo + " 行：招生年度不合法");
                        continue;
                    }
                    Long schoolId = schoolByName.get(schoolName);
                    if (schoolId == null) {
                        failures.add("第 " + rowNo + " 行：院校不存在（" + schoolName + "），请先在院校管理中新增");
                        continue;
                    }
                    if (majorCode.isBlank() || majorName.isBlank() || initialExam.isBlank()) {
                        failures.add("第 " + rowNo + " 行：专业代码、专业名称与初试科目不能为空");
                        continue;
                    }
                    String xxfs = EnrollmentAdminService.normalizeXxfs(xxfsRaw);
                    if (!"全日制".equals(xxfs) && !"非全日制".equals(xxfs)) {
                        failures.add("第 " + rowNo + " 行：学习方式仅支持「全日制」或「非全日制」（当前：" + xxfsRaw + "）");
                        continue;
                    }
                    // 门类由专业代码推导；若表格填写了门类则必须与代码一致（审查 P3-4）
                    String gate = MajorEnrollment.gateOf(majorCode);
                    if (gate == null) {
                        failures.add("第 " + rowNo + " 行：专业代码格式不正确（" + majorCode + "），应为以标准学科门类代码开头的数字代码");
                        continue;
                    }
                    if (!gateText.isBlank() && !gate.equals(gateText) && !gateText.startsWith(gate + " ")) {
                        failures.add("第 " + rowNo + " 行：门类（" + gateText + "）与专业代码 " + majorCode
                                + " 推导出的门类 " + gate + " 不一致");
                        continue;
                    }
                    // 五元组判重（审查 P1-2）：与管理端新增/修改共用同一口径
                    if (adminService.countSameKey(null, year, schoolId, majorCode, dwzymc, xxfs) > 0) {
                        failures.add("第 " + rowNo + " 行：记录已存在（"
                                + EnrollmentAdminService.uniqueKeyText(year, schoolName, majorCode, dwzymc, xxfs)
                                + "），已跳过");
                        continue;
                    }
                    MajorEnrollment e = new MajorEnrollment();
                    e.setYear(year);
                    e.setSchoolId(schoolId);
                    e.setMajorCode(majorCode);
                    e.setMajorName(majorName);
                    e.setInitialExam(initialExam);
                    e.setRetestExam(retestExam.isBlank() ? null : retestExam);
                    e.setRetestNote(note.isBlank() ? "官方未公布" : note);
                    e.setPlanNum(planNum);
                    e.setTuition(tuition);
                    e.setDataSource(source.isBlank() ? "Excel 导入" : source);
                    e.setDwzymc(dwzymc);
                    e.setXxfs(xxfs);
                    e.setMldm(gate);
                    e.setMlmc(MajorEnrollment.gateName(gate));
                    applyFirstLevel(e, yjxkText);
                    enrollmentMapper.insert(e);
                    success++;
                } catch (org.springframework.dao.DuplicateKeyException ex) {
                    // DB 唯一键冲突（并发导入/其它入口同时写入）：给出明确行号提示
                    failures.add("第 " + rowNo + " 行：记录已存在（唯一键冲突，招生年度+院校+专业代码+培养单位+学习方式重复），已跳过");
                } catch (Exception ex) {
                    failures.add("第 " + rowNo + " 行：解析失败（" + ex.getMessage() + "）");
                }
            }
        } catch (IOException e) {
            throw new BizException("读取 Excel 失败：" + e.getMessage());
        }

        logService.log(operator, "考研信息", "批量导入",
                "导入 Excel：共 " + total + " 行，成功 " + success + " 行，异常 " + failures.size() + " 行");
        if (success > 0) {
            catalogVersionService.bump("Excel 导入招生记录 " + success + " 行");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("success", success);
        result.put("failed", failures.size());
        result.put("failures", failures);
        return result;
    }

    /** 解析表头：按列名映射字段 → 列下标；表头缺失/无法识别时回退新模板默认列序 */
    private Map<String, Integer> headerColumns(Row header, DataFormatter formatter) {
        Map<String, Integer> cols = new HashMap<>();
        if (header != null) {
            short lastCell = header.getLastCellNum();
            for (int c = 0; c < lastCell; c++) {
                String name = cell(header, c, formatter).replace(" ", "");
                String field = HEADER_FIELDS.get(name);
                if (field != null && !cols.containsKey(field)) {
                    cols.put(field, c);
                }
            }
        }
        // 仅当表头完全无法识别（空白/非标准模板）时才按新模板列序回退；
        // 旧 10 列模板识别出的列名与默认列序不同，若混用位置回退会把「专业代码」列误当「培养单位（院系）」等
        if (cols.isEmpty()) {
            for (int i = 0; i < DEFAULT_FIELDS.length; i++) {
                cols.put(DEFAULT_FIELDS[i], i);
            }
        }
        return cols;
    }

    /** 解析「一级学科」列：支持 "0812 计算机科学与技术" / "0812" / "计算机科学与技术" */
    private void applyFirstLevel(MajorEnrollment e, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        String t = text.trim();
        int sp = t.indexOf(' ');
        if (sp > 0 && t.substring(0, sp).matches("\\d{4,6}")) {
            e.setYjxkdm(t.substring(0, sp));
            String name = t.substring(sp + 1).trim();
            e.setYjxkmc(name.isEmpty() ? null : name);
        } else if (t.matches("\\d{4,6}")) {
            e.setYjxkdm(t);
        } else {
            e.setYjxkmc(t);
        }
    }

    /**
     * 打开上传的 Excel。
     * 非 Excel / 已损坏 / 加密的文件会让 POI 抛出运行时异常（如 EncryptedDocumentException、
     * POIXMLException、IllegalArgumentException），此前未被捕获而直接变成 500，这里统一转为可读提示。
     */
    private Workbook openWorkbook(InputStream in) {
        try {
            return WorkbookFactory.create(in);
        } catch (IOException | RuntimeException ex) {
            throw new BizException("Excel 文件无法解析，请确认上传的是有效的 .xlsx / .xls 文件（" + ex.getMessage() + "）");
        }
    }

    private String cell(Row row, int idx, DataFormatter formatter) {
        Cell c = row.getCell(idx);
        if (c == null) {
            return "";
        }
        return formatter.formatCellValue(c).trim();
    }

    private String cell(Row row, Map<String, Integer> cols, String field, DataFormatter formatter) {
        Integer idx = cols.get(field);
        return idx == null ? "" : cell(row, idx, formatter);
    }

    private boolean isBlankRow(Row row, Map<String, Integer> cols, DataFormatter formatter) {
        for (Integer idx : cols.values()) {
            if (idx != null && !cell(row, idx, formatter).isBlank()) {
                return false;
            }
        }
        return true;
    }

    private Integer parseInt(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return (int) Double.parseDouble(s.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
