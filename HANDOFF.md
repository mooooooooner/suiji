# 随记 · Android 界面改版与工资简记交接

## 1. 当前总目标与验收标准

本轮按用户指示依次完成构建和回归、界面审计与细化、配套文档和打包。验收标准为工资默认只需到手金额与可选公积金合计、旧明细可编辑、现金与专户口径不变、深浅色及小屏关键流程可操作、前后端能保存读回，交付可核验的调试包与源码。**本地开发和自动化验证已完成，尚未做真机或生产验收。** 下一轮从第 4 节接手，勿重做旧阶段或替换旧包。

## 2. 已完成改动清单

工作区 `/workspace`，HEAD 为 `3ec4cb2`。本轮和上轮改动均在工作区，未提交或推送。以下 Android 主源文件前缀为 `android/app/src/main/java/cn/suiji/ledger/`，测试前缀为 `android/app/src/test/java/cn/suiji/ledger/`。

### 本轮完成

| 路径 | 主要变化 |
| --- | --- |
| android/app/build.gradle、LedgerUiTest.kt | 仅测试依赖加入 Robolectric 4.14.1 与 Compose UI Test，包含 Android 资源。6 个模拟界面测试覆盖登录及错误、底部工资表单、批量取消、跨期预算、分类搜索及金额键盘、首页设置。 |
| DesignTest.kt、PayDraftTest.kt | 2 个日夜配色及热力图对比度测试，2 个工资草稿、整数分、上限、原工资条及自定义字段回归。 |
| Shell.kt、Plans.kt | Ledger 负责挂载 FormSheet，表单内切换工资模式时清除焦点并滚回顶部。PayDraft 保留旧明细零值及专户，检查明细实发上限。RuleForm 以旧 kind 判断计划类型，月薪默认从下一期或当前月的原发薪日调整，保留 API 的 day_of_month、tags、is_non_recurring 和结束日期。工资含公积金与独立公积金计划并存时双向提示。 |
| Theme.kt、Components.kt、Access.kt、Pages.kt、HistoryTools.kt | StrokeWidth、Elevation、chartInk。修正输入框边界和禁用态，Heading、Line 适应大字，Pick 超过 8 项后用 ChoiceDialog 搜索。年度热力图按合成后的底色选黑字或白字。 |
| Dashboard.kt、Landscape.kt | Period、AmountPair、FittedValue、Surplus 自适应宽度，显式显示统计选项，保留同账期展开状态。Budget 检查 meta.period_key，拒绝在错误月份显示或编辑旧预算。插画文字区域调整遮罩。 |
| Entry.kt、Settings.kt | TypePicker 窄屏分行，手动归属月、均摊等收在记账口径，折叠后展示摘要。服务器记录与 MCP 路径为「账本设置 → 高级设置 · 运行记录与 MCP」。 |
| server/test/workflows.test.ts | 新增真实回环 HTTP 测试，覆盖登录、创建、读回、调整工资条、混合格式拒绝、简记换版、导出核对历史版本。本轮没有更改服务端业务代码。 |
| DESIGN.md、README.md、ACCEPTANCE.md、HANDOFF.md | 中文设计系统及审计、使用路径和升级顺序、已测与待测边界、当前交接。 |
| artifacts/ui-preview/ | 单独存放 suiji-debug.apk、suiji-source.tar.gz、suiji-screens.tar.gz、preview.png、SHA256SUMS。源码包包含 Android、服务端、配置模板、部署文件及文档，排除构建缓存、签名和账本。副本位于 /mnt/data/suiji-ui/。artifacts 目录被 .gitignore 忽略，分享时需单独保留。 |

### 上轮已完成，以下为沿用的改动基础

| 文件 | 核心符号与变化 |
| --- | --- |
| Theme.kt（新增） | SuijiTheme、Space、Size、textScale、corners。日夜语义配色，主色 #006653 / #85E0BF，间距七档，触控 48 dp，主表单控件 56 dp，圆角 4/8/12/16/24 dp。Android SansSerif 配合等宽数字，字阶 12/16、14/20、16/24、18/28、20/28、24/32、28/36、32/40、36/44、40/48 sp。 |
| Symbols.kt、Landscape.kt（新增） | Symbol、Glyph 使用 24 单位网格、1.8 圆头描边。Brand、Landscape 用 Compose Canvas 绘制原创山水，登录与节余卡共用。 |
| Components.kt（新增） | Panel、Page、Heading、Line、Field、Selector、Pick、DateField、SwitchRow、Chips、PrimaryAction、Disclosure、ConfirmAction、EmptyState、NoticeLine。行级触控，选中态、确认弹窗、禁用与忙碌反馈，选项换行。 |
| MainActivity.kt、Shell.kt（新增）、Access.kt（新增） | Book 加首页偏好、登录和刷新错误、加载视图标识，防止账期切换时把旧数字显示为新账期。Suiji、Ledger、LedgerNav、FormSheet 将记一笔移至底部中央，弹层可返回设置，切换表单重置滚动。Login、Locked 使用统一主题，HTTPS 输入校验、密码显隐、键盘提交。保留 FLAG_SECURE。 |
| Dashboard.kt（新增） | Period、Surplus、Budget、Breakdown、SpendingDays 调用、Trend、FittedValue。首屏节余、收支、公积金入账、综合节余，点下方双金额行展开口径、预测和对比。预算优先，分项折叠，分布前五，账期与图表仍可钻取。 |
| Pages.kt、HistoryTools.kt | Receipt、History、Inbox、Trash、Filters、BatchDialog、SpendingDays。工资与专户记录区分，搜索、空态、批量、截图队列精简，零张待同步不显示重试。日期选择器，金额平台标签可折叠。热力图与日柱调整触控面积。 |
| Entry.kt、Money.kt | TypePicker、AmountPad、EntryForm、amountKey。支出/收入/退款常显，更多包含垫付/转账/还款。一个保存入口共用校验，避免同账户转账，限制金额表达式，日期与时间使用选择器，模板入账、删除、跳过需确认。商户、标签、记账口径等保留在详情。 |
| Plans.kt | Plans、RuleForm、PayDraft、PayFields。新建计划默认工资，类型下拉。默认实际到手必填，公积金合计可空。可切换工资条明细，两种草稿分开。旧明细计划以到手与合计预填，金额未变则保留原工资条，简记改金额时提示新版本仅保留两项。账户、名称、工作日调整收在更多设置。 |
| BudgetForm.kt、Settings.kt（新增） | 从 Plans.kt 拆出，预算只需总上限，储蓄目标可空，分项和结转折叠但保留原配置。HomeSettings 将预算、支出分布、趋势、每日支出和账户余额独立开关保存在本机。设置菜单按任务分层，PeriodSettings、CaptureSettings、TokenSettings、Accounts。 |
| Admin.kt、Actions.kt | RemoveItem、Pools、Manage、Operations、Privacy、RetrySubmission 等统一交互，删除操作显式确认、读取失败可重试、导出对齐。 |
| android/app/build.gradle | 删除不再使用的 material-icons-core 直接依赖，未改版本号。 |
| android/app/src/main/res/drawable/mark.xml、android/app/src/main/res/drawable/capture.xml、android/app/src/main/res/values/app.xml、android/app/src/main/res/values-night/app.xml（新增夜间资源） | 启动标识、磁贴描边、启动背景和状态栏日夜适配。 |
| android/app/src/test/java/cn/suiji/ledger/InputTest.kt（新增） | 键盘输入及 HTTPS 地址校验回归。 |
| server/src/recurring.ts | salary 兼容两种明确互斥的结构，简记使用 take_home、fund_total、fund_account_id，原工资条使用 earnings、deductions、personal_fund、employer_fund。rule、fundAmount、tick 确保实发不再扣减，公积金只进专户，合计 0 不生成专户记录。 |
| server/src/ledger.ts、server/src/reports.ts | 增加 nonnegativeMoney，修正原有 money.min(0) 实际仍拒绝 0 的 Zod 限制，用于公积金、工资条零项、储蓄目标及折扣。正数交易仍强制最少 1 分。 |
| server/test/core.test.ts | 增加两项回归，覆盖旧工资条切换、零公积金、双节余、避免重复、待确认、预算零目标与非法金额。 |

## 3. 已运行验证与真实结果

- 原环境和改动用 `pwd && ls -la /tmp/{env,build,preview,robo} /mnt/data && node /tmp/status.js` 核对。系统 git 不在 PATH，临时 /tmp/git/usr/bin/git 不可用，改用 isomorphic-git。android/gradlew.bat 原有行尾差异未动。
- 先跑 `/tmp/build --offline assembleDebug testDebugUnitTest` 通过原 5 项。新增回归后运行 `/tmp/check assembleDebug testDebugUnitTest`，BUILD SUCCESSFUL，实跑日志 /tmp/assemble-before-preview.log，XML 位于 android/app/build/test-results/testDebugUnitTest，6 个测试类共 15 项、0 失败、0 跳过。预览后再次执行同一命令通过，测试命中缓存，日志 /tmp/last-check.log。SDK 提示 `WARNING: platform-tools package is not installed.`，没有 adb 真机测试。
- `cd server && npm run build` 成功。分开执行 `GOMAXPROCS=2 npm test` 通过 21/21，日志 /tmp/server-final.log。REST 在临时数据库、127.0.0.1 随机端口测试。Android 端使用模拟 Book、Compose 与工资请求体回归，未将手机连到生产服务器。
- 本轮曾遇到 `unable to create native thread` 与 `glib: Error creating thread: Resource temporarily unavailable`，原因是同时启动 Gradle 和图片测试触及 256 线程限制，串行后通过。混合工资结构 API 字段校验返回 422，已修正测试原先误写的 400。初次模拟登录后触发 `WorkManager is not initialized properly`，改为在登录后直接挂载 Ledger 与测试账本，隔离后台同步。弹层部分物理点按在 Robolectric 中不稳定，改测 Compose 的 OnClick 语义动作与可见性。未改应用安全标志。
- `/tmp/preview-current` 在原生绘制模式下通过 2 个临时预览用例，日志 /tmp/preview-current.log，源文件 /tmp/current-tests/Preview.kt。Android 35、xhdpi，392 × 840 dp 和 320 × 568 dp 夜间 1.5 倍字号。取 Activity 和弹层窗口绘制，生成 16 张合成数据 PNG。预览曾同时匹配待确认徽标和键盘的「2」，已缩小选择范围。/tmp/contact.cjs 检查尺寸和像素变化并拼图。未做逐像素目视或真人可用性验收。
- `apksigner verify --verbose --print-certs` 验证新版 v2 签名有效。包名 cn.suiji.ledger，版本 0.2.0，versionCode 2，minSdk 26，targetSdk 35。新证书 SHA-256 为 `49e43938508e3515f7f1487f62ffd24839ae5f973c59b9e2017b655be9c1c68a`，旧版为 `d85b4c72d12a6fce14ed3e46ebb05d2b5d886fd2a1d759a5c898e4e0d31eeff8`。旧版 4 项校验通过，保留不变。新版的文件摘要见独立目录 SHA256SUMS。

## 4. 未完成事项与下一步第一条指令

1. 下次先读 agent.md、本文、DESIGN.md、README.md 和 ACCEPTANCE.md。运行 `(cd artifacts/ui-preview && sha256sum -c SHA256SUMS) && (cd artifacts && sha256sum -c SHA256SUMS)` 核对新旧包。若仅有源码，先用标准环境构建，不要把旧包当成本轮版本。
2. 准备隔离的 HTTPS 测试服务和独立 Android 设备或模拟器。依 README 先备份、升级配套服务端，再用新版客户端按 ACCEPTANCE.md 复核工资新增、旧计划调整、专户重复提醒、账期切换失败、小屏输入法与手势。确认测试设备及签名安排之前不操作原机或真实账本。
3. 后续按 ACCEPTANCE.md 实测应用锁、离线三图、系统分享与磁贴、通知、备份恢复和域名 MCP 对账。真实截图及模型评估必须另行取得用户授权和样本。没有真机或用户授权的部分留空，勿以模拟数据代替。

## 5. 关键约束与已排雷结论

- 单人自托管，默认每月 10 日发薪，金额整数分。实发不二次扣税，公积金合计不推算双边比例，工资按 nominal 发薪月归属。未确认、删除、转账、还款、垫付和回款不计普通收支。简记工资需要先升级服务端，基于数据库版本 2 无新增迁移。旧客户端不能可靠编辑简记。版本号未变，请依配套源码和摘要识别。
- **调试证书已变，不能原位覆盖旧安装。** 保留原应用和数据，不要直接卸载或清除。确认截图和手动请求全部同步、核账及备份之后再规划迁移。原位更新需要原签名密钥。本轮未找到旧密钥，任何密钥均未打包。
- 不接触真实账单，不配置外部模型，不上传截图，不扩大 MCP 权限，不移除 FLAG_SECURE。上轮 /mnt/data 根目录旧预览已过时，以 /mnt/data/suiji-ui/ 为准。原 artifacts/suiji-debug.apk、旧源码包和原 SHA256SUMS 不含本次改版。
- 临时环境可能丢失。当前 /tmp/env 配置 JDK 17、SDK 35、Gradle 8.10.2 和 /tmp/gradle-home。/tmp/check 使用 /tmp/init.gradle 和 /tmp/check.gradle，离线、单 worker、进程内编译，Robolectric 运行库在 /tmp/robo。/tmp/preview-current 使用临时测试源，未引入发布包。若环境重置，使用标准 JDK 17、SDK 35 和 Android Wrapper，按 README 下载依赖。不要把临时路径写入工程。服务端与 Android 的测试应在此环境串行运行。
