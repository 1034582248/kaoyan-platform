package com.kaoyan.platform;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 考研信息管理与院校智能推荐平台启动类
 */
@SpringBootApplication
@MapperScan("com.kaoyan.platform.mapper")
public class KaoyanPlatformApplication {
    public static void main(String[] args) {
        SpringApplication.run(KaoyanPlatformApplication.class, args);
    }
}
