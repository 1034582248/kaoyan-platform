package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 推荐记录（含推荐依据） */
@Data
@TableName("recommend_record")
public class RecommendRecord {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long schoolId;
    private Double score;
    /** 推荐依据（JSON 数组序列化） */
    private String reasons;
    private LocalDateTime createTime;
}
