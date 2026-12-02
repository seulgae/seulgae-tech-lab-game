/**
 * 슬개기술연구소 서비스 워커(범위 /). 사용자가 "이 기기에서 알림 받기"를 눌렀을 때 처음 등록된다.
 * - FCM 웹 푸시(data 메시지)를 받아 시스템 알림으로 표시한다. 앱이 열려 있든 닫혀 있든 여기서만 표시해 두 번 뜨지 않는다.
 * - 같은 알림 ID는 같은 tag라 한 칸에만 보인다(서버가 FCM 수락 직후 기록에 실패해 다시 보내도 덮어쓴다).
 * - 알림을 누르면 같은 출처의 앱 안 경로로만 이동한다(외부 주소로 가지 않는다).
 * - 페이지·API 응답을 캐시하지 않는다(fetch 처리 없음).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', event => event.waitUntil(self.clients.claim()))

/* "/"로 시작하는 앱 안 경로만 허용한다("//", "\", 스킴은 외부 주소가 될 수 있어 거부) */
function safeLink(link) {
  if (typeof link !== 'string' || !link.startsWith('/') || link.startsWith('//') || link.includes('\\') || link.includes(':')) return '/'
  return link
}

self.addEventListener('push', event => {
  let payload
  try { payload = event.data ? event.data.json() : {} } catch { return }
  /* FCM 웹 푸시는 { data: {...} } 모양으로 온다 */
  const data = (payload && payload.data) || payload || {}
  if (!data.title) return
  const options = {
    body: data.body || '',
    icon: '/app-icon-192.png',
    badge: '/app-icon-192.png',
    tag: `stlab-${data.notificationId || Date.now()}`,
    timestamp: data.sentAt ? Date.parse(data.sentAt) : Date.now(),
    data: { link: safeLink(data.link), notificationId: data.notificationId },
  }
  event.waitUntil((async () => {
    await self.registration.showNotification(data.title, options)
    /* 열려 있는 화면에 알려 벨 숫자를 바로 새로고침하게 한다 */
    const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
    windows.forEach(client => client.postMessage({ type: 'stlab-push', notificationId: data.notificationId }))
  })())
})

self.addEventListener('notificationclick', event => {
  event.notification.close()
  const link = safeLink(event.notification.data && event.notification.data.link)
  event.waitUntil((async () => {
    const target = new URL(link, self.location.origin).href
    const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
    const same = windows.find(client => new URL(client.url).origin === self.location.origin)
    if (same) {
      await same.focus()
      if ('navigate' in same) await same.navigate(target).catch(() => undefined)
      return
    }
    await self.clients.openWindow(target)
  })())
})
