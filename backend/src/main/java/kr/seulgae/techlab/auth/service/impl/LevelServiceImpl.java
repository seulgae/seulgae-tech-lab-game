package kr.seulgae.techlab.auth.service.impl;

import kr.seulgae.techlab.auth.dto.*;
import kr.seulgae.techlab.auth.entity.*;
import kr.seulgae.techlab.auth.service.*;
import kr.seulgae.techlab.auth.repository.*;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kr.seulgae.techlab.notification.entity.NewNotification;
import kr.seulgae.techlab.notification.entity.Notification;
import kr.seulgae.techlab.notification.service.NotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 회원 등급(1 일반 사용자, 2 운영자, 3 관리자)과 등급 신청.
 * 회원은 개발 연구실 관리자실 앞 작은 컴퓨터에서 운영자·관리자를 신청하고, 관리자는 관리자실에서 승인·반려한다.
 * 처음으로 결과가 확정될 때만 신청자에게 알림을 만든다(결과 확정·알림·Outbox가 한 트랜잭션, 중복 방지 키는 신청 ID).
 *
 * @author seulgae
 * @version 1.1, 등급 결과 알림(길태형)
 * @see "None"
 */
@Service
public class LevelServiceImpl implements LevelService {


    /** 등급 결과 알림의 푸시 유효 시간(지나면 알림함에만 남는다) */
    static final Duration DECISION_PUSH_TTL = Duration.ofHours(24);
    /** 등급 결과 알림을 누르면 여는 화면(관리자 신청 창) */
    static final String LEVEL_LINK = "/?open=level";
    private static final Map<Integer, String> NAMES = Map.of(OPERATOR, "운영자", ADMIN, "관리자");
    private final LevelRequestRepository store;
    private final NotificationService notifications;

    @Autowired
    public LevelServiceImpl(LevelRequestRepository store, NotificationService notifications) { this.store = store; this.notifications = notifications; }

    /** 알림 없이 쓰는 생성자(알림과 무관한 단위 테스트용) */
    public LevelServiceImpl(LevelRequestRepository store) { this(store, null); }

    public int level(UUID member) { return store.level(member); }

    public MyLevelDTO mine(UUID member) { return new MyLevelDTO(store.level(member), store.latest(member).orElse(null)); }

    /** 등급 신청. 지금보다 높은 등급(2~3)만, 사유 1~200자. 이미 검토 중이면 409 */
    @Transactional
    public LevelRequest apply(UUID member, Integer level, String reason) {
        if (level == null || level < OPERATOR || level > ADMIN) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Level must be 2 or 3");
        if (level <= store.level(member)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Already at this level");
        String text = reason == null ? "" : reason.strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > REASON_MAX) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reason must be 1-200 characters");
        return store.create(member, level, text).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Request already pending"));
    }

    public List<LevelRequest> pending() { return store.pending(); }

    /** 관리자가 승인·반려한다. 이미 처리된 신청이면 409 */
    @Transactional
    public LevelRequest decide(UUID admin, UUID requestId, boolean approve) {
        /* PENDING → 결과로 바뀐 경우에만 행이 돌아온다: 이미 처리된 신청(반복 승인 요청)은 409이고 알림도 만들지 않는다 */
        LevelRequest decided = store.decide(requestId, approve, admin).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Request already decided"));
        if (notifications != null) notifications.notify(decisionNotice(decided, approve));
        return decided;
    }

    /**
     * 등급 신청 결과 알림. 중복 방지 키는 신청 ID라 같은 신청으로는 알림이 하나만 생긴다.
     *
     * @param request 결과가 확정된 신청
     * @param approve 승인인지
     * @return 만들 알림
     */
    static NewNotification decisionNotice(LevelRequest request, boolean approve) {
        String name = NAMES.getOrDefault(request.requestedLevel(), "등급 " + request.requestedLevel());
        String title = approve ? "등급 신청이 승인됐어요" : "등급 신청이 반려됐어요";
        String body = approve ? name + " 등급이 됐어요." + (request.requestedLevel() >= ADMIN ? " 이제 관리자실에 들어갈 수 있어요." : "")
            : name + " 신청이 반려됐어요. 관리자실 앞 작은 컴퓨터에서 다시 신청할 수 있어요.";
        return new NewNotification(request.memberId(), Notification.LEVEL_DECISION, title, body, LEVEL_LINK,
            Notification.LEVEL_DECISION + ":" + request.id(), DECISION_PUSH_TTL);
    }
}
