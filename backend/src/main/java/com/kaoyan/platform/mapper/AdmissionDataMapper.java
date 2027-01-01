package com.kaoyan.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kaoyan.platform.entity.AdmissionData;
import org.apache.ibatis.annotations.Select;

public interface AdmissionDataMapper extends BaseMapper<AdmissionData> {

    /** 录取表最大主键：目录版本号的数据库派生部分（捕获绕过应用直接写入的新增行） */
    @Select("SELECT COALESCE(MAX(id), 0) FROM admission_data")
    long maxAdmissionId();
}
