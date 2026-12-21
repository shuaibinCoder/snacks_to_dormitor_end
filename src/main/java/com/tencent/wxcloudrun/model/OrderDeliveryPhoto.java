package com.tencent.wxcloudrun.model;

import lombok.Getter;
import lombok.Setter;

/** 独立于订单列表，仅经订单参与者授权读取。 */
@Getter
@Setter
public class OrderDeliveryPhoto extends BusinessEntity {
  private String orderId;
  private int position;
  private byte[] image;
}
