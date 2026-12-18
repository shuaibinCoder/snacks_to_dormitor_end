package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.BuyerAddress;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface BuyerAddressMapper {
  List<BuyerAddress> selectByOwner(@Param("openid") String openid);
  int insert(BuyerAddress address);
  int update(BuyerAddress address);
  int deleteOwned(@Param("openid") String openid, @Param("id") String id);
  int setDefault(@Param("openid") String openid, @Param("id") String id, @Param("updatedAt") long updatedAt);
}
