package com.kaoyan.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kaoyan.platform.entity.SysUser;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface SysUserMapper extends BaseMapper<SysUser> {

    /**
     * 事务内对用户主键行加排他记录锁（{@code FOR UPDATE}），用于跨实例串行化同一用户的行为写入。
     * 用户行必然存在且按主键等值命中，只加记录锁不涉及 gap 锁，不会与唯一索引上的插入产生 gap 死锁；
     * 锁随事务提交/回滚释放。需在事务中调用，否则加锁无意义（语句结束即释放）。
     */
    @Select("SELECT id FROM sys_user WHERE id = #{userId} FOR UPDATE")
    Long lockById(@Param("userId") Long userId);
}
