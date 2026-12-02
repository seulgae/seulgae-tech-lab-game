/**
 * 알림함·웹 푸시 API. 서버가 원본이며 모두 로그인 회원 본인 범위로만 동작한다.
 * 푸시 토큰은 요청 본문으로만 보낸다(URL에 넣지 않는다).
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
export type NotificationItem = { id: string; type: string; title: string; body: string; link: string; read: boolean; createdAt: string }
export type NotificationPage = { items: NotificationItem[]; unreadCount: number }
export type FirebaseWebConfig = { apiKey: string; projectId: string; messagingSenderId: string; appId: string; vapidKey: string }
export type PushConfig = { kafkaEnabled: boolean; fcmAvailable: boolean; web: FirebaseWebConfig | null }

/**
 * 상태 코드가 담긴 요청 실패.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
export class NotificationError extends Error {
  readonly status: number
  constructor(status: number, message: string) { super(message); this.status = status }
}

const MESSAGES: Record<number, string> = {
  401: '로그인한 연구원만 알림함을 쓸 수 있어요.',
  404: '이미 없거나 내 알림이 아니에요.',
  429: '잠시 뒤에 다시 눌러 주세요.',
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(path, { ...init, headers: { Accept: 'application/json', ...(init.body ? { 'Content-Type': 'application/json' } : {}) } })
  if (!response.ok) throw new NotificationError(response.status, MESSAGES[response.status] ?? '요청에 실패했어요.')
  return (response.status === 204 ? undefined : await response.json()) as T
}
const post = (body?: unknown): RequestInit => ({ method: 'POST', ...(body === undefined ? {} : { body: JSON.stringify(body) }) })

export const fetchNotifications = () => request<NotificationPage>('/api/notifications')
export const fetchUnreadCount = () => request<{ unreadCount: number }>('/api/notifications/unread-count').then(body => body.unreadCount)
export const markNotificationRead = (id: string) => request<void>(`/api/notifications/${encodeURIComponent(id)}/read`, post())
export const markAllNotificationsRead = () => request<{ updated: number }>('/api/notifications/read-all', post())
export const fetchNotificationSettings = () => request<{ pushEnabled: boolean }>('/api/notifications/settings')
export const saveNotificationSettings = (pushEnabled: boolean) =>
  request<{ pushEnabled: boolean }>('/api/notifications/settings', { method: 'PUT', body: JSON.stringify({ pushEnabled }) })
export const sendTestNotification = () => request<NotificationItem>('/api/notifications/test', post())
export const fetchPushConfig = () => request<PushConfig>('/api/push/config')
export const registerPushDevice = (token: string, platform: string) => request<void>('/api/push/devices', post({ token, platform }))
export const unregisterPushDevice = (token: string) => request<void>('/api/push/devices/unregister', post({ token }))
