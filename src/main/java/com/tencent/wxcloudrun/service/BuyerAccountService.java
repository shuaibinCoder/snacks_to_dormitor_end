package com.tencent.wxcloudrun.service;

import com.tencent.wxcloudrun.dao.*;
import com.tencent.wxcloudrun.dto.Data;
import com.tencent.wxcloudrun.model.*;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import static com.tencent.wxcloudrun.constant.SnacksConstants.PHONE_PATTERN;
import static com.tencent.wxcloudrun.dto.Data.*;

/** 只有 SnacksService 事务持有当前账号行锁后调用；同一账号的默认项、迁移和地址上限串行处理。 */
@Service
public class BuyerAccountService {
  private static final int MAX_NICKNAME = 24;
  private static final int MAX_ADDRESSES = 20;
  private static final String[] FLAVORS = {"奶盖", "半糖", "蜜桃", "芝士", "可可", "布丁", "莓莓", "糯米"};
  private static final String[] FRIENDS = {"小熊", "团子", "兔兔", "丸子", "小猫", "松鼠", "小鹿", "企鹅"};

  private final BuyerProfileMapper profiles;
  private final BuyerAddressMapper addresses;
  private final CampusMapper campuses;
  private final CampusBuildingMapper buildings;

  public BuyerAccountService(BuyerProfileMapper profiles, BuyerAddressMapper addresses, CampusMapper campuses,
      CampusBuildingMapper buildings) {
    this.profiles = profiles;
    this.addresses = addresses;
    this.campuses = campuses;
    this.buildings = buildings;
  }

  public Data profile(Data input, String openid) {
    BuyerProfile profile = profiles.selectByOpenid(openid);
    if (profile == null) {
      profile = newProfile(openid);
      // 仅在首次建档时接受旧版展示资料；之后切换设备不会覆盖云端昵称和引导状态。
      Data legacy = input.object("legacyProfile");
      String old = legacy.get("nickname") instanceof String ? legacy.text("nickname") : "";
      if (!old.isEmpty() && validNickname(old)) {
        profile.setNickname(old);
        profile.setWelcomeSeen(Boolean.TRUE.equals(legacy.get("welcomeSeen")));
      }
      boolean show = showWelcome(input, profile);
      profiles.insert(Entities.create(profile));
      return profileView(profile, show);
    }
    boolean show = showWelcome(input, profile);
    if (show) profiles.updateNickname(Entities.update(profile));
    return profileView(profile, show);
  }

  public Data saveNickname(Data input, String openid) {
    require(input.get("nickname") instanceof String, "请填写有效的昵称");
    String nickname = input.text("nickname");
    require(validNickname(nickname), "昵称最多 24 个字符，且不能包含换行等控制字符");
    BuyerProfile profile = profiles.selectByOpenid(openid);
    boolean created = profile == null;
    if (created) profile = newProfile(openid);
    profile.setNickname(nickname.isEmpty() ? profile.getDefaultNickname() : nickname);
    profile.setWelcomeSeen(true);
    if (created) profiles.insert(Entities.create(profile));
    else profiles.updateNickname(Entities.update(profile));
    return profileView(profile, false);
  }

  public Data suggestNickname(Data input, String openid) {
    return of("nickname", randomNickname(input.text("exclude")));
  }

  public Data listAddresses(Data input, String openid) {
    List<BuyerAddress> rows = addresses.selectByOwner(openid);
    String defaultId = rows.stream().filter(BuyerAddress::isDefaultAddress).map(BuyerAddress::getId).findFirst().orElse("");
    return of("defaultId", defaultId, "addresses", rows.stream().map(BuyerAccountService::addressView).collect(Collectors.toList()));
  }

  public Data saveAddress(Data input, String openid) {
    String id = input.text("addressId");
    List<BuyerAddress> owned = addresses.selectByOwner(openid);
    BuyerAddress record = id.isEmpty() ? new BuyerAddress() : findOwned(owned, id);
    Data data = input.object("address");
    String campusId = data.required("deliveryCampusId", 64);
    String buildingId = data.required("deliveryBuildingId", 64);
    require(campusId.matches("[A-Za-z0-9_-]+") && buildingId.matches("[A-Za-z0-9_-]+"), "请选择有效的校区和楼栋");
    Campus campus = campuses.selectById(campusId, false);
    CampusBuilding building = buildings.selectById(buildingId);
    require(campus != null && building != null && campusId.equals(building.getCampusId()), "收货楼栋不属于所选校区，请重新选择");
    String name = safeText(data, "contactName", "请填写联系人（最多 100 字）", 100);
    String location = safeText(data, "location", "请填写楼层或交接点（最多 100 字）", 100);
    String phone = data.text("phone");
    require(data.get("phone") instanceof String && phone.matches(PHONE_PATTERN), "请输入正确手机号");
    if (id.isEmpty()) {
      // 重放导入、重复点击或下单复用同一地址不产生副本，也不重设已有默认项。
      for (BuyerAddress existing : owned) {
        if (campusId.equals(existing.getDeliveryCampusId()) && buildingId.equals(existing.getDeliveryBuildingId())
            && location.equals(existing.getLocation()) && name.equals(existing.getContactName()) && phone.equals(existing.getPhone())) {
          return addressView(existing);
        }
      }
      require(owned.size() < MAX_ADDRESSES, "最多保存 20 条常用地址，请先管理现有地址");
      record.setOwnerOpenid(openid);
      record.setDefaultAddress(owned.isEmpty());
    }
    record.setDeliveryCampusId(campusId);
    record.setDeliveryBuildingId(buildingId);
    record.setContactName(name);
    record.setPhone(phone);
    record.setLocation(location);
    record.setLabel(campus.getSchoolName() + " · " + campus.getCampusName() + " · " + building.getName());
    if (id.isEmpty()) addresses.insert(Entities.create(record));
    else addresses.update(Entities.update(record));
    return addressView(record);
  }

  public Data setDefaultAddress(Data input, String openid) {
    String id = input.required("addressId", 64);
    findOwned(addresses.selectByOwner(openid), id);
    addresses.setDefault(openid, id, now());
    return listAddresses(input, openid);
  }

  public Data deleteAddress(Data input, String openid) {
    String id = input.required("addressId", 64);
    List<BuyerAddress> rows = addresses.selectByOwner(openid);
    BuyerAddress removed = findOwned(rows, id);
    addresses.deleteOwned(openid, id);
    if (removed.isDefaultAddress()) {
      rows.stream().filter(address -> !id.equals(address.getId())).findFirst()
          .ifPresent(address -> addresses.setDefault(openid, address.getId(), now()));
    }
    return listAddresses(input, openid);
  }

  private static BuyerAddress findOwned(List<BuyerAddress> owned, String id) {
    return owned.stream().filter(address -> id.equals(address.getId())).findFirst()
        .orElseThrow(() -> new BusinessException("该地址不存在或已删除"));
  }

  private static BuyerProfile newProfile(String openid) {
    BuyerProfile profile = new BuyerProfile();
    String name = randomNickname("");
    profile.setOpenid(openid);
    profile.setNickname(name);
    profile.setDefaultNickname(name);
    return profile;
  }

  private static boolean showWelcome(Data input, BuyerProfile profile) {
    boolean show = Boolean.TRUE.equals(input.get("claimWelcome")) && !profile.isWelcomeSeen();
    if (show) profile.setWelcomeSeen(true);
    return show;
  }

  private static boolean validNickname(String name) {
    return name.length() <= MAX_NICKNAME && name.codePoints().noneMatch(Character::isISOControl);
  }

  private static String randomNickname(String exclude) {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    String name = FLAVORS[random.nextInt(FLAVORS.length)] + FRIENDS[random.nextInt(FRIENDS.length)];
    return name.equals(exclude) ? name + "同学" : name;
  }

  private static String safeText(Data data, String field, String message, int max) {
    String value = data.text(field);
    require(data.get(field) instanceof String && !value.isEmpty() && value.length() <= max
        && value.codePoints().noneMatch(Character::isISOControl), message);
    return value;
  }

  private static Data profileView(BuyerProfile p, boolean show) {
    return of("nickname", p.getNickname(), "defaultNickname", p.getDefaultNickname(), "showWelcome", show);
  }

  private static Data addressView(BuyerAddress a) {
    return of("id", a.getId(), "deliveryCampusId", a.getDeliveryCampusId(), "deliveryBuildingId", a.getDeliveryBuildingId(),
        "label", a.getLabel(), "location", a.getLocation(), "contactName", a.getContactName(), "phone", a.getPhone());
  }
}
