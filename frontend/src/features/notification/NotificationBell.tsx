import { useEffect, useRef, useState } from 'react'
import { fetchNotificationSettings, fetchPushConfig, saveNotificationSettings, sendTestNotification } from './notificationApi'
import type { PushConfig } from './notificationApi'
import { notificationStore, useNotifications } from './notificationStore'
import { openNotificationLink } from './notificationLinks'
import { disablePushOnThisDevice, enablePushOnThisDevice, hasStoredToken, listenForPushMessages, permissionState, refreshPushToken } from './pushClient'
import { playSfx } from '../../audio/AudioManager'
import '../../components/panel.css'
import './notification.css'

/**
 * 헤더의 알림 벨: 안 읽은 수를 보여 주고, 누르면 알림함 창(목록·읽음·이 기기에서 알림 받기·테스트 알림)을 연다.
 * 로그인한 회원에게만 보인다. 웹 푸시 권한이 거부됐거나 지원하지 않아도 앱 안 알림함은 그대로 쓴다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 * @returns 벨 버튼과 알림함 창
 */
export default function NotificationBell() {
  const inbox = useNotifications()
  const [open, setOpen] = useState(false)

  useEffect(() => {
    notificationStore.start()
    void refreshPushToken()
    const stop = listenForPushMessages(() => { void notificationStore.refresh() })
    return () => { stop(); notificationStore.stop() }
  }, [])

  const label = inbox.unreadCount > 0 ? `알림 ${inbox.unreadCount}개 안 읽음` : '알림'
  return (
    <>
      <button type="button" className="notification-bell" aria-label={label} title={label} aria-haspopup="dialog" onClick={() => setOpen(true)}>
        <span aria-hidden="true">🔔</span>
        {inbox.unreadCount > 0 && <span className="notification-badge" aria-hidden="true">{inbox.unreadCount > 99 ? '99+' : inbox.unreadCount}</span>}
      </button>
      {open && <NotificationPanel onClose={() => setOpen(false)} />}
    </>
  )
}

/** 이 기기 푸시 상태 문구 */
const DEVICE_TEXT: Record<string, string> = {
  registered: '이 기기에서 알림을 받아요.',
  denied: '브라우저에서 알림 권한이 거부돼 있어요. 브라우저 사이트 설정에서 알림을 허용하면 다시 등록할 수 있어요. 앱 안 알림함은 그대로 쓸 수 있어요.',
  unsupported: '이 브라우저는 웹 푸시를 지원하지 않아요(시크릿 창·일부 iOS 브라우저 등). 앱 안 알림함은 그대로 쓸 수 있어요.',
  unavailable: '서버에서 웹 푸시가 아직 꺼져 있어요. 앱 안 알림함은 그대로 쓸 수 있어요.',
}

/**
 * 알림함 창.
 *
 * @param props 닫기 콜백
 * @returns 모달
 */
function NotificationPanel({ onClose }: { onClose: () => void }) {
  const dialogRef = useRef<HTMLDialogElement>(null)
  const inbox = useNotifications()
  const [config, setConfig] = useState<PushConfig | null>(null)
  const [pushEnabled, setPushEnabled] = useState<boolean | null>(null)
  const [registered, setRegistered] = useState(hasStoredToken() && permissionState() === 'granted')
  const [message, setMessage] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    const dialog = dialogRef.current
    dialog?.showModal()
    void notificationStore.refresh()
    fetchPushConfig().then(setConfig).catch(() => setConfig(null))
    fetchNotificationSettings().then(value => setPushEnabled(value.pushEnabled)).catch(() => setPushEnabled(null))
    return () => dialog?.close()
  }, [])

  const run = async (action: () => Promise<string | null>) => {
    if (busy) return
    setBusy(true); setMessage(null)
    try { setMessage(await action()) }
    catch (cause) { setMessage(cause instanceof Error ? cause.message : '요청에 실패했어요.'); playSfx('error', { volume: 0.4 }) }
    finally { setBusy(false) }
  }

  const enable = () => run(async () => {
    const result = await enablePushOnThisDevice()
    setRegistered(result === 'registered')
    if (result === 'registered') playSfx('success', { volume: 0.5 })
    return DEVICE_TEXT[result] ?? null
  })
  const disable = () => run(async () => { await disablePushOnThisDevice(); setRegistered(false); return '이 기기에서 알림을 받지 않아요.' })
  const toggleSetting = () => run(async () => {
    const next = !(pushEnabled ?? true)
    setPushEnabled((await saveNotificationSettings(next)).pushEnabled)
    return next ? '웹 푸시를 받아요(등록한 기기로).' : '웹 푸시를 끄고 알림함에만 쌓아요.'
  })
  const test = () => run(async () => {
    await sendTestNotification()
    await notificationStore.refresh()
    playSfx('notify', { volume: 0.5 })
    return registered && config?.kafkaEnabled && config.fcmAvailable && pushEnabled !== false
      ? '테스트 알림을 만들었어요. 몇 초 안에 이 계정의 등록 기기로 푸시가 가요.'
      : '테스트 알림을 알림함에 넣었어요. (웹 푸시는 기기 등록·서버 설정이 모두 켜져 있을 때만 가요)'
  })
  const choose = (id: string, link: string) => {
    void notificationStore.markRead(id)
    onClose()
    openNotificationLink(link)
  }

  const permission = permissionState()
  const pushReady = !!config?.web
  return (
    <dialog ref={dialogRef} className="research-panel notification-panel" aria-labelledby="notification-title" onCancel={event => { event.preventDefault(); onClose() }}>
      <header className="research-panel-header">
        <div>
          <p className="research-eyebrow">INBOX · 연구소 알림</p>
          <h2 id="notification-title">알림함</h2>
        </div>
        <button type="button" className="research-close" onClick={onClose} autoFocus>닫기</button>
      </header>
      <div className="notification-actions">
        <button type="button" onClick={() => void notificationStore.markAllRead()} disabled={inbox.unreadCount === 0}>모두 읽음</button>
        <button type="button" onClick={() => void test()} disabled={busy}>테스트 알림 보내기</button>
      </div>
      {message && <p className="notification-message" role="status">{message}</p>}
      {inbox.error && <p className="notification-message" role="alert">{inbox.error}</p>}
      <ul className="notification-list" aria-label="알림 목록">
        {inbox.loaded && inbox.items.length === 0 && <li className="notification-empty">아직 알림이 없어요.</li>}
        {inbox.items.map(item => (
          <li key={item.id} className={item.read ? 'is-read' : 'is-unread'}>
            <button type="button" onClick={() => choose(item.id, item.link)}>
              <strong>{!item.read && <span className="notification-dot" aria-label="안 읽음" />}{item.title}</strong>
              {item.body && <span>{item.body}</span>}
              <time dateTime={item.createdAt}>{new Date(item.createdAt).toLocaleString('ko-KR', { dateStyle: 'short', timeStyle: 'short' })}</time>
            </button>
          </li>
        ))}
      </ul>
      <section className="notification-device" aria-label="이 기기 알림">
        <h3>이 기기에서 알림 받기</h3>
        <p>{registered ? DEVICE_TEXT.registered : !config ? '푸시 설정을 확인하는 중…' : !pushReady ? DEVICE_TEXT.unavailable
          : permission === 'denied' ? DEVICE_TEXT.denied : permission === 'unsupported' ? DEVICE_TEXT.unsupported
          : '버튼을 누르면 브라우저가 알림 권한을 물어봐요. 허용하면 앱을 닫아도 이 기기로 알림이 와요.'}</p>
        <div className="notification-actions">
          {registered
            ? <button type="button" onClick={() => void disable()} disabled={busy}>이 기기 해제</button>
            : <button type="button" onClick={() => void enable()} disabled={busy || !pushReady || permission === 'denied' || permission === 'unsupported'}>이 기기에서 알림 받기</button>}
          {pushEnabled !== null && <button type="button" onClick={() => void toggleSetting()} disabled={busy} aria-pressed={pushEnabled}>
            웹 푸시 {pushEnabled ? '켜짐' : '꺼짐'}</button>}
        </div>
      </section>
      <p className="research-footer">알림을 누르면 관련 화면이 열려요. ESC로 닫아요.</p>
    </dialog>
  )
}
