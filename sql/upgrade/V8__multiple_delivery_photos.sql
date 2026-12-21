-- 存量 Java MySQL：备份并确认 V7 已执行。新库只执行最新版 V1。
-- 历史照片保留原记录与内容，默认序号为 1；不修改历史订单和商品图片。
-- 所有 Java 实例升级完成后再发布多图小程序；开始写入多张后不得回退到只会读取单行的 V7 Java。
ALTER TABLE `order_delivery_photos`
  MODIFY COLUMN `orderId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '关联 orders；同一订单最多三张，不在订单列表返回。',
  ADD COLUMN `position` TINYINT NOT NULL DEFAULT 1 COMMENT '按商家提交顺序从 1 至 3 编号；升级前的单张照片为第 1 张。' AFTER `orderId`,
  DROP INDEX `uk_order_delivery_photos_order`,
  ADD UNIQUE KEY `uk_order_delivery_photos_position` (`orderId`, `position`);
