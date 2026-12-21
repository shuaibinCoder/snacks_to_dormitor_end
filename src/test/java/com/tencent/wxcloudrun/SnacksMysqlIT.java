package com.tencent.wxcloudrun;

import com.tencent.wxcloudrun.dao.*;
import com.tencent.wxcloudrun.dto.Data;
import com.tencent.wxcloudrun.model.*;
import com.tencent.wxcloudrun.service.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.core.NestedExceptionUtils;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.tencent.wxcloudrun.dto.Data.*;
import static com.tencent.wxcloudrun.constant.SnacksConstants.*;

/** 只连接本测试启动的 MySQL 8 容器；普通 mvn test 不执行此类。 */
@SpringBootTest(properties = {"snacks.wechat.appid=wx-test", "server.port=0",
    "snacks.order-timeout.sweep-interval-ms=3600000"})
@Testcontainers
class SnacksMysqlIT {
  @Container
  static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
      .withDatabaseName("snacks_cloudrun_test").withUsername("test").withPassword("test")
      .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci");

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", MYSQL::getJdbcUrl);
    r.add("spring.datasource.username", MYSQL::getUsername);
    r.add("spring.datasource.password", MYSQL::getPassword);
    // 只为测试创建的隔离容器显式开启迁移和种子数据，应用默认仍全部关闭。
    r.add("spring.flyway.enabled", () -> true);
    r.add("snacks.initialize-on-startup", () -> true);
  }

  @Autowired SnacksService api;
  @Autowired ProductMapper products;
  @Autowired OrderMapper orders;
  @Autowired OrderService orderService;
  @Autowired OrderTimeoutJob timeoutJob;
  @Autowired StoreMapper stores;
  @Autowired UserMapper users;
  @Autowired PlatformUserMapper platformUsers;
  @Autowired NotificationTemplateMapper templates;
  @Autowired NotificationGrantMapper grants;
  @Autowired NotificationMapper notifications;
  @Autowired NotificationDeliveryMapper deliveries;
  @Autowired PlatformTransactionManager manager;
  @Autowired NotificationService notices;
  @Autowired NotificationDeliveryService delivery;
  @Autowired SystemDataService system;
  @Autowired JdbcTemplate jdbc;
  @MockBean WechatMessageClient wechat;
  private String admin;
  private String seller;
  private String buyer;
  private String storeId;
  private String campusId;
  private String buildingId;
  private String productId;
  private Data application;
  private TransactionTemplate tx;

  private Object call(String action, String user, Data input) {
    return api.execute(new Data(input).with("action", action), user);
  }

  private Data object(String action, String user, Data input) {
    return (Data) call(action, user, input);
  }

  private Data order(String request, long quantity) {
    return of("requestId", request, "storeId", storeId,
        "items", Arrays.asList(of("productId", productId, "quantity", quantity)),
        "contactName", "测试同学", "phone", "13800000000", "location", "101门口", "deliveryCampusId", campusId, "deliveryBuildingId", buildingId,
        "deliveryMethod", "送到寝室门口", "note", "测试订单");
  }

  private Data create(String user, String key, long qty) {
    return object("createOrder", user, of("order", order(key, qty)));
  }

  private Data status(String id, String user, String value) {
    return object("updateOrderStatus", user, of("orderId", id, "status", value));
  }

  private long count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Long.class, args);
  }

  private void platformUser(String openid) {
    PlatformUser user = new PlatformUser();
    user.setOpenid(openid);
    user.setRole(PlatformRole.SUPER.code());
    user.setStatus("ACTIVE");
    tx.execute(s -> platformUsers.insert(Entities.create(user)));
  }

  @BeforeEach
  void setup() {
    tx = new TransactionTemplate(manager);
    admin = "admin_" + id();
    seller = "seller_" + id();
    buyer = "buyer_" + id();
    when(wechat.send(any(Data.class))).thenReturn(of("errcode", 0));
    tx.execute(s -> {
      NotificationTemplate template = templates.selectByKey(TEMPLATE_KEY);
      template.setEnabled(false);
      template.setTemplateId("");
      return templates.updateConfig(Entities.update(template));
    });
    platformUser(admin);
    campusId = object("saveCampus", admin, of("campus", of("schoolName", "测试学校" + id(),
        "campusName", "东校区", "latitude", "30.123456", "longitude", "120.123456"))).text("_id");
    application = object("submitMerchantApplication", seller, of("application",
        of("storeName", "测试零食铺🍪", "ownerName", "经营者", "phone", "13800000000",
            "campusId", campusId, "businessCategories", Arrays.asList("零食"))));
    call("markApplicationContacted", admin, of("applicationId", application.text("_id")));
    call("setPaymentPending", admin, of("applicationId", application.text("_id"), "feeAmount", 12300));
    call("confirmOfflinePayment", admin, of("applicationId", application.text("_id")));
    storeId = object("approveMerchantApplication", admin, of("applicationId", application.text("_id"))).text("storeId");
    buildingId = saveBuilding(campusId, "1号楼");
    saveDelivery(buildingId, List.of(), "");
    productId = object("saveProduct", seller, of("product",
        of("storeId", storeId, "name", "饼干🍪", "price", 500, "stock", 10))).text("_id");
  }

  @Test
  void migrationJsonContractsAndAtomicApproval() {
    assertEquals(21, ((List<?>) call("listCollectionSchemas", admin, new Data())).size());
    assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1", Integer.class) >= 1);
    Data identity = object("getMyIdentity", seller, new Data());
    assertTrue(identity.array("roles").contains("MERCHANT_OWNER"));
    assertEquals("测试零食铺🍪", identity.object("store").text("name"));
    assertTrue(identity.object("store").flag("isOpen"));
    Data detail = object("getMerchantApplicationDetail", admin, of("applicationId", application.text("_id")));
    assertEquals(1, detail.array("payments").size());
    assertEquals("APPROVED", detail.object("application").text("status"));
    assertEquals("零食", detail.object("application").array("businessCategories").get(0));
    assertEquals(4, count("SELECT COUNT(*) FROM audit_logs WHERE targetId=?", application.text("_id")));
    assertThrows(BusinessException.class,
        () -> call("requestMoreInformation", admin, of("applicationId", application.text("_id"), "message", "补资料")));
    assertThrows(BusinessException.class,
        () -> call("markApplicationContactFailed", admin, of("applicationId", application.text("_id"))));
    assertNull(call("getMyStore", buyer, new Data()));
    assertEquals(true, call("initCollections", buyer, new Data()));
    assertNull(users.selectByOpenid("never-created", false));
    call("syncChineseDescriptions", admin, new Data());
  }

  @Test
  void buyerProfileInitializesOnceAndNeverOverwritesCloudWithOldDevice() throws Exception {
    ExecutorService devices = Executors.newFixedThreadPool(2);
    try {
      Callable<Data> firstOpen = () -> object("getBuyerProfile", buyer, of("claimWelcome", true));
      Future<Data> a = devices.submit(firstOpen);
      Future<Data> b = devices.submit(firstOpen);
      Data one = a.get(10, TimeUnit.SECONDS), two = b.get(10, TimeUnit.SECONDS);
      assertFalse(one.text("nickname").isEmpty());
      assertEquals(one.text("nickname"), two.text("nickname"));
      assertNotEquals(one.flag("showWelcome"), two.flag("showWelcome"));
      assertEquals(1, count("SELECT COUNT(*) FROM buyer_profiles WHERE openid=?", buyer));
      assertFalse(one.containsKey("openid"));
      String assigned = one.text("defaultNickname");
      object("saveBuyerNickname", buyer, of("nickname", "夜宵小布丁🍪", "openid", seller));
      Data otherDevice = object("getBuyerProfile", buyer,
          of("claimWelcome", true, "legacyProfile", of("nickname", "旧名", "welcomeSeen", true)));
      assertEquals("夜宵小布丁🍪", otherDevice.text("nickname"));
      assertFalse(otherDevice.flag("showWelcome"));
      assertEquals(assigned, object("saveBuyerNickname", buyer, of("nickname", "  ")).text("nickname"));
      assertThrows(BusinessException.class, () -> call("saveBuyerNickname", buyer, of("nickname", "长".repeat(25))));
      Data imported = object("getBuyerProfile", seller,
          of("claimWelcome", true, "legacyProfile", of("nickname", "旧版商家昵称", "welcomeSeen", true)));
      assertEquals("旧版商家昵称", imported.text("nickname"));
      assertFalse(imported.flag("showWelcome"));
      assertTrue(object("getMyIdentity", seller, new Data()).array("roles").contains("MERCHANT_OWNER"));
    } finally { devices.shutdownNow(); }
  }

  @Test
  void buyerAddressesAreOwnerScopedAndChangesDoNotRewriteOrderSnapshot() {
    Data payload = of("deliveryCampusId", campusId, "deliveryBuildingId", buildingId,
        "location", "101门口", "contactName", "测试同学", "phone", "13800000000", "label", "伪造标签", "ownerOpenid", seller);
    Data first = object("saveBuyerAddress", buyer, of("address", payload, "openid", seller));
    assertFalse(first.containsKey("ownerOpenid"));
    assertTrue(first.text("label").endsWith("东校区 · 1号楼"));
    assertEquals(first.text("id"), object("saveBuyerAddress", buyer, of("address", payload)).text("id"));
    assertEquals(first.text("id"), object("listBuyerAddresses", buyer, new Data()).text("defaultId"));
    assertTrue(object("listBuyerAddresses", admin, of("openid", buyer)).array("addresses").isEmpty());
    for (String action : List.of("deleteBuyerAddress", "setDefaultBuyerAddress", "saveBuyerAddress")) {
      assertThrows(BusinessException.class, () -> call(action, seller, of("addressId", first.text("id"), "address", payload)));
    }
    String west = object("saveCampus", admin, of("campus", of("schoolName", "另一个学校" + id(), "campusName", "西校区"))).text("_id");
    assertThrows(BusinessException.class, () -> call("saveBuyerAddress", buyer,
        of("address", new Data(payload).with("deliveryCampusId", west))));
    assertThrows(BusinessException.class, () -> call("saveBuyerAddress", buyer,
        of("address", new Data(payload).with("phone", "123"))));
    Data order = create(buyer, "checkout_addr_snapshot_1", 1);
    String second = object("saveBuyerAddress", buyer, of("address", new Data(payload).with("location", "楼梯口"))).text("id");
    assertEquals(second, object("setDefaultBuyerAddress", buyer, of("addressId", second)).text("defaultId"));
    object("saveBuyerAddress", buyer, of("addressId", first.text("id"), "address", new Data(payload).with("location", "别的交接点")));
    assertEquals(first.text("id"), object("deleteBuyerAddress", buyer, of("addressId", second)).text("defaultId"));
    assertTrue(object("deleteBuyerAddress", buyer, of("addressId", first.text("id"))).array("addresses").isEmpty());
    Data snapshot = object("getOrder", buyer, of("orderId", order.text("_id")));
    assertTrue(snapshot.text("location").endsWith("101门口"));
    assertEquals("测试同学", snapshot.text("contactName"));
  }

  @Test
  void nearbyRecommendationsOnlyReturnOpenConfiguredStoresWithStockInMatchedCampus() {
    Data nearby = of("campusIds", List.of(campusId));
    List<Data> recommended = list("listNearbyAvailableStores", buyer, nearby);
    assertEquals(List.of(storeId), recommended.stream().map(row -> row.text("_id")).collect(java.util.stream.Collectors.toList()));
    assertFalse(recommended.get(0).containsKey("ownerOpenid"));
    assertTrue(list("listNearbyAvailableStores", buyer, of("campusIds", List.of("remote"))).isEmpty());
    assertTrue(list("listNearbyAvailableStores", buyer, new Data()).isEmpty());
    assertThrows(BusinessException.class, () -> call("listNearbyAvailableStores", buyer, of("campusIds", List.of(12))));
    object("setStoreOpen", seller, of("storeId", storeId, "isOpen", false));
    assertTrue(list("listNearbyAvailableStores", buyer, nearby).isEmpty());
    object("setStoreOpen", seller, of("storeId", storeId, "isOpen", true));
    jdbc.update("UPDATE stores SET deliveryBuildingIds=JSON_ARRAY() WHERE _id=?", storeId);
    assertTrue(list("listNearbyAvailableStores", buyer, nearby).isEmpty());
    saveDelivery(buildingId, List.of(), "");
    jdbc.update("UPDATE products SET stock=0 WHERE _id=?", productId);
    assertTrue(list("listNearbyAvailableStores", buyer, nearby).isEmpty());
    jdbc.update("UPDATE products SET stock=1, status='OFF' WHERE _id=?", productId);
    assertTrue(list("listNearbyAvailableStores", buyer, nearby).isEmpty());
  }

  @Test
  void deliveryPhotoIsOptionalPrivateAndSavedAtomicallyWithTheStatus() throws Exception {
    String id = create(buyer, "checkout-with-photo", 1).text("_id");
    Data change = of("orderId", id, "status", "DELIVERED", "deliveryPhotoBase64", deliveryJpeg(24));
    assertThrows(BusinessException.class, () -> call("updateOrderStatus", seller, change));
    status(id, seller, "ACCEPTED");
    status(id, seller, "DELIVERING");
    assertThrows(BusinessException.class, () -> call("updateOrderStatus", buyer, change));
    assertThrows(BusinessException.class, () -> call("updateOrderStatus", seller, new Data(change).with("deliveryPhotoBase64", "not-jpeg")));
    assertThrows(BusinessException.class, () -> call("updateOrderStatus", seller, new Data(change).with("deliveryPhotoBase64", deliveryJpeg(1025))));
    assertEquals("DELIVERING", object("getOrder", buyer, of("orderId", id)).text("status"));
    assertEquals(0, count("SELECT COUNT(*) FROM order_delivery_photos WHERE orderId=?", id));
    assertTrue(object("updateOrderStatus", seller, change).flag("hasDeliveryPhoto"));
    assertTrue(object("getOrder", buyer, of("orderId", id)).flag("hasDeliveryPhoto"));
    assertFalse(object("getOrder", admin, of("orderId", id)).flag("hasDeliveryPhoto"));
    assertFalse(list("listOrders", buyer, new Data()).stream().anyMatch(row -> row.containsKey("hasDeliveryPhoto") || row.containsKey("imageBase64")));
    assertThrows(BusinessException.class, () -> call("getOrderDeliveryPhoto", admin, of("orderId", id, "openid", buyer)));
    Data result = object("getOrderDeliveryPhoto", buyer, of("orderId", id));
    byte[] bytes = Base64.getDecoder().decode(result.text("imageBase64"));
    assertEquals(24, javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes)).getWidth());
    assertFalse(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).contains("private-metadata"));
    assertEquals(result, object("getOrderDeliveryPhoto", seller, of("orderId", id)));
    assertThrows(BusinessException.class, () -> call("updateOrderStatus", seller, change));
    assertEquals(1, count("SELECT COUNT(*) FROM order_delivery_photos WHERE orderId=?", id));
    status(id, buyer, "COMPLETED");
    assertTrue(object("getOrder", buyer, of("orderId", id)).flag("hasDeliveryPhoto"));

    String without = create(buyer, "checkout-without-photo", 1).text("_id");
    status(without, seller, "ACCEPTED");
    status(without, seller, "DELIVERING");
    jdbc.execute("CREATE TRIGGER fail_delivery_photo BEFORE INSERT ON order_delivery_photos FOR EACH ROW "
        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='测试写图失败'");
    try {
      assertThrows(RuntimeException.class, () -> call("updateOrderStatus", seller, new Data(change).with("orderId", without)));
      assertEquals("DELIVERING", object("getOrder", buyer, of("orderId", without)).text("status"));
      assertEquals(0, count("SELECT COUNT(*) FROM order_delivery_photos WHERE orderId=?", without));
    } finally { jdbc.execute("DROP TRIGGER fail_delivery_photo"); }
    assertFalse(status(without, seller, "DELIVERED").flag("hasDeliveryPhoto"));
  }

  @Test
  void multipleDeliveryPhotosAreOrderedPrivateAndRollBackAsOneDelivery() throws Exception {
    String id = create(buyer, "checkout-three-photos", 1).text("_id");
    status(id, seller, "ACCEPTED");
    status(id, seller, "DELIVERING");
    assertEquals(3, object("getOrder", seller, of("orderId", id)).number("deliveryPhotoMaxCount"));
    assertFalse(object("getOrder", buyer, of("orderId", id)).containsKey("deliveryPhotoMaxCount"));
    List<byte[]> good = new ArrayList<>();
    for (int width : List.of(40, 24, 32)) good.add(Base64.getDecoder().decode(deliveryJpeg(width)));
    assertThrows(BusinessException.class, () -> api.deliverWithPhotos(id, buyer, good));
    assertThrows(BusinessException.class, () -> api.deliverWithPhotos(id, seller, List.of(good.get(0), new byte[]{1,2,3,4}, good.get(2))));
    assertThrows(BusinessException.class, () -> api.deliverWithPhotos(id, seller, List.of(good.get(0), good.get(0), good.get(0), good.get(0))));
    assertThrows(BusinessException.class, () -> api.deliveryPhotoPacket(id, buyer));
    jdbc.execute("CREATE TRIGGER fail_second_delivery_photo BEFORE INSERT ON order_delivery_photos FOR EACH ROW "
        + "BEGIN IF NEW.position = 2 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='第二张写图失败'; END IF; END");
    try {
      assertThrows(RuntimeException.class, () -> api.deliverWithPhotos(id, seller, good));
      assertEquals("DELIVERING", object("getOrder", buyer, of("orderId", id)).text("status"));
      assertEquals(0, count("SELECT COUNT(*) FROM order_delivery_photos WHERE orderId=?", id));
      assertEquals(0, count("SELECT COUNT(*) FROM notifications WHERE bizId=? AND type='ORDER_DELIVERED'", id));
    } finally { jdbc.execute("DROP TRIGGER fail_second_delivery_photo"); }

    assertEquals(3, api.deliverWithPhotos(id, seller, good).number("deliveryPhotoCount"));
    assertEquals(3, object("getOrder", buyer, of("orderId", id)).number("deliveryPhotoCount"));
    assertThrows(BusinessException.class, () -> api.deliveryPhotoPacket(id, admin));
    assertFalse(list("listOrders", buyer, new Data()).stream().anyMatch(row -> row.containsKey("deliveryPhotoCount")));
    assertFalse(object("getOrder", admin, of("orderId", id)).containsKey("deliveryPhotoCount"));
    byte[] packet = api.deliveryPhotoPacket(id, buyer);
    List<byte[]> images = DeliveryPhotoPacket.read(new java.io.ByteArrayInputStream(packet));
    List<Integer> widths = new ArrayList<>();
    for (byte[] image : images) {
      widths.add(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(image)).getWidth());
      assertFalse(new String(image, java.nio.charset.StandardCharsets.ISO_8859_1).contains("private-metadata"));
    }
    assertEquals(List.of(40, 24, 32), widths);
    assertArrayEquals(packet, api.deliveryPhotoPacket(id, seller));
    assertArrayEquals(images.get(0), Base64.getDecoder().decode(object("getOrderDeliveryPhoto", buyer, of("orderId", id)).text("imageBase64")));
    assertThrows(BusinessException.class, () -> api.deliverWithPhotos(id, seller, good));
    assertEquals(3, count("SELECT COUNT(*) FROM order_delivery_photos WHERE orderId=?", id));
    assertEquals(1, count("SELECT COUNT(*) FROM notifications WHERE bizId=? AND type='ORDER_DELIVERED'", id));
    status(id, buyer, "COMPLETED");
    assertArrayEquals(packet, api.deliveryPhotoPacket(id, buyer));
  }

  private String deliveryJpeg(int width) throws java.io.IOException {
    java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, 16, java.awt.image.BufferedImage.TYPE_INT_RGB);
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(image, "jpeg", out);
    byte[] source = out.toByteArray();
    byte[] marker = "private-metadata".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    out.reset();
    out.write(source, 0, 2);
    out.write(new byte[]{(byte) 255, (byte) 254, 0, (byte) (marker.length + 2)});
    out.write(marker);
    out.write(source, 2, source.length - 2);
    return Base64.getEncoder().encodeToString(out.toByteArray());
  }

  @SuppressWarnings("unchecked")
  private List<Data> list(String action, String openid, Data request) {
    return (List<Data>) call(action, openid, request);
  }

  @Test
  void campusDirectoryAndStoreFilterHonorVisibilityAndRoleBoundaries() {
    String unlisted = object("saveCampus", admin, of("campus", of("schoolName", "新学校" + id(),
        "campusName", "本部"))).text("_id");
    assertTrue(list("listCampuses", buyer, of("scope", "directory")).stream().anyMatch(c -> c.text("_id").equals(unlisted)));
    assertFalse(list("listCampuses", buyer, new Data()).stream().anyMatch(c -> c.text("_id").equals(unlisted)));
    assertEquals(campusId, object("getMyMerchantApplication", seller, new Data()).text("campusId"));
    assertEquals(campusId, object("getMyStore", seller, new Data()).text("campusId"));
    assertEquals(storeId, list("listStores", buyer, of("campusId", campusId)).get(0).text("_id"));
    assertTrue(list("listStores", buyer, of("campusId", unlisted)).isEmpty());
    assertThrows(BusinessException.class, () -> call("saveCampus", buyer, of("campus", of("schoolName", "假学校", "campusName", "本部"))));
    assertThrows(BusinessException.class, () -> call("setStoreCampus", seller, of("storeId", storeId, "campusId", unlisted)));
    assertThrows(BusinessException.class, () -> call("submitMerchantApplication", buyer, of("application",
        of("storeName", "测试申请", "ownerName", "同学", "phone", "13800000000", "campusId", "missing"))));
    assertThrows(BusinessException.class, () -> call("saveCampus", admin, of("campus", of("schoolName", "另一学校",
        "campusName", "北校区", "latitude", 91, "longitude", 100))));
    assertTrue((Boolean) call("setStoreCampus", admin, of("storeId", storeId, "campusId", unlisted)));
    assertEquals(unlisted, stores.selectById(storeId, false).getCampusId());
    assertTrue(list("listStores", buyer, of("keyword", "测试零食铺")).stream().anyMatch(s -> s.text("_id").equals(storeId)));
    assertTrue(list("listCampuses", buyer, new Data()).stream().anyMatch(c -> c.text("_id").equals(unlisted)));
    call("setStorePlatformStatus", admin, of("storeId", storeId, "platformStatus", "SUSPENDED"));
    assertTrue(list("listStores", buyer, of("campusId", unlisted)).isEmpty());
    assertFalse(list("listCampuses", buyer, new Data()).stream().anyMatch(c -> c.text("_id").equals(unlisted)));
  }

  @SuppressWarnings("unchecked")
  @Test
  void campusDiscoverySwitchDefaultsOffAndChangesOnlyWithPlatformAdminAudit() throws Exception {
    Data discovery = object("getCampusDiscovery", buyer, new Data());
    assertEquals(false, discovery.get("nearbyEnabled"));
    assertTrue(discovery.array("campuses").stream().map(row -> new Data((Map<String, ?>) row))
        .anyMatch(campus -> campusId.equals(campus.text("_id"))));
    assertEquals(0, count("SELECT COUNT(*) FROM platform_feature_flags"), "公开读取不写默认开关");
    assertThrows(BusinessException.class, () -> call("setCampusLocationEnabled", seller, of("nearbyEnabled", true)));
    assertThrows(BusinessException.class, () -> call("setCampusLocationEnabled", buyer, of("nearbyEnabled", true)));
    assertThrows(BusinessException.class, () -> call("setCampusLocationEnabled", admin, of("nearbyEnabled", "true")));
    assertEquals(0, count("SELECT COUNT(*) FROM platform_feature_flags"));

    List<Object> changes = race(() -> call("setCampusLocationEnabled", admin, of("nearbyEnabled", true)),
        () -> call("setCampusLocationEnabled", admin, of("nearbyEnabled", true)));
    assertTrue(changes.stream().allMatch(change -> change instanceof Data && ((Data) change).flag("nearbyEnabled")));
    assertTrue(object("getCampusDiscovery", buyer, new Data()).flag("nearbyEnabled"));
    assertFalse(object("setCampusLocationEnabled", admin, of("nearbyEnabled", false)).flag("nearbyEnabled"));
    assertFalse(object("getCampusDiscovery", buyer, new Data()).flag("nearbyEnabled"));
    assertEquals(1, count("SELECT COUNT(*) FROM platform_feature_flags"));
    assertEquals(2, count("SELECT COUNT(*) FROM audit_logs WHERE operatorOpenid=? AND targetId=? AND action=?",
        admin, "NEARBY_CAMPUS", "SET_CAMPUS_LOCATION_ENABLED"));
  }

  @Test
  void legacyApplicationMustPickCampusBeforeApproval() {
    String oldOwner = "legacy_" + id();
    String oldApp = object("submitMerchantApplication", oldOwner, of("application", of("campusId", campusId,
        "storeName", "旧库申请", "ownerName", "同学", "phone", "13800000000"))).text("_id");
    jdbc.update("UPDATE merchant_applications SET campusId=NULL WHERE `_id`=?", oldApp);
    call("setPaymentPending", admin, of("applicationId", oldApp));
    call("confirmOfflinePayment", admin, of("applicationId", oldApp));
    assertThrows(BusinessException.class, () -> call("approveMerchantApplication", admin, of("applicationId", oldApp)));
    String approved = object("approveMerchantApplication", admin, of("applicationId", oldApp, "campusId", campusId)).text("storeId");
    assertEquals(campusId, stores.selectById(approved, false).getCampusId());
    assertEquals(campusId, object("getMyMerchantApplication", oldOwner, new Data()).text("campusId"));
  }

  private String saveBuilding(String campus, String name) {
    return object("saveCampusBuilding", admin, of("building", of("campusId", campus, "name", name))).text("_id");
  }

  private Data saveDelivery(String base, List<String> extras, String pickup) {
    return object("saveStoreDelivery", seller, of("storeId", storeId, "delivery", of("campusId", campusId,
        "baseBuildingId", base, "additionalBuildingIds", extras, "pickupPoint", pickup)));
  }

  @Test
  void deliveryScopeRejectsOtherCampusOrBuildingBeforeAnyOrderSideEffects() {
    String otherCampus = object("saveCampus", admin, of("campus", of("schoolName", "其他学校" + id(),
        "campusName", "本部"))).text("_id");
    String sameNameOtherCampus = saveBuilding(otherCampus, "1号楼");
    String neighbor = saveBuilding(campusId, "2号楼");
    assertThrows(BusinessException.class, () -> saveBuilding(campusId, "1号楼"));
    assertThrows(BusinessException.class, () -> saveDelivery(buildingId, List.of(sameNameOtherCampus), ""));
    assertThrows(BusinessException.class, () -> call("saveCampusBuilding", seller, of("building", of("campusId", campusId, "name", "3号楼"))));
    assertThrows(BusinessException.class, () -> call("saveStoreDelivery", buyer,
        of("storeId", storeId, "delivery", of("campusId", campusId, "baseBuildingId", buildingId))));
    assertEquals(2, object("listCampusBuildings", buyer, of("campusId", campusId)).array("buildings").size());
    assertEquals(1, object("getStore", buyer, of("storeId", storeId)).object("store").object("deliveryScope").array("buildings").size());
    for (Data input : List.of(
        order("other-campus", 1).with("deliveryCampusId", otherCampus, "deliveryBuildingId", sameNameOtherCampus),
        order("forged-campus", 1).with("deliveryBuildingId", sameNameOtherCampus),
        order("outside-scope", 1).with("deliveryBuildingId", neighbor, "location", "1号楼"),
        order("no-delivery-id", 1).with("deliveryBuildingId", ""),
        order("pickup-disabled", 1).with("deliveryMethod", "到店自取"))) {
      assertEquals("DELIVERY_SCOPE_INVALID", assertThrows(BusinessException.class,
          () -> call("createOrder", buyer, of("order", input))).code);
    }
    assertEquals(0, count("SELECT COUNT(*) FROM orders WHERE storeId=?", storeId));
    assertEquals(0, count("SELECT COUNT(*) FROM notifications WHERE recipientOpenid=? AND type='NEW_ORDER'", seller));
    assertEquals(10, products.selectById(productId, false).getStock());
  }

  @Test
  void validDeliveryAndPickupPersistAddressSnapshotsAndIdempotencyAfterScopeChanges() {
    String neighbor = saveBuilding(campusId, "2号楼");
    saveDelivery(buildingId, List.of(neighbor), "一楼公共区域");
    jdbc.update("UPDATE stores SET deliveryFee=100 WHERE `_id`=?", storeId);
    Data input = order("building-snapshot", 2).with("deliveryBuildingId", neighbor);
    Data delivered = object("createOrder", buyer, of("order", input));
    assertEquals(campusId, delivered.text("deliveryCampusId"));
    assertEquals(neighbor, delivered.text("deliveryBuildingId"));
    assertTrue(delivered.text("location").endsWith("东校区 · 2号楼 · 101门口"));
    assertEquals(100, delivered.number("deliveryFee"));
    Data pickup = object("createOrder", buyer, of("order", order("pickup-allowed", 1).with("deliveryMethod", "到店自取",
        "deliveryCampusId", "", "deliveryBuildingId", "", "location", "")));
    assertEquals(buildingId, pickup.text("deliveryBuildingId"));
    assertTrue(pickup.text("location").endsWith("1号楼 · 一楼公共区域"));
    assertEquals(0, pickup.number("deliveryFee"));
    assertEquals(500, pickup.number("totalAmount"));
    call("saveCampusBuilding", admin, of("building", of("campusId", campusId, "_id", neighbor, "name", "新二号楼")));
    saveDelivery(buildingId, List.of(), "");
    Data repeated = object("createOrder", buyer, of("order", input));
    assertEquals(delivered.text("_id"), repeated.text("_id"));
    assertEquals(delivered.text("location"), repeated.text("location"));
    assertEquals(7, products.selectById(productId, false).getStock());
    String movedCampus = object("saveCampus", admin, of("campus", of("schoolName", "迁移校区" + id(),
        "campusName", "本部"))).text("_id");
    call("setStoreCampus", admin, of("storeId", storeId, "campusId", movedCampus));
    assertFalse(object("getStoreDelivery", buyer, of("storeId", storeId)).flag("ready"));
    assertEquals("DELIVERY_SCOPE_INVALID", assertThrows(BusinessException.class,
        () -> create(buyer, "unconfigured-shop", 1)).code);
  }

  @Test
  void duplicateCreateReturnsOriginalAndChangedRequestConflicts() throws Exception {
    List<Object> results = race(() -> create(buyer, "same-request", 2), () -> create(buyer, "same-request", 2));
    assertTrue(results.get(0) instanceof Data);
    assertTrue(results.get(1) instanceof Data);
    assertEquals(((Data) results.get(0)).text("_id"), ((Data) results.get(1)).text("_id"));
    assertFalse(((Data) results.get(0)).containsKey("requestHash"));
    assertEquals(1, orders.selectByOwner(buyer, null, 100).size());
    assertEquals(8, products.selectById(productId, false).getStock());
    BusinessException error = assertThrows(BusinessException.class,
        () -> call("createOrder", buyer, of("order", order("same-request", 3))));
    assertEquals("IDEMPOTENCY_CONFLICT", error.code);
  }

  @Test
  void competingBuyersNeverOversellAndFailuresRollback() throws Exception {
    List<Object> results = race(() -> create(buyer, "request-one", 8), () -> create("other_" + buyer, "request-two", 8));
    assertEquals(1, results.stream().filter(Data.class::isInstance).count());
    assertEquals(1, results.stream().filter(BusinessException.class::isInstance).count());
    assertEquals(2, products.selectById(productId, false).getStock());
    assertEquals(1, count("SELECT COUNT(*) FROM orders WHERE storeId=?", storeId));
    assertThrows(BusinessException.class,
        () -> call("createOrder", buyer, of("order", order("bad-phone", 1).with("phone", "invalid"))));
    assertEquals(2, products.selectById(productId, false).getStock());
  }

  @Test
  void duplicateCancelAndCompleteHaveOneInventoryEffect() throws Exception {
    String canceled = create(buyer, "cancel-request", 2).text("_id");
    List<Object> cancellations = race(() -> status(canceled, buyer, "CANCELED"),
        () -> status(canceled, seller, "REJECTED"));
    assertEquals(1, cancellations.stream().filter(Data.class::isInstance).count());
    assertEquals(10, products.selectById(productId, false).getStock());
    String completed = create(buyer, "finish-request", 3).text("_id");
    status(completed, seller, "ACCEPTED");
    status(completed, seller, "DELIVERING");
    status(completed, seller, "DELIVERED");
    List<Object> completions = race(() -> status(completed, buyer, "COMPLETED"),
        () -> status(completed, seller, "COMPLETED"));
    assertEquals(1, completions.stream().filter(Data.class::isInstance).count());
    assertEquals(3, products.selectById(productId, false).getSold());
    assertEquals(1, stores.selectById(storeId, false).getMonthlySales());
    assertEquals(5, orders.selectById(completed, false).getStatusHistory().size());
    Data stats = object("getMerchantStats", seller, new Data());
    assertEquals(1500, stats.number("todayAmount"));
  }

  @Test
  void lateAcceptanceAndConcurrentSweepRestoreStockOnlyOnce() throws Exception {
    Data created = create(buyer, "accept-timeout-request", 2);
    String id = created.text("_id");
    assertTrue(created.number("acceptDeadlineAt") > created.number("serverTime"));
    jdbc.update("UPDATE orders SET acceptDeadlineAt=? WHERE `_id`=?", now() - 1000, id);

    race(() -> { timeoutJob.closeOverdueOrders(); return null; }, () -> status(id, seller, "ACCEPTED"));

    assertEquals("TIMEOUT_CLOSED", orders.selectById(id, false).getStatus());
    assertFalse(orderService.expireDue(id));
    assertEquals(10, products.selectById(productId, false).getStock());
    assertEquals(2, orders.selectById(id, false).getStatusHistory().size());
    assertEquals(2, count("SELECT COUNT(*) FROM notifications WHERE bizId=? AND type='ORDER_TIMEOUT_CLOSED'", id));
    assertEquals(0, count("SELECT COUNT(*) FROM notification_deliveries d JOIN notifications n ON d.notificationId=n._id "
        + "WHERE n.bizId=? AND d.channel='WECHAT_SUBSCRIBE'", id));
  }

  @Test
  void acceptedAndLegacyOrdersAreNotClosedAndStatsMatchMerchantWorkstation() {
    String accepted = create(buyer, "accepted-before-timeout", 1).text("_id");
    status(accepted, seller, "ACCEPTED");
    jdbc.update("UPDATE orders SET acceptDeadlineAt=? WHERE `_id`=?", now() - 1000, accepted);
    String legacy = create(buyer, "legacy-without-deadline", 1).text("_id");
    jdbc.update("UPDATE orders SET acceptDeadlineAt=0 WHERE `_id`=?", legacy);
    timeoutJob.closeOverdueOrders();
    assertEquals("ACCEPTED", orders.selectById(accepted, false).getStatus());
    assertEquals("CREATED", orders.selectById(legacy, false).getStatus());
    assertEquals(8, products.selectById(productId, false).getStock());
    Data stats = object("getMerchantStats", seller, new Data());
    assertEquals(1, stats.number("pending"));
    assertEquals(1, stats.number("delivering"));
    assertEquals(Collections.singletonList(legacy), stats.array("pendingOrderIds"));
    assertFalse(object("setStoreOpen", seller, of("storeId", storeId, "isOpen", false)).flag("isOpen"));
    assertFalse(object("getMerchantStats", seller, new Data()).flag("isOpen"));
  }

  @Test
  void rejectionReasonIsPersistedAndInvalidReasonDoesNotChangeOrder() {
    String id = create(buyer, "reason-order-request", 2).text("_id");
    assertThrows(BusinessException.class, () -> object("updateOrderStatus", seller,
        of("orderId", id, "status", "REJECTED", "rejectReason", "bad-reason")));
    assertEquals("CREATED", orders.selectById(id, false).getStatus());
    assertEquals(8, products.selectById(productId, false).getStock());
    object("updateOrderStatus", seller, of("orderId", id, "status", "REJECTED", "rejectReason", "OUT_OF_RANGE"));
    Data rejected = object("getOrder", buyer, of("orderId", id));
    assertEquals("OUT_OF_RANGE", rejected.text("rejectReason"));
    assertEquals("超出配送范围", rejected.text("rejectReasonLabel"));
    assertEquals(10, products.selectById(productId, false).getStock());
  }

  @Test
  void productVersionPreventsLostStockAndDuplicateItemsMerge() {
    Data stale = object("getProduct", seller, of("productId", productId));
    Data input = order("merge-request", 1).with("items",
        Arrays.asList(of("productId", productId, "quantity", 1), of("productId", productId, "quantity", 2)));
    Data result = object("createOrder", buyer, of("order", input));
    assertEquals(1, result.array("items").size());
    assertEquals(1500, result.number("goodsAmount"));
    assertThrows(BusinessException.class,
        () -> call("saveProduct", seller, of("product", stale.with("name", "旧库存保存"))));
    assertEquals(7, products.selectById(productId, false).getStock());
    assertThrows(BusinessException.class, () -> object("getProduct", buyer, of("productId", productId)));
  }

  @Test
  void productToggleRequiresCurrentVersionAndUpdatesBuyerCatalog() {
    Data item = object("getProduct", seller, of("productId", productId));
    Data off = of("id", productId, "status", "OFF", "version", item.number("version"));
    assertEquals(true, call("toggleProduct", seller, of("product", off)));
    assertTrue(object("getStore", buyer, of("storeId", storeId)).array("products").isEmpty());
    assertThrows(BusinessException.class, () -> call("toggleProduct", seller,
        of("product", new Data(off).with("status", "ON"))));
    Data current = object("getProduct", seller, of("productId", productId));
    assertEquals(true, call("toggleProduct", seller,
        of("product", new Data(off).with("status", "ON", "version", current.number("version")))));
    assertEquals(1, object("getStore", buyer, of("storeId", storeId)).array("products").size());
    assertEquals(10, products.selectById(productId, false).getStock());
  }

  @Test
  void concurrentApprovalCreatesOnlyOneStoreAndOneAudit() throws Exception {
    String applicant = "new_" + id();
    String otherAdmin = "other_" + id();
    platformUser(otherAdmin);
    String id = object("submitMerchantApplication", applicant, of("application",
        of("storeName", "并发申请", "ownerName", "同学", "phone", "13800000000", "campusId", campusId))).text("_id");
    call("setPaymentPending", admin, of("applicationId", id));
    call("confirmOfflinePayment", admin, of("applicationId", id));
    List<Object> results = race(() -> call("approveMerchantApplication", admin, of("applicationId", id)),
        () -> call("approveMerchantApplication", otherAdmin, of("applicationId", id)));
    assertEquals(1, results.stream().filter(Data.class::isInstance).count());
    assertNotNull(stores.selectByOwner(applicant, false));
    assertEquals(1, count("SELECT COUNT(*) FROM audit_logs WHERE targetId=? AND action=?",
        id, "APPROVE_MERCHANT_APPLICATION"));
  }

  private void enableNotices(String stage) {
    Data config = object("getNotificationAdminConfig", admin, new Data())
        .with("enabled", true, "templateId", "test-template", "buyerOrderPushStage", stage);
    call("saveNotificationTemplate", admin, of("template", config));
  }

  private String grant(String user) {
    return object("recordSubscribePermission", user,
        of("permission", "ACCEPT", "scene", "ORDER_SUBMIT", "subscriptionRole", "BUYER")).text("grantId");
  }

  @Test
  void orderBoundGrantIsSingleUseAndWechatOnlyAtSelectedStage() throws Exception {
    enableNotices("DELIVERED");
    String grant = grant(buyer);
    String id = object("createOrder", buyer,
        of("order", order("grant-request", 1).with("buyerNotificationGrantId", grant))).text("_id");
    assertThrows(BusinessException.class, () -> call("createOrder", buyer,
        of("order", order("rebind-request", 1).with("buyerNotificationGrantId", grant))));
    assertEquals(9, products.selectById(productId, false).getStock());
    status(id, seller, "ACCEPTED");
    verifyNoInteractions(wechat);
    status(id, seller, "DELIVERING");
    status(id, seller, "DELIVERED");
    verify(wechat, times(1)).send(any(Data.class));
    assertEquals("CONSUMED", grants.selectById(grant, false).getStatus());
    String notificationId = jdbc.queryForObject("SELECT _id FROM notifications WHERE bizId=? AND type=?",
        String.class, id, "ORDER_DELIVERED");
    Notification n = notifications.selectById(notificationId, false);
    assertTrue(n.getPagePath().contains("backend=cloudrun"));
    race(() -> delivery.send(n.getId()), () -> delivery.send(n.getId()));
    verify(wechat, times(1)).send(any(Data.class));
    assertEquals("SUCCESS",
        deliveries.selectByNotification(n.getId(), "WECHAT_SUBSCRIBE", false).getDeliveryStatus());
    grant(buyer);
    String noGrant = create(buyer, "no-grant-request", 1).text("_id");
    status(noGrant, seller, "ACCEPTED");
    status(noGrant, seller, "DELIVERING");
    status(noGrant, seller, "DELIVERED");
    verify(wechat, times(1)).send(any(Data.class));
  }

  @Test
  void externalSendFailureDoesNotFailCommittedOrder() {
    enableNotices("ACCEPTED");
    String grant = grant(buyer);
    String id = object("createOrder", buyer,
        of("order", order("error-request", 1).with("buyerNotificationGrantId", grant))).text("_id");
    when(wechat.send(any(Data.class))).thenThrow(new IllegalStateException("timeout"));
    assertEquals("ACCEPTED", status(id, seller, "ACCEPTED").text("status"));
    assertEquals("UNKNOWN", grants.selectById(grant, false).getStatus());
    String notificationId = jdbc.queryForObject(
        "SELECT notificationId FROM notification_deliveries WHERE subscriptionGrantId=? AND channel='WECHAT_SUBSCRIBE'",
        String.class, grant);
    NotificationDelivery sent = deliveries.selectByNotification(notificationId, "WECHAT_SUBSCRIBE", false);
    assertEquals("UNKNOWN", sent.getDeliveryStatus());
  }

  @Test
  void initializationKeepsAdminConfigAndFullUnreadCountsExceed100() {
    enableNotices("ACCEPTED");
    system.run(null);
    assertTrue(object("getNotificationConfig", buyer, new Data()).flag("enabled"));
    tx.execute(s -> {
      for (int i = 0; i < 105; i++) {
        notices.create(notices.notice(buyer, "CUSTOMER", "SYSTEM", "TEST_NOTIFICATION", "测试", "测试",
            "SYSTEM", "test", "/pages/messages/index", "count:" + i), false);
      }
      return null;
    });
    assertEquals(105, object("getUnreadNotificationCount", buyer, new Data()).number("total"));
    List<?> list = (List<?>) call("listNotifications", buyer, new Data());
    assertEquals(100, list.size());
    call("markAllNotificationsRead", buyer, new Data());
    assertEquals(0, object("getUnreadNotificationCount", buyer, new Data()).number("total"));
    verifyNoInteractions(wechat);
    tx.execute(s -> {
      for (String openid : Arrays.asList("Case_" + buyer, "case_" + buyer)) {
        User user = new User();
        user.setOpenid(openid);
        user.setRoles(Collections.singletonList("CUSTOMER"));
        user.setStatus("ACTIVE");
        users.insert(Entities.create(user));
      }
      return null;
    });
  }

  /** 隔离库清空模板后，读取不落库，只有合法管理员主动保存才创建记录。 */
  @Test
  void firstTemplateSaveCreatesRecordAndLaterSaveKeepsCreationTime() {
    jdbc.update("DELETE FROM notification_templates WHERE `key`=?", TEMPLATE_KEY);
    try {
      Data draft = object("getNotificationAdminConfig", admin, new Data());
      assertFalse(draft.flag("enabled"));
      assertFalse(object("getNotificationConfig", buyer, new Data()).flag("enabled"));
      assertFalse(object("getMyNotificationDiagnostics", admin, new Data()).object("config").flag("enabled"));
      assertNull(templates.selectByKey(TEMPLATE_KEY));
      assertThrows(BusinessException.class, () -> call("saveNotificationTemplate", buyer, templateInput("forbidden")));
      assertThrows(BusinessException.class, () -> call("saveNotificationTemplate", admin,
          of("template", draft.with("enabled", true, "templateId", ""))));
      assertNull(templates.selectByKey(TEMPLATE_KEY));
      Data first = object("saveNotificationTemplate", admin, templateInput("first-template"));
      assertEquals("first-template", first.text("templateId"));
      assertEquals(TEMPLATE_KEY, first.text("_id"));
      assertTrue(first.number("createdAt") > 0);
      Data second = object("saveNotificationTemplate", admin, templateInput("second-template"));
      assertEquals(first.number("createdAt"), second.number("createdAt"));
      assertEquals("second-template", templates.selectByKey(TEMPLATE_KEY).getTemplateId());
      assertEquals(1, count("SELECT COUNT(*) FROM notification_templates WHERE `key`=?", TEMPLATE_KEY));
      assertEquals(2, count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND operatorOpenid=?",
          AuditAction.SAVE_NOTIFICATION_TEMPLATE.code(), admin));
      verifyNoInteractions(wechat);
    } finally {
      templates.insertIgnore(Entities.create(NotificationTemplate.defaultConfig()));
    }
  }

  /** 同一固定业务键的并发首次保存只生成一条模板，后续保存按行锁串行提交。 */
  @Test
  void concurrentFirstTemplateSavesUseSingleRecord() throws Exception {
    String otherAdmin = "other_" + id();
    platformUser(otherAdmin);
    jdbc.update("DELETE FROM notification_templates WHERE `key`=?", TEMPLATE_KEY);
    try {
      List<Object> results = race(
          () -> call("saveNotificationTemplate", admin, templateInput("first-template")),
          () -> call("saveNotificationTemplate", otherAdmin, templateInput("second-template")));
      assertEquals(2, results.stream().filter(Data.class::isInstance).count());
      assertEquals(1, count("SELECT COUNT(*) FROM notification_templates WHERE `key`=?", TEMPLATE_KEY));
      assertTrue(Arrays.asList("first-template", "second-template").contains(templates.selectByKey(TEMPLATE_KEY).getTemplateId()));
      assertEquals(2, count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND operatorOpenid IN (?,?)",
          AuditAction.SAVE_NOTIFICATION_TEMPLATE.code(), admin, otherAdmin));
    } finally {
      templates.insertIgnore(Entities.create(NotificationTemplate.defaultConfig()));
    }
  }

  /** 只在测试容器制造审计 SQL 失败，验证补建及更新都随 action 事务回滚。 */
  @Test
  void templateAuditFailureRollsBackFirstInsertAndExistingUpdate() {
    NotificationTemplate existing = templates.selectByKey(TEMPLATE_KEY);
    Data before = Entities.snapshot(existing);
    jdbc.execute("CREATE TRIGGER fail_template_audit BEFORE INSERT ON audit_logs FOR EACH ROW "
        + "BEGIN IF NEW.action='SAVE_NOTIFICATION_TEMPLATE' THEN "
        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='测试审计失败'; END IF; END");
    try {
      assertAuditTriggerFailure("changed-template");
      assertEquals(before, Entities.snapshot(templates.selectByKey(TEMPLATE_KEY)));
      jdbc.update("DELETE FROM notification_templates WHERE `key`=?", TEMPLATE_KEY);
      assertAuditTriggerFailure("first-template");
      assertNull(templates.selectByKey(TEMPLATE_KEY));
      assertEquals(0, count("SELECT COUNT(*) FROM audit_logs WHERE action=? AND operatorOpenid=?",
          AuditAction.SAVE_NOTIFICATION_TEMPLATE.code(), admin));
    } finally {
      jdbc.execute("DROP TRIGGER fail_template_audit");
      templates.insertIgnore(existing);
    }
  }

  private void assertAuditTriggerFailure(String templateId) {
    RuntimeException error = assertThrows(RuntimeException.class,
        () -> call("saveNotificationTemplate", admin, templateInput(templateId)));
    Throwable cause = NestedExceptionUtils.getMostSpecificCause(error);
    assertTrue(cause instanceof SQLException, "必须由测试审计触发器导致回滚");
    assertEquals("45000", ((SQLException) cause).getSQLState());
    assertEquals("测试审计失败", cause.getMessage());
  }

  private Data templateInput(String templateId) {
    return of("template", of("templateId", templateId, "enabled", true,
        "miniprogramState", MiniProgramState.TRIAL.code(), "buyerOrderPushStage", BuyerOrderPushStage.DELIVERED.code(),
        "fields", of("titleKey", "phrase8", "statusKey", "phrase23", "timeKey", "time3", "remarkKey", "thing2")));
  }

  @SafeVarargs
  private final List<Object> race(Supplier<Object>... tasks) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
    CountDownLatch ready = new CountDownLatch(tasks.length);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<Object>> futures = new ArrayList<>();
      for (Supplier<Object> task : tasks) {
        futures.add(pool.submit(() -> {
          ready.countDown();
          start.await();
          try {
            return task.get();
          } catch (RuntimeException error) {
            return error;
          }
        }));
      }
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      List<Object> result = new ArrayList<>();
      for (Future<Object> future : futures) {
        result.add(future.get(30, TimeUnit.SECONDS));
      }
      return result;
    } finally {
      start.countDown();
      pool.shutdownNow();
    }
  }
}
