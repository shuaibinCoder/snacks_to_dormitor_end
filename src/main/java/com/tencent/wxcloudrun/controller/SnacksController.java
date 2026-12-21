package com.tencent.wxcloudrun.controller;

import com.tencent.wxcloudrun.config.WechatIdentityResolver;
import com.tencent.wxcloudrun.dto.*;
import com.tencent.wxcloudrun.service.DeliveryPhotoPacket;
import com.tencent.wxcloudrun.service.SnacksService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletRequest;
import java.io.IOException;

/** 原云函数 action 协议的云托管 HTTP 入口。 */
@RestController
public class SnacksController {
  private final SnacksService service;
  private final WechatIdentityResolver identity;

  public SnacksController(SnacksService service, WechatIdentityResolver identity) {
    this.service = service;
    this.identity = identity;
  }

  /** 从微信云托管调用链路解析身份，再以统一成功/失败信封返回 action 结果。 */
  @PostMapping(value = "/api/snacks", consumes = "application/json", produces = "application/json")
  public Data execute(@RequestBody Data event, HttpServletRequest request) {
    return SnacksResponse.ok(service.execute(event, identity.resolve(request)));
  }

  @PostMapping(value = "/api/snacks/orders/{orderId}/delivery-photos", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public Data deliverWithPhotos(@PathVariable String orderId, HttpServletRequest request) throws IOException {
    String openid = identity.resolve(request);
    return SnacksResponse.ok(service.deliverWithPhotos(orderId, openid, DeliveryPhotoPacket.read(request.getInputStream())));
  }

  @GetMapping("/api/snacks/orders/{orderId}/delivery-photos")
  public ResponseEntity<byte[]> deliveryPhotos(@PathVariable String orderId, HttpServletRequest request) {
    byte[] packet = service.deliveryPhotoPacket(orderId, identity.resolve(request));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
        .contentType(MediaType.APPLICATION_OCTET_STREAM).body(packet);
  }
}
