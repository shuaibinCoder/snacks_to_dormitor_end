-- 存量 Java MySQL 升级。新库只执行最新版 V1，不执行此文件。
-- 先备份、选定目标库并补齐缺少的 V2～V4。逐项核对同名表和字段；已经存在且定义一致就跳过。
-- SHOW TABLES LIKE 'campus_buildings';
-- SHOW COLUMNS FROM `stores` WHERE Field IN ('baseBuildingId','deliveryBuildingIds','pickupPoint');
-- SHOW COLUMNS FROM `orders` WHERE Field IN ('deliveryCampusId','deliveryBuildingId');
-- 若只执行了部分 ALTER，仅保留缺少的 ADD COLUMN。本脚本不改已有订单或店铺的审核、营业状态。

ALTER TABLE `stores`
  ADD COLUMN `baseBuildingId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin COMMENT '校区楼栋目录 ID；空表示暂未设置，不接受新订单。' AFTER `campusId`,
  ADD COLUMN `deliveryBuildingIds` JSON COMMENT '本校区内可配送楼栋 ID 的 JSON 数组，包含本栋。' AFTER `baseBuildingId`,
  ADD COLUMN `pickupPoint` TEXT COMMENT '填入公开交接点即支持到店自取；空表示不支持。' AFTER `deliveryBuildingIds`;

ALTER TABLE `orders`
  MODIFY COLUMN `location` TEXT COMMENT '创建时拼接的校区、楼栋及交付信息；楼栋改名不影响历史。',
  ADD COLUMN `deliveryCampusId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin COMMENT '本单创建时校验通过的交付校区；旧订单为空。' AFTER `location`,
  ADD COLUMN `deliveryBuildingId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin COMMENT '本单创建时校验通过的交付楼栋；旧订单为空。' AFTER `deliveryCampusId`;

-- 更新原数据字典表的注释（不改字段类型、主键或数据）。
ALTER TABLE `system_collection_schemas`
  MODIFY COLUMN `collection` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '保留原集合字段名，实际为 18 张 MySQL 业务表之一，全表唯一。',
  COMMENT='18 张 MySQL 业务表的字段中文说明。';

CREATE TABLE `campus_buildings` (
  `_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT 'Java 生成的 cr_ 独立记录主键，不与原云数据库 ID 混用。' PRIMARY KEY,
  `campusId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '关联 campuses 表；并入唯一键，不允许将楼栋迁到其他校区。',
  `name` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '学校公开的楼栋名称；在同一校区内唯一。',
  `createdAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录创建时间的 Unix 毫秒值，由服务端写入。',
  `updatedAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录最后更新时间的 Unix 毫秒值，由服务端写入。',
  UNIQUE KEY `uk_campus_buildings_name` (`campusId`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台维护的校区公开楼栋目录，不记录学生所在房间。';
