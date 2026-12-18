-- 存量 Java MySQL 升级：先备份并确认目标库已完成 V5；新库只执行最新版 V1。
-- 本脚本只新建两张表及更新字段说明的注释，不回填旧订单联系人，不更改角色、订单或其他旧数据。
-- 若已部分执行，逐项核对同名表，跳过已创建且定义一致的部分。勿重跑 V1 或启用自动迁移。

ALTER TABLE `system_collection_schemas`
  MODIFY COLUMN `collection` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '保留原集合字段名，实际为 MySQL 业务表名，全表唯一。',
  COMMENT='MySQL 业务表的字段中文说明。';

CREATE TABLE `buyer_profiles` (
  `_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT 'Java 生成的 cr_ 独立记录主键，不与原云数据库 ID 混用。' PRIMARY KEY,
  `openid` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '由云托管认证身份确定；每个微信账号一条资料。',
  `nickname` VARCHAR(24) NOT NULL DEFAULT '' COMMENT '本人设置的昵称或者后端分配的默认昵称；不对商家公开。',
  `defaultNickname` VARCHAR(24) NOT NULL DEFAULT '' COMMENT '首次建立资料时分配；用户留空保存时恢复此昵称。',
  `welcomeSeen` TINYINT NOT NULL DEFAULT 0 COMMENT '0 表示尚未展示，1 表示已展示或主动设置；换设备不重复展示。',
  `createdAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录创建时间的 Unix 毫秒值，由服务端写入。',
  `updatedAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录最后更新时间的 Unix 毫秒值，由服务端写入。',
  UNIQUE KEY `uk_buyer_profiles_openid` (`openid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='同一微信账号跨设备使用的昵称与首次引导状态，不参与权限判定。';

CREATE TABLE `buyer_addresses` (
  `_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT 'Java 生成的 cr_ 独立记录主键，不与原云数据库 ID 混用。' PRIMARY KEY,
  `ownerOpenid` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '由云托管认证身份确定，不接受客户端替换。',
  `deliveryCampusId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '关联 campuses；不影响首页浏览校区。',
  `deliveryBuildingId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '关联同一校区的 campus_buildings，结算仍须核对店铺配送范围。',
  `location` VARCHAR(100) NOT NULL DEFAULT '' COMMENT '本人保存的收货交接信息；新订单另存快照。',
  `contactName` VARCHAR(100) NOT NULL DEFAULT '' COMMENT '仅供订单履约使用，与个人昵称独立。',
  `phone` VARCHAR(11) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '本人填写的 11 位联络号码，用于订单配送。',
  `isDefault` TINYINT NOT NULL DEFAULT 0 COMMENT '0 为非默认，1 为默认；同一账号由事务保持最多一条。',
  `createdAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录创建时间的 Unix 毫秒值，由服务端写入。',
  `updatedAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录最后更新时间的 Unix 毫秒值，由服务端写入。',
  KEY `idx_buyer_addresses_owner` (`ownerOpenid`, `isDefault`, `createdAt`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='仅本人可管理的常用宿舍地址；订单另存履约快照。';
