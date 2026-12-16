package com.tencent.wxcloudrun.model;

import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;

/** 平台维护的服务校区；坐标是公开的校区中心点，不是学生或商家的定位。 */
@Getter
@Setter
public class Campus extends BusinessEntity {
  private String schoolName;
  private String campusName;
  private BigDecimal latitude;
  private BigDecimal longitude;
}
