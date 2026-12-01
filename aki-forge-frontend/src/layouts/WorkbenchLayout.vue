<script setup lang="ts">
import { ref } from 'vue'

defineProps<{
  appName: string
  accessUrl: string
}>()

const emit = defineEmits<{
  'refresh-preview': []
}>()

const previewDrawerOpen = ref(false)

function refreshPreview() {
  emit('refresh-preview')
}
</script>

<template>
  <main class="workbench">
    <header class="workbench-toolbar">
      <strong class="toolbar-app-name">{{ appName }}</strong>
      <div class="toolbar-actions">
        <span class="access-url">
          <span class="access-url-label">访问 URL</span>
          <span class="access-url-value">{{ accessUrl || '未部署' }}</span>
        </span>
        <button class="toolbar-button refresh-button" type="button" @click="refreshPreview">
          刷新预览
        </button>
        <button
          class="toolbar-button preview-toggle-button"
          type="button"
          :aria-expanded="previewDrawerOpen"
          @click="previewDrawerOpen = !previewDrawerOpen"
        >
          打开预览
        </button>
      </div>
    </header>

    <div class="workbench-columns">
      <aside class="applications-panel">
        <slot name="applications" />
      </aside>
      <section class="conversation-panel">
        <slot name="conversation" />
      </section>
      <aside class="preview-panel" :class="{ 'preview-panel-open': previewDrawerOpen }">
        <div class="preview-panel-heading">
          <strong>预览</strong>
          <button
            class="toolbar-button preview-close-button"
            type="button"
            aria-label="关闭预览"
            @click="previewDrawerOpen = false"
          >
            关闭
          </button>
        </div>
        <div class="preview-panel-content">
          <slot name="preview" />
        </div>
      </aside>
    </div>

    <button
      v-if="previewDrawerOpen"
      class="preview-backdrop"
      type="button"
      aria-label="关闭预览"
      @click="previewDrawerOpen = false"
    />
  </main>
</template>

<style scoped>
.workbench {
  --bg: #0f1115;
  --panel: #161a21;
  --border: #262b36;
  --text: #e6e9ef;
  --text-muted: #8b93a3;

  width: 100%;
  height: 100vh;
  height: 100dvh;
  overflow: hidden;
  background: var(--bg);
  color: var(--text);
  isolation: isolate;
}

.workbench-toolbar {
  box-sizing: border-box;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  height: 44px;
  padding: 0 14px;
  border-bottom: 1px solid var(--border);
  background: var(--panel);
}

.toolbar-app-name {
  overflow: hidden;
  font-size: 13px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.toolbar-actions,
.access-url {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.access-url {
  color: var(--text-muted);
  font-size: 12px;
}

.access-url-value {
  overflow: hidden;
  max-width: 38vw;
  color: var(--text);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.toolbar-button {
  flex: 0 0 auto;
  border: 1px solid var(--border);
  border-radius: 5px;
  padding: 5px 9px;
  background: #202530;
  color: var(--text);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.toolbar-button:hover {
  border-color: #465064;
  background: #282e3a;
}

.preview-toggle-button,
.preview-close-button {
  display: none;
}

.workbench-columns {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr) 40%;
  height: calc(100% - 44px);
  min-height: 0;
}

.applications-panel,
.conversation-panel,
.preview-panel {
  min-width: 0;
  min-height: 0;
  background: var(--panel);
}

.applications-panel {
  overflow: auto;
  border-right: 1px solid var(--border);
}

.conversation-panel {
  overflow: auto;
  border-right: 1px solid var(--border);
}

.preview-panel {
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.preview-panel-heading {
  display: flex;
  flex: 0 0 42px;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px;
  border-bottom: 1px solid var(--border);
  color: var(--text);
  font-size: 12px;
}

.preview-panel-content {
  flex: 1;
  min-height: 0;
  background: var(--bg);
}

.preview-backdrop {
  display: none;
}

@media (max-width: 1279px) {
  .workbench-columns {
    grid-template-columns: 240px minmax(0, 1fr);
  }

  .preview-toggle-button {
    display: inline-block;
  }

  .preview-panel {
    position: fixed;
    z-index: 20;
    top: 44px;
    right: 0;
    bottom: 0;
    width: min(640px, 88vw);
    border-left: 1px solid var(--border);
    box-shadow: -16px 0 40px rgb(0 0 0 / 35%);
    transform: translateX(100%);
    transition: transform 180ms ease;
  }

  .preview-panel-open {
    transform: translateX(0);
  }

  .preview-close-button {
    display: inline-block;
  }

  .preview-backdrop {
    position: fixed;
    z-index: 19;
    inset: 44px 0 0;
    display: block;
    width: 100%;
    border: 0;
    background: rgb(0 0 0 / 55%);
  }
}

@media (max-width: 640px) {
  .workbench-toolbar {
    padding: 0 9px;
  }

  .toolbar-actions {
    gap: 6px;
  }

  .access-url-label {
    display: none;
  }

  .access-url-value {
    max-width: 30vw;
  }

}
</style>
