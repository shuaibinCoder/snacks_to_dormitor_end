package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.PlatformFeatureFlag;
import org.apache.ibatis.annotations.Param;

public interface PlatformFeatureFlagMapper {
  PlatformFeatureFlag selectById(@Param("id") String id, @Param("lock") boolean lock);
  /** 首次设置时建立默认关闭记录；并发设置由主键和事务行锁串行处理。 */
  int ensureDisabled(@Param("id") String id, @Param("time") long time);
  int updateEnabled(@Param("id") String id, @Param("enabled") boolean enabled, @Param("time") long time);
}
