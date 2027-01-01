package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.entity.AdmissionData;
import com.kaoyan.platform.entity.MajorEnrollment;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.EnrollmentAdminService;
import com.kaoyan.platform.service.EnrollmentExcelService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 考研信息管理（仅管理员）：录入 / 查询 / 修改 / 删除 + Excel 批量导入导出
 */
@RestController
@RequestMapping("/api/admin/enrollments")
@RequiredArgsConstructor
public class EnrollmentController {

    private final EnrollmentAdminService adminService;
    private final EnrollmentExcelService excelService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                             @RequestParam(defaultValue = "10") int pageSize,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) Integer year) {
        return Result.ok(adminService.page(Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 50), keyword, year));
    }

    @PostMapping
    public Result<MajorEnrollment> create(@AuthenticationPrincipal LoginUser user,
                                          @RequestBody MajorEnrollment form) {
        return Result.ok(adminService.create(form, user.getUsername()));
    }

    @PutMapping("/{id}")
    public Result<MajorEnrollment> update(@AuthenticationPrincipal LoginUser user,
                                          @PathVariable Long id,
                                          @RequestBody MajorEnrollment form) {
        return Result.ok(adminService.update(id, form, user.getUsername()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@AuthenticationPrincipal LoginUser user,
                                @PathVariable Long id) {
        adminService.delete(id, user.getUsername());
        return Result.ok();
    }

    /** 查询某招生专业已录入的历年录取数据（管理端弹窗回显用） */
    @GetMapping("/{id}/admission")
    public Result<List<AdmissionData>> listAdmission(@PathVariable Long id) {
        return Result.ok(adminService.listAdmission(id));
    }

    /**
     * 录入/更新历年录取数据（按 enrollment_id + year 幂等）。
     * overwrite=false（默认）时，若该年度已有数据直接拒绝，避免默认值静默覆盖真实数据。
     */
    @PostMapping("/admission")
    public Result<Void> saveAdmission(@AuthenticationPrincipal LoginUser user,
                                      @RequestBody AdmissionData form,
                                      @RequestParam(defaultValue = "false") boolean overwrite) {
        adminService.saveAdmission(form, user.getUsername(), overwrite);
        return Result.ok();
    }

    /** Excel 导入模板 */
    @GetMapping("/template")
    public ResponseEntity<byte[]> template() {
        return xlsx(excelService.template(), "考研信息导入模板.xlsx");
    }

    /** 按当前筛选条件导出 Excel（流式写出：SXSSF 滑动窗口 + 主键游标分页，14 万行不占满堆内存） */
    @GetMapping("/export")
    public void export(@RequestParam(required = false) String keyword,
                       @RequestParam(required = false) Integer year,
                       HttpServletResponse response) throws IOException {
        String encoded = URLEncoder.encode("考研信息导出.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        excelService.export(keyword, year, response.getOutputStream());
    }

    /** 批量导入（非法行与重复行不阻断整批，返回明细） */
    @PostMapping("/import")
    public Result<Map<String, Object>> importExcel(@AuthenticationPrincipal LoginUser user,
                                                   @RequestParam("file") MultipartFile file) {
        return Result.ok(excelService.importExcel(file, user.getUsername()));
    }

    private ResponseEntity<byte[]> xlsx(byte[] content, String filename) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(content);
    }
}
