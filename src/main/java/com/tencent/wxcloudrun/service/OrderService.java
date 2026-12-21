package com.tencent.wxcloudrun.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tencent.wxcloudrun.dao.*;
import com.tencent.wxcloudrun.dto.Data;
import com.tencent.wxcloudrun.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import static com.tencent.wxcloudrun.dto.Data.*;
import static com.tencent.wxcloudrun.constant.SnacksConstants.*;

/** 订单幂等创建、归属查询和单次状态副作用。 */
@Service
public class OrderService {
  private final OrderMapper orders;
  private final StoreMapper stores;
  private final ProductMapper products;
  private final IdentityService identity;
  private final NotificationService notices;
  private final ObjectMapper json;
  private final Labels labels;
  private final EntityView view;
  private final DeliveryScopeService delivery;
  private final OrderDeliveryPhotoMapper deliveryPhotos;
  // 关闭时新订单不设时限，已绑定的截止时间仍有效。
  @Value("${snacks.order-timeout.enabled:true}")
  private boolean timeoutEnabled = true;

  public OrderService(OrderMapper orders, StoreMapper stores, ProductMapper products, IdentityService identity,
      NotificationService notices, ObjectMapper json, Labels labels, EntityView view, DeliveryScopeService delivery, OrderDeliveryPhotoMapper deliveryPhotos) {
    this.orders = orders;
    this.stores = stores;
    this.products = products;
    this.identity = identity;
    this.notices = notices;
    this.json = json;
    this.labels = labels;
    this.view = view;
    this.delivery = delivery;
    this.deliveryPhotos = deliveryPhotos;
  }

  /** 请求摘要只用于服务端幂等比较，任何订单响应都将其删除。 */
  private Data publicOrder(Order order) {
    if (order == null) {
      return null;
    }
    Data result = view.data(order);
    result.remove("requestHash");
    result.put("serverTime", now());
    if (OrderStatus.REJECTED.matches(order.getStatus()) && order.getStatusHistory() != null) {
      List<Data> history = order.getStatusHistory();
      for (int i = history.size() - 1; i >= 0; i--) {
        Data event = history.get(i);
        if (OrderStatus.REJECTED.matches(event.text("status"))) {
          result.with("rejectReason", event.text("reason"), "rejectReasonLabel", event.text("reasonLabel"));
          break;
        }
      }
    }
    return result;
  }

  /** 买家、卖家或平台人员可读取订单，响应始终移除 requestHash。 */
  public Data get(String id, String openid) {
    Order order = orders.selectById(id, false);
    if (order != null) {
      require(openid.equals(order.getBuyerOpenid()) || openid.equals(order.getSellerOpenid())
          || identity.platform(openid) != null, "无权查看该订单");
      if (isDue(order, now())) {
        closeDueOrder(order);
        order = orders.selectById(id, true);
      }
    }
    return detail(order, openid);
  }

  private boolean participant(Order order, String openid) {
    return openid.equals(order.getBuyerOpenid()) || openid.equals(order.getSellerOpenid());
  }

  private Data detail(Order order, String openid) {
    Data result = publicOrder(order);
    if (result != null && participant(order, openid)) {
      if (photoStatus(order)) {
        int count = deliveryPhotos.countByOrder(order.getId());
        result.with("hasDeliveryPhoto", count > 0, "deliveryPhotoCount", count);
      }
      // 旧版服务或自取单不会显示拍照入口，避免在灰度期间更新状态却丢照片。
      if (openid.equals(order.getSellerOpenid()) && OrderStatus.DELIVERING.matches(order.getStatus()) &&
          !DeliveryMethod.SELF_PICKUP.matches(order.getDeliveryMethod())) {
        result.with("canAttachDeliveryPhoto", true, "deliveryPhotoMaxCount", DeliveryPhotoPacket.MAX_COUNT);
      }
    }
    return result;
  }

  private boolean photoStatus(Order order) {
    return OrderStatus.DELIVERED.matches(order.getStatus()) || OrderStatus.COMPLETED.matches(order.getStatus());
  }

  public Data deliveryPhoto(Data e, String openid) {
    Order order = orders.selectById(e.required("orderId", 64), false);
    require(order != null && participant(order, openid) && photoStatus(order), "无法查看该订单的送达照片");
    OrderDeliveryPhoto photo = deliveryPhotos.selectFirstByOrder(order.getId());
    require(photo != null, "该订单没有送达照片");
    return of("imageBase64", Base64.getEncoder().encodeToString(photo.getImage()));
  }

  public byte[] deliveryPhotoPacket(String orderId, String openid) {
    Order order = orders.selectById(orderId, false);
    if (order == null || !participant(order, openid) || !photoStatus(order)) {
      throw new BusinessException("无法查看该订单的送达照片", ErrorCode.FORBIDDEN.code(), HTTP_STATUS_FORBIDDEN);
    }
    List<OrderDeliveryPhoto> rows = deliveryPhotos.listByOrder(orderId);
    if (rows.isEmpty()) throw new BusinessException("该订单没有送达照片", ErrorCode.INVALID_ARGUMENT.code(), 404);
    return DeliveryPhotoPacket.write(rows.stream().map(OrderDeliveryPhoto::getImage).collect(Collectors.toList()));
  }

  /** 按买家或商家视图查询本人订单，最多返回 100 条。 */
  public List<Data> list(Data e, String openid) {
    boolean merchant = MERCHANT_ORDER_VIEW.equals(e.text("role"));
    return orders.selectByOwner(merchant ? null : openid, merchant ? openid : null, MAX_LIST_SIZE).stream()
        .map(this::publicOrder)
        .collect(Collectors.toList());
  }

  /** 服务端计价并在同一事务中创建订单、扣库存和绑定本单授权。 */
  public Data create(Data e, String openid) {
    Data in = e.object("order");
    String requestId = in.text("requestId", e.text("requestId"));
    require(requestId.matches(REQUEST_ID_PATTERN), "缺少有效下单幂等键，请重新进入结算页");
    TreeMap<String, Long> quantities = new TreeMap<>();
    List<Object> requested = in.array("items");
    require(!requested.isEmpty() && requested.size() <= MAX_ORDER_ITEMS, "购物车商品数量不正确");
    for (Object value : requested) {
      require(value instanceof Map, "商品参数不正确");
      Data item = new Data((Map<String, ?>) value);
      String id = item.required("productId", 64);
      long qty = item.integer("quantity", 0, 1, MAX_ORDER_QUANTITY);
      quantities.put(id, quantities.getOrDefault(id, 0L) + qty);
      require(quantities.get(id) <= MAX_ORDER_QUANTITY, "商品数量过多");
    }
    String phone = in.required("phone", 11);
    String method = in.required("deliveryMethod", 100);
    require(phone.matches(PHONE_PATTERN), "请输入正确手机号");
    require(oneOf(method, codes(DeliveryMethod.DORM_DOOR, DeliveryMethod.FLOOR_COMMON_AREA,
        DeliveryMethod.FIRST_FLOOR, DeliveryMethod.SELF_PICKUP)), "交付方式不正确");
    String location = in.text("location");
    require(DeliveryMethod.SELF_PICKUP.matches(method) || !location.isEmpty(), "请填写送达位置");
    require(location.length() <= 1000 && in.text("note").length() <= 1000, "地址或备注过长");
    Data input = of("storeId", in.required("storeId", 64), "contactName", in.required("contactName", 100),
        "phone", phone, "location", location, "deliveryMethod", method, "note", in.text("note"));
    // 缺省不加入新字段，已成功的旧客户端请求仍可按旧摘要幂等查询。
    if (!in.text("deliveryCampusId").isEmpty() || !in.text("deliveryBuildingId").isEmpty()) {
      input.with("deliveryCampusId", in.text("deliveryCampusId"), "deliveryBuildingId", in.text("deliveryBuildingId"));
    }
    String hash = hash(new Data(input).with("items", quantities,
        "buyerNotificationGrantId", in.text("buyerNotificationGrantId")));
    Order existing = orders.selectByRequest(openid, requestId, false);
    if (existing != null) {
      return matchingExisting(existing, hash);
    }

    // 与履约和配送设置共用店铺行锁。等锁后重新检查幂等，避免旧重试被新配送设置拦截。
    Store store = stores.selectById(input.text("storeId"), true);
    require(store != null, "记录不存在");
    existing = orders.selectByRequest(openid, requestId, true);
    if (existing != null) return matchingExisting(existing, hash);
    require(CatalogService.visible(store) && StoreBusinessStatus.OPEN.matches(store.getBusinessStatus()),
        "店铺当前无法接单");
    Order order = new Order();
    order.setOrderNo(ORDER_NO_PREFIX + temporaryOrderNumber());
    order.setBuyerOpenid(openid);
    order.setStoreId(input.text("storeId"));
    order.setContactName(input.text("contactName"));
    order.setPhone(phone);
    order.setLocation(location);
    order.setDeliveryMethod(method);
    order.setNote(input.text("note"));
    delivery.applyAddress(store, order, input);
    order.setItems(new ArrayList<>());
    order.setStatus(OrderStatus.CREATED.code());
    order.setStatusHistory(new ArrayList<>());
    order.setRequestId(requestId);
    order.setRequestHash(hash);
    Entities.create(order);
    order.setOrderNo(ORDER_NO_PREFIX + order.getId().substring(RECORD_ID_PREFIX.length()));
    try {
      // 唯一键先预占请求；并发重复插入会在任何库存副作用之前被拦截。
      orders.insert(order);
    } catch (DuplicateKeyException duplicate) {
      Order raced = orders.selectByRequest(openid, requestId, false);
      if (raced == null) {
        throw duplicate;
      }
      return matchingExisting(raced, hash);
    }

    List<Data> items = new ArrayList<>();
    List<Product> lockedProducts = new ArrayList<>();
    long amount = 0;
    // 商品 ID 已排序，所有下单事务采用相同的店铺、商品锁顺序。
    for (Map.Entry<String, Long> item : quantities.entrySet()) {
      Product product = products.selectById(item.getKey(), true);
      require(product != null, "部分商品不存在");
      long qty = item.getValue();
      require(store.getId().equals(product.getStoreId()) && ProductStatus.ON.matches(product.getStatus()),
          "部分商品已下架或不属于该店铺");
      require(product.getStock() >= qty, product.getName() + "库存不足");
      amount = Math.addExact(amount, Math.multiplyExact(product.getPrice(), qty));
      require(amount <= MAX_ORDER_AMOUNT_FEN, "订单金额过大");
      items.add(of("name", product.getName(), "price", product.getPrice(), "emoji", product.getEmoji(),
          "image", product.getImage(), "productId", product.getId(), "quantity", qty));
      lockedProducts.add(product);
    }
    require(amount >= store.getMinimumOrder(), "未达到起送金额");
    String grant = notices.bind(openid, in.text("buyerNotificationGrantId"), order.getId());
    order.setSellerOpenid(store.getOwnerOpenid());
    order.setStoreName(store.getName());
    order.setStoreLogoEmoji(store.getLogoEmoji());
    order.setItems(items);
    order.setGoodsAmount(amount);
    long fee = DeliveryMethod.SELF_PICKUP.matches(method) ? 0 : store.getDeliveryFee();
    order.setDeliveryFee(fee);
    order.setTotalAmount(amount + fee);
    order.setBuyerNotificationGrantId(grant);
    order.setBuyerNotificationAuthorized(!grant.isEmpty());
    long submittedAt = now();
    order.setCreatedAt(submittedAt);
    order.setStatusHistory(Collections.singletonList(history(OrderStatus.CREATED.code()).with("time", submittedAt)));
    order.setAcceptDeadlineAt(timeoutEnabled ? submittedAt + ORDER_ACCEPT_WINDOW_MILLIS : 0);
    require(orders.completeCreation(Entities.update(order)) == 1, "订单创建冲突，请重试");
    for (Product product : lockedProducts) {
      long quantity = quantities.get(product.getId());
      require(products.deductStock(product.getId(), product.getVersion(), quantity, now()) == 1,
          product.getName() + "库存不足或已变化");
    }
    notices.create(notices.notice(store.getOwnerOpenid(), UserRole.MERCHANT_OWNER.code(),
        NotificationCategory.ORDER.code(), NotificationType.NEW_ORDER.code(),
        "收到新订单，请及时接单。", "待接单", BizType.ORDER.code(), order.getId(),
        ORDER_PAGE_PREFIX + order.getId() + "&mode=merchant", DedupeEvent.NEW_ORDER.code() + ":" + order.getId())
        .with("priority", NotificationPriority.URGENT.code()), false);
    return publicOrder(orders.selectById(order.getId(), false));
  }

  private String temporaryOrderNumber() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  private Data matchingExisting(Order existing, String hash) {
    if (!hash.equals(existing.getRequestHash())) {
      throw new BusinessException("该下单请求内容已变化，请重新进入结算页",
          ErrorCode.IDEMPOTENCY_CONFLICT.code(), HTTP_STATUS_CONFLICT);
    }
    return publicOrder(existing);
  }

  /** 状态迁移先受原状态约束，再执行库存/销量副作用；任一步失败都会回滚。 */
  public Data update(Data e, String openid) {
    return update(e, openid, Collections.emptyList());
  }

  Data deliverWithPhotos(String orderId, String openid, List<byte[]> images) {
    require(!images.isEmpty() && images.size() <= DeliveryPhotoPacket.MAX_COUNT, "每单只能上传 1 至 3 张送达照片");
    return update(of("orderId", orderId, "status", OrderStatus.DELIVERED.code()), openid, images);
  }

  private Data update(Data e, String openid, List<byte[]> packetImages) {
    Order initial = orders.selectById(e.required("orderId", 64), false);
    require(initial != null, "记录不存在");
    Store store = stores.selectById(initial.getStoreId(), true);
    require(store != null, "记录不存在");
    Order order = orders.selectById(initial.getId(), true);
    require(order != null, "记录不存在");
    boolean seller = openid.equals(order.getSellerOpenid());
    boolean buyer = openid.equals(order.getBuyerOpenid());
    require(seller || buyer, "无权修改该订单");
    String old = order.getStatus();
    String target = e.text("status");
    // 只有本来有权操作的请求会触发关单；截止时以取得行锁后的服务端时间为准。
    require(!OrderStatus.TIMEOUT_CLOSED.matches(old), "订单已超时关闭，无法继续操作");
    require(allowed(old, target, seller, buyer), "当前订单状态不允许此操作");
    if (isDue(order, now())) {
      closeLockedOrder(store, order);
      // 返回当前真实终态，而不是抛出异常回滚关单事务。
      return publicOrder(orders.selectById(order.getId(), false));
    }
    OrderRejectionReason reason = OrderStatus.REJECTED.matches(target) ? rejectionReason(e.text("rejectReason")) : null;
    List<byte[]> photos = new ArrayList<>();
    boolean legacyPhoto = e.containsKey("deliveryPhotoBase64");
    if (legacyPhoto || !packetImages.isEmpty()) {
      require(seller && OrderStatus.DELIVERED.matches(target) && !DeliveryMethod.SELF_PICKUP.matches(order.getDeliveryMethod()),
          "只有本单商家确认配送送达时可以附照片");
      if (legacyPhoto) photos.add(DeliveryPhoto.normalize(e.get("deliveryPhotoBase64")));
      else for (byte[] image : packetImages) photos.add(DeliveryPhoto.normalizeBytes(image));
    }
    transition(order, target, reason);
    for (int index = 0; index < photos.size(); index++) {
      OrderDeliveryPhoto record = new OrderDeliveryPhoto();
      record.setOrderId(order.getId());
      record.setPosition(index + 1);
      record.setImage(photos.get(index));
      require(deliveryPhotos.insert(Entities.create(record)) == 1, "照片未保存，订单状态未更新，请重试");
    }
    if (oneOf(target, codes(OrderStatus.CANCELED, OrderStatus.REJECTED, OrderStatus.COMPLETED))) {
      updateInventory(store, order, OrderStatus.COMPLETED.matches(target));
    }
    if (!OrderStatus.COMPLETED.matches(target)) {
      boolean toMerchant = OrderStatus.CANCELED.matches(target);
      String type = toMerchant ? NotificationType.BUYER_CANCELED_ORDER.code()
          : NotificationType.forOrderStatus(OrderStatus.valueOf(target)).code();
      String status = labels.label(DictionaryType.ORDER_STATUS.code(), target);
      String summary = store.getName() + "：" + status + (reason == null ? "" : "（" + reason.label() + "）");
      notices.create(orderNotice(order, toMerchant, type, summary, status)
          .with("subscriptionGrantId", toMerchant ? "" : order.getBuyerNotificationGrantId(),
              "requireSpecificGrant", !toMerchant),
          !toMerchant && target.equals(notices.config().getBuyerOrderPushStage()));
    }
    return detail(orders.selectById(order.getId(), false), openid);
  }

  /** 后台任务逐单提交，某单失败不阻断整批；不暴露为客户端 action。 */
  @Transactional(isolation = Isolation.READ_COMMITTED, timeout = TRANSACTION_TIMEOUT_SECONDS)
  public boolean expireDue(String id) {
    Order order = orders.selectById(id, false);
    return isDue(order, now()) && closeDueOrder(order);
  }

  private boolean closeDueOrder(Order startingOrder) {
    // 与人工接单使用相同的加锁顺序：店铺 -> 订单 -> 按 ID 排序的商品。
    Store store = stores.selectById(startingOrder.getStoreId(), true);
    require(store != null, "记录不存在");
    Order order = orders.selectById(startingOrder.getId(), true);
    if (!isDue(order, now())) {
      return false;
    }
    closeLockedOrder(store, order);
    return true;
  }

  private static boolean isDue(Order order, long time) {
    return order != null && OrderStatus.CREATED.matches(order.getStatus())
        && order.getAcceptDeadlineAt() > 0 && order.getAcceptDeadlineAt() <= time;
  }

  private void closeLockedOrder(Store store, Order order) {
    transition(order, OrderStatus.TIMEOUT_CLOSED.code(), null);
    updateInventory(store, order, false);
    String type = NotificationType.ORDER_TIMEOUT_CLOSED.code();
    String status = labels.label(DictionaryType.ORDER_STATUS.code(), OrderStatus.TIMEOUT_CLOSED.code());
    notices.create(orderNotice(order, false, type, "商家未在 5 分钟内接单，订单已关闭，无需付款。", status), false);
    notices.create(orderNotice(order, true, type, "订单因超时未接单而关闭，商品库存已恢复。", status), false);
  }

  private Data orderNotice(Order order, boolean merchant, String type, String summary, String status) {
    // 同一微信同时是买卖双方时也生成两条业务视图不同的消息。
    String dedupe = type + ":" + order.getId();
    if (NotificationType.ORDER_TIMEOUT_CLOSED.matches(type)) dedupe += merchant ? ":merchant" : ":buyer";
    return notices.notice(merchant ? order.getSellerOpenid() : order.getBuyerOpenid(),
        merchant ? UserRole.MERCHANT_OWNER.code() : UserRole.CUSTOMER.code(),
        NotificationCategory.ORDER.code(), type, summary, status, BizType.ORDER.code(), order.getId(),
        ORDER_PAGE_PREFIX + order.getId() + (merchant ? "&mode=merchant" : ""), dedupe)
        .with("subscriptionRole", merchant ? SubscriptionRole.MERCHANT.code() : SubscriptionRole.BUYER.code());
  }

  private void transition(Order order, String target, OrderRejectionReason reason) {
    String old = order.getStatus();
    List<Data> history = order.getStatusHistory() == null ? new ArrayList<>() : new ArrayList<>(order.getStatusHistory());
    Data entry = history(target);
    if (reason != null) {
      entry.with("reason", reason.code(), "reasonLabel", reason.label());
    }
    history.add(entry);
    order.setStatus(target);
    order.setStatusHistory(history);
    require(orders.transitionStatus(order.getId(), old, Entities.update(order)) == 1, "订单状态已变化，请刷新后重试");
  }

  private OrderRejectionReason rejectionReason(String value) {
    // 兼容未升级的小程序；新页面必须选择一个原因。
    if (value.isEmpty()) return OrderRejectionReason.OTHER;
    for (OrderRejectionReason reason : OrderRejectionReason.values()) {
      if (reason.matches(value)) return reason;
    }
    throw new BusinessException("请选择有效的拒单原因");
  }

  private void updateInventory(Store store, Order order, boolean completed) {
    List<Data> items = order.getItems().stream()
        .sorted(Comparator.comparing(v -> v.text("productId")))
        .collect(Collectors.toList());
    for (Data item : items) {
      Product product = products.selectById(item.text("productId"), true);
      require(product != null && store.getId().equals(product.getStoreId()), "订单商品不存在");
      long quantity = item.number("quantity");
      int changed = completed ? products.increaseSold(product.getId(), quantity, now())
          : products.restoreStock(product.getId(), quantity, now());
      require(changed == 1, "订单库存或销量更新失败");
    }
    if (completed) {
      require(stores.incrementMonthlySales(store.getId(), now()) == 1, "店铺销量更新失败");
    }
  }

  /** 买卖双方各自允许的状态边；同账号兼任时取两者并集。 */
  public static boolean allowed(String old, String target, boolean seller, boolean buyer) {
    boolean sellerAction = OrderStatus.CREATED.matches(old) && oneOf(target, codes(OrderStatus.ACCEPTED, OrderStatus.REJECTED))
        || OrderStatus.ACCEPTED.matches(old) && OrderStatus.DELIVERING.matches(target)
        || OrderStatus.DELIVERING.matches(old) && OrderStatus.DELIVERED.matches(target)
        || OrderStatus.DELIVERED.matches(old) && OrderStatus.COMPLETED.matches(target);
    boolean buyerAction = OrderStatus.CREATED.matches(old) && OrderStatus.CANCELED.matches(target)
        || OrderStatus.DELIVERED.matches(old) && OrderStatus.COMPLETED.matches(target);
    return (seller && sellerAction) || (buyer && buyerAction);
  }

  private Data history(String status) {
    return of("status", status, "statusLabel", labels.label(DictionaryType.ORDER_STATUS.code(), status), "time", now());
  }

  /** 对排序后的商品数量及交付信息计算 SHA-256，检测幂等键被不同内容复用。 */
  private String hash(Data input) {
    try {
      byte[] digest = MessageDigest.getInstance(ORDER_HASH_ALGORITHM).digest(json.writeValueAsBytes(input));
      StringBuilder value = new StringBuilder();
      for (byte b : digest) {
        value.append(String.format("%02x", b & 255));
      }
      return value.toString();
    } catch (Exception error) {
      throw new IllegalStateException("计算下单请求摘要失败", error);
    }
  }
}
