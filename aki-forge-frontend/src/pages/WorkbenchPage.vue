<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getAppVoById, listMyAppVoByPage } from '@/api/appController'
import { listAppChatHistory } from '@/api/chatHistoryController'
import { API_BASE_URL } from '@/config/env'
import WorkbenchLayout from '@/layouts/WorkbenchLayout.vue'

interface WorkbenchMessage {
  id?: number
  type: 'user' | 'ai'
  content: string
  createTime?: string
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

const appId = computed(() => Number(route.params.appId))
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
      pageSize: 100,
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

async function loadCurrentApp(id: number, requestId: number) {
  appError.value = ''
  try {
    const response = await getAppVoById({ id })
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

async function loadHistory(id: number, requestId: number, loadOlder = false) {
  if (historyLoading.value) {
    return
  }
  historyLoading.value = true
  historyError.value = ''
  try {
    const response = await listAppChatHistory({
      appId: id,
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
  if (Number.isSafeInteger(appId.value) && appId.value > 0) {
    await loadHistory(appId.value, activeRequest.value, true)
  }
}

function openApplication(id: number | undefined) {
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

watch(
  appId,
  (id) => {
    const requestId = ++activeRequest.value
    currentApp.value = undefined
    messages.value = []
    lastCreateTime.value = undefined
    hasMoreHistory.value = false
    historyLoading.value = false
    appError.value = ''
    historyError.value = ''

    if (!Number.isSafeInteger(id) || id <= 0) {
      appError.value = '应用 ID 无效'
      return
    }
    void loadCurrentApp(id, requestId)
    void loadHistory(id, requestId)
  },
  { immediate: true },
)

onMounted(() => {
  void loadApplications()
})
</script>

<template>
  <WorkbenchLayout :app-name="appName" :access-url="previewUrl">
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
          :class="{ 'application-item-active': application.id === appId }"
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

        <div class="history-list">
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
            :class="`message-${message.type}`"
          >
            <div class="message-meta">
              <strong>{{ message.type === 'user' ? '用户' : 'AI' }}</strong>
              <time>{{ formatTime(message.createTime) }}</time>
            </div>
            <div class="message-body">{{ message.content }}</div>
          </article>
        </div>
      </section>
    </template>

    <template #preview>
      <div v-if="previewUrl" class="preview-frame-wrap">
        <iframe :src="previewUrl" :title="`${appName} 预览`" class="preview-frame" />
      </div>
      <div v-else class="preview-placeholder">
        <strong>{{ appError ? '无法加载应用信息' : '应用尚未部署' }}</strong>
        <p>{{ appError || '部署后，页面预览会显示在这里。' }}</p>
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
  min-height: 100%;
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
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 7px;
  color: var(--text-muted);
  font-size: 10px;
}

.message-body {
  overflow-wrap: anywhere;
  color: var(--text);
  font-size: 13px;
  line-height: 1.65;
  white-space: pre-wrap;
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
