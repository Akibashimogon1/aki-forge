import { createApp, h } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import WorkbenchLayout from '@/layouts/WorkbenchLayout.vue'
import router from './index'

describe('Workbench route and layout', () => {
  it('resolves the workbench app id and preserves existing app routes', () => {
    const workbench = router.resolve('/workbench/42')

    expect(workbench.name).toBe('工作台')
    expect(workbench.params.appId).toBe('42')
    expect(router.resolve('/app/chat/42').name).toBe('应用对话')
    expect(router.resolve('/app/edit/42').name).toBe('编辑应用')
  })

  it('renders the three panels and emits the preview refresh event', () => {
    const host = document.createElement('div')
    const onRefreshPreview = vi.fn()
    document.body.appendChild(host)

    const app = createApp({
      render: () =>
        h(
          WorkbenchLayout,
          {
            appName: '测试应用',
            accessUrl: 'http://localhost:8123/api/static/demo/',
            onRefreshPreview,
          },
          {
            applications: () => h('span', { class: 'test-applications' }, '应用列表'),
            conversation: () => h('span', { class: 'test-conversation' }, '历史对话'),
            preview: () => h('span', { class: 'test-preview' }, '预览区域'),
          },
        ),
    })
    app.mount(host)

    expect(host.querySelector('.test-applications')).not.toBeNull()
    expect(host.querySelector('.test-conversation')).not.toBeNull()
    expect(host.querySelector('.test-preview')).not.toBeNull()
    host.querySelector<HTMLButtonElement>('.refresh-button')?.click()
    expect(onRefreshPreview).toHaveBeenCalledOnce()

    app.unmount()
    host.remove()
  })
})
