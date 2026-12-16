-- 仅用于已执行旧版 V1、尚未加接单截止字段和索引的 Java MySQL；新库只执行新版 V1。
-- 发布新版 Java 前先备份，选定目标库，建议在低峰期操作。执行前核对：
-- SHOW COLUMNS FROM `orders` LIKE 'acceptDeadlineAt';
-- SHOW INDEX FROM `orders` WHERE Key_name = 'idx_orders_accept_deadline';
-- 两项均缺失时，执行下方 ALTER 一次；两项均已存在且结构一致时，跳过本文件。
-- 若只缺一项，仅保留对应的 ADD 子句并以分号结束；已有定义不一致时，先核对原因再处理。
-- 不重建表、不修改旧订单状态。旧订单截止值为 0，不会因此超时关单。

ALTER TABLE `orders`
  ADD COLUMN `acceptDeadlineAt` BIGINT NOT NULL DEFAULT 0 COMMENT '接单截止的 Unix 毫秒值；0 表示未设置时限，不参与超时关单。' AFTER `status`,
  ADD KEY `idx_orders_accept_deadline` (`status`, `acceptDeadlineAt`);
