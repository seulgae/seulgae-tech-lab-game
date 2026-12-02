package kr.seulgae.techlab.push.service.impl;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import kr.seulgae.techlab.push.repository.PushDeviceRepository;
import kr.seulgae.techlab.push.service.PushDeviceService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 웹 푸시 기기 등록·해제 구현. 토큰은 형식만 확인하고 응답·로그에 다시 내보내지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
@Service
public class PushDeviceServiceImpl implements PushDeviceService {
    /** FCM 등록 토큰에 쓰이는 글자 */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_:\\-]{20," + TOKEN_MAX + "}");
    private static final Set<String> PLATFORMS = Set.of("android", "ios", "desktop", "web");
    private final PushDeviceRepository devices;

    public PushDeviceServiceImpl(PushDeviceRepository devices) { this.devices = devices; }

    @Override
    public void register(UUID member, String token, String platform) {
        devices.register(member, valid(token), platform != null && PLATFORMS.contains(platform) ? platform : "web");
    }

    @Override
    public void unregister(UUID member, String token) { devices.unregister(member, valid(token)); }

    @Override
    public int activeCount(UUID member) { return devices.activeCount(member); }

    private static String valid(String token) {
        if (token == null || !TOKEN.matcher(token).matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid push token");
        return token;
    }
}
