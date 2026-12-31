package com.kaoyan.platform.controller;

import com.kaoyan.platform.common.Result;
import com.kaoyan.platform.service.CompareService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/compare")
@RequiredArgsConstructor
public class CompareController {

    private final CompareService compareService;

    @PostMapping
    public Result<Map<String, Object>> compare(@RequestBody CompareRequest req) {
        return Result.ok(compareService.compare(req.schoolIds()));
    }

    public record CompareRequest(List<Long> schoolIds) {
    }
}
