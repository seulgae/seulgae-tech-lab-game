package kr.seulgae.techlab.push.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import kr.seulgae.techlab.notification.entity.NewNotification;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.service.impl.NotificationServiceImpl;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.entity.DeliveryStatus;
import kr.seulgae.techlab.push.fcm.PushSendResult.Outcome;
import kr.seulgae.techlab.push.service.PushDispatchService;
import kr.seulgae.techlab.push.support.InMemoryPushStores;
import org.junit.jupiter.api.Test;

/**
 * 기기별 발송: 성공·무효 토큰·영구 실패·일시 실패를 구분해 기록하고, 재시도에서는 일시 실패 기기만 다시 보낸다.
 * 보낼 때마다 수신 설정·활성 기기·유효기간을 다시 보고, 계정을 바꾼 브라우저에는 이전 계정 알림을 보내지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
class PushDispatchServiceTest {
    static final String PHONE = "phone-token-aaaaaaaaaaaaaaaa", LAPTOP = "laptop-token-bbbbbbbbbbbbbbb", OLD = "old-token-cccccccccccccccccc";
    private final InMemoryPushStores.Notifications notifications = new InMemoryPushStores.Notifications();
    private final InMemoryPushStores.Devices devices = new InMemoryPushStores.Devices();
    private final InMemoryPushStores.Deliveries deliveries = new InMemoryPushStores.Deliveries();
    private final InMemoryPushStores.FakeFcm fcm = new InMemoryPushStores.FakeFcm();
    private final PushDispatchServiceImpl dispatch = new PushDispatchServiceImpl(notifications, devices, deliveries, fcm);
    private final NotificationServiceImpl inbox = new NotificationServiceImpl(notifications, new InMemoryPushStores.Outbox(), PushSettings.of(true));
    private final UUID me = UUID.randomUUID(), friend = UUID.randomUUID();

    private Notification create(UUID member) {
        return inbox.notify(new NewNotification(member, Notification.TEST, "제목", "내용", "/", "K:" + UUID.randomUUID(), Duration.ofHours(1))).orElseThrow();
    }

    @Test
    void classifiesEachDeviceAndRetriesOnlyTransientOnes() {
        devices.register(me, PHONE, "android");
        devices.register(me, LAPTOP, "desktop");
        devices.register(me, OLD, "desktop");
        fcm.outcomes.put(LAPTOP, Outcome.RETRYABLE);
        fcm.outcomes.put(OLD, Outcome.INVALID_TOKEN);
        var n = create(me);

        assertThat(dispatch.dispatch(n.id(), me)).isEqualTo(PushDispatchService.Outcome.RETRY);
        assertThat(deliveries.of(n.id(), devices.idOf(PHONE))).isEqualTo(DeliveryStatus.SENT);
        assertThat(deliveries.of(n.id(), devices.idOf(LAPTOP))).isEqualTo(DeliveryStatus.RETRYABLE_FAILURE);
        assertThat(deliveries.of(n.id(), devices.idOf(OLD))).isEqualTo(DeliveryStatus.INVALID_TOKEN);
        assertThat(devices.active(me)).extracting(d -> d.token()).containsExactly(PHONE, LAPTOP);

        /* Kafka 재시도·재전달: 이미 성공한 기기와 무효 기기는 다시 보내지 않는다 */
        fcm.outcomes.put(LAPTOP, Outcome.SENT);
        assertThat(dispatch.dispatch(n.id(), me)).isEqualTo(PushDispatchService.Outcome.COMPLETED);
        assertThat(fcm.count(PHONE)).isEqualTo(1);
        assertThat(fcm.count(LAPTOP)).isEqualTo(2);
        assertThat(fcm.count(OLD)).isEqualTo(1);
        assertThat(dispatch.dispatch(n.id(), me)).isEqualTo(PushDispatchService.Outcome.COMPLETED);
        assertThat(fcm.sent).hasSize(4);
    }

    @Test
    void permanentFailureIsNotRetriedWhileAnotherDeviceRetries() {
        devices.register(me, PHONE, "android");
        devices.register(me, LAPTOP, "desktop");
        fcm.outcomes.put(PHONE, Outcome.PERMANENT);
        fcm.outcomes.put(LAPTOP, Outcome.RETRYABLE);
        var n = create(me);
        dispatch.dispatch(n.id(), me);
        dispatch.dispatch(n.id(), me);
        dispatch.dispatch(n.id(), me);
        assertThat(fcm.count(PHONE)).as("영구 실패 기기는 다른 기기의 재시도에 휩쓸리지 않는다").isEqualTo(1);
        assertThat(fcm.count(LAPTOP)).isEqualTo(3);
        assertThat(deliveries.of(n.id(), devices.idOf(PHONE))).isEqualTo(DeliveryStatus.PERMANENT_FAILURE);
    }

    @Test
    void rechecksSettingDevicesAndExpiryAtConsumeTime() {
        devices.register(me, PHONE, "android");
        var n = create(me);
        notifications.setPushEnabled(me, false);
        assertThat(dispatch.dispatch(n.id(), me)).isEqualTo(PushDispatchService.Outcome.SKIPPED);
        notifications.setPushEnabled(me, true);
        notifications.expire(n.id(), OffsetDateTime.now().minusMinutes(1));
        assertThat(dispatch.dispatch(n.id(), me)).isEqualTo(PushDispatchService.Outcome.SKIPPED);
        var fresh = create(me);
        devices.unregister(me, PHONE);
        assertThat(dispatch.dispatch(fresh.id(), me)).isEqualTo(PushDispatchService.Outcome.SKIPPED);
        fcm.available.set(false);
        devices.register(me, PHONE, "android");
        assertThat(dispatch.dispatch(fresh.id(), me)).isEqualTo(PushDispatchService.Outcome.SKIPPED);
        assertThat(fcm.sent).isEmpty();
        assertThat(dispatch.dispatch(UUID.randomUUID(), me)).as("없는 알림").isEqualTo(PushDispatchService.Outcome.SKIPPED);
    }

    @Test
    void accountSwitchMovesTheBrowserTokenSoTheOldAccountNoLongerReachesIt() {
        devices.register(me, PHONE, "android");
        var before = create(me);
        /* 같은 브라우저에서 친구 계정으로 로그인해 다시 등록했다 */
        devices.register(friend, PHONE, "android");
        assertThat(dispatch.dispatch(before.id(), me)).isEqualTo(PushDispatchService.Outcome.SKIPPED);
        var friends = create(friend);
        assertThat(dispatch.dispatch(friends.id(), friend)).isEqualTo(PushDispatchService.Outcome.COMPLETED);
        assertThat(fcm.sent).containsExactly(PHONE + "|" + friends.id());
        assertThat(devices.unregister(me, PHONE)).as("이전 계정은 옮겨진 토큰을 해제할 수 없다").isFalse();
    }

    @Test
    void eventForAnotherMembersNotificationIsRejected() {
        var n = create(me);
        assertThatThrownBy(() -> dispatch.dispatch(n.id(), friend)).isInstanceOf(IllegalArgumentException.class);
    }
}
