# 随记 0.2.0 开发交接

## 1. 当前总目标与验收标准

完成 [bookkeeping_prd.md](bookkeeping_prd.md) 第 8 节阶段一的个人自托管 Android 记账应用，验收要求为 30 张实图金额与类型准确率 ≥95%、重复提示率 100%、还款零误计消费、整月双节余与独立对账表差额 ¥0.00、断网连续三图重连无丢单、域名 MCP 和 App 数值一致。

前次已确认单人、默认按发薪日、安卓非苹果华为、仅房租、无需房贷或信用账户精细追踪。发薪日暂用 10 号，可在 App 修改。兼容云端与本地模型，必须配置后才处理。现有 0.2.0 为可编译、可打包的开发预览。未连接用户服务器、域名、手机或真实模型，未发出真实账单。没有 Git 仓库，未提交、未推送。

## 2. 已完成改动清单

上一版基础为 Node.js 22、TypeScript、Express、SQLite WAL、官方 MCP SDK、Kotlin、Compose、WorkManager、Keystore。此次按 0.1.0 交接完成优先功能和主要补项。原始 agent.md 与 bookkeeping_prd.md 未改。

- 根目录 README.md 更新升级、操作、口径与验证，新增 ACCEPTANCE.md 提供 30 图、断网、对账、域名和恢复验收记录表。.env.example、compose.yaml 增加可选 AI_FEN_PER_MILLION，每百万 Token 综合单价按整数分填写，默认不估算。
- server/package.json、server/package-lock.json、server/src/api.ts、server/src/mcp.ts、android/app/build.gradle 升至 0.2.0，Android versionCode 2。
- server/src/db.ts 的 Store 在事务内完成 schema 1 → 2，新增原图清理字段、请求内容摘要、通知关联、merchant_rules 和 pools。server/src/ledger.ts 的 replay 支持校验同一请求内容，revision、undoPosting 阻止旧通知撤销已改账单，syncRefundPeriods 支持跟随原消费月，exact 保护同平台不同支付单号。server/src/api.ts 的 buildApp 完成重试、新增与模板同事务、撤销、商户规则、批处理、标签及分类改名联动、专项、单图状态、通知过滤、运行记录和导出。
- server/src/captures.ts 的 cleanImages、attachment 仅对已处理且无未决关联的满期图片留缩略图，默认永久保留。processNext 仅对相邻切片的有效同号折叠，无单号同额候选走 L3。accept 支持显式商户记忆和还款提示词。recoverCaptures 用于启动恢复，新增自动入账通知和失败消息。server/src/index.ts 先备份再清理。
- server/src/reports.ts 的 report 支持跨期退款、待确认定期预测、跨页搜索、净支出与日期钻取、热力图、分项正余额结转、标签专项池，monitor 加专项阈值。普通交易省去对象重复复制并缓存账期边界。server/src/mcp.ts 的 sanitized 保留内部 UUID 引用，继续隐藏敏感字段，仍然只有 9 个只读工具。
- 新增 server/test/workflows.test.ts 定向测试，server/reconcile.mjs 生成独立逐笔计算的模拟 Excel 对账表。server/test/core.test.ts、server/src/time.ts、server/src/recurring.ts、server/src/backup.ts、server/bench.mjs 延续原实现。
- Android 路径以下以 android/app/src/main/java/cn/suiji/ledger/ 为前缀。MainActivity.kt 的 MainActivity/Book 加锁、通知路由、导出、提交和钻取状态。Network.kt 的 Api.export 流式写入、screenshot 采样预览。新增 Submission.kt 用 AtomicFile 和 Vault 按服务器加密保存未确认的完整提交。新增 Actions.kt 的 RetrySubmission、ExportLauncher、Screenshot、Privacy、Locked、NoticeHandler。Capture.kt 的 Queue.CaptureResult、deliver、notifyLedger 处理短时轮询、定期兜底、通知修改撤销、静音和隐私。新增 Policies.kt 及 android/app/src/test/java/cn/suiji/ledger/PoliciesTest.kt，android/app/src/main/AndroidManifest.xml 添加 USE_BIOMETRIC。
- 同一 Kotlin 目录 Entry.kt 增加截图、商户记忆、跨月查原单和退款归属。Pages.kt、HistoryTools.kt（新增）提供日历热力图、累计与预算曲线、按维度钻取、账期组合搜索和批量操作。Plans.kt、Admin.kt（新增）提供结转、专项、分类标签与商户管理、运维、只读令牌天数。Money.kt 与原 MoneyTest.kt 保留。
- 交付文件 artifacts/suiji-debug.apk、artifacts/suiji-server.tar.gz、artifacts/suiji-android-source.tar.gz、artifacts/suiji-reconciliation.xlsx 和 artifacts/SHA256SUMS，已复制至 /mnt/data，另附 README.md、ACCEPTANCE.md 与本文件。服务端包不含数据、依赖或密钥。Android 源码包包含 Gradle Wrapper。

## 3. 已运行验证与真实结果

- 原版先复核 9/9。最终 cd server && npm run build && npm test 通过 18/18。包括本机模拟模型 HTTP multipart、还款、合并与撤销、备份恢复、三张合成图原请求重试及重开数据库恢复解析、180 天缩略图、长图连刷、商户、批处理回滚、结转专项、跨年提前发薪和跨期退款。没有测出任何真实截图准确率。
- 临时 /tmp/suiji-verify.sh 曾用旧发布包创建版本 1 库，启动新版迁移，PRAGMA integrity_check 为 ok。使用临时 Caddy 内部证书和回环 HTTPS 地址，官方 SDK 读取全部 9 个工具，与 App 使用的同口径 REST 比较（去除刷新时间和隐私字段）均通过，模拟节余 18400 分、餐饮超 600 分、订阅 350 分。服务已关闭。初次代理早于 API 就绪出现 502，改为等待就绪。一次重复测试发现 UUID 长数字被隐藏，已修复并加入回归。脚本只用于本次演练，如复用需把输入改成 /tmp/suiji-server-0.1.0.tar.gz，artifacts 现在已是新版。
- cd server && node bench.mjs 在 10 万笔分布 60 个月下，优化前年汇总 347/310 ms，优化后月度 26/23 ms、年度 199/169 ms，金额断言通过。仅为进程内默认现金汇总。使用 JDK 17 的 jar，运行 node reconcile.mjs ../artifacts/suiji-reconciliation.xlsx。模拟实发 ¥12,000.00、净支出 ¥6,095.01、现金节余 ¥5,904.99、综合节余 ¥7,804.99。独立读取 XLSX 的 6 个 XML 文件和 28 个公式并按逐笔系数复算，两项差额 0 分。没有在 Excel 人工重算。
- cd android && . /tmp/android-env && gradle --no-daemon --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process assembleDebug testDebugUnitTest --offline 最终 BUILD SUCCESSFUL，3 项 JVM 测试通过。SDK 35 apksigner verify --verbose --print-certs 验证 v2 签名且与旧版同证书。aapt 确认 cn.suiji.ledger、versionCode 2、最低 API 26、目标 35。APK SHA-256 为 9cd50966bbf8ae1d862cb227a45d145f5b7c5baf353cc9ffa28691d2fc0c437f。
- /tmp/compose --profile https --env-file .env.example config -q 及 DOMAIN=ledger.example.com /tmp/caddy validate --config ./Caddyfile 通过。两份源码归档 tar -d 对照通过，artifacts 与 /mnt/data 两处 sha256sum -c SHA256SUMS 均通过。另在临时目录解包后复用工作区 node_modules 重编服务端，healthz、readyz 和版本 2 库均通过。无未解决的编译或单测失败。

## 4. 未完成事项与下一步第一条指令

1. 新会话首句为「阅读 HANDOFF.md 继续执行」。读本文件、agent.md、PRD、README、ACCEPTANCE.md 和上述关键源码、测试。先核对已有产物，不要重新实现本轮功能。
2. 有真机、域名、Docker 或授权样本时按 ACCEPTANCE.md 开展实测。当前无 /dev/kvm、Docker 守护进程、真机、域名、真实模型或账单。剩余重点是 30 张实图、真机离线三图、应用锁和通知跨前后台、文件选择器、Excel 人工复核、部署恢复与公网域名 MCP。一律区分本机模拟与真实验收。
3. 缺外部资源时继续做本地可验证项。优先补 Android 自动化测试与表单旋转/锁定后未提交草稿保存，验证截图结果过多、失败任务丢弃、手动与通知并发、未启用模型时队列管理，然后做完整看板性能与大数据导出压测、预算比例编辑器和更细的计划配置、年度图表。每轮更新文档与交付包。不要引入家庭账本或开放 MCP 写权限。

## 5. 关键约束与已排雷结论

- 遵守根目录 agent.md 的 78–80 轮或 180K–200K 输入主动交接。未授权不要向外发送账单，不配置外部模型，不将任何模型密钥植入 APK。BASE_URL 和 MODEL_NAME 配好后会处理全部排队图片。HTTPS 单代理启用 TRUST_PROXY=true，临时内网证书只用于本机验证。
- 发薪月以起始月份命名。金额整数分。未确认、删除、还款、转账、垫付及回款不得算作普通收支。公积金独立。改发薪日须先重算普通交易的 billing_period，再处理跟随原消费的退款。现金和均摊、预算和专项的口径见 README。
- 升级先备份、先升级服务端，再升级手机。旧服务不支持新库，回滚须恢复旧快照。使用单实例，备份和导出为明文。已清理的原图仅可从保留它的旧快照恢复。应用锁只保护前台，后台同步保留。
- 本环境线程约束紧，Gradle 与 npm 串行，JDK 17、SDK 35、Gradle 8.10.2。临时工具可能随环境重建丢失。Node 22 的 node:sqlite 实验性提示正常。chinese-days 使用默认导入，内置日历至 2026 年，后续年份核实调休，可用 workdays.json 覆盖。
