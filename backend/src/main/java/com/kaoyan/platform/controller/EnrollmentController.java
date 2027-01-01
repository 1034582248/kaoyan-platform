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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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

    /**
     * 按当前筛选条件导出 Excel（审查 P2-11：先写临时文件，成功后再设置响应头并流式转发）。
     *
     * <p>导出过程中若 DB 异常 / 临时目录满等，临时文件阶段即抛出 {@code BizException}，此时响应尚未提交，
     * 由全局异常处理器返回 JSON 错误；只有导出完整成功后才写 200 响应，客户端不会拿到「200 + 截断 xlsx」。
     * 导出按导入顺序（主键升序）排列，keyset 分页扫描（审查 P2-12），14 万行不占满堆内存。</p>
     */
    @GetMapping("/export")
    public void export(@RequestParam(required = false) String keyword,
                       @RequestParam(required = false) Integer year,
                       HttpServletResponse response) throws IOException {
        Path tmp = Files.createTempFile("kaoyan-enroll-export-", ".xlsx");
        try {
            excelService.exportToFile(keyword, year, tmp);
            long size = Files.size(tmp);
            String encoded = URLEncoder.encode("考研信息导出.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded);
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setContentLengthLong(size);
            try (InputStream in = Files.newInputStream(tmp); OutputStream out = response.getOutputStream()) {
                in.transferTo(out);
                out.flush();
            } catch (IOException e) {
                // 文件已完整生成，失败只可能是客户端断开/网络中断，记录即可（响应已无法回退）
                org.slf4j.LoggerFactory.getLogger(EnrollmentController.class)
                        .warn("导出文件转发中断（客户端可能已断开）：{}", e.getMessage());
            }
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 临时文件清理失败不影响导出结果，交由系统临时目录清理
            }
        }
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
