package kr.seulgae.techlab.notification.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import kr.seulgae.techlab.auth.entity.Member;
import kr.seulgae.techlab.auth.service.AuthService;
import kr.seulgae.techlab.common.write.WriteRateLimiter;
import kr.seulgae.techlab.notification.service.impl.NotificationServiceImpl;
import kr.seulgae.techlab.push.config.PushSettings;
import kr.seulgae.techlab.push.controller.PushController;
import kr.seulgae.techlab.push.service.impl.PushDeviceServiceImpl;
import kr.seulgae.techlab.push.support.InMemoryPushStores;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 알림·푸시 API: 로그인 회원 본인 범위로만 동작하는지(남의 알림 404), 비로그인 401, 토큰은 응답에 나오지 않는지,
 * Kafka OFF에서도 알림함·테스트 알림이 동작하는지 HTTP 수준에서 본다. 세션은 "X-Test-Member" 헤더로 흉내 낸다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
class NotificationApiTest {
    static final String TOKEN = "browser-token-0123456789abcdefghij";
    private final InMemoryPushStores.Notifications notifications = new InMemoryPushStores.Notifications();
    private final InMemoryPushStores.Outbox outbox = new InMemoryPushStores.Outbox();
    private final InMemoryPushStores.Devices devices = new InMemoryPushStores.Devices();
    private final UUID me = UUID.randomUUID(), other = UUID.randomUUID();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        AuthService auth = mock(AuthService.class);
        when(auth.current(any())).thenAnswer(call -> {
            String header = ((HttpServletRequest) call.getArgument(0)).getHeader("X-Test-Member");
            return header == null ? Optional.empty() : Optional.of(new Member(UUID.fromString(header), 1L, "연구원"));
        });
        var limiter = new WriteRateLimiter(100, 100);
        var inbox = new NotificationServiceImpl(notifications, outbox, PushSettings.of(false));
        mvc = MockMvcBuilders.standaloneSetup(new NotificationController(inbox, auth, limiter),
            new PushController(new PushDeviceServiceImpl(devices), PushSettings.of(false), new InMemoryPushStores.FakeFcm(), auth, limiter)).build();
    }

    @Test
    void requiresLoginForInboxAndDevices() throws Exception {
        mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/notifications/test")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/push/devices").contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + TOKEN + "\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/push/config")).andExpect(status().isOk()).andExpect(jsonPath("$.kafkaEnabled").value(false)).andExpect(jsonPath("$.web").doesNotExist());
    }

    @Test
    void otherMembersCannotReadOrMarkMyNotifications() throws Exception {
        String body = mvc.perform(post("/api/notifications/test").header("X-Test-Member", me)).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String id = body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        assertThat(outbox.rows).as("Kafka OFF면 Outbox를 만들지 않는다").isEmpty();

        mvc.perform(get("/api/notifications").header("X-Test-Member", other)).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.unreadCount").value(0));
        mvc.perform(post("/api/notifications/" + id + "/read").header("X-Test-Member", other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/notifications/unread-count").header("X-Test-Member", me)).andExpect(jsonPath("$.unreadCount").value(1));
        mvc.perform(post("/api/notifications/" + id + "/read").header("X-Test-Member", me)).andExpect(status().isNoContent());
        mvc.perform(get("/api/notifications").header("X-Test-Member", me)).andExpect(jsonPath("$.items[0].read").value(true))
            .andExpect(jsonPath("$.items[0].link").value("/")).andExpect(jsonPath("$.items[0].memberId").doesNotExist());
    }

    @Test
    void devicesAreRegisteredFromTheBodyAndOnlyTheOwnerCanUnregister() throws Exception {
        String json = "{\"token\":\"" + TOKEN + "\",\"platform\":\"android\"}";
        String response = mvc.perform(post("/api/push/devices").header("X-Test-Member", me).contentType(MediaType.APPLICATION_JSON).content(json))
            .andExpect(status().isNoContent()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(TOKEN);
        mvc.perform(post("/api/push/devices/unregister").header("X-Test-Member", other).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isNoContent());
        assertThat(devices.activeCount(me)).as("남이 해제할 수 없다").isEqualTo(1);
        mvc.perform(post("/api/push/devices").header("X-Test-Member", me).contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"bad token\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(put("/api/notifications/settings").header("X-Test-Member", me).contentType(MediaType.APPLICATION_JSON).content("{\"pushEnabled\":false}"))
            .andExpect(jsonPath("$.pushEnabled").value(false));
        assertThat(notifications.pushEnabled(me)).isFalse();
        mvc.perform(post("/api/push/devices/unregister").header("X-Test-Member", me).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isNoContent());
        mvc.perform(get("/api/push/devices/count").header("X-Test-Member", me)).andExpect(jsonPath("$.activeDevices").value(0));
    }
}
