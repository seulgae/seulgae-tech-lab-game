import { useSyncExternalStore } from 'react'
import { fetchNotifications, fetchUnreadCount, markAllNotificationsRead, markNotificationRead } from './notificationApi.ts'
import type { NotificationItem } from './notificationApi.ts'

/**
 * 헤더 벨의 알림함 상태. 로그인하면 1분마다(화면이 보일 때만) 안 읽은 수를 읽고,
 * 서비스 워커가 푸시를 받았다고 알리면 바로 다시 읽는다. 로그아웃하면 비운다.
 *
 * @author 길태형
 * @version 1.0, 알림함과 웹 푸시
 * @see None
 */
export type NotificationState = { active: boolean; loaded: boolean; items: NotificationItem[]; unreadCount: number; error: string | null }

/** 안 읽은 수를 다시 읽는 간격 */
export const POLL_MS = 60_000
const EMPTY: NotificationState = { active: false, loaded: false, items: [], unreadCount: 0, error: null }
let state: NotificationState = EMPTY
let timer: ReturnType<typeof setInterval> | null = null
const listeners = new Set<() => void>()
const set = (next: NotificationState) => { state = next; listeners.forEach(listener => listener()) }
const visible = () => typeof document === 'undefined' || document.visibilityState !== 'hidden'

export const notificationStore = {
  get: () => state,
  subscribe(listener: () => void) { listeners.add(listener); return () => { listeners.delete(listener) } },
  /** 로그인한 회원의 알림함을 켠다(한 번만 타이머를 건다). */
  start() {
    if (state.active) return
    set({ ...state, active: true })
    void notificationStore.refreshCount()
    timer = setInterval(() => { if (visible()) void notificationStore.refreshCount() }, POLL_MS)
  },
  /** 로그아웃: 타이머를 멈추고 비운다(다음 계정에 이전 계정 알림이 보이지 않게). */
  stop() {
    if (timer) clearInterval(timer)
    timer = null
    set(EMPTY)
  },
  /** 목록과 안 읽은 수를 다시 읽는다. */
  async refresh() {
    if (!state.active) return
    try {
      const page = await fetchNotifications()
      if (state.active) set({ ...state, loaded: true, items: page.items, unreadCount: page.unreadCount, error: null })
    } catch (cause) { if (state.active) set({ ...state, error: cause instanceof Error ? cause.message : '알림을 불러오지 못했어요.' }) }
  },
  /** 안 읽은 수만 다시 읽는다(벨 숫자). */
  async refreshCount() {
    if (!state.active) return
    try {
      const unreadCount = await fetchUnreadCount()
      if (state.active) set({ ...state, unreadCount })
    } catch { /* 다음 주기에 다시 */ }
  },
  /** 알림 하나를 읽음으로(화면에는 바로 반영). */
  async markRead(id: string) {
    const target = state.items.find(item => item.id === id)
    if (!target || target.read) return
    set({ ...state, items: state.items.map(item => item.id === id ? { ...item, read: true } : item), unreadCount: Math.max(0, state.unreadCount - 1) })
    try { await markNotificationRead(id) } catch { await notificationStore.refresh() }
  },
  /** 모두 읽음. */
  async markAllRead() {
    set({ ...state, items: state.items.map(item => ({ ...item, read: true })), unreadCount: 0 })
    try { await markAllNotificationsRead() } catch { await notificationStore.refresh() }
  },
}

export function useNotifications() { return useSyncExternalStore(notificationStore.subscribe, notificationStore.get, notificationStore.get) }
