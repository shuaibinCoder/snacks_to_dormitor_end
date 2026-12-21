package com.tencent.wxcloudrun;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tencent.wxcloudrun.config.*;
import com.tencent.wxcloudrun.dao.*;
import com.tencent.wxcloudrun.model.Product;
import com.tencent.wxcloudrun.model.Store;
import com.tencent.wxcloudrun.controller.SnacksController;
import com.tencent.wxcloudrun.dto.*;
import com.tencent.wxcloudrun.service.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.tencent.wxcloudrun.constant.SnacksConstants.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static com.tencent.wxcloudrun.dto.Data.*;

class SnacksContractTest {
  static final String[] ACTIONS = ("initCollections getMyIdentity getBuyerProfile saveBuyerNickname suggestBuyerNickname listBuyerAddresses saveBuyerAddress setDefaultBuyerAddress deleteBuyerAddress submitMerchantApplication getMyMerchantApplication "
      + "listMerchantApplications getMerchantApplicationDetail markApplicationContacted markApplicationContactFailed "
      + "requestMoreInformation setPaymentPending confirmOfflinePayment approveMerchantApplication "
      + "rejectMerchantApplication listStores listNearbyAvailableStores listCampuses listCampusBuildings saveCampusBuilding getStoreDelivery saveStoreDelivery getCampusDiscovery setCampusLocationEnabled saveCampus setStoreCampus getStore getMyStore saveStore setStoreOpen listProducts getProduct "
      + "saveProduct toggleProduct createOrder listOrders getOrder updateOrderStatus getOrderDeliveryPhoto getMerchantStats "
      + "getAdminDashboard listAdminStores setStorePlatformStatus listPlatformUsers savePlatformUser "
      + "getNotificationConfig getNotificationAdminConfig saveNotificationTemplate recordSubscribePermission "
      + "sendTestNotification getMyNotificationDiagnostics listNotifications getUnreadNotificationCount "
      + "markNotificationRead markAllNotificationsRead listSystemDictionaries listCollectionSchemas "
      + "syncChineseDescriptions").split(" ");
  private SnacksService service;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    service = mock(SnacksService.class);
    mvc = MockMvcBuilders.standaloneSetup(new SnacksController(service, new WechatIdentityResolver("wx-test")))
        .setControllerAdvice(new SnacksExceptionHandler())
        .build();
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String action) {
    return post("/api/snacks").contentType("application/json")
        .header("X-WX-SOURCE", "miniapp")
        .header("X-WX-APPID", "wx-test")
        .header("X-WX-OPENID", "gateway-user")
        .content("{\"action\":\"" + action + "\",\"openid\":\"forged-user\"}");
  }

  @Test
  void allActionsHaveExplicitMappings() {
    IdentityService identity = mock(IdentityService.class);
    ApplicationService applications = mock(ApplicationService.class);
    CatalogService catalog = mock(CatalogService.class);
    OrderService orders = mock(OrderService.class);
    PlatformService platform = mock(PlatformService.class);
    NotificationService notices = mock(NotificationService.class);
    SnacksService real = new SnacksService(identity, applications, catalog, orders, platform, notices, mock(CampusService.class), mock(DeliveryScopeService.class), mock(BuyerAccountService.class));
    assertEquals(ACTIONS.length, real.supportedActions().size());
    assertEquals(new HashSet<>(Arrays.asList(ACTIONS)), real.supportedActions());
    for (String action : ACTIONS) {
      assertDoesNotThrow(() -> real.execute(
          of("action", action, "storeId", "store", "orderId", "order", "notificationId", "notice"), "user"), action);
    }
    verify(applications).operate(eq(Action.APPROVE_MERCHANT_APPLICATION), any(Data.class), eq("user"));
    verify(orders).create(any(Data.class), eq("user"));
    verify(notices).saveConfig(any(Data.class), eq("user"));
    assertEquals("UNKNOWN_ACTION",
        assertThrows(BusinessException.class, () -> real.execute(of("action", "bad"), "user")).code);
  }

  @Test
  void allActionsUseCompatibleEnvelopeAndGatewayIdentity() throws Exception {
    for (String action : ACTIONS) {
      when(service.execute(any(Data.class), eq("gateway-user")))
          .thenReturn(of("_id", "cr_test", "createdAt", 1234567890123L, "items", Arrays.asList(of("price", 123))));
      mvc.perform(request(action))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.success").value(true))
          .andExpect(jsonPath("$.data._id").value("cr_test"))
          .andExpect(jsonPath("$.data.items[0].price").value(123));
    }
    verify(service, times(ACTIONS.length)).execute(any(Data.class), eq("gateway-user"));
  }

  @Test
  void binaryPhotoRoutesKeepGatewayIdentityAndBoundedOrderedPayload() throws Exception {
    String path = "/api/snacks/orders/cr_order/delivery-photos";
    byte[] a = new byte[]{1, 2, 3}, b = new byte[]{4, 5, 6, 7};
    byte[] packet = DeliveryPhotoPacket.write(List.of(a, b));
    when(service.deliverWithPhotos(eq("cr_order"), eq("gateway-user"), anyList())).thenAnswer(call -> {
      List<byte[]> images = call.getArgument(2);
      assertEquals(2, images.size());
      assertArrayEquals(a, images.get(0));
      assertArrayEquals(b, images.get(1));
      return of("status", "DELIVERED", "deliveryPhotoCount", images.size());
    });
    mvc.perform(post(path).contentType("application/octet-stream").content(packet)
            .header("X-WX-SOURCE", "miniapp").header("X-WX-APPID", "wx-test").header("X-WX-OPENID", "gateway-user"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.data.deliveryPhotoCount").value(2));
    mvc.perform(post(path).contentType("application/octet-stream").content(packet))
        .andExpect(status().isUnauthorized());
    for (byte[] rejected : List.of(new byte[0], new byte[]{0}, new byte[]{4}, Arrays.copyOf(packet, packet.length - 1), Arrays.copyOf(packet, packet.length + 1))) {
      mvc.perform(post(path).contentType("application/octet-stream").content(rejected)
              .header("X-WX-SOURCE", "miniapp").header("X-WX-APPID", "wx-test").header("X-WX-OPENID", "gateway-user"))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(post(path).contentType("application/octet-stream").content(new byte[1 + 3 * (4 + 160 * 1024) + 1])
            .header("X-WX-SOURCE", "miniapp").header("X-WX-APPID", "wx-test").header("X-WX-OPENID", "gateway-user"))
        .andExpect(status().isPayloadTooLarge());
    verify(service, times(1)).deliverWithPhotos(eq("cr_order"), eq("gateway-user"), anyList());
    when(service.deliveryPhotoPacket("cr_order", "gateway-user")).thenReturn(packet);
    mvc.perform(get(path).header("X-WX-SOURCE", "miniapp").header("X-WX-APPID", "wx-test").header("X-WX-OPENID", "gateway-user"))
        .andExpect(status().isOk()).andExpect(content().contentType("application/octet-stream"))
        .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
        .andExpect(content().bytes(packet));
  }

  /** 使用真实 action、目录服务和实体转换，避免仅模拟响应外壳漏掉字段层级错误。 */
  private MockMvc storeMvc(StoreMapper stores, ProductMapper products) throws Exception {
    ObjectMapper json = new ObjectMapper();
    IdentityService identity = mock(IdentityService.class);
    CatalogService catalog = new CatalogService(stores, products, mock(OrderMapper.class), identity,
        new EntityView(json, new Labels(json)), mock(DeliveryScopeService.class));
    SnacksService real = new SnacksService(identity, mock(ApplicationService.class), catalog,
        mock(OrderService.class), mock(PlatformService.class), mock(NotificationService.class), mock(CampusService.class), mock(DeliveryScopeService.class), mock(BuyerAccountService.class));
    return MockMvcBuilders.standaloneSetup(new SnacksController(real, new WechatIdentityResolver("wx-test")))
        .setControllerAdvice(new SnacksExceptionHandler()).build();
  }

  private Store publicStore() {
    Store store = new Store();
    store.setId("cr_store");
    store.setName("测试小店");
    store.setApprovalStatus(StoreApprovalStatus.APPROVED.code());
    store.setPlatformStatus(StorePlatformStatus.ACTIVE.code());
    store.setBusinessStatus(StoreBusinessStatus.OPEN.code());
    store.setMinimumOrder(500);
    return store;
  }

  @Test
  void storeDetailReturnsNestedStoreAndSiblingProducts() throws Exception {
    StoreMapper stores = mock(StoreMapper.class);
    ProductMapper products = mock(ProductMapper.class);
    when(stores.selectById("cr_store", false)).thenReturn(publicStore());
    Product product = new Product();
    product.setId("cr_product");
    product.setStoreId("cr_store");
    product.setName("薯片");
    product.setCategory("零食");
    product.setPrice(350);
    product.setStatus(ProductStatus.ON.code());
    when(products.selectByStore("cr_store", ProductStatus.ON.code(), MAX_LIST_SIZE))
        .thenReturn(Collections.singletonList(product));
    storeMvc(stores, products).perform(request("getStore")
        .content("{\"action\":\"getStore\",\"storeId\":\"cr_store\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.data.store._id").value("cr_store"))
        .andExpect(jsonPath("$.data.store.name").value("测试小店"))
        .andExpect(jsonPath("$.data.store.isOpen").value(true))
        .andExpect(jsonPath("$.data.store.minimumOrder").value(500))
        .andExpect(jsonPath("$.data.store.products").doesNotExist())
        .andExpect(jsonPath("$.data.products[0]._id").value("cr_product"))
        .andExpect(jsonPath("$.data.products[0].storeId").value("cr_store"))
        .andExpect(jsonPath("$.data.products[0].price").value(350))
        .andExpect(jsonPath("$.data.products[0].category").value("零食"))
        .andExpect(jsonPath("$.data.name").doesNotExist());
    verify(products).selectByStore("cr_store", ProductStatus.ON.code(), MAX_LIST_SIZE);
  }

  @Test
  void storeDetailWithNoProductsStillReturnsStoreAndEmptyArray() throws Exception {
    StoreMapper stores = mock(StoreMapper.class);
    ProductMapper products = mock(ProductMapper.class);
    Store store = publicStore();
    store.setBusinessStatus(StoreBusinessStatus.CLOSED.code());
    when(stores.selectById("cr_store", false)).thenReturn(store);
    when(products.selectByStore("cr_store", ProductStatus.ON.code(), MAX_LIST_SIZE))
        .thenReturn(Collections.emptyList());
    storeMvc(stores, products).perform(request("getStore")
        .content("{\"action\":\"getStore\",\"storeId\":\"cr_store\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.data.store.name").value("测试小店"))
        .andExpect(jsonPath("$.data.store.isOpen").value(false))
        .andExpect(jsonPath("$.data.products").isArray())
        .andExpect(jsonPath("$.data.products").isEmpty());
  }

  @Test
  void storeDetailRejectsMissingUnapprovedAndSuspendedStores() throws Exception {
    StoreMapper stores = mock(StoreMapper.class);
    ProductMapper products = mock(ProductMapper.class);
    Store unapproved = publicStore();
    unapproved.setApprovalStatus("");
    Store suspended = publicStore();
    suspended.setPlatformStatus(StorePlatformStatus.SUSPENDED.code());
    MockMvc realMvc = storeMvc(stores, products);
    for (Store store : Arrays.asList(null, unapproved, suspended)) {
      when(stores.selectById("cr_store", false)).thenReturn(store);
      realMvc.perform(request("getStore")
          .content("{\"action\":\"getStore\",\"storeId\":\"cr_store\"}"))
          .andExpect(jsonPath("$.success").value(false))
          .andExpect(jsonPath("$.message").value("店铺不存在或已暂停"))
          .andExpect(jsonPath("$.data").doesNotExist());
    }
    verifyNoInteractions(products);
  }

  @Test
  void nullBooleanArrayAndErrorsKeepProtocol() throws Exception {
    when(service.execute(any(Data.class), anyString())).thenReturn(null, true, Collections.emptyList());
    mvc.perform(request("getMyStore")).andExpect(content().json("{\"success\":true,\"data\":null}"));
    mvc.perform(request("initCollections")).andExpect(jsonPath("$.data").value(true));
    mvc.perform(request("listStores")).andExpect(jsonPath("$.data").isArray());
    when(service.execute(any(Data.class), anyString()))
        .thenThrow(new BusinessException("未知操作", "UNKNOWN_ACTION", 200));
    mvc.perform(request("bad")).andExpect(jsonPath("$.code").value("UNKNOWN_ACTION"));
    when(service.execute(any(Data.class), anyString()))
        .thenThrow(new IllegalStateException("private SQL and configuration"));
    mvc.perform(request("listStores"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().json("{\"success\":false,\"code\":\"INTERNAL_ERROR\","
            + "\"message\":\"服务暂时不可用，请稍后重试\"}"));
  }

  @Test
  void missingMismatchedAndReusedIdentityRejected() throws Exception {
    mvc.perform(post("/api/snacks").contentType("application/json")
        .content("{\"action\":\"getMyIdentity\",\"openid\":\"fake\"}"))
        .andExpect(status().isUnauthorized());
    mvc.perform(post("/api/snacks").contentType("application/json")
        .header("X-WX-SOURCE", "miniapp")
        .header("X-WX-APPID", "wrong")
        .header("X-WX-OPENID", "user")
        .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(request("getMyIdentity").header("X-WX-FROM-APPID", "reused-app"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(service);
  }

  @Test
  void badJsonRejected() throws Exception {
    mvc.perform(request("getMyIdentity").content("{broken"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
  }
}
