# AkiForge

**把 LLM 生成的应用真正跑起来、验起来、管起来的 AI 代码生成平台。**

大多数"AI 生成网页"项目停在"聊天框吐出一段 HTML"。AkiForge 关注的是吐出来之后的事：产物能不能构建、结构对不对、失败了会不会重试、改动之后效果是变好还是变坏——这些问题都要有可测量的答案。

---

## 和同类项目的区别

| 常见做法 | AkiForge 的做法 |
| --- | --- |
| 一次模型调用直接吐代码 | LangGraph4j 多节点工作流：提示词增强 → 类型路由 → 代码生成 → 质量检查 → 工程构建 |
| 只会生成单页 HTML | 同时生成单页 HTML 与完整 Vue 3 工程，后者自动完成 `npm install` + `build` |
| 生成完就结束，失败静默 | 质检失败自动重试，重试上限后**明确抛错**，不让失败伪装成成功 |
| 靠感觉说"效果变好了" | 自建 B01–B10 评测集，改造前后用同一把尺子量 |

---

## 核心能力与实测数据

| 能力 | 实现方式 | 实测结果 |
| --- | --- | --- |
| 类型路由 | 规则路由，关键词按 VUE > MULTI_FILE > HTML 优先级判定 | 咖啡店需求 → HTML；带登录/侧边栏/权限的需求 → Vue 工程 |
| 单页生成 | SSE 流式输出，逐片推送 | 10 条用例 9 条成功，中位耗时 25.2s，结构要素命中 96.8% |
| Vue 工程生成 | 一次性 `<FILE path="...">` 结构化输出，落盘后自动构建 | 40.8s 完成，9 个源码文件，零工具调用，`dist/index.html` 产出成功 |
| 质量检查 | 规则质检：长度、`<html>`/`<body>` 闭合、外链图片、未闭合标签 | 单次检查 13ms，失败进入重试分支 |
| 评测 | `EvalRunner` 顺序执行用例，输出 CSV 报告 | 单条 50.4s，报告落 `docs/eval/report-*.csv` |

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
| 后端 | Java 21、Spring Boot 3.5、LangGraph4j、Spring AI（DeepSeek） |
| 存储 | MySQL 8（MyBatis-Flex）、Redis |
| 通信 | SSE 流式推送、虚拟线程执行工作流 |
| 前端 | Vue 3、TypeScript、Vite、Ant Design Vue、Pinia |
| 工程 | Maven Wrapper、JUnit 5 + Mockito、规则化质量检查与评测脚本 |

---

## 快速开始

**环境要求**：JDK 21、MySQL 8、Redis、Node 20 以上。

1. 建库并初始化表结构：

```sql
-- 执行 sql/create_table.sql
```

2. 配置 `src/main/resources/application.yml` 中的数据源与 Redis 地址。

3. 设置模型密钥（环境变量，不写入代码）：

```powershell
$env:DEEPSEEK_API_KEY = "<your-key>"
```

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

评测集定义在 `docs/eval/cases.md`，共 10 条需求（B01–B10），每条都有最低通过标准。

触发方式：

```text
POST /api/eval/run
```

执行完成后在 `docs/eval/` 生成 `report-<时间戳>.csv`，字段为用例、耗时、是否成功、文件数、字节数、错误信息。

产物目录：`tmp/code_output/{html|multi_file|vue_project}_{appId}`。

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

- 生成产物目前落在本地目录直接运行，尚未做进程级隔离。
- 自愈能力目前覆盖"质检失败 → 重新生成"，尚未覆盖"构建失败 → 定位错误行 → 定点修复"。
- 前端仍是传统控制台布局，计划重构为暗色 IDE 三栏工作台。

---

## 说明

本项目在开源脚手架基础上做过架构级重构：工作流接入生产主链路、生成链路改为结构化输出、引入规则路由与规则质检、补齐评测体系。原始许可见 `LICENSE`。
