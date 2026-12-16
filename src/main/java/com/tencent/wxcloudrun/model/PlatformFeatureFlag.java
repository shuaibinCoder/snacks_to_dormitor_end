package com.tencent.wxcloudrun.model;

import lombok.Getter;
import lombok.Setter;

/** 平台功能开关，ID 为服务端定义的固定功能编码。 */
@Getter
@Setter
public class PlatformFeatureFlag extends BusinessEntity {
  private boolean enabled;
}
