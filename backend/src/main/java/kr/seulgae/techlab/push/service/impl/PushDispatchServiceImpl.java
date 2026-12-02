package kr.seulgae.techlab.push.service.impl;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.repository.NotificationRepository;
import kr.seulgae.techlab.push.entity.DeliveryStatus;
import kr.seulgae.techlab.push.entity.PushDevice;
import kr.seulgae.techlab.push.fcm.PushMessage;
import kr.seulgae.techlab.push.fcm.PushSendResult;
import kr.seulgae.techlab.push.fcm.PushSender;
import kr.seulgae.techlab.push.repository.PushDeliveryRepository;
import kr.seulgae.techlab.push.repository.PushDeviceRepository;
import kr.seulgae.techlab.push.service.PushDispatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 기기별 발송 구현.
 * <ul>
 *   <li>처리할 때마다 지금의 수신 설정·활성 기기·푸시 유효기간을 다시 본다(이벤트가 늦게 와도 현재 상태 기준).</li>
 *   <li>기기마다 결과를 바로 기록한다(트랜잭션으로 묶지 않음): 중간에 멈춰도 이미 보낸 기기의 기록은 남는다.</li>
 *   <li>SENT·INVALID_TOKEN·PERMANENT_FAILURE 기기는 Kafka 재전달·재시도에서 건너뛰고, RETRYABLE_FAILURE 기기만 다시 보낸다.</li>
 *   <li>FCM이 받은 직후 DB 기록이 실패하면 같은 기기로 한 번 더 갈 수 있다(정확히 한 번은 보장하지 않는다).
 *       그래서 서비스 워커는 알림 ID를 tag로 써서 같은 알림을 한 칸에만 표시한다.</li>
 * </ul>
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Service
public class PushDispatchServiceImpl implements PushDispatchService {
    private static final Logger LOG = LoggerFactory.getLogger(PushDispatchServiceImpl.class);
    private final NotificationRepository notifications;
    private final PushDeviceRepository devices;
    private final PushDeliveryRepository deliveries;
    private final PushSender sender;
    private final Clock clock;

    @Autowired
    public PushDispatchServiceImpl(NotificationRepository notifications, PushDeviceRepository devices, PushDeliveryRepository deliveries, PushSender sender) {
        this(notifications, devices, deliveries, sender, Clock.systemDefaultZone());
    }

    public PushDispatchServiceImpl(NotificationRepository notifications, PushDeviceRepository devices, PushDeliveryRepository deliveries,
                                   PushSender sender, Clock clock) {
        this.notifications = notifications; this.devices = devices; this.deliveries = deliveries; this.sender = sender; this.clock = clock;
    }

    @Override
    public Outcome dispatch(UUID notificationId, UUID memberId) {
        Notification n = notifications.find(notificationId).orElse(null);
        if (n == null) return Outcome.SKIPPED;
        if (!n.memberId().equals(memberId)) throw new IllegalArgumentException("Event member does not own notification " + notificationId);
        if (OffsetDateTime.now(clock).isAfter(n.pushExpiresAt())) {
            LOG.info("Notification {} push expired; kept in the in-app inbox only", notificationId);
            return Outcome.SKIPPED;
        }
        if (!notifications.pushEnabled(n.memberId()) || !sender.available()) return Outcome.SKIPPED;
        var targets = devices.active(n.memberId());
        if (targets.isEmpty()) return Outcome.SKIPPED;
        Map<UUID, DeliveryStatus> done = deliveries.statuses(n.id());
        PushMessage message = new PushMessage(n.id(), n.title(), n.body(), n.linkPath(), n.createdAt());
        boolean retry = false;
        for (PushDevice device : targets) {
            DeliveryStatus previous = done.get(device.id());
            if (previous != null && previous.settled()) continue;
            PushSendResult result = sendSafely(device.token(), message);
            switch (result.outcome()) {
                case SENT -> deliveries.record(n.id(), device.id(), DeliveryStatus.SENT, null);
                case INVALID_TOKEN -> {
                    deliveries.record(n.id(), device.id(), DeliveryStatus.INVALID_TOKEN, result.errorCode());
                    devices.disable(device.id());
                }
                case PERMANENT -> deliveries.record(n.id(), device.id(), DeliveryStatus.PERMANENT_FAILURE, result.errorCode());
                case RETRYABLE -> {
                    deliveries.record(n.id(), device.id(), DeliveryStatus.RETRYABLE_FAILURE, result.errorCode());
                    retry = true;
                }
            }
        }
        return retry ? Outcome.RETRY : Outcome.COMPLETED;
    }

    /* 발송기가 예상하지 못한 예외를 던져도 일시 실패로 보고 다음 기기를 계속 처리한다 */
    private PushSendResult sendSafely(String token, PushMessage message) {
        try { return sender.send(token, message); }
        catch (RuntimeException e) { return PushSendResult.failed(PushSendResult.Outcome.RETRYABLE, e.getClass().getSimpleName()); }
    }
}
