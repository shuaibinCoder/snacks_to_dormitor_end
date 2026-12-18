package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.OrderDeliveryPhoto;
import org.apache.ibatis.annotations.Param;

public interface OrderDeliveryPhotoMapper {
  boolean exists(@Param("orderId") String orderId);
  OrderDeliveryPhoto selectByOrder(@Param("orderId") String orderId);
  int insert(OrderDeliveryPhoto photo);
}
