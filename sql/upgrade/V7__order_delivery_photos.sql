-- 存量 Java MySQL：备份并确认已完成 V6 后执行；新库只执行最新版 V1。
-- 只创建一张私有照片表，不改历史订单和商品图片；同名表已存在时先核对定义。

CREATE TABLE `order_delivery_photos` (
  `_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT 'Java 生成的 cr_ 独立记录主键，不与原云数据库 ID 混用。' PRIMARY KEY,
  `orderId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '关联 orders；同一订单最多一张，不在订单列表返回。',
  `image` MEDIUMBLOB NOT NULL COMMENT '后端校验并重新编码的 JPEG 二进制，最大 160 KiB；不存储拍摄元数据。',
  `createdAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录创建时间的 Unix 毫秒值，由服务端写入。',
  `updatedAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录最后更新时间的 Unix 毫秒值，由服务端写入。',
  UNIQUE KEY `uk_order_delivery_photos_order` (`orderId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='配送订单可选送达照片，只有本单买家和商家可从私有接口读取。';
