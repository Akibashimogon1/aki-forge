<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getAppVoById, listMyAppVoByPage } from '@/api/appController'
import { listAppChatHistory } from '@/api/chatHistoryController'
import { API_BASE_URL } from '@/config/env'
import WorkbenchLayout from '@/layouts/WorkbenchLayout.vue'
import {
  cancelCodeGenTask,
  connectCodeGenTaskStream,
  fetchActiveCodeGenTask,
  fetchCodeGenTasks,
  forgetPendingTask,
  readPendingTask,
  rememberPendingTask,
  submitCodeGenTask,
  type CodeGenTaskItem,
} from '@/utils/codeGenStream'

interface WorkbenchMessage {
  id?: number
  type: 'user' | 'ai'
  content: string
  createTime?: string
  status?: 'loading' | 'complete' | 'error' | 'canceled'
  source?: 'history' | 'generated'
}

const route = useRoute()
const router = useRouter()
const applications = ref<API.AppVO[]>([])
const currentApp = ref<API.AppVO>()
const messages = ref<WorkbenchMessage[]>([])
const appsLoading = ref(false)
const appsError = ref('')
const appError = ref('')
const historyError = ref('')
const historyLoading = ref(false)
const hasMoreHistory = ref(false)
const lastCreateTime = ref<string>()
const activeRequest = ref(0)
const userInput = ref('')
const isGenerating = ref(false)
const aiStage = ref('')
const activeTaskId = ref('')
const pendingCancel = ref(false)
const tasks = ref<CodeGenTaskItem[]>([])
const tasksLoading = ref(false)
const tasksError = ref('')
const previewVersion = ref(0)
const historyList = ref<HTMLElement>()
let activeStream: (() => void) | undefined

// 后端把 Long 序列化成字符串，appId 超出 JS 安全整数范围（2^53），必须按字符串处理
const appId = computed(() => String(route.params.appId ?? ''))

function isValidAppId(value: string) {
  return /^\d+$/.test(value) && value !== '0'
}
const previewUrl = computed(() => {
  const deployKey = currentApp.value?.deployKey?.trim()
  if (!deployKey) {
    return ''
  }
  return `${API_BASE_URL.replace(/\/+$/, '')}/static/${encodeURIComponent(deployKey)}/`
})
const appName = computed(() => currentApp.value?.appName || '未命名应用')

async function loadApplications() {
  appsLoading.value = true
  appsError.value = ''
  try {
    const response = await listMyAppVoByPage({
      pageNum: 1,
      // 后端限制单页最多 20 条，这里跟着来，避免请求直接被拒
      pageSize: 20,
      sortField: 'createTime',
      sortOrder: 'desc',
    })
    if (response.data.code === 0) {
      applications.value = response.data.data?.records || []
    } else {
      appsError.value = response.data.message || '应用列表加载失败'
    }
  } catch {
    appsError.value = '应用列表加载失败'
  } finally {
    appsLoading.value = false
  }
}

async function loadCurrentApp(id: string, requestId: number) {
  appError.value = ''
  try {
    const response = await getAppVoById({ id: id as unknown as number })
    if (requestId !== activeRequest.value) {
      return
    }
    if (response.data.code === 0 && response.data.data) {
      currentApp.value = response.data.data
    } else {
      appError.value = response.data.message || '应用信息加载失败'
    }
  } catch {
    if (requestId === activeRequest.value) {
      appError.value = '应用信息加载失败'
    }
  }
}

async function loadHistory(id: string, requestId: number, loadOlder = false) {
  if (historyLoading.value) {
    return
  }
  historyLoading.value = true
  historyError.value = ''
  try {
    const response = await listAppChatHistory({
      appId: id as unknown as number,
      pageSize: 10,
      ...(loadOlder && lastCreateTime.value ? { lastCreateTime: lastCreateTime.value } : {}),
    })
    if (requestId !== activeRequest.value) {
      return
    }
    if (response.data.code !== 0 || !response.data.data) {
      historyError.value = response.data.message || '对话历史加载失败'
      return
    }

    const records = response.data.data.records || []
    const pageMessages = records
      .map((record) => ({
        id: record.id,
        type: record.messageType === 'user' ? ('user' as const) : ('ai' as const),
        content: record.message || '',
        createTime: record.createTime,
        source: 'history' as const,
      }))
      .reverse()

    messages.value = loadOlder ? [...pageMessages, ...messages.value] : pageMessages
    messages.value.sort((left, right) => {
      const leftTime = left.createTime ? Date.parse(left.createTime) : 0
      const rightTime = right.createTime ? Date.parse(right.createTime) : 0
      return leftTime - rightTime
    })
    lastCreateTime.value = records[records.length - 1]?.createTime
    hasMoreHistory.value = records.length === 10
  } catch {
    if (requestId === activeRequest.value) {
      historyError.value = '对话历史加载失败'
    }
  } finally {
    if (requestId === activeRequest.value) {
      historyLoading.value = false
    }
  }
}

async function loadOlderHistory() {
  if (isValidAppId(appId.value)) {
    await loadHistory(appId.value, activeRequest.value, true)
  }
}

function refreshPreview() {
  if (previewUrl.value) {
    previewVersion.value += 1
  }
}

function handleInputKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault()
    void sendMessage()
  }
}

async function sendMessage() {
  const prompt = userInput.value.trim()
  if (!prompt || isGenerating.value || !currentApp.value || !isValidAppId(appId.value)) {
    return
  }

  userInput.value = ''
  messages.value.push({
    type: 'user',
    content: prompt,
    createTime: new Date().toISOString(),
    source: 'generated',
  })
  messages.value.push({
    type: 'ai',
    content: '',
    createTime: new Date().toISOString(),
    status: 'loading',
    source: 'generated',
  })
  const aiMessage = messages.value[messages.value.length - 1]
  isGenerating.value = true
  aiStage.value = '提交任务中'
  const requestId = activeRequest.value
  await nextTick()
  if (historyList.value) {
    historyList.value.scrollTop = historyList.value.scrollHeight
  }

  try {
    // 先提交任务拿 taskId，生成在服务端后台跑，连接只负责接收事件
    const taskId = await submitCodeGenTask(API_BASE_URL, appId.value, prompt)
    rememberPendingTask(appId.value, taskId)
    if (requestId !== activeRequest.value) {
      return
    }
    startTaskStream(taskId, aiMessage, requestId)
    void loadTasks(appId.value)
  } catch (error) {
    aiMessage.content = `生成失败：${error instanceof Error ? error.message : '请检查连接后重试。'}`
    aiMessage.status = 'error'
    isGenerating.value = false
    aiStage.value = ''
    activeStream = undefined
    forgetPendingTask(appId.value)
  }
}

/**
 * 订阅任务事件并驱动一条 AI 消息：新提交与刷新后恢复走同一段逻辑
 */
function startTaskStream(taskId: string, aiMessage: WorkbenchMessage, requestId: number) {
  activeTaskId.value = taskId
  if (pendingCancel.value) {
    pendingCancel.value = false
    void cancelGeneration()
  }
  const scrollToBottom = () => {
    void nextTick(() => {
      if (historyList.value) {
        historyList.value.scrollTop = historyList.value.scrollHeight
      }
    })
  }

  const finish = () => {
    isGenerating.value = false
    aiStage.value = ''
    activeStream = undefined
    activeTaskId.value = ''
    pendingCancel.value = false
    forgetPendingTask(appId.value)
    void loadTasks(appId.value)
  }

  activeStream = connectCodeGenTaskStream(API_BASE_URL, taskId, 0, {
    isActive: () => requestId === activeRequest.value && isGenerating.value,
    onChunk: (content) => {
      aiMessage.content += content
      scrollToBottom()
    },
    onStage: (stage) => {
      aiStage.value = stage
    },
    onDone: () => {
      aiMessage.status = 'complete'
      finish()
      refreshPreview()
    },
    onFailed: (message) => {
      aiMessage.content = message.includes('取消') ? '已取消本次生成' : `生成失败：${message}`
      aiMessage.status = message.includes('取消') ? 'canceled' : 'error'
      finish()
    },
    onError: (error) => {
      aiMessage.content = `生成失败：${error.message || '请检查连接后重试。'}`
      aiMessage.status = 'error'
      finish()
    },
  })
}

/**
 * 取消当前任务，服务端收口后会发 failed 事件，前端按「已取消」处理
 */
async function cancelGeneration() {
  // 提交请求还在飞、taskId 没回来时先记下意图，等 startTaskStream 拿到 id 立刻发
  if (!activeTaskId.value) {
    if (isGenerating.value) {
      pendingCancel.value = true
      aiStage.value = '正在取消'
    }
    return
  }
  aiStage.value = '正在取消'
  try {
    await cancelCodeGenTask(API_BASE_URL, activeTaskId.value)
  } catch (error) {
    aiStage.value = error instanceof Error ? error.message : '取消失败'
  }
}

/**
 * 刷新或重新进入页面时，接着订阅后端仍在跑的任务
 */
async function resumePendingGeneration(appIdValue: string, requestId: number) {
  const pendingTaskId = readPendingTask(appIdValue)
  if (!pendingTaskId) {
    return
  }
  const active = await fetchActiveCodeGenTask(API_BASE_URL, appIdValue).catch(() => null)
  if (requestId !== activeRequest.value) {
    return
  }
  if (!active || active.taskId !== pendingTaskId) {
    forgetPendingTask(appIdValue)
    return
  }

  messages.value.push({
    type: 'ai',
    content: '',
    createTime: new Date().toISOString(),
    status: 'loading',
    source: 'generated',
  })
  const aiMessage = messages.value[messages.value.length - 1]
  isGenerating.value = true
  aiStage.value = active.stage || '恢复生成中'
  startTaskStream(active.taskId, aiMessage, requestId)
}

function openApplication(id: string | number | undefined) {
  if (id) {
    void router.push(`/workbench/${id}`)
  }
}

function formatTime(value?: string) {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

const ACTIVE_TASK_STATUS = ['queued', 'running']

function isActiveTask(status: string) {
  return ACTIVE_TASK_STATUS.includes(status)
}

function taskStatusLabel(status: string) {
  switch (status) {
    case 'queued':
      return '排队中'
    case 'running':
      return '生成中'
    case 'succeeded':
      return '已完成'
    case 'failed':
      return '失败'
    case 'canceled':
      return '已取消'
    default:
      return status
  }
}

/**
 * 拉该应用的最近任务，右侧面板按状态展示
 */
async function loadTasks(appIdValue: string) {
  if (!isValidAppId(appIdValue)) {
    return
  }
  tasksLoading.value = true
  tasksError.value = ''
  try {
    tasks.value = await fetchCodeGenTasks(API_BASE_URL, appIdValue, 20)
  } catch (error) {
    tasksError.value = error instanceof Error ? error.message : '任务列表加载失败'
  } finally {
    tasksLoading.value = false
  }
}

/**
 * 从任务列表里取消某一条：正在看的那条走前端收口语义，其余只刷新列表
 */
async function cancelTaskFromList(taskId: string) {
  try {
    await cancelCodeGenTask(API_BASE_URL, taskId)
    if (taskId === activeTaskId.value) {
      aiStage.value = '正在取消'
    }
    await loadTasks(appId.value)
  } catch (error) {
    tasksError.value = error instanceof Error ? error.message : '取消失败'
  }
}

watch(
  appId,
  (id) => {
    const requestId = ++activeRequest.value
    activeStream?.()
    activeStream = undefined
    isGenerating.value = false
    aiStage.value = ''
    userInput.value = ''
    currentApp.value = undefined
    messages.value = []
    lastCreateTime.value = undefined
    hasMoreHistory.value = false
    historyLoading.value = false
    appError.value = ''
    historyError.value = ''

    if (!isValidAppId(id)) {
      appError.value = '应用 ID 无效'
      return
    }
    void loadCurrentApp(id, requestId)
    void loadHistory(id, requestId)
    void loadTasks(id)
    void resumePendingGeneration(id, requestId)
  },
  { immediate: true },
)

onMounted(() => {
  void loadApplications()
})
</script>

<template>
  <WorkbenchLayout :app-name="appName" :access-url="previewUrl" @refresh-preview="refreshPreview">
    <template #applications>
      <div class="applications-content">
        <div class="panel-title">应用列表</div>
        <p v-if="appsLoading" class="panel-status">正在加载应用…</p>
        <p v-else-if="appsError" class="panel-status panel-error">{{ appsError }}</p>
        <p v-else-if="applications.length === 0" class="panel-status">暂无应用</p>
        <button
          v-for="application in applications"
          :key="application.id"
          class="application-item"
          :class="{ 'application-item-active': String(application.id) === appId }"
          type="button"
          @click="openApplication(application.id)"
        >
          <span class="application-name">{{ application.appName || '未命名应用' }}</span>
          <span class="application-time">{{ formatTime(application.updateTime || application.createTime) }}</span>
        </button>
      </div>
    </template>

    <template #conversation>
      <section class="conversation-content">
        <header class="conversation-heading">
          <div>
            <h1>{{ appName }}</h1>
            <p v-if="appError" class="panel-error">{{ appError }}</p>
          </div>
          <span class="history-label">历史对话</span>
        </header>

        <div ref="historyList" class="history-list">
          <button
            v-if="hasMoreHistory"
            class="load-history-button"
            type="button"
            :disabled="historyLoading"
            @click="loadOlderHistory"
          >
            {{ historyLoading ? '加载中…' : '加载更早的消息' }}
          </button>
          <p v-if="historyError" class="panel-status panel-error">{{ historyError }}</p>
          <p v-else-if="!historyLoading && messages.length === 0" class="empty-history">
            暂无历史消息
          </p>
          <article
            v-for="(message, index) in messages"
            :key="message.id || `${message.createTime || 'message'}-${index}`"
            class="message-row"
            :class="[`message-${message.type}`, { 'message-error': message.status === 'error' }]"
          >
            <div class="message-meta">
              <strong>{{ message.type === 'user' ? '用户' : 'AI' }}</strong>
              <span v-if="message.source === 'generated'" class="message-source">本次生成</span>
              <span v-if="message.status === 'error'" class="message-failure">失败</span>
              <span v-else-if="message.status === 'canceled'" class="message-canceled-tag">已取消</span>
              <time>{{ formatTime(message.createTime) }}</time>
            </div>
            <div class="message-body">{{ message.content }}</div>
            <div v-if="message.status === 'loading'" class="message-loading">
              <span class="pulse-dot" />
              正在生成…
            </div>
          </article>
        </div>
        <form class="composer" @submit.prevent="sendMessage">
          <textarea
            v-model="userInput"
            class="composer-input"
            placeholder="描述你想要生成或修改的内容"
            rows="3"
            :disabled="isGenerating || !currentApp"
            @keydown="handleInputKeydown"
          />
          <div class="composer-footer">
            <span v-if="isGenerating" class="generation-status">
              <span class="pulse-dot" />
              {{ aiStage || '正在生成…' }}
            </span>
            <span v-else class="composer-hint">Enter 发送，Shift+Enter 换行</span>
            <button
              v-if="isGenerating"
              class="cancel-button"
              type="button"
              @click="cancelGeneration"
            >
              停止
            </button>
            <button
              class="send-button"
              type="submit"
              :disabled="isGenerating || !currentApp || !userInput.trim()"
            >
              {{ isGenerating ? '生成中' : '发送' }}
            </button>
          </div>
        </form>
      </section>
    </template>

    <template #preview>
      <div class="preview-stack">
        <div class="preview-stage">
          <div v-if="previewUrl" class="preview-frame-wrap">
            <iframe
              :key="previewVersion"
              :src="previewUrl"
              :title="`${appName} 预览`"
              class="preview-frame"
            />
          </div>
          <div v-else class="preview-placeholder">
            <strong>{{ appError ? '无法加载应用信息' : '应用尚未部署' }}</strong>
            <p>{{ appError || '部署后，页面预览会显示在这里。' }}</p>
          </div>
        </div>

        <section class="task-panel">
          <header class="task-panel-head">
            <span class="panel-title">任务记录</span>
            <button class="task-refresh" type="button" :disabled="tasksLoading" @click="loadTasks(appId)">
              {{ tasksLoading ? '刷新中…' : '刷新' }}
            </button>
          </header>
          <p v-if="tasksError" class="panel-status panel-error">{{ tasksError }}</p>
          <p v-else-if="tasksLoading && tasks.length === 0" class="panel-status">正在加载任务…</p>
          <p v-else-if="tasks.length === 0" class="panel-status">还没有生成任务</p>
          <ul v-else class="task-list">
            <li v-for="task in tasks" :key="task.id" class="task-item" :class="`task-status-${task.status}`">
              <div class="task-item-head">
                <span class="task-badge">{{ taskStatusLabel(task.status) }}</span>
                <time class="task-time">{{ formatTime(task.createTime) }}</time>
                <button
                  v-if="isActiveTask(task.status)"
                  class="task-cancel"
                  type="button"
                  @click="cancelTaskFromList(task.id)"
                >
                  取消
                </button>
              </div>
              <p class="task-prompt">{{ task.prompt || '（历史任务，未记录指令）' }}</p>
            </li>
          </ul>
        </section>
      </div>
    </template>
  </WorkbenchLayout>
</template>

<style scoped>
.applications-content {
  padding: 14px 10px;
}

.panel-title {
  padding: 4px 8px 12px;
  color: var(--text-muted);
  font-size: 12px;
  font-weight: 600;
}

.panel-status,
.empty-history {
  margin: 8px;
  color: var(--text-muted);
  font-size: 12px;
}

.panel-error {
  color: #f08a8a;
}

.application-item {
  display: flex;
  flex-direction: column;
  width: 100%;
  gap: 5px;
  margin-bottom: 4px;
  border: 1px solid transparent;
  border-radius: 6px;
  padding: 9px 8px;
  background: transparent;
  color: var(--text);
  text-align: left;
  cursor: pointer;
}

.application-item:hover,
.application-item-active {
  border-color: var(--border);
  background: #202530;
}

.application-name {
  overflow: hidden;
  font-size: 13px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.application-time {
  color: var(--text-muted);
  font-size: 10px;
}

.conversation-content {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 100%;
  overflow: hidden;
}

.conversation-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 18px 20px 14px;
  border-bottom: 1px solid var(--border);
}

.conversation-heading h1 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
}

.conversation-heading p {
  margin: 6px 0 0;
  font-size: 12px;
}

.history-label {
  color: var(--text-muted);
  font-size: 11px;
  white-space: nowrap;
}

.history-list {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: stretch;
  gap: 12px;
  min-height: 0;
  overflow: auto;
  padding: 16px 20px 24px;
}

.load-history-button {
  align-self: center;
  border: 1px solid var(--border);
  border-radius: 5px;
  padding: 6px 10px;
  background: var(--panel);
  color: var(--text-muted);
  font: inherit;
  font-size: 11px;
  cursor: pointer;
}

.load-history-button:disabled {
  cursor: wait;
  opacity: 0.6;
}

.message-row {
  max-width: min(760px, 92%);
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 10px 12px;
  background: #1b2029;
}

.message-user {
  align-self: flex-end;
  border-color: #30425c;
  background: #1b2737;
}

.message-ai {
  align-self: flex-start;
}

.message-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 7px;
  color: var(--text-muted);
  font-size: 10px;
}

.message-meta time {
  margin-left: auto;
}

.message-source {
  color: #8fb8ee;
}

.message-failure {
  color: #ff7777;
  font-weight: 700;
}

.message-canceled-tag {
  color: #9aa3b2;
  font-weight: 700;
}

.message-body {
  overflow-wrap: anywhere;
  color: var(--text);
  font-size: 13px;
  line-height: 1.65;
  white-space: pre-wrap;
}

.message-error {
  border-color: #9c3d46;
  background: #351d24;
}

.message-error .message-body {
  color: #ffb4b4;
}

.message-loading,
.generation-status,
.composer-hint {
  display: flex;
  align-items: center;
  gap: 7px;
  color: var(--text-muted);
  font-size: 11px;
}

.message-loading {
  margin-top: 8px;
}

.pulse-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #78a9ed;
  animation: pulse 1.1s ease-in-out infinite;
}

@keyframes pulse {
  50% {
    opacity: 0.35;
    transform: scale(0.75);
  }
}

.composer {
  flex: 0 0 auto;
  border-top: 1px solid var(--border);
  padding: 12px 16px;
  background: var(--panel);
}

.composer-input {
  display: block;
  box-sizing: border-box;
  width: 100%;
  resize: vertical;
  border: 1px solid var(--border);
  border-radius: 7px;
  padding: 10px;
  background: #10141b;
  color: var(--text);
  font: inherit;
  font-size: 13px;
  line-height: 1.5;
}

.composer-input:focus {
  border-color: #526785;
  outline: none;
}

.composer-input::placeholder {
  color: var(--text-muted);
}

.composer-footer {
  display: flex;
  min-height: 34px;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 7px;
}

.send-button {
  border: 1px solid #4779bb;
  border-radius: 5px;
  padding: 6px 13px;
  background: #315d96;
  color: #fff;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.send-button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.cancel-button {
  border: 1px solid #7a4a4a;
  border-radius: 5px;
  padding: 6px 13px;
  background: transparent;
  color: #e08f8f;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.preview-stack {
  display: flex;
  height: 100%;
  min-height: 0;
  flex-direction: column;
}

.preview-stage {
  flex: 1;
  min-height: 0;
}

.task-panel {
  display: flex;
  flex-direction: column;
  height: 214px;
  min-height: 214px;
  border-top: 1px solid var(--border, #23262d);
  background: var(--panel, #14161b);
}

.task-panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px 6px;
}

.task-refresh {
  border: 1px solid var(--border, #2a2d35);
  border-radius: 5px;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  font-size: 11px;
  padding: 3px 8px;
}

.task-refresh:hover {
  color: var(--text);
}

.task-list {
  flex: 1;
  min-height: 0;
  margin: 0;
  padding: 0 10px 10px;
  overflow-y: auto;
  list-style: none;
}

.task-item {
  padding: 7px 8px;
  margin-bottom: 4px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.02);
}

.task-item-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.task-badge {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
  color: #9aa3b2;
  background: rgba(154, 163, 178, 0.14);
}

.task-status-running .task-badge,
.task-status-queued .task-badge {
  color: #e5c07b;
  background: rgba(229, 192, 123, 0.14);
}

.task-status-succeeded .task-badge {
  color: #8ec07c;
  background: rgba(142, 192, 124, 0.14);
}

.task-status-failed .task-badge {
  color: #e06c75;
  background: rgba(224, 108, 117, 0.14);
}

.task-time {
  color: var(--text-muted);
  font-size: 11px;
}

.task-cancel {
  margin-left: auto;
  border: 1px solid #7a4a4a;
  border-radius: 5px;
  background: transparent;
  color: #e08f8f;
  cursor: pointer;
  font-size: 11px;
  padding: 2px 8px;
}

.task-cancel:hover {
  background: rgba(224, 108, 117, 0.12);
}

.task-prompt {
  margin: 4px 0 0;
  display: -webkit-box;
  overflow: hidden;
  color: var(--text);
  font-size: 12px;
  line-height: 1.5;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.preview-frame-wrap {
  width: 100%;
  height: 100%;
}

.preview-frame {
  display: block;
  width: 100%;
  height: 100%;
  border: 0;
  background: #fff;
}

.preview-placeholder {
  display: flex;
  height: 100%;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 24px;
  color: var(--text-muted);
  text-align: center;
}

.preview-placeholder strong {
  color: var(--text);
  font-size: 14px;
}

.preview-placeholder p {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
}
</style>
