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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 考研信息 Excel 批量导入 / 导出。
 * 导入按"招生年度 + 培养单位 + 专业代码"去重：已存在的记录跳过并说明原因，非法行不阻断整批导入。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EnrollmentExcelService {

    private static final String[] HEADERS = {
            "招生年度", "培养单位", "专业代码", "专业名称", "初试科目",
            "复试科目", "考纲说明", "拟招生人数", "学费(元/年)", "数据来源"
    };

    private final MajorEnrollmentMapper enrollmentMapper;
    private final SchoolInfoMapper schoolMapper;
    private final DictLogService logService;

    /** 导入模板（含表头与一行示例） */
    public byte[] template() {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("考研信息");
            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                header.createCell(i).setCellValue(HEADERS[i]);
                sheet.setColumnWidth(i, 4800);
            }
            Row demo = sheet.createRow(1);
            String[] sample = {"2026", "北京科技大学", "081200", "计算机科学与技术",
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

    /** 导出单次主键区间扫描行数（按主键区间分块，避免 OFFSET 翻页与大排序） */
    private static final int EXPORT_CHUNK = 2000;

    /**
     * 导出当前筛选条件下的全部招生记录（内存字节数组版，供测试/小批量调用）。
     * 生产接口走 {@link #export(String, Integer, OutputStream)} 直接写响应流。
     */
    public byte[] export(String keyword, Integer year) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        export(keyword, year, out);
        return out.toByteArray();
    }

    /**
     * 流式导出（全量化后可达 14 万行）：
     * SXSSFWorkbook 滑动窗口（内存只保留最近 100 行，其余刷到临时文件）+ 主键区间分块扫描 + SQL 侧关键字过滤，
     * 不再一次 selectList 全部行，也不在 Java 侧全量加载院校名称表做内存过滤。
     * 输出顺序按主键升序（原实现为年度倒序，导出内容集合一致）。
     */
    public void export(String keyword, Integer year, OutputStream out) {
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
        try {
            Sheet sheet = wb.createSheet("考研信息");
            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                header.createCell(i).setCellValue(HEADERS[i]);
                sheet.setColumnWidth(i, 4800);
            }
            int r = 1;
            long maxId = enrollmentMapper.maxEnrollmentId();
            // 按主键区间分块扫描（id > start AND id <= start+chunk，走主键范围索引、无排序）。
            // 注意年度条件放在 Java 侧过滤：若 SQL 同时写 id 区间 + year = ?，H2 优化器会误选
            // uk_enrollment(year, ...) 索引并对每块做十万行全表扫描 + 排序（实测 12 万行导出 120s+）。
            for (long start = 0; start < maxId; start += EXPORT_CHUNK) {
                long end = start + EXPORT_CHUNK;
                LambdaQueryWrapper<MajorEnrollment> qw = new LambdaQueryWrapper<MajorEnrollment>()
                        .select(MajorEnrollment::getId, MajorEnrollment::getYear, MajorEnrollment::getSchoolId,
                                MajorEnrollment::getMajorCode, MajorEnrollment::getMajorName,
                                MajorEnrollment::getInitialExam, MajorEnrollment::getRetestExam,
                                MajorEnrollment::getRetestNote, MajorEnrollment::getPlanNum,
                                MajorEnrollment::getTuition, MajorEnrollment::getDataSource)
                        .gt(MajorEnrollment::getId, start)
                        .le(MajorEnrollment::getId, end)
                        .orderByAsc(MajorEnrollment::getId);
                if (kw != null) {
                    qw.and(w -> {
                        w.like(MajorEnrollment::getMajorCode, kw).or().like(MajorEnrollment::getMajorName, kw);
                        if (!kwSchoolIds.isEmpty()) {
                            w.or().in(MajorEnrollment::getSchoolId, kwSchoolIds);
                        }
                    });
                }
                for (MajorEnrollment e : enrollmentMapper.selectList(qw)) {
                    if (year != null && !year.equals(e.getYear())) {
                        continue;
                    }
                    Row row = sheet.createRow(r++);
                    String schoolName = schoolNames.get(e.getSchoolId());
                    row.createCell(0).setCellValue(e.getYear());
                    row.createCell(1).setCellValue(schoolName == null ? "" : schoolName);
                    row.createCell(2).setCellValue(e.getMajorCode());
                    row.createCell(3).setCellValue(e.getMajorName() == null ? "" : e.getMajorName());
                    row.createCell(4).setCellValue(e.getInitialExam() == null ? "" : e.getInitialExam());
                    row.createCell(5).setCellValue(e.getRetestExam() == null ? "" : e.getRetestExam());
                    row.createCell(6).setCellValue(e.getRetestNote() == null ? "" : e.getRetestNote());
                    if (e.getPlanNum() != null) {
                        row.createCell(7).setCellValue(e.getPlanNum());
                    }
                    if (e.getTuition() != null) {
                        row.createCell(8).setCellValue(e.getTuition());
                    }
                    row.createCell(9).setCellValue(e.getDataSource() == null ? "" : e.getDataSource());
                }
            }
            wb.write(out);
            out.flush();
        } catch (IOException e) {
            throw new BizException("导出失败：" + e.getMessage());
        } finally {
            try {
                wb.close();
            } catch (IOException ignored) {
                // 关闭失败不影响已写出的内容
            }
            wb.dispose();
        }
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
            int last = sheet.getLastRowNum();
            for (int i = 1; i <= last; i++) {
                Row row = sheet.getRow(i);
                if (row == null || isBlankRow(row, formatter)) {
                    continue;
                }
                total++;
                int rowNo = i + 1;
                try {
                    Integer year = parseInt(cell(row, 0, formatter));
                    String schoolName = cell(row, 1, formatter);
                    String majorCode = cell(row, 2, formatter);
                    String majorName = cell(row, 3, formatter);
                    String initialExam = cell(row, 4, formatter);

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
                    long dup = enrollmentMapper.selectCount(new LambdaQueryWrapper<MajorEnrollment>()
                            .eq(MajorEnrollment::getYear, year)
                            .eq(MajorEnrollment::getSchoolId, schoolId)
                            .eq(MajorEnrollment::getMajorCode, majorCode));
                    if (dup > 0) {
                        failures.add("第 " + rowNo + " 行：记录已存在（" + year + "+" + schoolName + "+" + majorCode + "），已跳过");
                        continue;
                    }
                    MajorEnrollment e = new MajorEnrollment();
                    e.setYear(year);
                    e.setSchoolId(schoolId);
                    e.setMajorCode(majorCode);
                    e.setMajorName(majorName);
                    e.setInitialExam(initialExam);
                    String retestExam = cell(row, 5, formatter);
                    e.setRetestExam(retestExam.isBlank() ? null : retestExam);
                    String note = cell(row, 6, formatter);
                    e.setRetestNote(note.isBlank() ? "官方未公布" : note);
                    e.setPlanNum(parseInt(cell(row, 7, formatter)));
                    e.setTuition(parseInt(cell(row, 8, formatter)));
                    String source = cell(row, 9, formatter);
                    e.setDataSource(source.isBlank() ? "Excel 导入" : source);
                    // 门类按专业代码自动推导（全量化阶段三：供列表筛选与详情分组使用）
                    String gate = MajorEnrollment.gateOf(majorCode);
                    e.setMldm(gate);
                    e.setMlmc(MajorEnrollment.gateName(gate));
                    enrollmentMapper.insert(e);
                    success++;
                } catch (Exception ex) {
                    failures.add("第 " + rowNo + " 行：解析失败（" + ex.getMessage() + "）");
                }
            }
        } catch (IOException e) {
            throw new BizException("读取 Excel 失败：" + e.getMessage());
        }

        logService.log(operator, "考研信息", "批量导入",
                "导入 Excel：共 " + total + " 行，成功 " + success + " 行，异常 " + failures.size() + " 行");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("success", success);
        result.put("failed", failures.size());
        result.put("failures", failures);
        return result;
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

    private boolean isBlankRow(Row row, DataFormatter formatter) {
        for (int i = 0; i < HEADERS.length; i++) {
            if (!cell(row, i, formatter).isBlank()) {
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
