export interface CodeGenStreamHandlers {
  isActive?: () => boolean
  onChunk: (content: string) => void
  onDone: () => void
  onBusinessError: (message: string) => void
  onError: (error: Error) => void
  onReconnect: () => void
}

export function connectCodeGenStream(
  baseUrl: string,
  appId: number | string,
  userMessage: string,
  handlers: CodeGenStreamHandlers,
): EventSource {
  const params = new URLSearchParams({
    appId: String(appId),
    message: userMessage,
  })
  const eventSource = new EventSource(
    `${baseUrl.replace(/\/+$/, '')}/app/chat/gen/code?${params}`,
    { withCredentials: true },
  )
  let streamCompleted = false

  eventSource.onmessage = (event) => {
    if (streamCompleted) return

    try {
      const parsed: { d?: unknown } = JSON.parse(event.data)
      if (typeof parsed.d === 'string') {
        handlers.onChunk(parsed.d)
      }
    } catch (error) {
      handlers.onError(error instanceof Error ? error : new Error('无法解析生成内容'))
    }
  }

  eventSource.addEventListener('done', () => {
    if (streamCompleted) return
    streamCompleted = true
    eventSource.close()
    handlers.onDone()
  })

  eventSource.addEventListener('business-error', (event) => {
    if (streamCompleted) return

    try {
      const errorData = JSON.parse((event as MessageEvent<string>).data) as {
        message?: string
      }
      streamCompleted = true
      eventSource.close()
      handlers.onBusinessError(errorData.message || '生成过程中出现错误')
    } catch {
      handlers.onError(new Error('服务器返回错误'))
    }
  })

  eventSource.onerror = () => {
    if (streamCompleted || (handlers.isActive && !handlers.isActive())) return

    if (eventSource.readyState === EventSource.CONNECTING) {
      streamCompleted = true
      eventSource.close()
      handlers.onReconnect()
      return
    }

    handlers.onError(new Error('SSE连接错误'))
  }

  return eventSource
}

/** 任务化生成链路：提交拿 taskId，再按 taskId 订阅事件流 */
export interface CodeGenTaskHandlers {
  /** 调用方是否还期望继续接收（切页、重新提交时为 false） */
  isActive?: () => boolean
  onChunk: (content: string) => void
  onStage?: (stage: string, progress: number) => void
  onDone: () => void
  onFailed: (message: string) => void
  onError: (error: Error) => void
}

const MAX_RETRY = 3
const RETRY_DELAY_MS = 1200

interface BaseResponse<T> {
  code: number
  data: T
  message?: string
}

function normalizeBaseUrl(baseUrl: string) {
  return baseUrl.replace(/\/+$/, '')
}

/**
 * 提交生成任务，返回 taskId。
 * appId 统一按字符串提交，避免超过 2^53 的长整型在 JSON 序列化时丢精度。
 */
export async function submitCodeGenTask(
  baseUrl: string,
  appId: number | string,
  message: string,
): Promise<string> {
  const response = await fetch(`${normalizeBaseUrl(baseUrl)}/app/gen/submit`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ appId: String(appId), message }),
  })
  if (!response.ok) {
    throw new Error(`提交生成任务失败（HTTP ${response.status}）`)
  }
  const result = (await response.json()) as BaseResponse<string | number>
  if (result.code !== 0) {
    throw new Error(result.message || '提交生成任务失败')
  }
  return String(result.data)
}

/**
 * 订阅任务事件流，断线后按已收到的最大事件序号自动续传。
 * 返回用于主动断开的方法。
 */
export function connectCodeGenTaskStream(
  baseUrl: string,
  taskId: string | number,
  afterSeq: number,
  handlers: CodeGenTaskHandlers,
): () => void {
  let closed = false
  let current: EventSource | undefined
  let retryCount = 0
  let lastSeq = afterSeq
  let retryTimer: ReturnType<typeof setTimeout> | undefined

  const stop = () => {
    closed = true
    if (retryTimer) {
      clearTimeout(retryTimer)
      retryTimer = undefined
    }
    current?.close()
    current = undefined
  }

  const trackSeq = (event: MessageEvent) => {
    const id = Number(event.lastEventId)
    if (Number.isFinite(id) && id > lastSeq) {
      lastSeq = id
    }
  }

  const open = () => {
    if (closed) return
    const params = new URLSearchParams({
      taskId: String(taskId),
      afterSeq: String(lastSeq),
    })
    const source = new EventSource(
      `${normalizeBaseUrl(baseUrl)}/app/gen/stream?${params}`,
      { withCredentials: true },
    )
    current = source

    source.addEventListener('chunk', (event) => {
      const messageEvent = event as MessageEvent<string>
      trackSeq(messageEvent)
      retryCount = 0
      try {
        const parsed = JSON.parse(messageEvent.data) as { d?: unknown }
        if (typeof parsed.d === 'string') {
          handlers.onChunk(parsed.d)
        }
      } catch {
        handlers.onError(new Error('无法解析生成内容'))
      }
    })

    source.addEventListener('stage', (event) => {
      const messageEvent = event as MessageEvent<string>
      trackSeq(messageEvent)
      retryCount = 0
      try {
        const parsed = JSON.parse(messageEvent.data) as { stage?: string; progress?: number }
        if (parsed.stage) {
          handlers.onStage?.(parsed.stage, typeof parsed.progress === 'number' ? parsed.progress : 0)
        }
      } catch {
        // 阶段事件解析失败不影响主流程
      }
    })

    source.addEventListener('done', () => {
      stop()
      handlers.onDone()
    })

    source.addEventListener('failed', (event) => {
      const messageEvent = event as MessageEvent<string>
      let message = '生成失败'
      try {
        const parsed = JSON.parse(messageEvent.data) as { message?: string }
        if (parsed.message) {
          message = parsed.message
        }
      } catch {
        // 使用默认文案
      }
      stop()
      handlers.onFailed(message)
    })

    source.onerror = () => {
      source.close()
      current = undefined
      if (closed || (handlers.isActive && !handlers.isActive())) return
      if (retryCount >= MAX_RETRY) {
        closed = true
        handlers.onError(new Error('事件流连接中断'))
        return
      }
      retryCount += 1
      retryTimer = setTimeout(open, RETRY_DELAY_MS * retryCount)
    }
  }

  open()
  return stop
}

/**
 * 取消生成任务：排队中的直接收口，生成中的在下一次事件处中止
 */
export async function cancelCodeGenTask(
  baseUrl: string,
  taskId: string | number,
): Promise<void> {
  const url = `${normalizeBaseUrl(baseUrl)}/app/gen/cancel?taskId=${encodeURIComponent(String(taskId))}`
  const response = await fetch(url, { method: 'POST', credentials: 'include' })
  if (!response.ok) {
    throw new Error(`取消失败（HTTP ${response.status}）`)
  }
  const body = (await response.json()) as BaseResponse<boolean>
  if (body.code !== 0) {
    throw new Error(body.message || '取消失败')
  }
}

/** 后端仍在排队或生成中的任务 */
export interface ActiveCodeGenTask {
  taskId: string
  status: string
  stage?: string
  progress?: number
}

export interface CodeGenTaskItem {
  id: string
  status: string
  stage?: string
  prompt?: string
  progress?: number
  errorMessage?: string
  createTime?: string
  updateTime?: string
}

const PENDING_TASK_PREFIX = 'akiforge:codegen:pending:'

function pendingTaskKey(appId: string | number) {
  return `${PENDING_TASK_PREFIX}${String(appId)}`
}

/** 记住当前应用正在跑的任务，刷新页面后靠它接回来 */
export function rememberPendingTask(appId: string | number, taskId: string | number) {
  try {
    localStorage.setItem(pendingTaskKey(appId), String(taskId))
  } catch {
    // 隐私模式下写入失败时不影响主流程
  }
}

export function forgetPendingTask(appId: string | number) {
  try {
    localStorage.removeItem(pendingTaskKey(appId))
  } catch {
    // 忽略存储失败
  }
}

export function readPendingTask(appId: string | number): string | undefined {
  try {
    return localStorage.getItem(pendingTaskKey(appId)) ?? undefined
  } catch {
    return undefined
  }
}

/**
 * 查询该应用下是否有未结束的任务。
 * 后端只返回 queued / running，任务结过之后这里就是 null。
 */
export async function fetchActiveCodeGenTask(
  baseUrl: string,
  appId: number | string,
): Promise<ActiveCodeGenTask | null> {
  const url = `${normalizeBaseUrl(baseUrl)}/app/gen/active?appId=${encodeURIComponent(String(appId))}`
  const response = await fetch(url, { credentials: 'include' })
  if (!response.ok) {
    return null
  }
  const body = (await response.json()) as BaseResponse<
    { id?: string | number; status?: string; stage?: string; progress?: number } | null
  >
  if (body.code !== 0 || !body.data || body.data.id === undefined || body.data.id === null) {
    return null
  }
  return {
    taskId: String(body.data.id),
    status: body.data.status || 'queued',
    stage: body.data.stage,
    progress: body.data.progress,
  }
}

/**
 * 该应用下的最近任务，工作台右侧按状态展示
 */
export async function fetchCodeGenTasks(
  baseUrl: string,
  appId: number | string,
  limit = 20,
): Promise<CodeGenTaskItem[]> {
  const url = `${normalizeBaseUrl(baseUrl)}/app/gen/tasks?appId=${encodeURIComponent(
    String(appId),
  )}&limit=${limit}`
  const response = await fetch(url, { credentials: 'include' })
  const body = (await response.json()) as BaseResponse<CodeGenTaskItem[] | null>
  if (!response.ok || body.code !== 0) {
    throw new Error(body.message || '任务列表加载失败')
  }
  return (body.data || []).map((item) => ({
    ...item,
    id: String(item.id),
  }))
}
