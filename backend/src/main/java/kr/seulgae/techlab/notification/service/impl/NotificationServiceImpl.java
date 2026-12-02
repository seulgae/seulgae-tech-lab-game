package kr.seulgae.techlab.notification.service.impl;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import kr.seulgae.techlab.notification.dto.NotificationPageDTO;
import kr.seulgae.techlab.notification.dto.NotificationViewDTO;
import kr.seulgae.techlab.notification.entity.NewNotification;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.repository.NotificationRepository;
import kr.seulgae.techlab.notification.service.NotificationService;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.dto.PushRequestedEventDTO;
import kr.seulgae.techlab.push.entity.OutboxEvent;
import kr.seulgae.techlab.push.repository.OutboxRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 알림 구현. 알림 저장과 Outbox 저장을 한 트랜잭션에서 한다(Transactional Outbox):
 * 알림이 커밋되면 푸시 요청도 반드시 남고, 롤백되면 둘 다 남지 않는다.
 * Kafka가 꺼져 있으면 Outbox를 만들지 않는다(알림함만 쓴다).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Service
public class NotificationServiceImpl implements NotificationService {
    /** 테스트 알림의 푸시 유효 시간 */
    static final Duration TEST_TTL = Duration.ofMinutes(10);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final NotificationRepository store;
    private final OutboxRepository outbox;
    private final PushSettings settings;
    private final Clock clock;

    @Autowired
    public NotificationServiceImpl(NotificationRepository store, OutboxRepository outbox, PushSettings settings) {
        this(store, outbox, settings, Clock.systemDefaultZone());
    }

    public NotificationServiceImpl(NotificationRepository store, OutboxRepository outbox, PushSettings settings, Clock clock) {
        this.store = store; this.outbox = outbox; this.settings = settings; this.clock = clock;
    }

    @Override
    @Transactional
    public Optional<Notification> notify(NewNotification request) {
        String title = request.title() == null ? "" : request.title().strip();
        if (title.isEmpty() || title.length() > 100) throw new IllegalArgumentException("title must be 1-100 characters");
        String body = request.body() == null ? "" : request.body().strip();
        if (body.length() > 300) throw new IllegalArgumentException("body must be at most 300 characters");
        OffsetDateTime now = OffsetDateTime.now(clock);
        var candidate = new Notification(UUID.randomUUID(), request.memberId(), request.type(), title, body, safeLink(request.linkPath()),
            request.dedupKey(), now.plus(request.pushTtl()), null, now);
        Optional<Notification> created = store.insertIfAbsent(candidate);
        /* 같은 키의 알림이 이미 있으면 Outbox도 만들지 않는다(반복 승인 요청·재시도에도 푸시는 한 번). */
        if (created.isPresent() && settings.kafkaEnabled()) {
            Notification n = created.get();
            UUID eventId = UUID.randomUUID();
            String payload = JSON.writeValueAsString(new PushRequestedEventDTO(PushRequestedEventDTO.VERSION, eventId,
                PushRequestedEventDTO.EVENT_TYPE, n.id(), n.memberId()));
            outbox.insert(new OutboxEvent(eventId, n.id(), PushRequestedEventDTO.EVENT_TYPE, n.memberId().toString(), payload,
                OutboxEvent.PENDING, 0, now));
        }
        return created;
    }

    @Override
    public NotificationPageDTO page(UUID member) {
        return new NotificationPageDTO(store.recent(member, PAGE_SIZE).stream().map(NotificationViewDTO::of).toList(), store.unreadCount(member));
    }

    @Override
    public int unreadCount(UUID member) { return store.unreadCount(member); }

    @Override
    public void markRead(UUID member, UUID id) {
        if (!store.markRead(member, id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
    }

    @Override
    public int markAllRead(UUID member) { return store.markAllRead(member); }

    @Override
    public boolean pushEnabled(UUID member) { return store.pushEnabled(member); }

    @Override
    public void setPushEnabled(UUID member, boolean enabled) { store.setPushEnabled(member, enabled); }

    @Override
    @Transactional
    public NotificationViewDTO sendTest(UUID member) {
        var created = notify(new NewNotification(member, Notification.TEST, "테스트 알림",
            "이 기기에서 연구소 알림을 받을 수 있어요.", "/", "TEST:" + UUID.randomUUID(), TEST_TTL));
        return NotificationViewDTO.of(created.orElseThrow());
    }

    /**
     * 알림 링크는 같은 출처의 경로만 허용한다(외부 주소로 나가는 알림을 만들지 않는다).
     *
     * @param link 경로
     * @return 안전한 경로(아니면 "/")
     */
    static String safeLink(String link) {
        if (link == null || !link.startsWith("/") || link.startsWith("//") || link.contains("\\") || link.length() > 200) return "/";
        return link;
    }
}
