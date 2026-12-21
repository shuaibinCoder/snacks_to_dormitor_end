package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.OrderDeliveryPhoto;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface OrderDeliveryPhotoMapper {
  int countByOrder(@Param("orderId") String orderId);
  OrderDeliveryPhoto selectFirstByOrder(@Param("orderId") String orderId);
  List<OrderDeliveryPhoto> listByOrder(@Param("orderId") String orderId);
  int insert(OrderDeliveryPhoto photo);
}
