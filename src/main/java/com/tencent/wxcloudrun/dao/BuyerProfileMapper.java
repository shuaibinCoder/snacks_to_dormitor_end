package com.tencent.wxcloudrun.dao;

import com.tencent.wxcloudrun.model.BuyerProfile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BuyerProfileMapper {
  BuyerProfile selectByOpenid(@Param("openid") String openid);
  int insert(BuyerProfile profile);
  int updateNickname(BuyerProfile profile);
}
