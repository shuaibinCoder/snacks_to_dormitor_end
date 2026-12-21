package com.tencent.wxcloudrun.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import static com.tencent.wxcloudrun.dto.Data.require;

/** 只接收有界 JPEG；解码并重新编码以丢弃 EXIF、GPS 等拍摄元数据。 */
final class DeliveryPhoto {
  static final int MAX_BYTES = 160 * 1024;
  static final int MAX_EDGE = 1024;

  private DeliveryPhoto() {}

  static byte[] normalize(Object input) {
    require(input instanceof String, "请上传有效的送达照片");
    String encoded = (String) input;
    require(!encoded.isEmpty() && encoded.length() <= (MAX_BYTES + 2) / 3 * 4, "送达照片过大，请重新拍照");
    try {
      return normalizeBytes(Base64.getDecoder().decode(encoded));
    } catch (IllegalArgumentException error) {
      throw new BusinessException("无法读取这张送达照片，请重新拍照");
    }
  }

  static byte[] normalizeBytes(byte[] bytes) {
    try {
      require(bytes.length > 3 && bytes.length <= MAX_BYTES && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8,
          "送达照片必须是有效的 JPEG 图片");
      ImageReader reader = ImageIO.getImageReadersByFormatName("jpeg").next();
      BufferedImage image;
      try (MemoryCacheImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
        reader.setInput(in, true, true);
        require(reader.getWidth(0) <= MAX_EDGE && reader.getHeight(0) <= MAX_EDGE, "送达照片尺寸过大，请重新拍照");
        image = reader.read(0);
      } finally { reader.dispose(); }
      Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
      ImageWriter writer = writers.next();
      try {
        ImageWriteParam params = writer.getDefaultWriteParam();
        params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        for (float quality : new float[]{0.78f, 0.55f, 0.36f}) {
          params.setCompressionQuality(quality);
          ByteArrayOutputStream output = new ByteArrayOutputStream();
          try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), params);
          }
          if (output.size() <= MAX_BYTES) return output.toByteArray();
          writer.reset();
        }
      } finally { writer.dispose(); image.flush(); }
      throw new BusinessException("送达照片过大，请重新拍照");
    } catch (IllegalArgumentException | IOException error) {
      throw new BusinessException("无法读取这张送达照片，请重新拍照");
    }
  }
}
