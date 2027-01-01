package com.kaoyan.platform.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kaoyan.platform.common.BizException;
import com.kaoyan.platform.entity.UserIntent;
import com.kaoyan.platform.mapper.UserIntentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 报考意向
 */
@Service
@RequiredArgsConstructor
public class IntentService {

    private final UserIntentMapper intentMapper;

    public UserIntent getByUserId(Long userId) {
        return intentMapper.selectOne(
                new LambdaQueryWrapper<UserIntent>().eq(UserIntent::getUserId, userId));
    }

    public UserIntent save(Long userId, UserIntent form) {
        if (form.getPredictScore() != null && (form.getPredictScore() < 0 || form.getPredictScore() > 500)) {
            throw new BizException("预估初试成绩应在 0-500 之间");
        }
        // 审查 P2-3：专业代码必须为 6 位专业代码或 4 位专业类代码，拒绝空值/短码，
        // 避免推荐召回进入「全表扫描」或无效路径
        String code = form.getMajorCode() == null ? "" : form.getMajorCode().trim();
        if (!code.matches("\\d{4}|\\d{6}")) {
            throw new BizException("请选择有效的目标专业（专业代码应为 4 位专业类代码或 6 位专业代码）");
        }
        form.setMajorCode(code);
        UserIntent exist = getByUserId(userId);
        if (exist == null) {
            UserIntent intent = new UserIntent();
            intent.setUserId(userId);
            intent.setMajorCode(form.getMajorCode());
            intent.setMajorName(form.getMajorName());
            intent.setUndergradSchool(form.getUndergradSchool());
            intent.setPredictScore(form.getPredictScore());
            intent.setTargetRegion(form.getTargetRegion());
            intent.setPreferLevel(form.getPreferLevel());
            intent.setExpectExam(form.getExpectExam());
            intent.setCreateTime(LocalDateTime.now());
            intent.setUpdateTime(LocalDateTime.now());
            intentMapper.insert(intent);
            return intent;
        }
        exist.setMajorCode(form.getMajorCode());
        exist.setMajorName(form.getMajorName());
        exist.setUndergradSchool(form.getUndergradSchool());
        exist.setPredictScore(form.getPredictScore());
        exist.setTargetRegion(form.getTargetRegion());
        exist.setPreferLevel(form.getPreferLevel());
        exist.setExpectExam(form.getExpectExam());
        exist.setUpdateTime(LocalDateTime.now());
        intentMapper.updateById(exist);
        return exist;
    }
}
