package com.tencent.wxcloudrun.model;

import lombok.Getter;
import lombok.Setter;

/** 普通账号展示资料；不承载联系方式或权限。 */
@Getter
@Setter
public class BuyerProfile extends BusinessEntity {
  private String openid;
  private String nickname;
  private String defaultNickname;
  private boolean welcomeSeen;
}
