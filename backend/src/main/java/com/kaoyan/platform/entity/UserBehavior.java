package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 用户行为：1 浏览 / 2 收藏 / 3 对比 */
@Data
@TableName("user_behavior")
public class UserBehavior {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long schoolId;
    private Integer behaviorType;
    private LocalDateTime createTime;

    public static final int TYPE_VIEW = 1;
    public static final int TYPE_FAVORITE = 2;
    public static final int TYPE_COMPARE = 3;
}
