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
