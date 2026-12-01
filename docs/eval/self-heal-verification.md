# 自愈链路真实验证（2026-12-01）

自愈（`project_builder` 构建失败 → `self_healer` 调模型修复 → 再次构建）此前只有单元测试覆盖：用构造的 `BuildOutcome(false, "...")` 验证路由分支，没有一次真实构建失败被模型修好的记录。本文记录第一次真实触发与结果，以及过程中暴露的缺陷。

## 触发方式

`VueProjectBuilder` 支持一个默认关闭的故障注入开关：

```text
AKI_INJECT_BUILD_FAILURE=true
```

开启后，在 `npm install` 之后、`npm run build` 之前，向 `src/main.js` 末尾追加一行非法语句 `<<<injected-build-failure`，让构建真实失败。注入每个进程只执行一次，避免自愈后的二次构建被再次写坏。

## 采集环境

- 时间：2026-12-01 18:3x
- JDK 25（Microsoft OpenJDK 25.0.5.1）、Spring Boot 3.5.4
- 模型：deepseek-flash
- 需求原话：做个用户管理后台，要有登录页和侧边栏，管理员能看用户列表并分页，普通用户只能看自己的资料
- 生成类型：VUE_PROJECT（规则路由命中“登录”）

## 节点序列（取自服务端日志）

```text
提示词增强 → 智能路由 → 代码生成 → 代码质量检查 → 项目构建 → 自动修复 → 项目构建
```

关键日志：

```text
VueProjectBuilder : 故障注入：已向 src\main.js 追加非法语句，用于制造构建失败
ProjectBuilderNode: Vue 项目构建失败: ...
SelfHealerNode    : 执行节点: 自动修复
SelfHealerNode    : Vue 项目自动修复完成
VueProjectBuilder : 故障注入：本进程已注入过一次，本次跳过（避免把自愈后的构建再次写坏）
ProjectBuilderNode: Vue 项目构建成功，dist 目录: ...\vue_project_485320582600421376\dist
```

## 结果证据

| 检查项 | 结果 |
|---|---|
| 第二次构建 | 成功，`dist` 目录生成 |
| `dist/index.html` | 存在，`dist` 下 3 个文件 |
| `src/main.js` 末尾 | 注入的 `<<<injected-build-failure` 已被删除，恢复为 `createApp(App).use(router).mount('#app')` |
| SSE 响应 | 249,833 字节，含 `event:done`，无 `business-error` |
| 自愈次数 | `healCount = 1` |

## 过程中暴露的三个真实缺陷

这次验证不是一次通过，前三轮分别被三个此前未被发现的缺陷挡住。它们都不会被单测发现，因为单测用的是 mock。

| # | 现象 | 根因 | 修复 |
|---|---|---|---|
| 1 | 自愈抛 `Value for the variable 'isAdmin ? '管理员' : '普通用户'' is missing` | LangChain4j 默认用 Mustache 渲染 prompt，自愈 prompt 里 `App.vue` 的 `{{ }}` 被当成模板变量 | 注册 `NoOpPromptTemplateFactory`（SPI），prompt 原样发送 |
| 2 | 自愈抛 `输入内容过长，不要超过 1000 字` | `PromptSafetyInputGuardrail` 对自愈 prompt 也生效，而自愈 prompt 必然带源码 | 自愈改用专用无护轨服务 `selfHealerCodeGeneratorService` |
| 3 | 自愈抛 `修复输出包含未提供的文件: src/views/LoginView.vue` | 模型修复时顺手改了未读取的文件，`validateRepairFiles` 整批拒绝 | 丢弃越界文件、保留合法修复，全部越界才失败 |

第 1 条的影响面最大：只要工程里存在 Vue 插值（几乎必然），自愈就完全不可用。前两轮的失败日志都在 `tmp/boot_heal*.log` 里。

## 边界说明

1. 注入只在进程内第一次构建生效，重启后重置，属于一次性验证工具，默认关闭。
2. 本次只验证“构建失败能被修好”，没有验证“语义错误能被修好”（例如页面能编译但交互写错）。后者超出了构建日志的范围。
3. 自愈只允许写回已提供给模型的文件（最多 6 个源码文件），因此它修不了未被读取的文件，这是有意的安全边界。
