package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kaoyan.platform.dto.MajorOption;
import com.kaoyan.platform.entity.SysDict;
import com.kaoyan.platform.entity.SysOperationLog;
import com.kaoyan.platform.mapper.MajorEnrollmentMapper;
import com.kaoyan.platform.mapper.SysDictMapper;
import com.kaoyan.platform.mapper.SysOperationLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 字典与操作日志
 */
@Service
@RequiredArgsConstructor
public class DictLogService {

    private final SysDictMapper dictMapper;
    private final SysOperationLogMapper logMapper;
    private final MajorEnrollmentMapper enrollmentMapper;

    public List<SysDict> listByType(String type) {
        return dictMapper.selectList(new LambdaQueryWrapper<SysDict>()
                .eq(SysDict::getDictType, type)
                .orderByAsc(SysDict::getSort));
    }

    /** 专业选项搜索（按专业代码去重，覆盖院校数降序；limit 上限 200） */
    public List<MajorOption> majorOptions(String keyword, String mldm, int limit) {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String gate = mldm == null || mldm.isBlank() ? null : mldm.trim();
        return enrollmentMapper.searchMajorOptions(kw, gate, Math.max(1, Math.min(limit, 200)));
    }

    public void log(String username, String module, String operation, String detail) {
        SysOperationLog l = new SysOperationLog();
        l.setUsername(username);
        l.setModule(module);
        l.setOperation(operation);
        l.setDetail(detail);
        l.setCreateTime(LocalDateTime.now());
        logMapper.insert(l);
    }

    public Map<String, Object> logPage(int pageNo, int pageSize) {
        Page<SysOperationLog> page = logMapper.selectPage(
                new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<SysOperationLog>().orderByDesc(SysOperationLog::getCreateTime));
        return Map.of("total", page.getTotal(), "records", page.getRecords());
    }
}
