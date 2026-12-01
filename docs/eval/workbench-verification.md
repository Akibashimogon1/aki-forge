# 工作台真实点验记录

记录时间：2026-12-01　环境：本地 Windows，Spring Boot 3.5.4（`8123`）+ MySQL 8.0.44 + Redis 5.0.14，模型 `deepseek-flash`，前端 Vite dev `5173`，产物预览 `4173`。

这份记录只写实际跑过的东西，没跑的部分在末尾单列。

## 一、点验前修复的缺陷

第一次进入 `/workbench/485320582600421376` 时页面提示「应用 ID 无效」，应用信息、历史对话、输入框全部不可用。

排查过程：

- 浏览器内同源请求 `/api/app/get/vo?id=485320582600421376` 返回 `code: 0`，`data.id` 为字符串 `"485320582600421376"`，说明后端正常（Long 已序列化为字符串）。
- 故障点在 `WorkbenchPage.vue`：`const appId = computed(() => Number(route.params.appId))`。`485320582600421376` 超过 `Number.MAX_SAFE_INTEGER`（9.007e15），`Number()` 转换后精度丢失，后续 `Number.isSafeInteger` 校验必然为 `false`，于是直接走到「应用 ID 无效」分支。
- 对照 `AppChatPage.vue` 一直按字符串处理（`route.params.id as string`），所以聊天页没有这个问题。

修复：`appId` 改为 `String(route.params.appId ?? '')`，校验换成纯数字正则（`isValidAppId`），`loadCurrentApp` / `loadHistory` 参数改为 `string`，模板里的选中判断改成 `String(application.id) === appId`。改动只在前端，`npm run build`（含 `vue-tsc`）26.94s 通过。

## 二、点验结果

### 1. 页面加载

修复后重新进入 `http://localhost:5173/workbench/485320582600421376`：

- 顶部显示应用名「做个用户管理后台，要有登」
- 历史对话区加载出两条记录：用户初始提示词（18:31:43）、AI 回复全文含 `<FILE path="index.html">` 内容（18:33:17）
- 左侧应用列表按 `createTime` 倒序加载
- 输入框可用，「访问 URL 未部署」「应用尚未部署」符合 `deployKey` 为空的实际状态

### 2. 流式生成（真实 SSE）

输入「把侧边栏的标题从「用户列表」改成「成员管理」」后发送，观察到的前端行为：

- 立即新增一条用户消息与一条 AI 消息，AI 消息显示「正在生成…」
- 输入框置灰、按钮变「生成中」并禁用，`isGenerating` 状态生效
- 服务端日志时间轴（`tmp/boot_p4.log`）：

| 时间 | 节点 |
| --- | --- |
| 20:27:36.915 | 提示词增强，增强后 161 字符 |
| 20:27:36.926 | 智能路由：类型已预置 `vue_project`，跳过 AI 路由 |
| 20:27:36.939 | 代码生成开始，为 `appId 485320582600421376` 创建 AI 服务实例 |
| 20:28:03.158 | 文件写入完成（index.html / package.json / vite.config.js / main.js / App.vue / Members.vue / Dashboard.vue） |
| 20:28:10.675 | `npm install` 成功（7s） |
| 20:28:14.258 | `npm run build` 成功（4s） |
| 20:28:14.276 | 代码生成节点完成 |
| 20:28:16.481 | 代码质检通过 |
| 20:28:16.499 | 项目构建节点完成 |

全链路 41 秒，一次跑通，无重试、无自愈触发。

- 落库证据（`chat_history`）：20:27:36 写入 user 消息，20:28:16 写入 ai 消息（`id 485349912512659456`），与前端消息流一致。
- 产物证据：`dist/assets/index-CsjSstHa.js` 含「成员管理」，`src/App.vue:57` 菜单项 `{ path: '/members', title: '成员管理', icon: '👥' }`。
- 预览证据：刷新 `http://localhost:4173/` 后页面即为新产物（标题「成员管理」，见 `assets/workbench-stream-preview.png`）。

### 3. 权限与越权（B11 产物）

同一产物上另外验证过一遍：

- 管理员 `admin/admin123` 登录 → 用户列表 20 条、分页 4 页、角色筛选「管理员」收敛为 2 条、翻页按钮禁用
- 普通用户 `user/user123` 登录 → 只进个人资料页，提示无权限查看列表
- 手动 `goto('/#/app/users')` 被路由守卫拦回 `#/app/profile`

截图：`assets/b11-admin-user-list.png`、`assets/b11-user-profile.png`。

## 三、点验发现的第二个缺陷（未修）

单轮指令「把侧边栏标题改成成员管理」，结果不是增量修改，而是**整套项目重新生成**：

- `package.json` 的 `name` 从 `user-admin-console` 变成 `member-management`
- 新产出 `views/Members.vue`、`views/Dashboard.vue`、`App.vue`（5680 字节，品牌改为 TeamHub）
- 原有 `views/Users.vue`、`views/Login.vue`、`views/Profile.vue`、`store.js` 仍留在目录里，未被清理也未被引用

原因：代码生成节点只把本轮提示词交给模型，没有注入已生成的源码；写文件的保存器只覆盖本次产出的文件，不删旧文件。后果是「对话式改代码」在观感上像换了个人重做项目，残留文件还会让后续构建与人工审查产生困惑。

这是产品能力缺口，不是本次能顺手补的小改动，已写入 README 已知局限，未在 P4 内修复。

## 四、未覆盖

- 部署链路（`/static/:deployKey` 与「访问 URL」）未点验：本产物 `deployKey` 为空，未做部署。
- SSE 断线重连（`onReconnect`）未构造真实断网场景验证。
- 生成为同步阻塞式（41s 期间请求一直挂住），未验证多用户并发下的线程池表现。
- CI 已在 GitHub Actions 真跑：run #1（`983100c`）78 秒通过，run #2（`86219ad`）把 `-q` 去掉后日志里能看到 `Tests run: 44, Failures: 0, Errors: 0, Skipped: 6` 与 `BUILD SUCCESS`，MySQL / Redis 两个 service 容器、建表步骤、JDK 25 与 surefire 报告上传全部在 CI 里完成；入口是 https://github.com/Akibashimogon1/aki-forge/actions 。
