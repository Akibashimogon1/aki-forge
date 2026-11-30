# Copilot 分步改造提示词（第一批：Step 0–6）

> 配套文档：`项目改造方案.md`（v2 定稿）
> 这批覆盖 W1–W2 的前半段：接通模型 → 建基线 → 改名 → 砍冗余 → 换截图方案 → 搭评测骨架。
> 之后的 Step 7（沙箱）、Step 8（自愈闭环）、Step 9（前端重构）**等这批跑完再给**，因为它们依赖这批改动后的真实代码状态，现在写出来也落不了地。

---

## 用之前先看这几条

1. **每个 Step 开一个全新的 Chat 会话。** 不要在上一个 Step 的会话里接着问，上下文一混 Copilot 就会把已经删掉的代码又补回来。
2. **用 Agent / Edit 模式**，不是行内补全。它能跨文件读写，才做得了这种结构性改动。
3. **每条 prompt 都内置了"先出计划"，别跳过。** 它列出的文件清单你要扫一眼，尤其是"受影响文件数"跟你预期差很多的时候——那通常是它找错了位置。
4. **每完成一个 Step 就 commit 一次。** 出问题直接 `git restore` 回来，比逐行排查快十倍。
5. **项目里有一处硬骨头**：`src/main/java/dev/langchain4j/**` 是作者内嵌的补丁源码（支撑推理模型流式输出）。任何 Step 都不许动它，也不许升级 LangChain4j 版本。
6. 预置一条 `.github/copilot-instructions.md`（内容见文末），Copilot 每次会话都会自动读，能省掉反复强调规矩。

---

## 步骤地图

| Step | 目标 | 预估 | 验收 |
| --- | --- | --- | --- |
| 0 | 接通 DeepSeek，模型名换新，路由模型迁走 | 1h | 应用能启动，`/health` 正常 |
| 1 | 建 git 基线 + 评测用例集 | 1h | 有 10 条用例与基线模板 |
| 2 | 项目改名（包名/artifactId/前端） | 3h | `mvnw.cmd compile` 0 错误 |
| 3 | 删教学 demo + 整套图片素材子图 | 3h | 编译通过，工作流能跑 |
| 4 | 删管理后台 + 广场审核 | 3h | 前后端都能起，无 404 |
| 5 | Selenium 截图换 Playwright | 2h | 生成应用后能截到图 |
| 6 | 评测 Runner 骨架 | 4h | 一条命令跑完 10 条用例出分数 |

---

## Step 0 · 接通 DeepSeek

```text
你是我的 Java 后端配对工程师。项目：Spring Boot 3.5.4 + Java 21 + LangChain4j 1.1.0 + LangGraph4j 1.6.0-rc2 的 AI 应用生成平台，根目录 C:\Users\akiba\yu-ai-code-mother。

这一步只做"把模型接入改成真实可用"，不许碰任何业务逻辑。

请先自己读一遍这三个文件确认现状，不要凭记忆假设：
- src/main/resources/application.yml（重点看 langchain4j.open-ai 段和 dashscope 段）
- src/main/resources/application-prod-sample.yml
- src/main/java/com/yupi/yuaicodemother/config/ 下的 StreamingChatModelConfig.java、ReasoningStreamingChatModelConfig.java、RoutingAiModelConfig.java

已知情况（供你核对，若有出入以代码为准并告诉我）：
- chat-model / streaming-chat-model / reasoning-streaming-chat-model 三段的 base-url 已经是 https://api.deepseek.com，api-key 是占位符 <Your API Key>，model-name 分别是 deepseek-chat 和 deepseek-reasoner
- routing-chat-model 段还指向 https://dashscope.aliyuncs.com/compatible-mode/v1 + qwen-turbo
- 另有 dashscope.api-key 和 dashscope.image-model 两项

任务：
1. 三个模型段的 api-key 全部改成 ${DEEPSEEK_API_KEY}，严禁写入任何明文密钥
2. 模型名统一换成 2026 年官方在用的新名字：DeepSeek 目前只有 deepseek-flash 和 deepseek-v4-pro 两个模型，deepseek-chat / deepseek-reasoner 已不在官方文档中。因此 chat-model 和 streaming-chat-model 用 deepseek-flash，reasoning-streaming-chat-model 也先用 deepseek-flash（非思考模式，先跑通再说）
3. routing-chat-model 改为 base-url https://api.deepseek.com、model-name deepseek-flash、api-key ${DEEPSEEK_API_KEY}
4. application-prod-sample.yml 同步做以上修改
5. 不要删除 dashscope 段。它现在仍被图片生成相关代码引用（langgraph4j/tools/LogoGeneratorTool 等），删了会导致 Bean 创建失败。在它上方加一行注释：`# 暂留：Step 3 删除图片素材子图时一并移除`
6. 核对三个 Config 类上的 @ConfigurationProperties(prefix) 是否与 yml 的层级完全对应；对不上就报告给我，不要自己改名

硬约束：
- 先输出「修改计划 + 受影响文件清单 + 每处改动的前后对比」，等我说"确认"再动手
- 只允许改 yml 和那一行注释，不许改 Java 代码
- 完成后告诉我验证命令（Windows，项目自带 mvnw.cmd），以及如何用 PowerShell 临时设置 $env:DEEPSEEK_API_KEY 再启动
```

**你自己要做的**：把 key 设为用户级环境变量，这样每个新终端都生效：

```powershell
setx DEEPSEEK_API_KEY "sk-你的key"
```

设完要**重开终端**才生效。

---

## Step 1 · 建基线

```text
继续这个项目，切换到"建立改造前基线"的任务。只生成文件，不要执行任何 git 命令。

任务：
1. 检查 .gitignore，确保覆盖 target/、node_modules/、*.iml、.idea/、logs/、*.log、.DS_Store、dist/、.env.local。注意不要忽略 application.yml 和 application-prod-sample.yml（密钥已改用环境变量，这两个文件应当入库）。缺什么补什么，已有内容保持不动。
2. 新建 docs/baseline.md，作为空白基线模板，结构包含：
   - 采集日期、机器配置、模型名、Java 版本
   - 一张 10 行的表格（用例编号 / 需求摘要 / 是否一次生成成功 / 总耗时秒 / 输入 token / 输出 token / 花费元 / 失败原因）
   - 一节"结论"，留空
3. 新建 docs/eval/cases.md，写 10 条生成用例，覆盖度按这个比例：3 条单页静态（个人主页、产品落地页、活动倒计时页）、4 条多页带交互（待办清单、记账本、问卷收集、图书管理）、2 条含表单校验与列表分页（报名系统、订单查询）、1 条故意模糊的需求（"做个好看的官网"）。每条包含：编号、用户原话、预期页面结构要点、判定通过的最小标准。
4. 新建 docs/eval/README.md，用 20 行以内说明"怎么用这套用例、怎么记账、失败怎么归类"。

输出：先给文件清单和每个文件的大纲，确认后再写。所有文档用中文，不要写废话和营销腔。
```

**你自己要做的**：`git init` → `git add -A` → 首个 commit 消息用 `chore: baseline from upstream (yu-ai-code-mother master)`。这一步的提交是以后所有"我改了什么"的参照原点。

---

## Step 2 · 改名（最容易翻车的一步）

```text
现在做项目身份改名。当前：groupId=com.yupi、artifactId=yu-ai-code-mother、根包=com.yupi.yuaicodemother、前端目录 yu-ai-code-mother-frontend。目标：groupId=com.akibashimogon、artifactId=aki-forge、根包=com.akibashimogon.akiforge、前端目录 aki-forge-frontend。

先做侦察，不要动手改：
1. 搜索全仓库出现 "com.yupi"、"yuaicodemother"、"yu-ai-code-mother" 的位置，按类别汇总数量：pom 与构建配置、Java package 声明、Java import、MyBatis-Flex 配置（type-aliases-package / mapper 扫描包）、application.yml 里的包路径、前端 package.json 与 index.html 与 vite.config.ts、README 与文档、sql 脚本
2. 明确告诉我：Java 源文件总数是多少，其中需要改 package 声明的有多少
3. 给出你认为最安全的执行顺序，并说明为什么

然后等我确认命名（artifactId 我可能会改）再执行。

执行时的硬要求：
- 包目录重命名不要用字符串批量替换。正确姿势是 git mv 移动目录，再逐个改 package 声明与 import；或者直接在 IntelliJ 里用 Refactor → Rename Package。你要告诉我两种方式的利弊，让我选一种。
- 先 pom → 再目录 → 再 package → 再 import → 最后编译，顺序不能乱
- 每一步做完都报当前编译状态：mvnw.cmd -q compile
- 数据库表名先不动，改名放到后面单独一步（涉及 MyBatis-Flex 实体注解与 sql 脚本，要一起改）
```

**提醒**：Java 文件多，Copilot 逐个改 import 大概率漏。**这一步更推荐你自己在 IntelliJ 里 `Rename Package`**（它会自动改所有引用），Copilot 只负责告诉你清单和验证编译。如果非要让它改，要求它最后用 `Select-String -Pattern "com.yupi" -Recurse` 证明零残留。

---

## Step 3 · 删教学 demo 与图片素材子图

```text
这一步删掉两类东西：教学演示代码，以及整套"给生成页面配图"的并发子图。删完必须编译通过，工作流能跑。

删除清单（逐个确认存在再删，有出入就报告）：
A. 教学演示
- src/main/java/<根包>/langgraph4j/demo/ 整个目录（GreeterNode、SimpleGraphApp、SimpleState、SimpleStatefulWorkflowApp、SimpleWorkflowApp、WorkflowApp）
- langgraph4j/config/LangGraphStudioSampleConfig.java

B. 图片素材子图
- langgraph4j/node/ImageCollectorNode.java
- langgraph4j/node/concurrent/ 整个目录（ContentImageCollectorNode、DiagramCollectorNode、IllustrationCollectorNode、ImageAggregatorNode、ImagePlanNode、LogoCollectorNode）
- langgraph4j/ai/ 下 ImageCollectionPlanService、ImageCollectionPlanServiceFactory、ImageCollectionService、ImageCollectionServiceFactory（四个）
- langgraph4j/model/ 下 ImageCollectionPlan.java、ImageResource.java
- langgraph4j/model/enums/ImageCategoryEnum.java
- langgraph4j/tools/ 下 ImageSearchTool、LogoGeneratorTool、MermaidDiagramTool、UndrawIllustrationTool（四个，整个 tools 目录可删）

然后做连锁修复（这是重点，别只删文件）：
1. CodeGenWorkflow / CodeGenConcurrentWorkflow / CodeGenSubgraphWorkflow 里所有注册 ImageCollectorNode 及其并发子图的节点、边、条件路由，全部摘掉，并保证图仍然连通、START 与 END 可达
2. state/WorkflowContext 里图片相关的字段与 getter/setter 清理掉，别留悬空引用
3. pom.xml 移除 dashscope-sdk-java 依赖；application.yml 与 application-prod-sample.yml 移除 dashscope 整段与 pexels.api-key
4. 全仓库搜索残留引用（ImageCollection、ImageResource、ImageCategory、Undraw、Mermaid、Pexels、LogoGenerator），逐个清零

约束：
- 先给我"删除清单 + 连锁修复清单 + 预期 diff 规模"，我确认后再删
- 不许顺手优化其他代码，不许改 prompt 文案（prompt 里如果提到"配图"先留着，后面单独处理）
- 每轮改完跑 mvnw.cmd -q compile，必须 0 错误
```

**注意**：这一步会改动工作流的图结构，是第一处真正"动了业务"的地方。做完立刻 commit，消息写 `refactor: drop demo graphs and image-collection subgraph`，并且**当次跑一遍生成流程确认能出页面**——图断了的话编译不报错，但运行时会在 START 之后卡住。

---

## Step 4 · 删管理后台与广场审核

```text
删掉三块与产品定位无关的东西：管理后台、应用广场/精选、审核流程。保留用户注册登录和应用生成主链路。

后端删除范围：
1. AppController 里这四个接口及其方法：/admin/delete、/admin/update、/admin/list/page/vo、/admin/get/vo
2. AppController 的 good/list/page/vo（精选广场列表）
3. UserController 里所有管理类接口：/add、/delete、/update、/list/page/vo（保留 register、login、get/login、logout、get、get/vo）
4. AppServiceImpl / AppService 接口中对应的实现方法
5. model/dto/app 下 AppAdminUpdateRequest；AppQueryRequest 里与 priority、reviewStatus、deployedTime 排序相关的字段
6. entity/App 与 vo/AppVO 里的 priority、reviewStatus 字段，以及 sql/create_table.sql 对应的列定义

前端删除范围：
1. pages/admin/ 三页：AppManagePage.vue、ChatManagePage.vue、UserManagePage.vue
2. router/index.ts 里对应路由；layouts/BasicLayout.vue 里对应菜单项；access.ts 里对应权限判断
3. api/appController.ts、api/userController.ts 里已删接口的封装方法及其类型定义

不要动这些（后面前端重构会整体重写，现在删了反而中间态跑不起来）：
- pages/HomePage.vue、components/AppCard.vue、components/AppDetailModal.vue
- 用户登录注册页与 GlobalHeader

约束：
- 先给我完整清单（后端接口 → service → dto/entity → sql 列；前端页面 → 路由 → 菜单 → api 封装），并标注哪些删除会导致编译错误、需要连带改哪里
- 我确认后再动手
- 数据库 sql 只改 create_table.sql，不要让我执行任何建表/删表操作
- 完成后：mvnw.cmd -q compile 通过；前端 cd 到前端目录跑 npm run build 通过
```

---

## Step 5 · Selenium 换 Playwright

```text
把封面截图方案从 Selenium 换成 Playwright。原因：Selenium 依赖本机 Chrome 与驱动版本匹配，部署脆弱；Playwright 自带浏览器、无驱动问题，而且后面做"生成结果自动验证"要靠它。

任务：
1. pom.xml 移除 selenium-java 与 webdrivermanager 两个依赖，加入 com.microsoft.playwright:playwright（版本用当前稳定版，请查一下再定，别写我不知道的版本号）
2. 重写 service/impl/ScreenshotServiceImpl：用 Playwright 的 Chromium headless 打开目标 URL，等 networkidle，按配置宽高截图，输出到原来的目标路径，保持接口签名不变（不要改调用方）
3. application.yml 里与截图相关的配置项（窗口宽高、等待超时）保持键名不变，只补一个"是否启用无头模式"的开关
4. 保留原有的异常处理语义：截图失败不能影响部署主流程（现在是异步的，别改成同步阻塞）

另外告诉我：
- Playwright 在 Windows 上首次使用要装浏览器，给出准确命令（通过 Maven 插件或 CLI 都行，要给可直接粘贴的 PowerShell 命令）
- 如果本机没有 Java 21 之外的特殊依赖，说明是否需要额外配置

约束：先给改动计划与 diff，确认后执行；不许改 AppServiceImpl 里的部署逻辑；完成后我能用真实部署地址手动触发一次截图验证。
```

**验证**：写个临时 main 或测试类，对一个本地 HTML 文件截图，能出 png 就算过。别等到部署流程里才发现浏览器没装。

---

## Step 6 · 评测 Runner 骨架

```text
做评测脚本的第一版，目标是"一条命令跑完 10 条用例并出分数"。不做 LLM 评审，先做两个硬指标。

1. 新建包 <根包>.eval，包含：
   - EvalCase：用例编号、用户原话、预期结构要点
   - EvalCaseLoader：从 docs/eval/cases.md 或同目录的 cases.json 读取（你选一个实现，告诉我为什么）
   - EvalRunner：对每条用例调用现有的生成链路（不要新写一套生成逻辑，直接复用 AiCodeGeneratorService 或 AppService 的方法），把产物落到临时目录
   - Evaluator：两个指标——（a）构建是否成功（多文件模式跑一次前端构建或至少校验 HTML 结构完整）；（b）Playwright 打开产物是否无 console error、无白屏（检测 body 子节点数与首屏文本长度）
   - EvalReport：输出 docs/eval/report-YYYYMMDD-HHmm.md，含用例表格、通过率、平均耗时、token 消耗（从现有 monitor 埋点取，取不到就先用占位并说明）
2. 用一个 Maven profile 或简单的 main 方法触发，确保不影响生产启动。给出准确的运行命令。
3. 先只用 3 条用例跑通全流程，再放开 10 条——别一上来跑 10 条烧钱。

关键约束：
- 评分逻辑要可解释，不许用"看起来像不像"这种模糊判断，每个指标必须给出判定阈值
- token 统计如果现有 AiModelMetricsCollector 拿不到单次生成的量，就告诉我缺什么，不要编造数字
- 生成的临时目录要能自动清理，不许堆在项目里
- 代码全部新写，不许改动现有业务类
```

---

## 文末：给 Copilot 的常驻规则

在项目根目录建 `.github/copilot-instructions.md`，内容如下。Copilot 每次会话会自动读它，规矩不用重复说。

```text
本项目是基于 yu-ai-code-mother 的二次开发，正在做架构与产品重构。

硬性规则：
1. src/main/java/dev/langchain4j/** 是上游内嵌的补丁源码，禁止修改、禁止升级 LangChain4j 版本。
2. 任何结构性改动（删模块、改包名、换依赖、改工作流图）之前，必须先输出「计划 + 受影响文件清单 + 预期 diff 规模」，等我确认。
3. 每次改动后必须保证 mvnw.cmd -q compile 通过；前端改动必须保证 npm run build 通过。不通过就继续修，不要交回给我。
4. 不许引入新依赖而不说明理由；不许加"顺手优化"的改动。
5. 配置里的密钥一律用 ${ENV_VAR} 形式，禁止明文。
6. 注释和文档用中文，代码标识符用英文。不要写营销腔的注释。
7. 删除代码时同步清理 import、配置、路由、菜单，不许留悬空引用。
```

---

## 常见翻车点

- **包名批量替换漏改**：改完用 `Select-String -Pattern "com.yupi" -Path src -Recurse` 搜，必须零结果，否则编译期不一定报，运行期 class 找不到。
- **删图片子图后图断了**：编译通过但生成会卡在节点之间。删完一定要跑一次真实生成。
- **Copilot 自作主张"优化"**：它很爱顺手改 prompt 文案和日志。看到 diff 里出现你没要求的文件，一律拒掉。
- **token 花超**：先 3 条用例跑通评测，再放开 10 条；评测集跑一轮的成本要记进 `docs/baseline.md`，这是后面"成本优化"章节的数据。
- **`deepseek-chat` 又被写回来**：Copilot 的训练数据里全是旧模型名，看到它就纠正成 `deepseek-flash`。
