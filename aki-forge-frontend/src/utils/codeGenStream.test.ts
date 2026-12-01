import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  cancelCodeGenTask,
  connectCodeGenTaskStream,
  fetchActiveCodeGenTask,
  fetchCodeGenTasks,
  forgetPendingTask,
  readPendingTask,
  rememberPendingTask,
  submitCodeGenTask,
} from '@/utils/codeGenStream'

class MockEventSource {
  static instances: MockEventSource[] = []

  readonly url: string
  readonly listeners = new Map<string, ((event: MessageEvent<string>) => void)[]>()
  onerror: ((event: Event) => void) | null = null
  closed = false

  constructor(url: string) {
    this.url = url
    MockEventSource.instances.push(this)
  }

  addEventListener(type: string, listener: (event: MessageEvent<string>) => void) {
    const list = this.listeners.get(type) ?? []
    list.push(listener)
    this.listeners.set(type, list)
  }

  close() {
    this.closed = true
  }

  emit(type: string, data = '', id = '') {
    const event = new MessageEvent<string>(type, { data, lastEventId: id })
    this.listeners.get(type)?.forEach((listener) => listener(event))
  }

  fail() {
    this.onerror?.(new Event('error'))
  }
}

describe('codeGenStream 任务链路', () => {
  beforeEach(() => {
    MockEventSource.instances = []
    vi.stubGlobal('EventSource', MockEventSource)
  })

  afterEach(() => {
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('提交任务时把 appId 按字符串下发并返回 taskId', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ code: 0, data: '9001', message: 'ok' }),
    })
    vi.stubGlobal('fetch', fetchMock)

    const taskId = await submitCodeGenTask(
      'http://localhost:8123/api/',
      '485320582600421376',
      '改个标题',
    )

    expect(taskId).toBe('9001')
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('http://localhost:8123/api/app/gen/submit')
    expect(init.credentials).toBe('include')
    expect(init.method).toBe('POST')
    const payload = JSON.parse(String(init.body)) as { appId: string; message: string }
    expect(payload.appId).toBe('485320582600421376')
    expect(payload.message).toBe('改个标题')
  })

  it('业务码非 0 时抛出服务端文案', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ code: 40100, data: null, message: '未登录' }),
      }),
    )

    await expect(submitCodeGenTask('http://localhost:8123/api', '1', 'x')).rejects.toThrow('未登录')
  })

  it('断线后按最后事件序号续传，终态只回调一次', async () => {
    vi.useFakeTimers()
    const events: string[] = []
    const stop = connectCodeGenTaskStream('http://localhost:8123/api', '9001', 0, {
      onChunk: (content) => events.push(content),
      onDone: () => events.push('done'),
      onFailed: (message) => events.push(`failed:${message}`),
      onError: (error) => events.push(`error:${error.message}`),
    })

    const first = MockEventSource.instances[0]!
    expect(first.url).toBe('http://localhost:8123/api/app/gen/stream?taskId=9001&afterSeq=0')
    first.emit('chunk', JSON.stringify({ d: 'A' }), '5')
    first.fail()

    await vi.advanceTimersByTimeAsync(1500)

    expect(MockEventSource.instances).toHaveLength(2)
    const second = MockEventSource.instances[1]!
    expect(second.url).toBe('http://localhost:8123/api/app/gen/stream?taskId=9001&afterSeq=5')
    second.emit('chunk', JSON.stringify({ d: 'B' }), '6')
    second.emit('done', '', '7')

    expect(events).toEqual(['A', 'B', 'done'])
    expect(second.closed).toBe(true)
    stop()
  })

  it('failed 事件把服务端错误文案透出', () => {
    const failures: string[] = []
    connectCodeGenTaskStream('http://localhost:8123/api', '9002', 3, {
      onChunk: () => {},
      onDone: () => {},
      onFailed: (message) => failures.push(message),
      onError: () => {},
    })

    const stream = MockEventSource.instances[0]!
    expect(stream.url).toContain('afterSeq=3')
    stream.emit('failed', JSON.stringify({ message: '模型调用超时' }), '9')

    expect(failures).toEqual(['模型调用超时'])
  })

  it('查询未完成任务时把 taskId 转成字符串', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({
          code: 0,
          data: { id: '9001', status: 'running', stage: '生成代码中', progress: 10 },
        }),
      }),
    )

    const active = await fetchActiveCodeGenTask('http://localhost:8123/api', '17')

    expect(active).toEqual({
      taskId: '9001',
      status: 'running',
      stage: '生成代码中',
      progress: 10,
    })
  })

  it('没有未完成任务时返回 null', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({ ok: true, json: async () => ({ code: 0, data: null }) }),
    )

    await expect(fetchActiveCodeGenTask('http://localhost:8123/api', '17')).resolves.toBeNull()
  })

  it('待恢复任务能记住、读到并清理', () => {
    rememberPendingTask('17', '9001')
    expect(readPendingTask('17')).toBe('9001')
    forgetPendingTask('17')
    expect(readPendingTask('17')).toBeUndefined()
  })
  it('不同应用互不影响', () => {
    rememberPendingTask('17', '9001')
    expect(readPendingTask('18')).toBeUndefined()
    forgetPendingTask('17')
  })

  it('取消任务走 POST 并把业务错误抛出', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ code: 0, data: true }),
    })
    vi.stubGlobal('fetch', fetchMock)

    await cancelCodeGenTask('http://localhost:8123/api', '9001')
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('http://localhost:8123/api/app/gen/cancel?taskId=9001')
    expect(init.method).toBe('POST')

    vi.mocked(fetchMock).mockResolvedValue({
      ok: true,
      json: async () => ({ code: 40100, data: null, message: '任务已结束，无需取消' }),
    })
    await expect(cancelCodeGenTask('http://localhost:8123/api', '9001')).rejects.toThrow(
      '任务已结束，无需取消',
    )
  })

  it('任务列表接口把长整型 id 统一成字符串', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        code: 0,
        data: [
          { id: '21', status: 'running', prompt: '改页脚', createTime: '2026-12-01 22:00:00' },
          { id: 20, status: 'succeeded', prompt: null },
        ],
      }),
    })
    vi.stubGlobal('fetch', fetchMock)

    const list = await fetchCodeGenTasks('http://localhost:8123/api', '485320582600421376', 20)
    const [url] = fetchMock.mock.calls[0] as [string]
    expect(url).toBe(
      'http://localhost:8123/api/app/gen/tasks?appId=485320582600421376&limit=20',
    )
    expect(list.map((item) => item.id)).toEqual(['21', '20'])
    expect(list[0].prompt).toBe('改页脚')

    vi.mocked(fetchMock).mockResolvedValue({
      ok: true,
      json: async () => ({ code: 40100, data: null, message: '无权限访问该应用' }),
    })
    await expect(
      fetchCodeGenTasks('http://localhost:8123/api', '485320582600421376'),
    ).rejects.toThrow('无权限访问该应用')
  })
})
