# 宿舍补给站 Java 云托管后端
[![GitHub license](https://img.shields.io/github/license/WeixinCloud/wxcloudrun-express)](https://github.com/WeixinCloud/wxcloudrun-express)
![Maven](https://img.shields.io/badge/maven-3.9.9-green)
![Java](https://img.shields.io/badge/jdk-11-green)

基于原微信云托管模板，使用 Java 11、Spring Boot 2.5.5、MyBatis 和 MySQL 实现宿舍零食业务；保留 Flyway 依赖和脚本，但默认关闭自动迁移。Java 独立执行原云函数的 45 个 action，不转发云函数，也不运行 JavaScript。

配套小程序：`/Users/shuaibin/WeChatProjects/snacks_to_dormitory`。Java 云托管是唯一维护的业务后端；原 `cloudfunctions/` 和旧云数据库仅作历史保留，后续不再同步更新、部署或验收。商品图片继续使用微信云存储，MySQL 只保存文件 ID。


## 服务校区与店铺推荐

- 空新库只需执行最新版 [V1 初始化 SQL](src/main/resources/db/migration/V1__snacks_business.sql)。已运行的库先备份，按结构核对后执行 [V3 校区升级 SQL](sql/upgrade/V3__store_campuses.sql)，缺 V2 时先补 V2。用 [V4 平台开关 SQL](sql/upgrade/V4__platform_feature_flags.sql) 增加运营开关表（已存在且定义一致则跳过）。不重跑 V1，仍保持自动迁移关闭。
- 顺序：库升级 → Java 云托管 → 小程序；新 Java 要求新入驻申请携带校区。上线后的旧店仍可直接搜和分享；平台管理员可补录旧店校区或在审核旧申请时选择校区，从而参与校区推荐。
- `listCampuses` 默认返回有可见店铺的校区，`scope=directory` 用于表单选项；`listStores` 支持 `campusId`，按店名全站搜索不传此参数。`saveCampus` 和 `setStoreCampus` 仅平台管理员及超级管理员可执行并写入审计。目录坐标是公开校区中心点（GCJ-02），学生坐标不会发到 Java。
- 首页 `getCampusDiscovery` 返回 `nearbyEnabled`（无记录默认关闭）和公开校区；`setCampusLocationEnabled` 仅平台管理员和超级管理员可写，开关变更与审计同事务。业务开关不能替代该 AppID 的微信定位权限。
- 如需在后台看到最新字段与枚举中文，请由有权人员从「数据库中文说明」执行一次「同步中文说明」，不是建表操作。

## 宿舍楼栋配送范围

- 存量库按 [V5 增量 SQL](sql/upgrade/V5__dorm_delivery_scope.sql) 升级；空库继续只执行最新版 V1。保留旧订单地址，不自动归类旧店铺。
- 管理员在校区目录维护公开楼栋，店主配置本栋及可送邻栋。启用新版 Java 后，未配本栋的店铺仍可浏览但不接受新订单；已配置店铺要求新版小程序提交结构化地址。请在测试环境跑通再协调上线，并提前告知试点店主。
- `listCampusBuildings` 返回公开目录；`saveCampusBuilding` 仅管理员可用并记录中文审计。`getStoreDelivery` 返回当前公开店铺配送范围，`saveStoreDelivery` 仅店主可更改。平台改店铺校区会清空所属旧校区的配送设置，不改变订单地址快照。
- 下单同事务校验店铺和楼栋，超范围响应 `DELIVERY_SCOPE_INVALID`，不写订单、不扣库存、不发送新单提醒。已创建订单仍可按原请求重试；地址文字为当时校区、楼栋和交付点的快照。

## 买家昵称和常用收货地址

- **存量库**：备份后确认已完成 V5，执行 [V6 增量 SQL](sql/upgrade/V6__buyer_account_storage.sql)，只新建 `buyer_profiles`、`buyer_addresses` 和更新字段说明注释。**空库**：只执行最新版 V1。应用默认不自动迁移。发布顺序：数据库 → Java 云托管 → 小程序。
- `getBuyerProfile` 首次按可信微信 OpenID 建档，分配默认昵称并按需标记首次引导；仅新档可沿用旧客户端昵称。`saveBuyerNickname` 保存昵称，`suggestBuyerNickname` 只生成候选。昵称不参与角色判断、不写入订单联系人。
- `listBuyerAddresses`、`saveBuyerAddress`、`setDefaultBuyerAddress`、`deleteBuyerAddress` 只访问当前 OpenID 名下地址。不信任请求体的归属、默认状态或楼栋标签；校验真实校区与楼栋、联系人、电话。每个账号最多 20 条，默认项变更和删除在同一用户事务内执行。常用地址不覆盖历史订单。
- 本次没有上传旧云函数，不需创建旧云数据库集合，也不改商品云存储。已有账号、订单角色和历史地址不做自动回填。

## 附近可接单店铺与私有送达照片

- **存量 MySQL** 备份并确认已完成 [V7](sql/upgrade/V7__order_delivery_photos.sql)，再执行 [V8 增量 SQL](sql/upgrade/V8__multiple_delivery_photos.sql)。历史照片保留且序号为 1。空库只执行最新版 V1；所有 Java 实例升级后才发布允许多图的小程序。开始写入多图后，不能回退到 V7 Java。
- `listNearbyAvailableStores` 接收从公开位置目录算出的校区 ID，不接受用户坐标。仅返回审核通过、平台正常、正在营业、有效楼栋范围内且有在售库存的店铺摘要；不替代订单校验。
- `POST/GET /api/snacks/orders/{orderId}/delivery-photos` 通过云托管传输 `application/octet-stream`。协议为 1 字节张数，各图顺序以 4 字节大端长度和 JPEG 组成，每单 1 至 3 张、每张最多 160 KiB。服务器限制包大小并重新编码清除元数据。
- 仅订单商家能在配送中提交；照片、送达状态和通知共用事务。读取限本单买卖双方；图片二进制不出现在订单列表、不公开缓存。详情新增 `deliveryPhotoCount`、`deliveryPhotoMaxCount`，单图 `updateOrderStatus` / `getOrderDeliveryPhoto` 保持兼容，旧客户端取第一张。继续确保身份头只能由可信网关提供。

## V1.1：未接单订单自动关闭

- **空的新库**只执行一次 [V1 初始化 SQL](src/main/resources/db/migration/V1__snacks_business.sql)，已包含接单截止字段及扫描索引，不执行 V2。
- **已执行旧版 V1 的库**先备份，再按 [V2 存量库升级 SQL](sql/upgrade/V2__order_accept_deadline.sql) 的注释核对字段与索引。两项都缺时执行一次 V2；都已匹配则跳过；不重跑 V1。升级 SQL 在应用资源目录之外，只供手工执行。已有订单的截止时间默认为 `0`，不会因这次升级被关闭。
- 保持自动迁移关闭。若某环境已有旧版 V1 的 Flyway 历史记录，新文件的校验和会不同，不要直接启用 Flyway 或执行 `repair`。
- `initCollections` 成功不代表订单表已升级。发布后通过小程序实际调用 `listOrders`；新订单无法打开或列表报 HTTP 500 时，在云托管日志检查对应请求，并确认承接流量的版本及其连接的 MySQL 是否已补齐 V2。
- 新订单默认有 5 分钟接单窗口。后台约每 15 秒扫描，按店铺、订单和商品加锁逐单处理，关闭状态、库存恢复与双方站内信在同一事务。详情读取和人工接单操作也会校验到期时间。超时不消耗微信授权。
- 云托管需要至少一个运行实例，才能在没有小程序请求时执行定时扫描。若缩到 0，下次启动后补扫；查看详情和尝试处理时也会补关单。`ORDER_TIMEOUT_ENABLED=false` 会关闭扫描且不再给新单设置时限，已设定的截止时限仍有效；数据库字段仍须先添加。
- Spring/MyBatis 联调测试使用独立 MySQL 容器，执行 `mvn -Pmysql-it verify`（需要 Docker）。可选的共享库只读检查与当前 V1 结构比对，不执行建表或变更。

## 验证环境准备

以下是人工准备和验证步骤，代码实现不代表已经部署或完成真机验收。

1. 为本服务准备独立、空的 MySQL 8 数据库，禁止填写原业务库连接：
   ```sql
   CREATE DATABASE snacks_cloudrun_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   ```
2. 通过运行环境注入配置，不把真实凭据提交到代码或打入镜像：

   | 环境变量 | 含义 |
   | --- | --- |
   | `MYSQL_ADDRESS` | 独立测试 MySQL 的 `主机:端口` |
   | `MYSQL_DATABASE` | 默认 `snacks_cloudrun_test`，必须是指定测试库 |
   | `MYSQL_USERNAME` / `MYSQL_PASSWORD` | 仅对测试库有权限的数据库账号 |
   | `WECHAT_APPID` | 唯一允许访问的小程序 AppID，不配置则拒绝业务请求 |
   | `PORT` | 默认 `80`，可覆盖；云托管端口设置需与之相同 |

3. 启动服务前，在空的新库人工执行一次 [V1 初始化 SQL](src/main/resources/db/migration/V1__snacks_business.sql)。应用启动默认不执行建表、迁移或数据初始化：`spring.flyway.enabled=false`、`spring.sql.init.mode=never`、`snacks.initialize-on-startup=false`。
4. 不自动 baseline 非空库，不通过小程序请求建表；`initCollections` 仅兼容返回 `true`。现有库无需为启动补建 `flyway_schema_history`，也不要重复执行 V1。表结构和初始数据由维护者人工管理；管理员主动同步字典功能保留。
5. 新环境的平台人员和商家权限需单独建立，见下方首位管理员初始化；已有有效管理员不用重复插入。不会把第一位访问者自动设为管理员。
6. 小程序默认使用 Java 云托管，管理员仅在本机内存切换测试后端；不需要模式配置表或切换 SQL。

### 微信云托管身份与网络前提

- 小程序通过 `wx.cloud.callContainer` 调用业务 `/api/snacks`，配置云托管环境和 `X-WX-SERVICE`；客户端不能提供操作者 OpenID。
- 服务只读取微信云托管调用链路自动注入的 `X-WX-SOURCE`、`X-WX-APPID`、`X-WX-OPENID`，校验 AppID、身份缺失和重复头。这与开发管理中的独立“微信网关”产品无关，无需开通后者。当前限定同一小程序，不启用跨账号资源复用，也不提供生产 mock 身份开关。
- **必须关闭公网业务入口，确保业务容器只能经微信云托管调用链路访问。** 任意公网客户端都能伪造请求头；仅设置 AppID 并不足以保证鉴权安全。部署验证时必须检查这一边界，不能为调试开放业务公网入口。
- 未来 Web 后台需要单独设计登录会话及身份验证，不能复用自填微信头作为登录。
- 参考 [微信云托管快速开始](https://developers.weixin.qq.com/miniprogram/dev/wxcloudrun/src/basic/guide.html)。

## 本地调试
下载代码在本地调试，请参考[微信云托管本地调试指南](https://developers.weixin.qq.com/miniprogram/dev/wxcloudrun/src/guide/debug/)。

当前本地暂与云托管共用 MySQL 5.7 的 `springboot_demo`，不同于上方独立库验收建议。项目根目录 `application-local.yml` 直接保存本地数据源配置，已被 Git 忽略且不打入镜像；切勿提交凭据。IDEA 使用 JDK 11，工作目录设为项目根目录，Program arguments 填 `--spring.profiles.active=local`。本地业务操作会修改共享库中的真实数据。

## 实时开发
代码变动时，不需要重新构建和启动容器，即可查看变动后的效果。请参考[微信云托管实时开发指南](https://developers.weixin.qq.com/miniprogram/dev/wxcloudrun/src/guide/debug/dev.html)

## Dockerfile最佳实践
请参考[如何提高项目构建效率](https://developers.weixin.qq.com/miniprogram/dev/wxcloudrun/src/scene/build/speed.html)

## 目录结构说明
~~~
.
├── Dockerfile                      Dockerfile 文件
├── LICENSE                         LICENSE 文件
├── README.md                       README 文件
├── container.config.json           模板部署「服务设置」初始化配置（二开请忽略）
├── mvnw                            mvnw 文件，处理mevan版本兼容问题
├── mvnw.cmd                        mvnw.cmd 文件，处理mevan版本兼容问题
├── pom.xml                         pom.xml文件
├── settings.xml                    maven 配置文件
├── springboot-cloudbaserun.iml     项目配置文件
├── tools/generate-schema.js        开发期建表、字典和字段说明生成器
├── sql/upgrade                    存量库手工升级脚本（不随应用执行）
└── src                             源码目录
    ├── main/java/com/tencent/wxcloudrun
    │   ├── controller              HTTP 入口
    │   ├── dto                     动态请求、响应及 JSON 快照对象
    │   ├── service                 业务事务、权限、DTO 装饰和微信调用
    │   ├── model                   15 个业务实体及公共基础实体
    │   ├── dao                     每表 Mapper 接口和 Jackson TypeHandler
    │   └── config                  身份解析、异常和运行配置
    └── main/resources
        ├── mapper                  业务实体对应的 Mapper XML/resultMap
        ├── db/migration            V1 业务建表脚本（新库一次执行，默认不自动执行）
        └── snacks                  中文字典与字段说明资源
~~~


## 业务 API

`POST /api/snacks`，JSON 请求格式为 `{ "action": "getMyIdentity" }`，其他 action 参数与原云函数一致。

```json
{ "success": true, "data": {} }
```

失败响应为 `{ "success": false, "message": "中文提示", "code": "错误码" }`。业务错误一般保留 HTTP 200；身份失败为 401/403，并发或幂等冲突为 409，内部异常为 500 且不暴露 SQL 或堆栈。未知 action 为 `UNKNOWN_ACTION`。

- `SnacksService` 显式注册身份、买家资料、申请审批、收款、店铺、商品、订单、平台管理、字典和通知 action。按 controller / dto / service / dao / model / config 分层。
- 保留 `_id`、camelCase、中文标签、毫秒时间戳及原数组、`null`、`true` 响应语义；金额为整数分，业务日按 `Asia/Shanghai` 计算。
- `createOrder` 要求 `order.requestId`（8–64 位字母、数字、下划线或连字符）。同一买家同一键和内容返回原订单；内容变化返回 `IDEMPOTENCY_CONFLICT`，不自动重试。
- 下单以服务端价格计价，合并商品并锁定库存；订单、库存和本单授权绑定同事务。取消/拒单回库存及完成计销量只执行一次。
- 编辑已有商品必须带加载时的 `product.version`，库存或资料变化会推进版本，过期保存需刷新。业务 ID 使用 `cr_` 前缀，不能当成旧云数据库 ID。
- 21 张业务表分别使用“强类型实体 + Mapper 接口 + 同名 XML/resultMap”。动态 `Data` 只保留在 HTTP 输入输出和 JSON 快照边界；`EntityView` 统一恢复 `_id`、camelCase 和中文标签。XML 固定表名、列名、过滤、排序和限制，参数均使用 `#{}`，不存在跨表通用 Mapper 或客户端 SQL 片段。
- 21 张表和 JSON 字段说明见 `src/main/resources/snacks/schemas.json`。`tools/generate-schema.js` 是开发期工具，不在 Java 运行时执行；只更新字典及字段说明时使用 `--resources-only`。变更表结构时同步更新新库的 V1 与 `sql/upgrade/` 中给存量库的增量脚本。

## 首位超级管理员初始化（仅测试库）

仅新环境没有首位管理员时使用；已有有效 `SUPER_ADMIN` 不重复执行。先由维护者确认业务表已准备完成，以指定微信测试账号通过可信云托管链路调用 Java `getMyIdentity` 建立普通用户，获取本 AppID 下的 OpenID；使用 Java 业务会话时也可从“我的 → 复制我的身份ID”获取。

由有权限的数据库维护者检查连接和 `DATABASE()` 后，手动执行下方 SQL。示例库名必须与实际目标核对，当前共享库与此隔离测试库不同。`@bootstrap_openid` 必须显式填写，空值不会创建账号；只允许为已访问过的 ACTIVE 用户创建首位管理员，不覆盖已有人员或自动提权。

```sql
USE snacks_cloudrun_test;
SELECT DATABASE();
SET @bootstrap_openid = ''; -- 填写指定测试人员的真实 OpenID，不能为空
SET @bootstrap_now = CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000 AS UNSIGNED);

INSERT INTO platform_users
  (`_id`, `openid`, `role`, `displayName`, `phone`, `status`, `createdBy`, `createdAt`, `updatedAt`)
SELECT CONCAT('cr_', REPLACE(UUID(), '-', '')), u.openid, 'SUPER_ADMIN',
       '测试平台负责人', '', 'ACTIVE', u.openid, @bootstrap_now, @bootstrap_now
FROM users u
WHERE u.openid = @bootstrap_openid AND u.status = 'ACTIVE'
  AND @bootstrap_openid REGEXP '^[a-zA-Z0-9_-]{1,64}$'
  AND NOT EXISTS (SELECT 1 FROM platform_users p WHERE p.role = 'SUPER_ADMIN')
  AND NOT EXISTS (SELECT 1 FROM platform_users p WHERE p.openid = @bootstrap_openid);
SELECT ROW_COUNT() AS created_admin_count;
```

应创建 1 条；为 0 时检查用户、库名和已有管理员，不要改成无条件更新。重新进入“我的”确认权限，其他人员通过平台管理页添加。此 SQL 是人工初始化示例，没有对应的自助提权 API。

## 通知配置

- `notification_templates` 表须已准备好，但无需手工插入模板记录。缺少固定模板时，管理表单、公开配置和本人诊断返回内存中的停用草稿（`enabled=false`、`miniprogramState=trial`、默认送达节点），读取不创建模板记录；缺表或数据库故障仍明确报错。
- 在 Java 业务会话的“消息模板配置”填写模板 ID、实际关键词编号及接单/送达节点。有权限的管理员首次主动保存且参数校验通过后创建固定模板，后续保存更新原记录，保留主键和创建时间。补建、更新和审计共用 action 事务，并发保存按固定业务键及行锁处理；未授权或非法请求不能补记录。
- 自动建表、迁移和启动初始化仍保持关闭，不需要重复执行 V1、同步字典或打开初始化开关。首次保存修复须重新构建并部署 Java 新版本后生效，单纯重新编译小程序或重启旧镜像无效。未配置时不启用微信推送，也不伪造发送成功。
- 云托管控制台开启“开放接口服务”，在云调用权限中核对 `/cgi-bin/message/subscribe/send`，并按控制台要求创建新服务版本使配置生效。Java 通过 `http://api.weixin.qq.com/cgi-bin/message/subscribe/send` 调用，按 HTTP API 使用 `template_id`、`miniprogram_state` 并检查 `errcode`，不依赖 `wx-server-sdk`。
- 发送客户端独立解析 JSON，不再因响应为 `text/plain` 或 `application/octet-stream` 丢失结果；非 2xx 响应中的明确微信错误码也会保存。只有 HTTP 成功且 `errcode=0` 才确认发送成功；HTML、空响应和非法错误码按未知处理，不保存原始错误页或网络异常文本。
- “授权成功”不等于微信推送成功。通过管理页本次消息对应的投递记录定位：`-604101` 检查云调用权限，`41001` 检查开放接口免令牌调用是否生效，`47003` 检查模板关键词和字段值，`43101` 检查微信剩余授权；`HTTP_*`、`WECHAT_NETWORK_ERROR`、`WECHAT_RESPONSE_INVALID` 仍为 `UNKNOWN`，不是明确拒绝，不自动重发。
- 本次只读核实到云端两条 `UNKNOWN` 记录，旧版本未保存具体异常，不能据此断言是权限或响应格式问题。响应兼容及诊断修复已经过本地测试，需部署新 Java 并重新编译小程序后才能取得新诊断；本次未发送真实测试消息或修改云端权限。
- 商家/平台业务通知保留站内信；买家每单授权仅用于 `ACCEPTED` 或 `DELIVERED` 中选定的一次通知。必须是本人、BUYER、ORDER_SUBMIT 的本单 grant，不能转绑或借用历史授权。
- 站内消息及待发送记录随事务保存，微信调用在提交后执行。发送前原子领取授权；明确失败或结果未知只记录诊断，不自动重发，也不承诺外部消息严格 exactly-once。进程中断残留的 PENDING/SENDING 需人工诊断，本次未建设恢复重试队列。
- 同一 AppID 的微信授权配额不会因 MySQL 与云数据库隔离而独立；真实测试需指定人员单独授权，避免两边同时推送。

## 后端模式不存入数据库

已取消全局配置表、控制接口及其手工建表脚本。小程序默认 Java，切换仅更新本机本次运行的内存配置，不向 MySQL 保存模式，也无需新增表。若维护者曾自行执行旧配置脚本，已有表不会被本版读取或自动删除。

- 原业务表和有效超级管理员仍需准备好；已有人员不必重复初始化。切换测试不会复制角色，双方须独立授权同一账号。
- 中文字典和字段说明可在 Java 会话的“数据库中文说明”主动同步；不建表、不初始化通知模板、不迁移业务数据。
- 通知模板、店铺、商品、订单、库存和其他角色不自动从原云数据库同步。需要旧数据时另行安排迁移，不能直接混用业务 ID。
- `MYSQL_*`、`WECHAT_APPID` 等属于部署配置，本机连接继续由根目录 `application-local.yml` 提供；云托管环境与服务名固定在小程序 `app.js`。
- 本次没有执行共享库 SQL、部署、发布、生产切流、提交或推送。

## 小程序切换与数据边界

小程序 `miniprogram/app.js` 保持 `useCloud=true`、默认 `backendProvider: 'cloudrun'`，固定环境 `prod-d0gs4er2552d66779`、服务 `springboot-7j2n`、Java 路径 `/api/snacks`。原 `env` 继续供云函数及图片存储使用。

- “我的 → 平台管理后台 → 本机后端测试”仅对当前后端的超级管理员显示。点击后检查双方同一账号的超级管理员权限及目标服务，成功才在本机切换并重建页面，不影响其他用户。
- 后端选择不持久化。切后台返回、刷新页面保留本机选择；下一次 `App.onLaunch` 冷启动恢复默认 Java。
- 默认 Java 不可用时启动失败，不自动换库；已切到云函数的会话无需访问 Java 读取模式。目标检查失败保留原后端，页面重载失败恢复原本机配置，业务请求不跨库重发。
- 缓存、待结算、授权和下单编号按后端及环境隔离。带记录 ID 的旧外部链接默认属于云函数，明确来源不匹配只阻断，不自动切换。无 ID、无来源标记的普通页面恢复不误判。

切到 `cloudfunction` 仅让本机本次运行重新访问原库：MySQL 测试订单、库存、角色、消息不会回写，原库也不会自动出现在 MySQL。这不是生产数据回滚方案；正式全量切换前需另行安排迁移、在途订单、上线窗口与回滚数据方案。

## 发布前验证、镜像构建与健康检查

在完整的 Java 仓库根目录，对**待部署的同一个提交**先用 Java 11 执行验证，通过后再提交给云托管构建：

```sh
# 常规发布前验证：单测与 V1/V2 SQL 文件的结构一致性检查，不连接数据库
mvn -B -ntp clean verify
# 涉及 SQL 或订单事务时可改用此命令，需 Docker，只使用测试启动的独立 MySQL 8.0.36
mvn -B -ntp -Pmysql-it clean verify
```

本机 Maven 不在 PATH 时，可使用：

```sh
"/Applications/IntelliJ IDEA CE.app/Contents/plugins/maven/lib/maven3/bin/mvn" -B -ntp -f /Users/shuaibin/IdeaProjects/snacks_to_dormitor_end/pom.xml clean verify
```

- 云托管镜像只复制 `src/main` 并用 `-Dmaven.test.skip=true` 打包，不编译或运行测试，也不复制 `sql/upgrade/`。这不改变 V2 的人工执行方式，不替代发布前对目标库的核对。
- 常规验证覆盖 45 个 action 的契约、身份权限、订单状态和通知，以及实体/Mapper/XML、建表注释和 V1/V2 的结构一致性。共享库的可选只读检查默认跳过。
- `mysql-it` 仅对自身启动的隔离 MySQL 容器开启迁移和种子数据，验证事务、并发与回滚，不改变本地或云端默认开关。微信客户端使用测试替身，不会发真实消息。
- 制品为 `target/springboot-wxcloudrun-1.0.jar`。构建目录 `target/` 和本地 `.idea/` 不应提交。
- 存活探针：`/actuator/health/liveness`；就绪探针：`/actuator/health/readiness`（含数据库）；综合健康：`/actuator/health`。业务端口默认 80，健康接口不返回内部详情。
- 镜像构建成功不等于完成线上验收；部署后仍需检查就绪探针和小程序业务调用。
- 编译与运行统一使用 Java 11，Dockerfile 构建镜像为 `maven:3.9.9-eclipse-temurin-11`，运行镜像为 `eclipse-temurin:11-jre-jammy`。Spring Boot 暂保留 2.5.5；生产发布前必须另行完成依赖支持状态和安全升级评估。云端需重新构建部署新版本才能更新 Java，单纯重启旧镜像不会生效。

### 源码部署已构建成功，但推送 TCR 失败

如果日志已经有 `BUILD SUCCESS` 和镜像导出成功，却在 `Pushing Docker image to TCR` 后报 `blob unknown to registry`，应先排查镜像仓库推送，不要为此改 Java、数据库脚本或服务端口。可先用同一提交重试一次。若复现，把失败版本、时间、镜像标签、报错摘要与构建日志提交给微信云托管/腾讯云支持排查。

日志若同时出现 `exporting attestation manifest` 与 `exporting manifest list`，可以用下面的方法绕开平台的源码构建与推送：在有 Docker Buildx 的机器或 CI 上，用同一已验证提交构建单个 `linux/amd64` 镜像，关闭附加构建证明和 SBOM，推到自己有权写入、云托管能拉取的 TCR 仓库。不要在 Dockerfile 或服务运行环境变量中设置 Buildx 开关，这些参数属于执行构建的客户端。

```sh
# 在 Java 仓库根目录执行；使用自己的命名空间和仓库名，并把下面的标签换为本次发布的唯一值。
IMAGE='ccr.ccs.tencentyun.com/你的命名空间/你的镜像仓库:v1.1-唯一标签'
docker login ccr.ccs.tencentyun.com
docker buildx build --platform linux/amd64 --provenance=false --sbom=false \
  --output type=registry,oci-mediatypes=false --tag "$IMAGE" .
docker buildx imagetools inspect "$IMAGE"
```

镜像推送和检查成功后，在原服务 `springboot-odu4` 的新版本发布中选镜像部署并填写该镜像地址，不要新建服务或修改小程序中的服务名。沿用已有端口、运行环境变量和探针设置；发布后按 [云托管镜像部署说明](https://docs.cloudbase.net/run/deploy/deploy/deploying-image) 验证新版本。此路径绕开平台的源码推送步骤，不证明平台故障的具体原因，也不执行 V2 SQL。

## 原计数器示例（默认关闭）

原示例 Controller 保留，只有显式设置 `snacks.examples-enabled=true` 才暴露 `/`、`/api/count`，且需另行准备原示例表。它不参与业务建表和初始化，以下仅是模板接口参考，不用于真实业务部署。

### `GET /api/count`

获取当前计数

#### 请求参数

无

#### 响应结果

- `code`：错误码
- `data`：当前计数值

##### 响应结果示例

```json
{
  "code": 0,
  "data": 42
}
```

#### 调用示例

```
curl https://<云托管服务域名>/api/count
```



### `POST /api/count`

更新计数，自增或者清零

#### 请求参数

- `action`：`string` 类型，枚举值
  - 等于 `"inc"` 时，表示计数加一
  - 等于 `"clear"` 时，表示计数重置（清零）

##### 请求参数示例

```
{
  "action": "inc"
}
```

#### 响应结果

- `code`：错误码
- `data`：当前计数值

##### 响应结果示例

```json
{
  "code": 0,
  "data": 42
}
```

#### 调用示例

```
curl -X POST -H 'content-type: application/json' -d '{"action": "inc"}' https://<云托管服务域名>/api/count
```

## 使用注意
数据库和微信身份配置均以上方“验证环境准备”为准。不要直接沿用模板默认数据库或为了调试跳过云托管身份与网络边界限制；缺少配置时服务或业务请求应明确失败，不自动回退到旧后端。


## License

[MIT](./LICENSE)
