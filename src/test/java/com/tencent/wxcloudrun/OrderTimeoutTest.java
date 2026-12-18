package com.tencent.wxcloudrun;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tencent.wxcloudrun.dao.OrderMapper;
import com.tencent.wxcloudrun.dao.OrderDeliveryPhotoMapper;
import com.tencent.wxcloudrun.dao.ProductMapper;
import com.tencent.wxcloudrun.dao.StoreMapper;
import com.tencent.wxcloudrun.dto.Data;
import com.tencent.wxcloudrun.model.Order;
import com.tencent.wxcloudrun.model.NotificationTemplate;
import com.tencent.wxcloudrun.model.Product;
import com.tencent.wxcloudrun.model.Store;
import com.tencent.wxcloudrun.service.BusinessException;
import com.tencent.wxcloudrun.service.EntityView;
import com.tencent.wxcloudrun.service.IdentityService;
import com.tencent.wxcloudrun.service.Labels;
import com.tencent.wxcloudrun.service.NotificationService;
import com.tencent.wxcloudrun.service.OrderService;
import com.tencent.wxcloudrun.service.OrderTimeoutJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static com.tencent.wxcloudrun.dto.Data.now;
import static com.tencent.wxcloudrun.dto.Data.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 测试服务实际分支；真实 MySQL 行锁与回滚另外由 SnacksMysqlIT 检验。 */
class OrderTimeoutTest {
  private final OrderMapper orders = mock(OrderMapper.class);
  private final ProductMapper products = mock(ProductMapper.class);
  private final StoreMapper stores = mock(StoreMapper.class);
  private final IdentityService identity = mock(IdentityService.class);
  private final NotificationService notices = mock(NotificationService.class);
  private final Order order = new Order();
  private OrderService service;

  @BeforeEach
  void setup() throws Exception {
    ObjectMapper json = new ObjectMapper();
    Labels labels = new Labels(json);
    service = new OrderService(orders, stores, products, identity, notices, json, labels, new EntityView(json, labels), null, mock(OrderDeliveryPhotoMapper.class));
    order.setId("order");
    order.setStatus("CREATED");
    order.setBuyerOpenid("buyer");
    order.setSellerOpenid("seller");
    order.setAcceptDeadlineAt(now() - 1000);
    order.setStoreId("shop");
    order.setStatusHistory(List.of(of("status", "CREATED")));
    order.setItems(List.of(of("productId", "product", "quantity", 2)));
    Store store = new Store();
    store.setId("shop");
    store.setName("补给站");
    Product product = new Product();
    product.setId("product");
    product.setStoreId("shop");
    when(stores.selectById("shop", true)).thenReturn(store);
    when(orders.selectById(eq("order"), anyBoolean())).thenReturn(order);
    when(orders.transitionStatus(eq("order"), eq("CREATED"), eq(order))).thenReturn(1);
    when(products.selectById("product", true)).thenReturn(product);
    when(products.restoreStock(eq("product"), eq(2L), anyLong())).thenReturn(1);
    when(notices.config()).thenReturn(NotificationTemplate.defaultConfig());
    when(notices.notice(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), anyString(),
        anyString(), anyString(), anyString())).thenAnswer(args -> of("recipient", args.getArgument(0),
            "type", args.getArgument(3), "url", args.getArgument(8), "dedupe", args.getArgument(9)));
  }

  @Test
  void lateAcceptClosesAndRestoresOnceEvenWhenSameAccountActsInBothRoles() {
    order.setSellerOpenid("buyer");
    Data closed = service.update(of("orderId", "order", "status", "ACCEPTED"), "buyer");
    assertEquals("TIMEOUT_CLOSED", closed.text("status"));
    assertEquals("超时关闭", closed.text("statusLabel"));
    assertFalse(service.expireDue("order"));
    assertThrows(BusinessException.class, () -> service.update(of("orderId", "order", "status", "ACCEPTED"), "buyer"));
    verify(orders).transitionStatus("order", "CREATED", order);
    verify(products).restoreStock(eq("product"), eq(2L), anyLong());
    assertEquals(2, order.getStatusHistory().size());
    ArgumentCaptor<Data> messages = ArgumentCaptor.forClass(Data.class);
    verify(notices, times(2)).create(messages.capture(), eq(false));
    assertEquals("ORDER_TIMEOUT_CLOSED", messages.getAllValues().get(0).text("type"));
    assertEquals("buyer", messages.getAllValues().get(0).text("recipient"));
    assertEquals("buyer", messages.getAllValues().get(1).text("recipient"));
    assertNotEquals(messages.getAllValues().get(0).text("dedupe"), messages.getAllValues().get(1).text("dedupe"));
    assertTrue(messages.getAllValues().get(1).text("url").contains("mode=merchant"));
  }

  @Test
  void schedulerRechecksEligibilityAfterLock() {
    Order accepted = new Order();
    accepted.setStatus("ACCEPTED");
    accepted.setAcceptDeadlineAt(now() - 1000);
    when(orders.selectById("order", true)).thenReturn(accepted);
    assertFalse(service.expireDue("order"));
    verify(orders, never()).transitionStatus(anyString(), anyString(), any());
    verifyNoInteractions(products, notices);
  }

  @Test
  void buyerReadReconcilesExpiredOrderButUnauthorizedReadDoesNotMutate() {
    assertThrows(BusinessException.class, () -> service.get("order", "stranger"));
    verifyNoInteractions(products, notices);
    assertEquals("TIMEOUT_CLOSED", service.get("order", "buyer").text("status"));
    verify(products).restoreStock(eq("product"), eq(2L), anyLong());
  }

  @Test
  void legacyOrderAndNotYetExpiredOrderAreNotClosed() {
    order.setAcceptDeadlineAt(0);
    assertFalse(service.expireDue("order"));
    order.setAcceptDeadlineAt(now() + 60_000);
    assertFalse(service.expireDue("order"));
    verify(orders, never()).selectById("order", true);
    verifyNoInteractions(products, notices);
  }

  @Test
  void rejectUsesWhitelistedReasonAndOldOrderCanStillBeCancelledBySelfOrderBuyer() {
    order.setSellerOpenid("buyer");
    order.setAcceptDeadlineAt(0);
    assertThrows(BusinessException.class, () -> service.update(of("orderId", "order", "status", "REJECTED", "rejectReason", "OTHER_INJECTION"), "buyer"));
    assertEquals("CREATED", order.getStatus());
    assertTrue(OrderService.allowed("CREATED", "CANCELED", true, true));
    Data rejected = service.update(of("orderId", "order", "status", "REJECTED", "rejectReason", "OUT_OF_RANGE"), "buyer");
    assertEquals("超出配送范围", rejected.text("rejectReasonLabel"));
    verify(products).restoreStock(eq("product"), eq(2L), anyLong());
    verify(notices).create(any(Data.class), eq(false));
  }

  @Test
  void workerContinuesPastOneFailedOrder() {
    OrderService worker = mock(OrderService.class);
    when(orders.selectDueIds(anyLong(), eq(50))).thenReturn(List.of("first", "second"));
    when(worker.expireDue("first")).thenThrow(new BusinessException("测试事务失败"));
    new OrderTimeoutJob(orders, worker).closeOverdueOrders();
    verify(worker).expireDue("second");
  }
}
