package com.kaoyan.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 考研资讯 */
@Data
@TableName("news_info")
public class NewsInfo {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String category;
    private String source;
    private String content;
    private LocalDateTime publishTime;
}
