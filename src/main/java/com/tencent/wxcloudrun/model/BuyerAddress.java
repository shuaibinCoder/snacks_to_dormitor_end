package com.tencent.wxcloudrun.model;

import lombok.Getter;
import lombok.Setter;

/** 用户主动保存的宿舍地址，与历史订单地址快照独立。 */
@Getter
@Setter
public class BuyerAddress extends BusinessEntity {
  private String ownerOpenid;
  private String deliveryCampusId;
  private String deliveryBuildingId;
  private String location;
  private String contactName;
  private String phone;
  private boolean defaultAddress;
  /** 查询时按目录拼接，非地址簿持久化字段。 */
  private String label;
}
