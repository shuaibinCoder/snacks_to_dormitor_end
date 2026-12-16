package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.Campus;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface CampusMapper {
  Campus selectById(@Param("id") String id, @Param("lock") boolean lock);
  List<Campus> selectList(@Param("publicOnly") boolean publicOnly);
  int insert(Campus campus);
  int update(Campus campus);
}
