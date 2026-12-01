# AkiForge

[![build](https://github.com/Akibashimogon1/aki-forge/actions/workflows/build.yml/badge.svg)](https://github.com/Akibashimogon1/aki-forge/actions/workflows/build.yml)

**把 LLM 生成的应用真正跑起来、验起来、管起来的 AI 代码生成平台。**

大多数"AI 生成网页"项目停在"聊天框吐出一段 HTML"。AkiForge 关注的是吐出来之后的事：产物能不能构建、结构对不对、失败了会不会重试、改动之后效果是变好还是变坏——这些问题都要有可测量的答案。

---

## 和同类项目的区别

| 常见做法 | AkiForge 的做法 |
| --- | --- |
| 一次模型调用直接吐代码 | LangGraph4j 多节点工作流：提示词增强 → 类型路由 → 代码生成 → 质量检查 → 工程构建 |
| 只会生成单页 HTML | 同时生成单页 HTML 与完整 Vue 3 工程，后者自动完成 `npm install` + `build` |
| 生成完就结束，失败静默 | 质检失败自动重试，重试上限后**明确抛错**，不让失败伪装成成功 |
| 靠感觉说"效果变好了" | 自建 B01–B11 评测集，改造前后用同一把尺子量，报告落 CSV |

---

## 核心能力与实测数据

| 能力 | 实现方式 | 实测结果 |
| --- | --- | --- |
| 类型路由 | 规则路由，关键词按 VUE > MULTI_FILE > HTML 优先级判定 | 咖啡店需求 → HTML；带登录、侧边栏、权限的需求 → Vue 工程；"订单查询"曾被误判为 Vue，规则收窄后回到 HTML |
| 单页生成 | SSE 流式输出，逐片推送 | 10 条用例 10 条成功，平均 26.8s，中位 25.6s，单文件 14.9–32.3 KB |
| Vue 工程生成 | 一次性 `<FILE path="...">` 结构化输出，落盘后自动构建 | 40.8s 完成，9 个源码文件，零工具调用，`dist/index.html` 产出成功 |
| 质量检查 | 规则质检：长度、`<html>`/`<body>` 闭合、外链图片、未闭合标签 | 单次检查 13ms，失败进入重试分支 |
| 构建自愈 | 构建失败 → 读错误日志 + 源码 → 模型定点重写 → 二次构建 | 真实触发验证：注入非法语句后自动修好，`dist` 重新产出，见 `docs/eval/self-heal-verification.md` |
| 评测 | `EvalRunner` 顺序执行用例，输出 CSV 报告 | 全量 11 条：11/11 成功，中位 21.1s，报告落 `docs/eval/report-20261201-181050.csv` |

---

## 工作流结构

```text
START
  └─ prompt_enhancer      补全设计约束（纯 CSS / 内联 SVG / 禁外链图）
       └─ router          判定生成类型
            └─ code_generator     流式生成，首轮透传给前端
                 └─ code_quality_check
                      ├─ 通过 ─→ project_builder ─→ END
                      └─ 不通过（retryCount < 2）─→ 回到 code_generator
```

关键实现点：

- **流透传**：`WorkflowStreamRegistry` 用 `ConcurrentHashMap` + CAS 保证只有首轮生成内容透传到 SSE，重试轮次不重复刷屏。
- **路由不用模型**：让模型做分类时，它答完分类词会继续生成整页代码，把输出撑到截断。规则路由稳定且零延迟。
- **Vue 不用工具调用**：工具调用循环在实测中表现为 321 次 `writeFile`、4 分钟不结束、同一文件重写二十遍。改成一次性结构化输出后，同样的需求 40 秒交付。

---

## 技术栈

| 层 | 选型 |
| --- | --- |
| 后端 | Java 25、Spring Boot 3.5、LangGraph4j、Spring AI（DeepSeek） |
| 存储 | MySQL 8（MyBatis-Flex）、Redis |
| 通信 | SSE 流式推送、虚拟线程执行工作流 |
| 前端 | Vue 3、TypeScript、Vite、Ant Design Vue、Pinia |
| 工程 | Maven Wrapper、JUnit 5 + Mockito、GitHub Actions（JDK 25 + MySQL/Redis 容器）、规则化质量检查与评测脚本 |

---

## 快速开始

**环境要求**：JDK 25、MySQL 8、Redis、Node 20 以上。

1. 建库并初始化表结构：

```sql
-- 执行 sql/create_table.sql
```

2. 配置 `src/main/resources/application.yml` 中的数据源与 Redis 地址。

3. 设置模型密钥（环境变量，不写入代码）：

```powershell
$env:DEEPSEEK_API_KEY = "<your-key>"
```

密码加盐用的盐值走配置 `akiforge.security.password-salt`（默认 `aki`，可用环境变量 `AKIFORGE_PASSWORD_SALT` 覆盖）。换盐等于让所有存量密码哈希失效，已有账号需要重新注册或重置密码。

4. 启动后端（默认 `http://localhost:8123/api`）：

```powershell
.\mvnw.cmd spring-boot:run
```

5. 启动前端：

```powershell
cd aki-forge-frontend
npm install
npm run dev
```

健康检查：`GET /api/actuator/health`。

---

## 评测

评测集定义在 `docs/eval/cases.md`，共 11 条需求（B01–B11），每条都有最低通过标准。B01–B10 是 HTML 链路，B11 是唯一覆盖 Vue 工程与 `npm run build` 的用例。

触发方式：

```text
POST /api/eval/run
```

执行完成后在 `docs/eval/` 生成 `report-<时间戳>.csv`，字段为用例、实际类型、预期类型、耗时、是否成功、文件数、字节数、错误信息。实际类型由产物目录前缀反推，用于核对规则路由是否判对，不一致只打 WARN，不改判失败。

产物目录：`tmp/code_output/{html|multi_file|vue_project}_{appId}`。

### 实测（2026-12-01 全量）

| 指标 | 改造前基线 | 改造后（B01–B10 同口径） |
| --- | --- | --- |
| 链路成功率 | 9 / 10（90%） | 10 / 10（100%） |
| 平均耗时 | 41.7s | 26.8s |
| 中位耗时 | 25.2s | 25.6s |
| 结构要素命中 | 30 / 31（96.8%） | 38 / 39（97.4%） |
| 异常用例 B09 | 168.3s 且失败（误判 Vue + 写库超限） | 30.5s 且成功（判为 HTML 单文件） |

新增的 B11（Vue 工程）没有改造前基线，单列：**94.2s 成功，11 个源码文件、80,678 字节，`npm run build` 通过并产出 `dist`**。整轮 11 条报告见 `docs/eval/report-20261201-181050.csv`。

三点需要说清楚：一是平均耗时的下降主要由 B09 从 168.3s 失败变 30.5s 成功拉动，其余用例在 ±20% 内波动，属模型输出长度的随机性，不能当成"链路全面提速"；二是这里的"通过"只覆盖"服务端正常结束 + 产物落盘 + 结构要素静态命中"，点击、分页、倒计时这类交互行为没有真实点击验证，属于未覆盖项；三是 B11 只验证到"构建成功 + `dist` 存在"，没有打开 `dist` 页面点验路由与鉴权交互。逐条数据见 `docs/baseline.md`。

---

## 设计取舍（值得追问的部分）

1. **为什么把评测做成独立模块，而不是写在测试里**
   评测要能对着真实模型跑，测试必须能在无密钥环境跑。两者目标冲突，所以拆开：测试脱密钥、评测走真实链路。

2. **为什么质检失败重试上限后要抛异常**
   早先的实现里，质检失败重试耗尽会静默结束工作流，调用方看到的是"正常完成"。这会让评测成功率虚高，也会让用户拿到一份坏代码却以为成功。

3. **为什么统计产物时排除 `node_modules` 和 `dist`**
   否则 Vue 用例的"代码量"会变成几十 MB 的依赖体积，评测数据失去意义。

---

## 已知局限

- 生成产物目前落在本地目录直接运行，尚未做进程级隔离；静态资源与主站同源，已加 `nosniff`、`frame-ancestors`、`no-referrer` 三个响应头，但没有做独立域隔离。
- 自愈已覆盖"构建失败 → 读错误日志 → 定点重写 → 二次构建"（见 `docs/eval/self-heal-verification.md`），未覆盖语义错误与交互错误；且只允许写回已提供给模型的最多 6 个源码文件。
- 评测的"通过"仍是静态要素核对，交互行为没有真实点击验证。
- 前端工作台（`/workbench/:appId`）已落地三栏暗色布局与流式生成，已在真实浏览器完成长连接点验（`docs/eval/workbench-verification.md`）。生成链路已任务化：提交拿到 taskId，事件流按 taskId 订阅并按事件序号续传（`docs/eval/task-verification.md`）。第二轮起走增量模式：注入已有源码、只写变更文件、构建成功后清理未被引用文件（`docs/eval/incremental-verification.md`）；增量效果依赖模型遵守"只输出变更文件"的约束，没有做 diff 级强校验。
- 代码生成在虚拟线程中执行，前端工作台改走「提交任务 → 按 taskId 订阅事件流」：`POST /app/gen/submit` 立即返回 taskId，`GET /app/gen/stream` 带 `afterSeq` 回放缓冲区并续上实时推送，断线重连不丢代码块；`taskId` 落在 `localStorage`，刷新页面后会用 `GET /app/gen/active` 探测未完成任务并自动接回。事件同时写进 Redis List（`akiforge:codegen:events:<taskId>`，4000 条上限、终态后 30 分钟过期），进程重启后订阅会回落到 Redis 把整段事件重新推一遍，实测重启后仍能回放 3937 条事件、拿到完整的 `<FILE>` 块；`POST /app/gen/cancel` 通过取消信号掐断上游模型流，实测取消到落库 0.57 秒；工作台右栏有"任务记录"面板（`GET /app/gen/tasks`），按应用列出最近 20 条任务的状态与指令摘要，未结束的可以直接取消（细节见 `docs/eval/task-verification.md`）。一次 Vue 工程全量生成约 41 秒，增量修改约 17–24 秒。

---

## 架构改造对照

本仓库起步于一个开源教学脚手架，随后对生成主链路做了架构级重构：工作流取代串行调用、结构化输出取代文本抠取、加入规则路由与规则质检、补上构建自愈与评测体系。下表是改造前后的实际差别：

| 上游脚手架 | AkiForge |
|---|---|
| 生成流程在 controller 里串行调用 | 抽成 LangGraph4j 多节点工作流，节点可插拔、状态集中管理 |
| 只支持 HTML 单文件生成 | 增加 Vue3 工程生成，含 `npm install` / `npm run build`，产物落 `dist` |
| AI 自由文本输出再正则抠代码 | 改结构化输出，解析失败率下降 |
| 无生成类型判定 | 规则路由，关键词命中，不额外消耗 token |
| 无质量检查 | 规则质检（长度、标签闭合、外链图片），失败进重试分支 |
| 无构建自愈 | 构建失败读日志定点重写，有真实触发记录 |
| 无评测 | B01–B11 用例集、CSV 报告、生成类型核对 |

具体数据、失败案例和取舍理由见 `docs/baseline.md` 与 `docs/eval/`。第三方授权信息见根目录 `LICENSE`。
