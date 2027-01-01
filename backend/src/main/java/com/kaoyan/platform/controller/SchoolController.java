package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.dto.SchoolDetailVO;
import com.kaoyan.platform.entity.UserBehavior;
import com.kaoyan.platform.security.LoginUser;
import com.kaoyan.platform.service.BehaviorService;
import com.kaoyan.platform.service.SchoolReportService;
import com.kaoyan.platform.service.SchoolService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 院校信息展示与筛选（公开）
 */
@RestController
@RequestMapping("/api/schools")
@RequiredArgsConstructor
public class SchoolController {

    private final SchoolService schoolService;
    private final SchoolReportService reportService;
    private final BehaviorService behaviorService;

    @GetMapping
    public Result<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                             @RequestParam(defaultValue = "10") int pageSize,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String province,
                                             @RequestParam(required = false) String level,
                                             @RequestParam(required = false) String eval,
                                             @RequestParam(required = false) String majorCode,
                                             @RequestParam(required = false) String initialExam,
                                             @RequestParam(required = false) Integer year,
                                             @RequestParam(required = false) String mldm,
                                             @RequestParam(required = false) String xxfs,
                                             @RequestParam(required = false) String majorName,
                                             @AuthenticationPrincipal LoginUser user) {
        Long userId = user == null ? null : user.getUserId();
        return Result.ok(schoolService.page(Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 50), keyword,
                province, level, eval, majorCode, initialExam, year, mldm, xxfs, majorName, userId));
    }

    @GetMapping("/{id}")
    public Result<SchoolDetailVO> detail(@PathVariable Long id,
                                         @RequestParam(required = false) Integer year,
                                         @RequestParam(required = false) String mldm,
                                         @AuthenticationPrincipal LoginUser user) {
        Long userId = user == null ? null : user.getUserId();
        // 登录用户浏览详情时记录行为（用于协同过滤与浏览历史）
        if (userId != null) {
            behaviorService.record(userId, id, UserBehavior.TYPE_VIEW);
        }
        // year 缺省 = 该校最新招生年度（控制首屏载荷）；year<=0 = 全部年度；mldm 可按门类过滤
        return Result.ok(schoolService.detail(id, userId, year, mldm));
    }

    /**
     * 单校择校报告导出（Word .docx）。
     * 可选 score（预估分）：提供时输出各专业加权复试线、录取概率与冲/稳/保梯度；不落库。
     * 可选 majorCode（意向专业代码）：提供时报告第二节优先列示与意向专业相关的前 N 条专业。
     */
    @GetMapping("/{id}/report")
    public ResponseEntity<byte[]> report(@PathVariable Long id,
                                         @RequestParam(name = "score", required = false) Integer score,
                                         @RequestParam(name = "majorCode", required = false) String majorCode) {
        SchoolReportService.Report report = reportService.report(id, score, majorCode);
        String encoded = URLEncoder.encode(report.schoolName() + "择校报告.docx", StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .body(report.content());
    }
}
