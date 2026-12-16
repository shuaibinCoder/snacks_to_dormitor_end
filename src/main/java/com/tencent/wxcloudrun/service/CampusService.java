package com.tencent.wxcloudrun.service;

import com.tencent.wxcloudrun.dao.CampusMapper;
import com.tencent.wxcloudrun.dao.StoreMapper;
import com.tencent.wxcloudrun.dao.PlatformFeatureFlagMapper;
import com.tencent.wxcloudrun.dto.Data;
import com.tencent.wxcloudrun.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.stream.Collectors;
import static com.tencent.wxcloudrun.constant.SnacksConstants.*;
import static com.tencent.wxcloudrun.dto.Data.*;

@Service
public class CampusService {
  private static final String NEARBY_CAMPUS = "NEARBY_CAMPUS";
  private final CampusMapper campuses;
  private final StoreMapper stores;
  private final IdentityService identity;
  private final PlatformFeatureFlagMapper flags;

  public CampusService(CampusMapper campuses, StoreMapper stores, IdentityService identity, PlatformFeatureFlagMapper flags) {
    this.campuses = campuses;
    this.stores = stores;
    this.identity = identity;
    this.flags = flags;
  }

  /** 默认仅返回有可见店铺的校区；入驻目录包含尚无商家的校区。 */
  public List<Data> list(Data e) {
    boolean directory = "directory".equals(e.text("scope"));
    return campuses.selectList(!directory).stream().map(CampusService::campusView).collect(Collectors.toList());
  }

  /** 首页读取公开校区和运营开关，不涉及用户位置或微信授权状态。 */
  public Data discovery() {
    PlatformFeatureFlag flag = flags.selectById(NEARBY_CAMPUS, false);
    return of("nearbyEnabled", flag != null && flag.isEnabled(), "campuses", list(new Data()));
  }

  public Data setNearbyEnabled(Data e, String openid) {
    PlatformUser admin = identity.requirePlatform(openid, codes(PlatformRole.ADMIN, PlatformRole.SUPER));
    require(e.get("nearbyEnabled") instanceof Boolean, "请提供正确的附近校区开关状态");
    boolean enabled = e.flag("nearbyEnabled");
    long now = now();
    flags.ensureDisabled(NEARBY_CAMPUS, now);
    PlatformFeatureFlag before = flags.selectById(NEARBY_CAMPUS, true);
    if (before.isEnabled() != enabled) {
      require(flags.updateEnabled(NEARBY_CAMPUS, enabled, now) == 1, "附近校区开关保存失败");
      identity.audit(admin, AuditAction.SET_CAMPUS_LOCATION_ENABLED.code(), AuditTargetType.SYSTEM.code(), NEARBY_CAMPUS,
          of("nearbyEnabled", before.isEnabled()), of("nearbyEnabled", enabled), "");
    }
    return of("nearbyEnabled", enabled);
  }

  public Campus requireCampus(String id) {
    require(!id.isEmpty() && id.length() <= 64, "请选择服务校区");
    Campus campus = campuses.selectById(id, false);
    require(campus != null, "服务校区不存在，请重新选择");
    return campus;
  }

  public Data save(Data e, String openid) {
    PlatformUser admin = identity.requirePlatform(openid, codes(PlatformRole.ADMIN, PlatformRole.SUPER));
    Data input = e.object("campus");
    String id = input.text("_id");
    require(id.length() <= 64, "校区 ID 不正确");
    Campus old = id.isEmpty() ? null : campuses.selectById(id, true);
    require(id.isEmpty() || old != null, "校区不存在，请刷新后重试");
    Campus value = new Campus();
    value.setSchoolName(input.text("schoolName"));
    value.setCampusName(input.text("campusName"));
    require(!value.getSchoolName().isEmpty() && value.getSchoolName().length() <= 80, "请输入学校名称（最多 80 字）");
    require(!value.getCampusName().isEmpty() && value.getCampusName().length() <= 40, "请输入校区名称（最多 40 字）");
    value.setLatitude(coordinate(input.text("latitude"), 90));
    value.setLongitude(coordinate(input.text("longitude"), 180));
    require((value.getLatitude() == null) == (value.getLongitude() == null), "请同时填写校区纬度和经度，或同时留空");
    try {
      if (old == null) {
        campuses.insert(Entities.create(value));
      } else {
        value.setId(old.getId());
        require(campuses.update(Entities.update(value)) == 1, "校区保存失败");
      }
    } catch (DuplicateKeyException error) {
      throw new BusinessException("该学校下已存在同名校区");
    }
    identity.audit(admin, AuditAction.SAVE_CAMPUS.code(), AuditTargetType.CAMPUS.code(), value.getId(),
        old == null ? new Data() : campusView(old), campusView(value), "");
    return campusView(value);
  }

  /** 存量店铺补填或改校区由平台确认，商家不能通过经营资料接口自行改动。 */
  public boolean assignStore(Data e, String openid) {
    PlatformUser admin = identity.requirePlatform(openid, codes(PlatformRole.ADMIN, PlatformRole.SUPER));
    String campusId = requireCampus(e.text("campusId")).getId();
    Store store = stores.selectById(e.required("storeId", 64), true);
    require(store != null, "店铺不存在");
    if (campusId.equals(store.getCampusId())) return true;
    require(stores.updateCampus(store.getId(), campusId, now()) == 1, "店铺校区保存失败");
    identity.audit(admin, AuditAction.SET_STORE_CAMPUS.code(), AuditTargetType.STORE.code(), store.getId(),
        of("campusId", store.getCampusId()), of("campusId", campusId), "");
    return true;
  }

  private static Data campusView(Campus campus) {
    return of("_id", campus.getId(), "schoolName", campus.getSchoolName(), "campusName", campus.getCampusName(),
        "latitude", campus.getLatitude(), "longitude", campus.getLongitude());
  }

  private static BigDecimal coordinate(String text, int max) {
    if (text.isEmpty()) return null;
    require(text.matches("-?\\d{1,3}(\\.\\d{1,12})?"), "请填写有效的校区经纬度");
    BigDecimal number = new BigDecimal(text);
    require(number.abs().compareTo(BigDecimal.valueOf(max)) <= 0, "校区经纬度超出范围");
    return number.setScale(6, RoundingMode.HALF_UP);
  }
}
