import assert from 'node:assert/strict'
import test from 'node:test'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { LEVEL_LINK, OPEN_NOTIFICATION_PANEL_EVENT, consumeOpenParam, hasPendingPanel, openNotificationLink, panelOf, safeLink, takePendingPanel } from '../src/features/notification/notificationLinks.ts'
import { notificationStore } from '../src/features/notification/notificationStore.ts'
import { platformName } from '../src/features/notification/pushClient.ts'

const json = body => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })

test('알림 링크는 같은 출처 경로만 남기고, 등급 결과 링크는 관리자 신청 창을 연다', () => {
  for (const unsafe of ['https://evil.example', '//evil.example', '/\\evil', 'javascript:alert(1)', '/a:b', null, 3]) assert.equal(safeLink(unsafe), '/')
  assert.equal(safeLink(LEVEL_LINK), '/?open=level')
  assert.equal(panelOf(LEVEL_LINK), 'admin-apply')
  assert.equal(panelOf('/?open=unknown'), null)
  assert.equal(panelOf('/other?open=level'), null)
})

test('앱 안에서 누르면 새로고침 없이 창을 요청하고, 새 탭 진입은 주소의 open=level을 지우고 요청한다', () => {
  const events = []
  globalThis.addEventListener = (type, listener) => events.push([type, listener])
  globalThis.dispatchEvent = event => { events.push(event.type); return true }
  try {
    const navigated = []
    openNotificationLink(LEVEL_LINK, path => navigated.push(path))
    assert.deepEqual(navigated, [], '창을 여는 링크는 이동하지 않는다')
    assert.ok(events.includes(OPEN_NOTIFICATION_PANEL_EVENT))
    assert.equal(takePendingPanel(), 'admin-apply')
    assert.equal(hasPendingPanel(), false)
    openNotificationLink('https://evil.example', path => navigated.push(path))
    openNotificationLink('/', path => navigated.push(path))
    assert.deepEqual(navigated, [], '외부·홈 링크는 이동하지 않는다')

    let replaced = null
    assert.equal(consumeOpenParam({ pathname: '/', search: '?open=level&welcome=1', hash: '#lobby' }, url => { replaced = url }), 'admin-apply')
    assert.equal(replaced, '/?welcome=1#lobby')
    assert.equal(takePendingPanel(), 'admin-apply')
    assert.equal(consumeOpenParam({ pathname: '/', search: '', hash: '' }, () => assert.fail('주소를 바꾸지 않는다')), null)
  } finally { delete globalThis.addEventListener; delete globalThis.dispatchEvent }
})

test('알림함 상태: 시작하면 안 읽은 수를 읽고, 읽음은 바로 반영하며, 로그아웃하면 비운다', async () => {
  const original = globalThis.fetch
  const calls = []
  globalThis.fetch = async (url, init = {}) => {
    calls.push([url, init.method ?? 'GET'])
    if (url === '/api/notifications/unread-count') return json({ unreadCount: 2 })
    if (url === '/api/notifications') return json({ items: [
      { id: 'a', type: 'LEVEL_DECISION', title: '등급 신청이 승인됐어요', body: '', link: LEVEL_LINK, read: false, createdAt: '2026-12-02T01:00:00Z' },
      { id: 'b', type: 'TEST', title: '테스트 알림', body: '', link: '/', read: false, createdAt: '2026-12-02T00:00:00Z' },
    ], unreadCount: 2 })
    return new Response(null, { status: 204 })
  }
  try {
    notificationStore.start()
    await new Promise(resolve => setTimeout(resolve, 0))
    assert.equal(notificationStore.get().unreadCount, 2)
    await notificationStore.refresh()
    assert.equal(notificationStore.get().items.length, 2)
    await notificationStore.markRead('a')
    assert.equal(notificationStore.get().unreadCount, 1)
    assert.deepEqual(calls.at(-1), ['/api/notifications/a/read', 'POST'])
    await notificationStore.markRead('a')
    assert.deepEqual(calls.at(-1), ['/api/notifications/a/read', 'POST'], '이미 읽은 알림은 다시 보내지 않는다')
    await notificationStore.markAllRead()
    assert.equal(notificationStore.get().unreadCount, 0)
    notificationStore.stop()
    assert.deepEqual(notificationStore.get().items, [], '로그아웃하면 이전 계정 알림을 비운다')
    await notificationStore.refresh()
    assert.equal(notificationStore.get().loaded, false, '멈춘 뒤에는 읽지 않는다')
  } finally { globalThis.fetch = original; notificationStore.stop() }
})

test('기기 종류는 사용자 에이전트로 정한다', () => {
  assert.equal(platformName('Mozilla/5.0 (Linux; Android 15)'), 'android')
  assert.equal(platformName('Mozilla/5.0 (iPhone; CPU iPhone OS 18_0)'), 'ios')
  assert.equal(platformName('Mozilla/5.0 (Windows NT 10.0)'), 'desktop')
})

/** public/sw.js를 가짜 서비스 워커 전역에서 돌린다. */
async function loadServiceWorker() {
  const listeners = {}
  const shown = [], posted = [], opened = [], navigated = []
  const windows = []
  const self = {
    location: { origin: 'https://lab.example' },
    addEventListener: (type, listener) => { listeners[type] = listener },
    skipWaiting: () => {},
    registration: { showNotification: async (title, options) => { shown.push({ title, options }) } },
    clients: {
      claim: async () => {},
      matchAll: async () => windows,
      openWindow: async url => { opened.push(url) },
    },
  }
  vm.runInNewContext(await readFile(new URL('../public/sw.js', import.meta.url), 'utf8'), { self, URL, Date })
  const run = async (type, event) => {
    let work
    listeners[type]({ ...event, waitUntil: promise => { work = promise } })
    await work
  }
  return { run, shown, posted, opened, navigated, windows }
}

test('서비스 워커: data 푸시를 알림 ID tag로 한 칸에 표시하고 열린 화면에 알린다', async () => {
  const sw = await loadServiceWorker()
  sw.windows.push({ url: 'https://lab.example/', postMessage: message => sw.posted.push(message) })
  const push = data => sw.run('push', { data: { json: () => ({ data }) } })
  await push({ notificationId: 'n1', title: '등급 신청이 승인됐어요', body: '관리자', link: '/?open=level', sentAt: '2026-12-02T01:00:00Z' })
  await push({ notificationId: 'n1', title: '등급 신청이 승인됐어요', body: '관리자', link: 'https://evil.example', sentAt: '2026-12-02T01:00:00Z' })
  assert.equal(sw.shown.length, 2)
  assert.equal(sw.shown[0].options.tag, 'stlab-n1')
  assert.equal(sw.shown[1].options.tag, 'stlab-n1', '같은 알림이 다시 와도 같은 칸')
  assert.equal(sw.shown[0].options.data.link, '/?open=level')
  assert.equal(sw.shown[1].options.data.link, '/', '외부 링크는 홈으로')
  assert.deepEqual(JSON.parse(JSON.stringify(sw.posted[0])), { type: 'stlab-push', notificationId: 'n1' })
  await sw.run('push', { data: { json: () => { throw new Error('not json') } } })
  await sw.run('push', { data: { json: () => ({ data: {} }) } })
  assert.equal(sw.shown.length, 2, '형식이 이상하면 표시하지 않는다')
})

test('서비스 워커: 알림을 누르면 같은 출처 창을 그 경로로 옮기고, 없으면 새 창을 연다', async () => {
  const sw = await loadServiceWorker()
  const click = link => sw.run('notificationclick', { notification: { close() {}, data: { link } } })
  await click('/?open=level')
  assert.deepEqual(sw.opened, ['https://lab.example/?open=level'])
  let focused = false
  sw.windows.push({ url: 'https://other.example/', focus: async () => assert.fail('다른 출처 창은 쓰지 않는다') })
  sw.windows.push({ url: 'https://lab.example/#lobby', focus: async () => { focused = true }, navigate: async url => { sw.navigated.push(url) } })
  await click('//evil.example')
  assert.equal(focused, true)
  assert.deepEqual(sw.navigated, ['https://lab.example/'])
})
