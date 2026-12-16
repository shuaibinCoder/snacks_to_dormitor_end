-- 已有 Java MySQL 库升级用；空库只执行最新版 V1，不执行此文件。
-- 备份后选定目标库。先执行 SHOW CREATE TABLE `platform_feature_flags` 核对：
-- 尚无表时执行下方建表一次；同名表已与下方一致则跳过，不删除旧数据。
-- 不插入功能开关数据；没有对应记录时默认关闭，由平台管理员在后台保存。

CREATE TABLE `platform_feature_flags` (
  `_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '服务端固定的功能编码。NEARBY_CAMPUS 表示首页附近校区推荐。' PRIMARY KEY,
  `enabled` TINYINT NOT NULL DEFAULT 0 COMMENT '0 表示关闭，1 表示启用；只控制业务入口，不代表已取得微信接口权限。',
  `createdAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录创建时间的 Unix 毫秒值，由服务端写入。',
  `updatedAt` BIGINT NOT NULL DEFAULT 0 COMMENT '记录最后更新时间的 Unix 毫秒值，由服务端写入。'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台统一维护的功能开关；无记录则按业务默认关闭。';
