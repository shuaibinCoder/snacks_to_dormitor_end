package com.tencent.wxcloudrun.service;

import com.tencent.wxcloudrun.dao.*;
import com.tencent.wxcloudrun.dto.Data;
import com.tencent.wxcloudrun.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.stream.Collectors;
import static com.tencent.wxcloudrun.constant.SnacksConstants.*;
import static com.tencent.wxcloudrun.dto.Data.*;

/** 配送楼栋由平台统一编目，接单范围由店主维护；客户提交的名称与备注不作为校验依据。 */
@Service
public class DeliveryScopeService {
  private static final int MAX_CAMPUS_BUILDINGS = 200;
  private static final int MAX_DELIVERY_BUILDINGS = 10;
  private final CampusMapper campuses;
  private final CampusBuildingMapper buildings;
  private final StoreMapper stores;
  private final IdentityService identity;

  public DeliveryScopeService(CampusMapper campuses, CampusBuildingMapper buildings, StoreMapper stores, IdentityService identity) {
    this.campuses = campuses;
    this.buildings = buildings;
    this.stores = stores;
    this.identity = identity;
  }

  public Data directory(Data e) {
    Campus campus = requireCampus(e.text("campusId"), false);
    return of("campusId", campus.getId(), "campusLabel", label(campus),
        "buildings", buildings.selectByCampus(campus.getId()).stream()
            .map(DeliveryScopeService::buildingView).collect(Collectors.toList()));
  }

  public Data saveBuilding(Data e, String openid) {
    PlatformUser admin = identity.requirePlatform(openid, codes(PlatformRole.ADMIN, PlatformRole.SUPER));
    Data input = e.object("building");
    // 同一校区内的新建、修改串行；防止并发超限或改写其他校区楼栋。
    Campus campus = requireCampus(input.text("campusId"), true);
    String id = input.text("_id");
    require(id.isEmpty() || validId(id), "楼栋标识不正确");
    CampusBuilding old = id.isEmpty() ? null : buildings.selectById(id);
    require(id.isEmpty() || belongs(old, campus.getId()), "楼栋不属于该校区");
    String name = input.text("name");
    require(!name.isEmpty() && name.length() <= 40 && !name.matches("(?s).*[\\p{Cntrl}].*"), "请填写 1–40 字的楼栋名称");
    CampusBuilding value = new CampusBuilding();
    value.setCampusId(campus.getId());
    value.setName(name);
    try {
      if (old == null) {
        require(buildings.selectByCampus(campus.getId()).size() < MAX_CAMPUS_BUILDINGS, "该校区楼栋数量已达上限");
        buildings.insert(Entities.create(value));
      } else if (old.getName().equals(name)) {
        return buildingView(old);
      } else {
        value.setId(old.getId());
        require(buildings.rename(Entities.update(value)) == 1, "楼栋保存失败");
      }
    } catch (DuplicateKeyException error) {
      throw new BusinessException("该校区已存在同名楼栋");
    }
    identity.audit(admin, AuditAction.SAVE_CAMPUS_BUILDING.code(), AuditTargetType.CAMPUS_BUILDING.code(), value.getId(),
        old == null ? new Data() : buildingView(old), buildingView(value), "");
    return buildingView(value);
  }

  public Data getStoreDelivery(Data e) {
    Store store = stores.selectById(e.required("storeId", 64), false);
    require(CatalogService.visible(store), "店铺不存在或已暂停");
    return scope(store);
  }

  public Data saveStoreDelivery(Data e, String openid) {
    Store store = identity.owned(openid, e.required("storeId", 64), true);
    Data input = e.object("delivery");
    Campus campus = requireCampus(store.getCampusId(), false);
    require(campus.getId().equals(input.text("campusId")), "店铺校区已变化，请重新进入店铺设置");
    String base = input.text("baseBuildingId");
    require(validId(base), "请选择店铺所在楼栋");
    List<Object> extra = input.array("additionalBuildingIds");
    require(extra.size() < MAX_DELIVERY_BUILDINGS, "最多配置 10 栋（含本栋）");
    Set<String> selected = new LinkedHashSet<>();
    selected.add(base);
    for (Object id : extra) {
      require(id instanceof String && validId((String) id), "楼栋标识不正确");
      selected.add((String) id);
    }
    Set<String> allowed = buildings.selectByCampus(campus.getId()).stream().map(CampusBuilding::getId).collect(Collectors.toSet());
    require(allowed.containsAll(selected), "只能选择店铺服务校区的楼栋");
    String pickupPoint = input.text("pickupPoint");
    require(pickupPoint.length() <= 80 && !pickupPoint.matches("(?s).*[\\p{Cntrl}].*"), "请填写 80 字内的公开自取交接点");
    store.setBaseBuildingId(base);
    store.setDeliveryBuildingIds(new ArrayList<>(selected));
    store.setPickupPoint(pickupPoint);
    require(stores.updateDelivery(Entities.update(store)) == 1, "配送范围保存失败");
    return scope(store);
  }

  Data scope(Store store) {
    Campus campus = validId(store.getCampusId()) ? campuses.selectById(store.getCampusId(), false) : null;
    List<Data> allowed = new ArrayList<>();
    String baseName = "";
    if (campus != null && store.getDeliveryBuildingIds() != null && validId(store.getBaseBuildingId())) {
      Map<String, CampusBuilding> directory = buildings.selectByCampus(campus.getId()).stream()
          .collect(Collectors.toMap(CampusBuilding::getId, b -> b));
      CampusBuilding base = directory.get(store.getBaseBuildingId());
      if (base != null && store.getDeliveryBuildingIds().contains(base.getId())) {
        baseName = base.getName();
        store.getDeliveryBuildingIds().stream().distinct().map(directory::get).filter(Objects::nonNull)
            .map(DeliveryScopeService::buildingView).forEach(allowed::add);
      }
    }
    return of("ready", !allowed.isEmpty(), "campusId", campus == null ? "" : campus.getId(),
        "campusLabel", campus == null ? "" : label(campus), "buildings", allowed,
        "baseBuildingId", baseName.isEmpty() ? "" : store.getBaseBuildingId(), "baseBuildingName", baseName,
        "pickupPoint", allowed.isEmpty() || store.getPickupPoint() == null ? "" : store.getPickupPoint(),
        "deliveryFee", store.getDeliveryFee(), "minimumOrder", store.getMinimumOrder());
  }

  /** 必须持有店铺行锁；任何校验失败都在预占订单、扣库存、绑凭证和通知之前。 */
  void applyAddress(Store store, Order order, Data input) {
    Campus campus = validId(store.getCampusId()) ? campuses.selectById(store.getCampusId(), false) : null;
    CampusBuilding base = validId(store.getBaseBuildingId()) ? buildings.selectById(store.getBaseBuildingId()) : null;
    List<String> allowed = store.getDeliveryBuildingIds();
    check(campus != null && belongs(base, campus.getId()) && allowed != null && allowed.contains(base.getId()),
        "店铺尚未配置配送范围，请换一家店");
    if (DeliveryMethod.SELF_PICKUP.matches(order.getDeliveryMethod())) {
      String point = store.getPickupPoint();
      check(point != null && !point.isEmpty(), "店铺暂不支持到店自取，请重新选择交付方式");
      order.setDeliveryCampusId(campus.getId());
      order.setDeliveryBuildingId(base.getId());
      order.setLocation(label(campus) + " · " + base.getName() + " · " + point);
      return;
    }
    String campusId = input.text("deliveryCampusId");
    String buildingId = input.text("deliveryBuildingId");
    check(validId(campusId) && validId(buildingId), "请在结算页确认收货楼栋，必要时更新小程序");
    check(campus.getId().equals(campusId) && allowed.contains(buildingId), "此楼栋不在店铺配送范围内，请重新选择");
    CampusBuilding selected = base.getId().equals(buildingId) ? base : buildings.selectById(buildingId);
    check(belongs(selected, campusId), "收货楼栋已变更，请重新选择");
    order.setDeliveryCampusId(campusId);
    order.setDeliveryBuildingId(buildingId);
    order.setLocation(label(campus) + " · " + selected.getName() + " · " + input.text("location"));
  }

  private Campus requireCampus(String id, boolean lock) {
    require(validId(id), "请先配置有效的服务校区");
    Campus campus = campuses.selectById(id, lock);
    require(campus != null, "校区不存在，请重新选择");
    return campus;
  }

  private static boolean belongs(CampusBuilding building, String campusId) {
    return building != null && campusId.equals(building.getCampusId());
  }

  private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,64}"); }
  private static String label(Campus campus) { return campus.getSchoolName() + " · " + campus.getCampusName(); }
  private static Data buildingView(CampusBuilding building) { return of("_id", building.getId(), "name", building.getName()); }
  private static void check(boolean condition, String message) {
    if (!condition) throw new BusinessException(message, ErrorCode.DELIVERY_SCOPE_INVALID.code(), HTTP_STATUS_OK);
  }
}
