package com.tencent.wxcloudrun.service;

import com.tencent.wxcloudrun.constant.SnacksConstants.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** 单字节张数，随后每张由 4 字节大端长度及 JPEG 内容组成；不含文件名和元数据。 */
public final class DeliveryPhotoPacket {
  public static final int MAX_COUNT = 3;
  private static final int MAX_PACKET = 1 + MAX_COUNT * (Integer.BYTES + DeliveryPhoto.MAX_BYTES);

  private DeliveryPhotoPacket() {}

  /** 在进入数据库事务前限制读取量，并严格验证帧边界。 */
  public static List<byte[]> read(InputStream input) {
    try {
      byte[] payload = input.readNBytes(MAX_PACKET + 1);
      if (payload.length > MAX_PACKET) throw new BusinessException("送达照片包过大", ErrorCode.INVALID_ARGUMENT.code(), 413);
      if (payload.length == 0) throw invalid();
      ByteBuffer buffer = ByteBuffer.wrap(payload);
      int count = Byte.toUnsignedInt(buffer.get());
      if (count < 1 || count > MAX_COUNT) throw new BusinessException("每单只能上传 1 至 3 张送达照片", ErrorCode.INVALID_ARGUMENT.code(), 400);
      List<byte[]> images = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        if (buffer.remaining() < Integer.BYTES) throw invalid();
        int size = buffer.getInt();
        if (size <= 0 || size > DeliveryPhoto.MAX_BYTES || size > buffer.remaining()) throw invalid();
        byte[] image = new byte[size];
        buffer.get(image);
        images.add(image);
      }
      if (buffer.hasRemaining()) throw invalid();
      return images;
    } catch (IOException e) { throw invalid(); }
  }

  public static byte[] write(List<byte[]> images) {
    if (images.isEmpty() || images.size() > MAX_COUNT) throw new IllegalStateException("送达照片记录张数无效");
    int size = 1;
    for (byte[] image : images) {
      if (image.length == 0 || image.length > DeliveryPhoto.MAX_BYTES) throw new IllegalStateException("送达照片记录大小无效");
      size += Integer.BYTES + image.length;
    }
    ByteBuffer buffer = ByteBuffer.allocate(size);
    buffer.put((byte) images.size());
    for (byte[] image : images) buffer.putInt(image.length).put(image);
    return buffer.array();
  }

  private static BusinessException invalid() {
    return new BusinessException("送达照片数据不完整或格式不正确，请重新选择", ErrorCode.INVALID_ARGUMENT.code(), 400);
  }
}
