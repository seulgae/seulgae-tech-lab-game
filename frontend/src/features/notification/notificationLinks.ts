/**
 * 알림 링크: 알림을 눌렀을 때 같은 출처의 실제 화면으로만 간다.
 * 등급 결과 알림(/?open=level)은 관리자 신청 창을 연다. 앱 안에서는 새로고침 없이 열고(장면에 요청),
 * 푸시를 눌러 새 탭으로 들어오면 주소의 open=level을 읽어 게임이 준비된 뒤 연다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
export type NotificationPanel = 'admin-apply'

/** 등급 결과 알림 링크(서버 LevelServiceImpl.LEVEL_LINK와 같다) */
export const LEVEL_LINK = '/?open=level'
/** 장면에 "알림이 부탁한 창을 열어 달라"고 알리는 window 이벤트 */
export const OPEN_NOTIFICATION_PANEL_EVENT = 'lab:open-notification-panel'
const PANELS: Record<string, NotificationPanel> = { level: 'admin-apply' }

let pending: NotificationPanel | null = null

/**
 * 같은 출처의 앱 안 경로만 남긴다("//", "\", 스킴이 있으면 "/").
 *
 * @param link 링크
 * @returns 안전한 경로
 */
export function safeLink(link: unknown): string {
  if (typeof link !== 'string' || !link.startsWith('/') || link.startsWith('//') || link.includes('\\') || link.includes(':')) return '/'
  return link
}

/**
 * 링크가 여는 창(없으면 null).
 *
 * @param link 경로
 * @returns 창 종류
 */
export function panelOf(link: string): NotificationPanel | null {
  const url = new URL(safeLink(link), 'http://lab.local')
  if (url.pathname !== '/') return null
  return PANELS[url.searchParams.get('open') ?? ''] ?? null
}

/**
 * 창을 열어 달라고 요청한다. 장면이 바쁘면(방 이동 중 등) 기다렸다가 연다.
 *
 * @param panel 창 종류
 */
export function requestPanel(panel: NotificationPanel) {
  pending = panel
  globalThis.dispatchEvent?.(new CustomEvent(OPEN_NOTIFICATION_PANEL_EVENT))
}

/** @returns 기다리는 창(꺼내면 비운다) */
export function takePendingPanel(): NotificationPanel | null {
  const panel = pending
  pending = null
  return panel
}

/** @returns 기다리는 창이 있는지 */
export const hasPendingPanel = () => pending !== null

/**
 * 알림함에서 알림을 눌렀을 때: 창을 여는 링크면 새로고침 없이 열고, 그 밖의 같은 출처 경로는 이동한다.
 *
 * @param link 알림 링크
 * @param navigate 이동 함수(테스트용)
 */
export function openNotificationLink(link: string, navigate: (path: string) => void = path => window.location.assign(path)) {
  const panel = panelOf(link)
  if (panel) { requestPanel(panel); return }
  const path = safeLink(link)
  if (path !== '/') navigate(path)
}

/**
 * 첫 화면 진입 때 주소에 open=…이 있으면 그 창을 요청하고 주소에서 지운다(새로고침해도 다시 열리지 않게).
 *
 * @param location 현재 주소
 * @param replace 주소 바꾸기(테스트용)
 * @returns 요청한 창
 */
export function consumeOpenParam(location: Pick<Location, 'pathname' | 'search' | 'hash'> = window.location,
  replace: (url: string) => void = url => window.history.replaceState(null, '', url)): NotificationPanel | null {
  const params = new URLSearchParams(location.search)
  const panel = PANELS[params.get('open') ?? ''] ?? null
  if (!params.has('open')) return null
  params.delete('open')
  const query = params.toString()
  replace(location.pathname + (query ? `?${query}` : '') + location.hash)
  if (panel) requestPanel(panel)
  return panel
}
