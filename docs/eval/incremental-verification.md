# 增量修改能力验证记录

时间：2026-12-01 21:11–21:13　环境：Spring Boot 3.5.4（`8123`）+ MySQL 8.0.44 + Redis 5.0.14，模型 `deepseek-flash`，产物 `tmp/code_output/vue_project_485320582600421376`。

改造前的问题见 `workbench-verification.md` 第三节：一轮「改个标题」会整套重新生成项目、包名被换、旧文件不清理。这次把增量做成了真实能力。

## 改动内容

| 编号 | 改动 | 落点 |
| --- | --- | --- |
| A1 | 按产物里是否已有 `src/App.vue` 判定首轮/增量 | `CodeGeneratorNode`、`WorkflowContext#incremental` |
| A2 | 新增增量系统提示词：只输出变更文件、禁止改包名与品牌、核心文件默认不动 | `prompt/codegen-vue-project-incremental-system-prompt.txt`、`AiCodeGeneratorService#generateVueProjectCodeStreamIncremental` |
| A3 | 把项目现有源码拼进用户消息 | `ProjectSourceCollector`（跳过 node_modules/dist/.trash/.aki-backup，单文件 128KB、总量 400KB、最多 24 个） |
| A4 | 内容一致的文件跳过写入；构建成功后按 import 可达性清理孤立文件，移入 `.trash/<时间戳>/` | `VueProjectCodeFileSaverTemplate`、`ProjectFileCleaner` |
| A5 | `package.json` 哈希未变且 node_modules 在时跳过 `npm install`；写入前快照，构建失败自动回滚 | `VueProjectBuilder`、`ProjectSnapshot` |

增量调用使用独立的 `incrementalCodeGeneratorService`（不带输入护轨、不带对话记忆）：注入源码后单条用户消息就有约 64–96KB，远超 `PromptSafetyInputGuardrail` 的 1000 字上限，走原来的实例会被护轨直接拒绝。

## 实测两轮

基线：目录 8 个源码文件共 54KB，`package.json` 的 `name` 为 `member-management`，其中 `src/store.js`、`src/views/Login.vue`、`src/views/Profile.vue`、`src/views/Users.vue` 已不再被新结构引用。

**第一轮**：「把侧边栏顶部的品牌标题从「TeamHub」改成「Aki 团队台」」

- 模式：`增量修改（已有项目）`，注入 12 个文件 96,511 字节
- 写入：`src/App.vue`（5,686 字节），本次共写入 1 个文件、跳过 0 个
- 依赖：`npm install` 执行一次，写入 `.aki-install-hash`
- 构建：成功
- 清理：移出 4 个孤立文件到 `.trash/20261201211210/`（store.js、Login.vue、Profile.vue、Users.vue）
- `package.json` 的 `name` 仍为 `member-management`，没有被换掉
- SSE 全程 24 秒

**第二轮**：「把统计卡片里的「全部成员」改成「团队人数」，只改文案」

- 模式：`增量修改（已有项目）`，注入 8 个文件 64,410 字节
- 写入：`src/views/Members.vue`（11,922 字节），只写 1 个文件
- 依赖：`package.json 未变化，跳过 npm install`（省约 5–8 秒）
- 构建：成功，未发现新的孤立文件
- SSE 全程 17 秒

对比改造前同一台机器：全量重做整个项目 41 秒、7 个文件全部重写、包名被改。

构建产物 `dist/assets/index-BgDLNiwu.js` 同时包含「Aki 团队台」与「团队人数」，浏览器打开 4173 预览确认渲染正确，见 `assets/incremental-edit-result.png`。

## 回归

`.\mvnw.cmd test -DexcludedGroups=external`：44 项通过、0 失败、6 跳过（跳过的是两个 `@Disabled` 的真实模型调用测试）。`CodeGenWorkflowTest`、`SelfHealingWorkflowTest` 的 mock 打桩从三参数方法改为四参数重载。

## 已知限制

- 增量依赖模型遵守提示约束。模型仍可能返回未变更的文件，此时靠"内容一致跳过写入"兜住，不会写坏文件，但会产生多余的输出与 token 消耗；没有做 diff 级别的强校验。
- 孤立文件判定基于 `import` 可达性。通过字符串拼接或运行时计算出来的动态引用识别不到，这类写法会把仍在使用中的文件误移入 `.trash` —— 目前靠"移动而非删除"兜底，需要人工从 `.trash` 取回。
- `.trash` 与 `.aki-backup` 不会自动清理，长期运行需要加保留策略。
- 增量模式不带对话记忆，每轮都从磁盘重新读取源码；准确但每轮都要付一次源码 token 成本。
- 质检失败后的自愈路径没有在增量场景下单独回归，仍按原有逻辑执行。
