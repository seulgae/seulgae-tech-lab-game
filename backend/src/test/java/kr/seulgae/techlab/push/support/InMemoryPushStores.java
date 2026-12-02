package kr.seulgae.techlab.push.support;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.repository.NotificationRepository;
import kr.seulgae.techlab.push.entity.DeliveryStatus;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.entity.PushDevice;
import kr.seulgae.techlab.push.fcm.PushMessage;
import kr.seulgae.techlab.push.fcm.PushSendResult;
import kr.seulgae.techlab.push.fcm.PushSender;
import kr.seulgae.techlab.push.repository.OutboxRepository;
import kr.seulgae.techlab.push.repository.PushDeliveryRepository;
import kr.seulgae.techlab.push.repository.PushDeviceRepository;

/**
 * DB 없는 테스트용 알림·Outbox·기기·발송 결과 저장소와 가짜 FCM 발송기. 유일 제약은 JDBC 구현과 같은 규칙으로 흉내 낸다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
public final class InMemoryPushStores {
    private InMemoryPushStores() {}

    /**
     * 알림·설정(회원·중복 방지 키 유일).
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public static final class Notifications implements NotificationRepository {
        public final Map<UUID, Notification> rows = new LinkedHashMap<>();
        private final Map<UUID, Boolean> push = new HashMap<>();

        @Override public synchronized Optional<Notification> insertIfAbsent(Notification n) {
            if (rows.values().stream().anyMatch(r -> r.memberId().equals(n.memberId()) && r.dedupKey().equals(n.dedupKey()))) return Optional.empty();
            rows.put(n.id(), n);
            return Optional.of(n);
        }
        @Override public synchronized Optional<Notification> find(UUID id) { return Optional.ofNullable(rows.get(id)); }
        @Override public synchronized List<Notification> recent(UUID member, int limit) {
            return rows.values().stream().filter(n -> n.memberId().equals(member)).sorted(Comparator.comparing(Notification::createdAt).reversed()).limit(limit).toList();
        }
        @Override public synchronized int unreadCount(UUID member) { return (int) rows.values().stream().filter(n -> n.memberId().equals(member) && n.readAt() == null).count(); }
        @Override public synchronized boolean markRead(UUID member, UUID id) {
            var n = rows.get(id);
            if (n == null || !n.memberId().equals(member)) return false;
            if (n.readAt() == null) rows.put(id, withRead(n));
            return true;
        }
        @Override public synchronized int markAllRead(UUID member) {
            int count = 0;
            for (var n : List.copyOf(rows.values())) if (n.memberId().equals(member) && n.readAt() == null) { rows.put(n.id(), withRead(n)); count++; }
            return count;
        }
        @Override public synchronized boolean pushEnabled(UUID member) { return push.getOrDefault(member, true); }
        @Override public synchronized void setPushEnabled(UUID member, boolean enabled) { push.put(member, enabled); }

        /**
         * 테스트용: 알림 만든 시각·유효기간을 옮긴다.
         *
         * @param id 알림 ID
         * @param expires 새 유효기간
         */
        public synchronized void expire(UUID id, OffsetDateTime expires) {
            var n = rows.get(id);
            rows.put(id, new Notification(n.id(), n.memberId(), n.type(), n.title(), n.body(), n.linkPath(), n.dedupKey(), expires, n.readAt(), n.createdAt()));
        }

        private static Notification withRead(Notification n) {
            return new Notification(n.id(), n.memberId(), n.type(), n.title(), n.body(), n.linkPath(), n.dedupKey(), n.pushExpiresAt(), OffsetDateTime.now(), n.createdAt());
        }
    }

    /**
     * Outbox.
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public static final class Outbox implements OutboxRepository {
        public final Map<UUID, OutboxEvent> rows = new LinkedHashMap<>();
        public final Map<UUID, String> errors = new HashMap<>();

        @Override public synchronized void insert(OutboxEvent e) { rows.put(e.id(), e); }
        @Override public synchronized List<OutboxEvent> due(OffsetDateTime now, int limit) {
            return rows.values().stream().filter(e -> OutboxEvent.PENDING.equals(e.status()) && !e.nextRetryAt().isAfter(now)).limit(limit).toList();
        }
        @Override public synchronized void markPublished(UUID id, OffsetDateTime now) { change(id, OutboxEvent.PUBLISHED, rows.get(id).retryCount(), rows.get(id).nextRetryAt()); }
        @Override public synchronized void markFailed(UUID id, String error, int retryCount, OffsetDateTime nextRetryAt, boolean failed) {
            change(id, failed ? OutboxEvent.FAILED : OutboxEvent.PENDING, retryCount, nextRetryAt);
            errors.put(id, error);
        }
        @Override public synchronized int deletePublishedBefore(OffsetDateTime cutoff) { return 0; }

        /** @param status 상태 @return 그 상태의 이벤트 */
        public synchronized List<OutboxEvent> withStatus(String status) { return rows.values().stream().filter(e -> e.status().equals(status)).toList(); }

        private void change(UUID id, String status, int retries, OffsetDateTime next) {
            var e = rows.get(id);
            rows.put(id, new OutboxEvent(e.id(), e.aggregateId(), e.eventType(), e.messageKey(), e.payload(), status, retries, next));
        }
    }

    /**
     * 기기(토큰 유일: 다른 회원이 등록하면 옮겨진다).
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public static final class Devices implements PushDeviceRepository {
        private record Row(UUID id, UUID member, String token, String platform, boolean enabled) {}
        private final Map<String, Row> byToken = new LinkedHashMap<>();

        @Override public synchronized void register(UUID member, String token, String platform) {
            var old = byToken.get(token);
            byToken.put(token, new Row(old == null ? UUID.randomUUID() : old.id(), member, token, platform, true));
        }
        @Override public synchronized boolean unregister(UUID member, String token) {
            var row = byToken.get(token);
            if (row == null || !row.member().equals(member) || !row.enabled()) return false;
            byToken.put(token, new Row(row.id(), row.member(), token, row.platform(), false));
            return true;
        }
        @Override public synchronized List<PushDevice> active(UUID member) {
            return byToken.values().stream().filter(r -> r.enabled() && r.member().equals(member)).map(r -> new PushDevice(r.id(), r.member(), r.token(), r.platform())).toList();
        }
        @Override public synchronized int activeCount(UUID member) { return active(member).size(); }
        @Override public synchronized void disable(UUID deviceId) {
            byToken.replaceAll((token, r) -> r.id().equals(deviceId) ? new Row(r.id(), r.member(), token, r.platform(), false) : r);
        }

        /** @param token 토큰 @return 기기 ID */
        public synchronized UUID idOf(String token) { return byToken.get(token).id(); }
    }

    /**
     * 기기별 발송 결과((알림, 기기) 한 행, SENT는 덮지 않는다).
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public static final class Deliveries implements PushDeliveryRepository {
        public final Map<String, DeliveryStatus> rows = new LinkedHashMap<>();
        public final Map<String, Integer> attempts = new HashMap<>();

        @Override public synchronized Map<UUID, DeliveryStatus> statuses(UUID notificationId) {
            Map<UUID, DeliveryStatus> result = new HashMap<>();
            rows.forEach((key, status) -> { if (key.startsWith(notificationId + "/")) result.put(UUID.fromString(key.substring(key.indexOf('/') + 1)), status); });
            return result;
        }
        @Override public synchronized void record(UUID notificationId, UUID deviceId, DeliveryStatus status, String errorCode) {
            String key = notificationId + "/" + deviceId;
            if (rows.get(key) == DeliveryStatus.SENT) return;
            rows.put(key, status);
            attempts.merge(key, 1, Integer::sum);
        }

        /** @param n 알림 @param d 기기 @return 결과 */
        public synchronized DeliveryStatus of(UUID n, UUID d) { return rows.get(n + "/" + d); }
    }

    /**
     * 가짜 FCM: 토큰별로 정해 둔 결과를 돌려주고 보낸 기록을 남긴다(정하지 않은 토큰은 성공).
     *
     * @author 길태형
     * @version 1.0, 알림함과 웹 푸시
     * @see None
     */
    public static final class FakeFcm implements PushSender {
        public final List<String> sent = new ArrayList<>();
        public final Map<String, PushSendResult.Outcome> outcomes = new HashMap<>();
        public final AtomicReference<Boolean> available = new AtomicReference<>(true);

        @Override public boolean available() { return available.get(); }
        @Override public synchronized PushSendResult send(String token, PushMessage message) {
            sent.add(token + "|" + message.notificationId());
            var outcome = outcomes.getOrDefault(token, PushSendResult.Outcome.SENT);
            return outcome == PushSendResult.Outcome.SENT ? PushSendResult.sent() : PushSendResult.failed(outcome, "FAKE_" + outcome);
        }

        /** @param token 토큰 @return 이 토큰으로 보낸 횟수 */
        public synchronized long count(String token) { return sent.stream().filter(s -> s.startsWith(token + "|")).count(); }
    }
}
