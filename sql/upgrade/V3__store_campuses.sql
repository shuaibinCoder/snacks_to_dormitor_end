-- 存量 Java MySQL 升级专用；新库只执行最新版 V1。发布新版 Java 前先备份并选定目标库。
-- 执行前确认下列结构未建立；已建立且定义一致的项请跳过，不要重复执行。
-- SHOW TABLES LIKE 'campuses';
-- SHOW COLUMNS FROM `merchant_applications` LIKE 'campusId';
-- SHOW COLUMNS FROM `stores` LIKE 'campusId';
-- SHOW INDEX FROM `stores` WHERE Key_name = 'idx_stores_campus_public';
-- 如果此前只执行了一部分，请按上述检查仅补缺项（拆开最后一个 ALTER 亦可）。
-- 不改存量申请或店铺状态。旧记录 campusId 为空，仍可搜店和分享；在平台后台补录即可。

CREATE TABLE `campuses` (
  `_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT 'Java 生成的 cr_ 独立记录主键，不与原云数据库 ID 混用。' PRIMARY KEY,
  `schoolName` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '平台确认的学校全称；与校区名称共同唯一。',
  `campusName` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '同一学校内的校区名称，如本部或东校区。',
  `latitude` DECIMAL(9,6) COMMENT '公开校区中心点的 GCJ-02 纬度；空表示不参与附近推荐。',
  `longitude` DECIMAL(9,6) COMMENT '公开校区中心点的 GCJ-02 经度；空表示不参与附近推荐。',
  `createdAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录创建时间的 Unix 毫秒值，由服务端写入。',
  `updatedAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录最后更新时间的 Unix 毫秒值，由服务端写入。',
  UNIQUE KEY `uk_campuses_school_name` (`schoolName`, `campusName`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台维护的公共校区目录，仅包含校区中心点，不保存学生或商家位置。';

ALTER TABLE `merchant_applications`
  ADD COLUMN `campusId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin COMMENT '关联 campuses 表；旧申请为空时由平台在审批时确认。' AFTER `applicantOpenid`;

ALTER TABLE `stores`
  ADD COLUMN `campusId` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin COMMENT '关联 campuses 表；空表示未归类，仍可搜店和分享。由平台审核或补填。' AFTER `applicationId`,
  ADD KEY `idx_stores_campus_public` (`campusId`, `approvalStatus`, `platformStatus`, `monthlySales`);
