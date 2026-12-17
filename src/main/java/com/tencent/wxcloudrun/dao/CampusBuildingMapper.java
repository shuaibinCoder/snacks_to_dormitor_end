package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.CampusBuilding;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface CampusBuildingMapper {
  CampusBuilding selectById(@Param("id") String id);
  List<CampusBuilding> selectByCampus(@Param("campusId") String campusId);
  int insert(CampusBuilding building);
  int rename(CampusBuilding building);
}
