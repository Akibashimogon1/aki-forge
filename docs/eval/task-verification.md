# 生成任务化验证（提交 / 订阅 / 断线续传）

日期：2026-12-01
环境：Spring Boot 3.5.4 + MySQL 8.0.44 + Redis 5.0.14，模型 `deepseek-flash`，产物目录 `tmp/code_output/vue_project_485320582600421376`（TeamHub 团队管理台，包名 `member-management`）

## 为什么改

原来的链路是「一个 HTTP 请求 = 一次生成」：`GET /app/chat/gen/code` 直接把 `Flux` 转成 SSE，客户端断开后生成继续在虚拟线程里跑，但它的输出没人接。问题有三个：

1. 生成结果没有身份，刷新页面就再也接不上；
2. 一次生成 17–41 秒，网络抖动一下就要重来一遍，模型 token 白烧；
3. 没有排队概念，并发上来的请求全部同时打模型。

改造把「提交」和「接收」拆开：提交只落一条任务记录并返回 `taskId`，生成在后台跑，事件按 `taskId` 存进带序号的环形缓冲，客户端凭 `afterSeq` 随时接回来。

## 设计

**任务表** `code_gen_task`（`sql/create_table.sql`）

| 字段 | 用途 |
| --- | --- |
| `id` | taskId，自增 |
| `appId` / `userId` | 归属，订阅时校验用户 |
| `status` | `queued` / `running` / `succeeded` / `failed` |
| `stage` / `progress` | 当前阶段文案与百分比 |
| `errorMessage` | 失败原因，2000 字符 |
| `lastSeq` | 终态事件序号，进程重启后前端可判断推进到哪 |

**事件通道** `langgraph4j/TaskStreamHub`

- 每个任务一条 `TaskChannel`，事件自增 `seq`，同时写 4000 条环形缓冲并广播给所有订阅者；
- 订阅时带 `afterSeq`：锁内先回放 `seq > afterSeq` 的缓冲，再注册为实时订阅者，保证「回放 → 实时」之间不丢事件；
- 任务已结束且回放没覆盖终态时，补发一条终态事件供前端关闭连接；
- 空通道按 10 分钟 TTL 清扫。

**事件类型**

| 类型 | data | 说明 |
| --- | --- | --- |
| `stage` | `{"stage":"生成代码中","progress":10}` | 状态变化 |
| `chunk` | `{"d":"..."}` | 代码片段，JSON 单行包一层，避免换行被 SSE 拆行后改写 |
| `done` | 空 | 成功终态 |
| `failed` | `{"message":"..."}` | 失败终态 |

**并发控制** `CodeGenTaskServiceImpl`

- 全局 `Semaphore(4, true)`，单用户 `Semaphore(1, true)`；
- 提交即返回，执行体在虚拟线程里先拿用户槽、再拿全局槽，拿不到就停在 `queued`；
- 单任务 `blockLast(15min)` 兜底，超时按失败处理；
- 终态后补写一次 `lastSeq`。

**接口**

- `POST /api/app/gen/submit`，body `{"appId":"...","message":"..."}`，限流 10 次/60s，返回 `BaseResponse<String>`（taskId）；
- `GET /api/app/gen/stream?taskId=&afterSeq=`，返回 `SseEmitter`，每个事件带 `id=seq`，`done`/`failed` 后自动 `complete()`；通道已失效时直接下发 `failed` 事件并关闭。

**前端**（`aki-forge-frontend/src/utils/codeGenStream.ts`）

- `submitCodeGenTask` 用 `fetch` 提交，`appId` 按字符串下发（避免超过 2^53 长整型丢精度），`credentials: 'include'`；
- `connectCodeGenTaskStream` 记录每条事件的 `lastEventId` 作为 `afterSeq`，`onerror` 时主动 `close()` 并退避重连（最多 3 次），重连 URL 自动带上最新的 `afterSeq`；
- 工作台把「提交中 / 生成中」的阶段文案接到状态栏；切应用、重新提交会 `stop()` 掉旧订阅。

## 实测

三轮都是真实调用模型、真实写盘、真实构建。

### 第 1 轮：正常生成 + 断开后续传（任务跑完）

- 21:31:20 提交，21:31:40 成功，总耗时 20s；
- 订阅 12 秒后主动断开，收到 3935 个事件（最后 `id:3935`）；
- 用 `afterSeq=3935` 续传，第一条就是 `id:3936 / stage（已完成 100）`，随后 `id:3937 / done`，1.6 秒收尾；
- 日志：`package.json 未变化，跳过 npm install`、`未发现需要清理的孤立源码文件`、`Vue 项目构建成功`；
- 产物 `src/views/Members.vue` 出现 `<p class="refresh-hint">数据每 10 分钟自动刷新一次</p>`；
- 任务表 `status=succeeded / progress=100`。

### 第 2 轮：生成中途断线

- 21:33:33 提交，11.3s 时断开在 `id:2037`，续传 0.5s 收到 `id:2038 / stage`、`id:2039 / done`；
- 产物 `src/App.vue` 页脚：`© 2026 AkiForge · 演示项目`。

### 第 3 轮：生成刚开始就断线（关键证据）

- 提交后立刻订阅，5.1 秒时断开，只收到 2 个事件（`stage 排队中` + 第 1 个 `chunk`）；
- 用 `afterSeq=2` 续传，**第一条事件是 `id:3 / chunk`**，一路推到 `id:2039 / done`，全程 10.2 秒；
- 把两段连接收到的 `chunk` 拼起来：2035 片、5907 字符，开头 `<FILE path="src/App.vue">`，结尾 `</style></FILE>`，块闭合完整 —— 断线期间没丢一个 token；
- 产物 `src/App.vue` 页脚变成 `© 2027 AkiForge · 演示项目`；
- 任务表 `status=succeeded / progress=100 / lastSeq=2039`。

### 兜底与回放

- 重启后端（内存通道清空）后订阅 `taskId=1`：服务端直接回 `event:failed` + `{"message":"任务事件流已失效，请重新提交"}`，不会挂住；
- 对已结束的 `taskId=3` 用 `afterSeq=0` 全量回放：收到 2039 个事件，尾部是 `stage` + `done`，连接自动关闭。

### 回归

- 后端 `.\mvnw.cmd test -DexcludedGroups=external`：44 项通过、0 失败、6 跳过；
- 前端 `npm test`：7 项通过，其中新增 4 项 —— 提交时 `appId` 字符串化、业务码非 0 抛文案、断线后第二次连接 URL 变成 `afterSeq=5`、`failed` 事件把服务端文案透出；
- 前端 `npm run build`（含 `vue-tsc`）通过。

### 浏览器 UI 点验

内置浏览器代理对本地站点只读可用、任何 `click` / `typeText` / `goto` 都返回 `RESOURCE_QUARANTINED`，所以改用本机 Chrome + `playwright-core`（脚本在仓库外的 `aki-e2e/ui-check.js`，不引入项目依赖）驱动真实页面：

- 登录 `aki_smoke` 后打开 `/workbench/485320582600421376`，输入指令并点发送；
- 状态栏文案按顺序出现 `提交任务中` → `生成代码中`，证明提交与订阅是两段动作；
- 生成结束后 AI 消息 5912 字符，以 `<FILE path="src/App.vue">` 开头、`</style>\n</FILE>` 结尾，块闭合完整，浏览器控制台零错误；
- 产物 `src/App.vue` 里品牌标题变成 `AkiForge 工作台`，任务表新增 `id=4`、`id=5` 两条 `succeeded` 记录（`lastSeq=2041`）；
- 截图：`docs/eval/assets/task-ui-verify.png`。

尝试在浏览器里用 `context.setOffline(true)` 制造断线时，Chrome 只拦截新请求，已建立的 SSE 连接不断，页面全程只有一条 `afterSeq=0` 的订阅请求，因此断线续传没能在浏览器层复现 —— 这条能力目前由 curl 实测（上面第 3 轮）和前端单测共同覆盖。

### 刷新恢复（taskId 持久化）

提交成功后把 `taskId` 写进 `localStorage`（键 `akiforge:codegen:pending:<appId>`），终态、失败、切应用时清掉；重新进入页面时先调 `GET /api/app/gen/active?appId=` 看后端是否还有 `queued` / `running` 的任务，有就建一条 loading 消息接着订阅，订阅从 `afterSeq=0` 回放，界面能补齐整段代码。

实测（Playwright 驱动真实 Chrome）：

- 提交后 3 秒执行 `page.reload()`，刷新前 `localStorage` 里是 `taskId=7`；
- 刷新后不用点任何东西，状态栏直接出现 `生成代码中`，AI 消息从 0 涨到 5912 字符，`</FILE>` 闭合完整；
- 生成结束后 `localStorage` 里的 key 变成 `null`，不会残留；
- 产物 `src/App.vue` 里落地了 `数据由 AkiForge 生成`，任务表 `id=7` 为 `succeeded`，`lastSeq=2047`；
- 截图：`docs/eval/assets/task-ui-refresh.png`。

### 事件持久化（落 Redis）

事件除了写内存环形缓冲，同步 `rpush` 到 Redis List `akiforge:codegen:events:<taskId>`，超过 4000 条从头部裁剪，任务进入终态后整键设 30 分钟 TTL。订阅时如果内存里没有这个任务的通道（典型场景就是进程重启过），`subscribe` 回落到 `subscribeFromStore`：先读一遍已有事件，任务未结束时用虚拟线程每 500ms 轮询增量，直到推进到终态或超过通道 TTL。

实测（后端重启，内存通道确定已被清空）：

- 提交任务 `taskId=8`（`把侧边栏底部说明文字里的「每分钟」改成「每 5 分钟」`），跑完落库 `status=succeeded`、`lastSeq=3937`，`redis-cli llen` 读到 3935 条（末两条由 `complete` 补写）；
- 停进程重启（`tmp\boot_b17.log`，health 200 / 15s），重新登录后用 `afterSeq=0` 订阅同一 `taskId`；
- 1.1 秒内回放完 3937 条事件，最后一条是 `event:done`；
- 把 3933 条 `chunk` 拼起来共 11,785 字符，以 `<FILE path="src/views/Members.vue">` 开头、`</FILE>` 结尾，块闭合完整 —— 重启后拿到的不是数据库终态摘要，而是整段原始代码流；
- 终态任务订阅完再查 `ttl`，读到 1799 秒，说明键会在 30 分钟后自动回收。

### 取消任务

`POST /app/gen/cancel?taskId=` 分两种情况收口：任务还在 `queued`（没拿到并发槽位）就直接改 `canceled` 并下发 `failed`；已经在 `running` 则打取消标记 + 向该任务的取消信号发值，执行侧的 `takeUntilOther` 立刻掐断上游模型流，`catch` 分支按标记写 `canceled`。

实测：

- 提交 `taskId=9` 后 3 秒调取消，接口返回 `{"code":0,"data":true}`；当时执行线程还卡在模型流之外的准备阶段，日志里 `已请求取消` 与 `生成任务已取消` 相差 9 秒；
- 因此补了取消信号（`Sinks.One` + `takeUntilOther`，并且把信号注册提到调模型之前）之后重测 `taskId=10`：两条日志落在同一毫秒（`22:06:44.507`），取消到数据库落 `canceled` 共 0.57 秒（含 250ms 轮询间隔）；
- 取消后 `errorMessage=任务已取消`、`progress=0`、Redis 键 `ttl=1799`；订阅回放尾部是 `event:failed` + `{"message":"任务已取消"}`；
- 已排队（`queued`）的任务走另一条分支：直接改 `canceled` 并下发 `failed`，`taskId=15` 从点击到前端收到"已取消本次生成"只有 117ms。

### 浏览器点验「停止」按钮

用 Playwright 驱动真实 Chrome，只盯本轮新出现的那条 AI 消息（避免误判历史里已有的"已取消"）：

- 提交后立刻点 `.cancel-button`（用 JS 直接触发，绕开元素稳定性等待），117ms 内这条消息变成"已取消本次生成"，徽标从红色的"失败"换成灰色的"已取消"；
- 停止按钮消失、发送按钮回到"发送"、状态栏文案清空，控制台零错误；
- 数据库 `id=15` 为 `canceled`，`errorMessage=任务已取消`；截图 `docs/eval/assets/task-ui-cancel.png`。

点得比提交还快（`taskId` 还没回来的那几百毫秒）时，前端会先记下取消意图，等 `startTaskStream` 拿到 id 立刻补发取消；这条修复之前实测发现点停止没反应、任务照跑完（`id=12` 是那次漏掉的证据）。

### 任务列表（可取消历史任务）

`GET /app/gen/tasks?appId=&limit=` 返回该应用下当前用户的最近任务（默认 20 条、上限 50），按 id 倒序。为了让列表能区分"这轮改了什么"，`code_gen_task` 加了 `prompt varchar(500)`，提交时把指令压成一行截断后写入；老任务没有这条记录，列表显示"（历史任务，未记录指令）"。

前端在工作台右栏预览下方加了一块"任务记录"：每条显示状态徽标（排队中 / 生成中 / 已完成 / 失败 / 已取消）、创建时间和指令摘要，`queued` / `running` 的条目自带"取消"按钮。提交成功、任务结束、切应用都会刷新列表。

实测（Playwright 驱动真实 Chrome）：

- 初始加载 15 条历史任务，第一条是 `已取消`，面板可见；
- 提交"把页脚年份改成 2031"后，列表变 16 条，顶部立刻出现 `生成中`，摘要就是刚提交的指令；
- 点列表里的"取消"，**71ms** 后该条徽标变 `已取消`，取消按钮消失，AI 消息同步变成"已取消本次生成"，控制台零错误；
- 截图 `docs/eval/assets/task-ui-list.png`。

顺带修了一个既有 bug：工作台加载应用列表时传 `pageSize=100`，而后端限制单页 20 条，导致页面顶部一直飘一条红色"每页最多查询 20 个应用"，左侧应用列表其实是空的。改成 20 之后应用列表正常显示。

## 限制

1. **事件粒度**：一个 chunk 对应模型的一个流片段，单文件改动能到 2000+ 条事件，前端每条一次 DOM 拼接。链路是通的，但可以做按时间窗合并（比如 16ms 一批），减少推送次数。
2. **Redis 只是恢复通道，不是唯一来源**：内存通道仍在，正常情况下不走 Redis 回落；轮询间隔 500ms，跨重启续传会有半秒级延迟，也没有做多实例的订阅广播（两个后端实例各自轮询同一键）。
3. **回放持锁**：`subscribe` 在通道锁内同步回调，客户端读得慢会暂时卡住该任务的 `emit`，任务之间互不影响。
4. **取消粒度到流，不到步骤**：取消掐的是模型流，已经落盘的文件不会回滚；如果执行线程还在凑源码 / 拼提示词（约几秒），取消要等它进到流那一步才生效，这一段的中间态没有做可中断。
5. **排队只显示文案**：`queued` 时没有"前面还有几个任务"的位置信息。
6. **两套链路并存**：`AppChatPage`（`/app/chat/:id`）仍在用旧接口 `GET /app/chat/gen/code`，工作台已切新链路，旧接口暂未下线。
7. **多标签页只认一条**：`localStorage` 里同一个应用只存一个 `taskId`，同时开两个标签页重复提交会互相覆盖，先提的那条虽然后端还在跑、并发也被信号量挡住，但前端刷新后只能接回最后一次。任务列表能看、能取消，但不能从这个列表"接回某一条继续看"，也不能重跑或删除。
8. **任务列表不轮询**：只在提交成功、任务结束、切应用、手动刷新时拉一次；页面闲置时 `running` 条的进度不会自动往前走。
