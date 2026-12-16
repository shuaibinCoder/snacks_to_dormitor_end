# 宿舍补给站 Java 云托管

- 本仓库是唯一维护的业务后端。小程序在 `/Users/shuaibin/WeChatProjects/snacks_to_dormitory`；其中 `cloudfunctions/` 和旧云开发数据库仅作历史保留，后续功能不要同步修改、部署或使用它们验收。
- 改完用 Java 11 编译、打包并运行相关测试；涉及 SQL 或订单事务时使用隔离 MySQL 验证，不复用共享应用库。未获用户明确授权，不操作真实数据库或发布云托管版本。
