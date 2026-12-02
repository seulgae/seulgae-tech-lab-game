import { fetchPushConfig, registerPushDevice, unregisterPushDevice } from './notificationApi.ts'
import type { FirebaseWebConfig } from './notificationApi.ts'

/**
 * 이 기기의 웹 푸시 등록·해제(Firebase Web Messaging).
 * - Firebase 웹 설정과 VAPID 공개키는 서버(/api/push/config)에서 받는다(개발·운영이 서로 다른 Firebase 프로젝트).
 * - 알림 권한은 사용자가 "이 기기에서 알림 받기"를 눌렀을 때만 요청한다. 거부됐으면 다시 묻지 않는다.
 * - 서비스 워커(/sw.js)는 이때 처음 등록한다. Firebase SDK는 필요할 때만 불러온다(첫 화면 용량을 늘리지 않게).
 * - 받은 토큰은 서버에 등록하고 이 기기에도 기억해 로그아웃·해제 때 지운다. 토큰은 화면·로그에 쓰지 않는다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
export type PushPermission = 'granted' | 'denied' | 'default' | 'unsupported'
export type EnableResult = 'registered' | 'denied' | 'unsupported' | 'unavailable'

const TOKEN_KEY = 'stlab.pushToken'
const SW_URL = '/sw.js'
/** 서비스 워커가 화면에 보내는 "푸시 받음" 메시지 종류 */
export const PUSH_MESSAGE_TYPE = 'stlab-push'

let configPromise: Promise<FirebaseWebConfig | null> | null = null
let messagingPromise: Promise<import('firebase/messaging').Messaging> | null = null

const storage = {
  get: () => { try { return localStorage.getItem(TOKEN_KEY) } catch { return null } },
  set: (token: string) => { try { localStorage.setItem(TOKEN_KEY, token) } catch { /* 저장소를 못 쓰면 다음에 다시 등록 */ } },
  clear: () => { try { localStorage.removeItem(TOKEN_KEY) } catch { /* 무시 */ } },
}

/** @returns 서버의 Firebase 웹 설정(없으면 null, 한 번만 받는다) */
export function webConfig(): Promise<FirebaseWebConfig | null> {
  configPromise ??= fetchPushConfig().then(config => config.web, () => { configPromise = null; return null })
  return configPromise
}

/** @returns 이 브라우저의 알림 권한 */
export function permissionState(): PushPermission {
  return typeof window !== 'undefined' && 'Notification' in window ? Notification.permission : 'unsupported'
}

/** @returns 이 기기에 등록해 둔 토큰이 있는지 */
export const hasStoredToken = () => storage.get() !== null

/** @returns 이 브라우저에서 웹 푸시를 쓸 수 있는지(서비스 워커·Push API·Firebase 지원과 서버 설정) */
export async function pushSupported(): Promise<boolean> {
  if (typeof navigator === 'undefined' || !('serviceWorker' in navigator) || !('Notification' in window) || !('PushManager' in window)) return false
  if (!(await webConfig())) return false
  try { return await (await import('firebase/messaging')).isSupported() } catch { return false }
}

async function messaging() {
  messagingPromise ??= (async () => {
    const config = await webConfig()
    if (!config) throw new Error('push config missing')
    const [{ initializeApp, getApps }, { getMessaging }] = await Promise.all([import('firebase/app'), import('firebase/messaging')])
    const app = getApps().find(existing => existing.name === 'stlab') ?? initializeApp({
      apiKey: config.apiKey, projectId: config.projectId, messagingSenderId: config.messagingSenderId, appId: config.appId }, 'stlab')
    return getMessaging(app)
  })()
  return messagingPromise
}

async function currentToken() {
  const registration = await navigator.serviceWorker.register(SW_URL, { scope: '/' })
  const config = await webConfig()
  const { getToken } = await import('firebase/messaging')
  return getToken(await messaging(), { vapidKey: config?.vapidKey, serviceWorkerRegistration: registration })
}

/** @returns 이 기기 종류(서버 tb_lab_push_device.platform) */
export function platformName(userAgent = typeof navigator === 'undefined' ? '' : navigator.userAgent) {
  if (/Android/i.test(userAgent)) return 'android'
  if (/iPhone|iPad/i.test(userAgent)) return 'ios'
  return 'desktop'
}

/**
 * "이 기기에서 알림 받기"를 눌렀을 때: 권한을 요청하고 이 기기를 지금 로그인한 계정으로 등록한다.
 *
 * @returns 결과(거부·미지원이어도 앱 안 알림함은 그대로 쓴다)
 */
export async function enablePushOnThisDevice(): Promise<EnableResult> {
  if (!(await webConfig())) return 'unavailable'
  if (!(await pushSupported())) return 'unsupported'
  if (Notification.permission === 'denied') return 'denied'
  if (Notification.permission !== 'granted' && (await Notification.requestPermission()) !== 'granted') return 'denied'
  const token = await currentToken()
  if (!token) return 'unsupported'
  await registerPushDevice(token, platformName())
  storage.set(token)
  return 'registered'
}

/** 이 기기를 해제한다(알림 끄기·로그아웃). 서버 해제가 실패해도 이 기기의 기록과 FCM 토큰은 지운다. */
export async function disablePushOnThisDevice() {
  const token = storage.get()
  storage.clear()
  if (!token) return
  try { await unregisterPushDevice(token) } catch { /* 이미 해제됐거나 다른 계정으로 옮겨진 기기 */ }
  try {
    if (await pushSupported()) await (await import('firebase/messaging')).deleteToken(await messaging())
  } catch { /* 토큰 삭제 실패는 무시(서버에서는 이미 해제됨) */ }
}

/**
 * 로그인했을 때: 이 기기를 등록했던 적이 있고 권한이 있으면 토큰을 다시 받아 지금 계정으로 다시 등록한다.
 * 세션이 끝난 뒤 다른 계정이 같은 브라우저로 로그인하면 이렇게 토큰이 새 계정으로 옮겨져, 이전 계정 알림이 더는 오지 않는다.
 */
export async function refreshPushToken() {
  if (!storage.get() || permissionState() !== 'granted' || !(await pushSupported())) return
  try {
    const token = await currentToken()
    if (!token) return
    await registerPushDevice(token, platformName())
    storage.set(token)
  } catch { /* 네트워크 오류 등은 다음 로그인 때 다시 */ }
}

/**
 * 서비스 워커가 "푸시를 받았다"고 알리면 부른다(벨 숫자 새로고침).
 *
 * @param onPush 콜백
 * @returns 해제 함수
 */
export function listenForPushMessages(onPush: () => void) {
  if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return () => {}
  const handler = (event: MessageEvent) => { if (event.data?.type === PUSH_MESSAGE_TYPE) onPush() }
  navigator.serviceWorker.addEventListener('message', handler)
  return () => navigator.serviceWorker.removeEventListener('message', handler)
}
