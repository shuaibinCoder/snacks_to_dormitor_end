package com.tencent.wxcloudrun.model;

import lombok.Getter;
import lombok.Setter;

/** 平台维护的公开宿舍楼栋目录。不包含寝室号或入住人员。 */
@Getter
@Setter
public class CampusBuilding extends BusinessEntity {
  private String campusId;
  private String name;
}
