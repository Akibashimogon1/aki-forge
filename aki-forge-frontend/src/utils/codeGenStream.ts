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
