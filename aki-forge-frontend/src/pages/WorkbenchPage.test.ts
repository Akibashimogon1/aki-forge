import { createApp, h, nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import WorkbenchPage from '@/pages/WorkbenchPage.vue'
import { getAppVoById, listMyAppVoByPage } from '@/api/appController'
import { listAppChatHistory } from '@/api/chatHistoryController'

vi.mock('@/api/appController', () => ({
  getAppVoById: vi.fn(),
  listMyAppVoByPage: vi.fn(),
}))

vi.mock('@/api/chatHistoryController', () => ({
  listAppChatHistory: vi.fn(),
}))

class MockEventSource {
  static readonly CONNECTING = 0
  static readonly OPEN = 1
  static readonly CLOSED = 2
  static instance: MockEventSource

  readyState = MockEventSource.OPEN
  onmessage: ((event: MessageEvent<string>) => void) | null = null
  onerror: ((event: Event) => void) | null = null
  private readonly listeners = new Map<string, EventListener[]>()

  constructor(
    public readonly url: string,
    public readonly options?: EventSourceInit,
  ) {
    MockEventSource.instance = this
  }

  addEventListener(type: string, callback: EventListenerOrEventListenerObject) {
    const listeners = this.listeners.get(type) || []
    listeners.push(
      typeof callback === 'function' ? callback : (event) => callback.handleEvent(event),
    )
    this.listeners.set(type, listeners)
  }

  close() {
    this.readyState = MockEventSource.CLOSED
  }

  sendChunk(content: string, id?: number) {
    this.sendEvent('chunk', JSON.stringify({ d: content }), id ? String(id) : '')
  }

  sendEvent(type: string, data = '', id = '') {
    const event = new MessageEvent(type, { data, lastEventId: id })
    this.listeners.get(type)?.forEach((listener) => listener(event))
  }
}

describe('WorkbenchPage code generation', () => {
  let host: HTMLDivElement
  let app: ReturnType<typeof createApp> | undefined
  let router: ReturnType<typeof createRouter>

  beforeEach(async () => {
    vi.stubGlobal('EventSource', MockEventSource)
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ code: 0, data: '9001', message: 'ok' }),
      }),
    )
    vi.mocked(listMyAppVoByPage).mockResolvedValue({
      data: { code: 0, data: { records: [{ id: 17, appName: '测试应用' }] } },
    } as Awaited<ReturnType<typeof listMyAppVoByPage>>)
    vi.mocked(getAppVoById).mockResolvedValue({
      data: { code: 0, data: { id: 17, appName: '测试应用', deployKey: 'test-deploy' } },
    } as Awaited<ReturnType<typeof getAppVoById>>)
    vi.mocked(listAppChatHistory).mockResolvedValue({
      data: { code: 0, data: { records: [] } },
    } as unknown as Awaited<ReturnType<typeof listAppChatHistory>>)

    router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/workbench/:appId', component: WorkbenchPage }],
    })
    await router.push('/workbench/17')
    await router.isReady()

    host = document.createElement('div')
    document.body.appendChild(host)
    app = createApp({ render: () => h(RouterView) })
    app.use(router)
    app.mount(host)
    await flushPromises()
  })

  afterEach(() => {
    app?.unmount()
    host?.remove()
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })

  it('adds the user message, appends streamed AI chunks, and returns to idle on done', async () => {
    const input = host.querySelector<HTMLTextAreaElement>('.composer-input')
    expect(input).not.toBeNull()
    input!.value = '帮我完善应用首页'
    input!.dispatchEvent(new Event('input', { bubbles: true }))
    await nextTick()
    input!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()

    expect(host.querySelector('.message-user .message-body')?.textContent).toContain(
      '帮我完善应用首页',
    )
    expect(host.querySelector('.send-button')?.textContent).toContain('生成中')
    expect(host.querySelector('.generation-status')?.textContent).toContain('提交任务中')

    const stream = MockEventSource.instance
    expect(stream.url).toContain('/app/gen/stream?')
    expect(stream.url).toContain('taskId=9001')
    expect(stream.url).toContain('afterSeq=0')
    expect(stream.options?.withCredentials).toBe(true)
    stream.sendChunk('第一段', 3)
    await nextTick()
    expect(host.querySelector('.message-ai .message-body')?.textContent).toBe('第一段')

    stream.sendChunk('第二段', 4)
    await nextTick()
    expect(host.querySelector('.message-ai .message-body')?.textContent).toBe('第一段第二段')

    stream.sendEvent('done')
    await nextTick()
    expect(host.querySelector('.send-button')?.textContent).toContain('发送')
    expect(host.querySelector('.send-button')?.hasAttribute('disabled')).toBe(true)
    expect(host.querySelector('.generation-status')).toBeNull()
    expect(host.querySelector('.message-ai .message-source')?.textContent).toContain('本次生成')
  })
})

async function flushPromises() {
  await Promise.resolve()
  await Promise.resolve()
  await new Promise((resolve) => setTimeout(resolve, 0))
  await nextTick()
}
