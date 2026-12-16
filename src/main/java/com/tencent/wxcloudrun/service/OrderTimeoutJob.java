package com.tencent.wxcloudrun.service;

import com.tencent.wxcloudrun.dao.OrderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 云托管存活时约每 15 秒扫描一批已到期订单；状态与库存由逐单事务保证。 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "snacks.order-timeout.enabled", havingValue = "true", matchIfMissing = true)
public class OrderTimeoutJob {
  private static final Logger LOG = LoggerFactory.getLogger(OrderTimeoutJob.class);
  private final OrderMapper orders;
  private final OrderService service;

  public OrderTimeoutJob(OrderMapper orders, OrderService service) {
    this.orders = orders;
    this.service = service;
  }

  @Scheduled(initialDelayString = "${snacks.order-timeout.sweep-interval-ms:15000}",
      fixedDelayString = "${snacks.order-timeout.sweep-interval-ms:15000}")
  public void closeOverdueOrders() {
    for (String id : orders.selectDueIds(System.currentTimeMillis(), 50)) {
      try {
        service.expireDue(id);
      } catch (RuntimeException failure) {
        LOG.warn("关闭超时订单失败，后续扫描将重试：{}", id, failure);
      }
    }
  }
}
