package cn.suiji.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private val destinations =
    listOf(
        "概览" to Symbol.Overview,
        "账单" to Symbol.Receipt,
        "待确认" to Symbol.Inbox,
        "计划" to Symbol.Calendar,
    )

@Composable
fun Suiji(b: Book) = SuijiTheme {
    val c = LocalContext.current
    LaunchedEffect(b.message) {
        if (b.message.isNotBlank()) {
            c.tip(b.message)
            b.message = ""
        }
    }
    if (b.api == null) {
        Login(b)
        return@SuijiTheme
    }
    ExportLauncher(b)
    if (b.locked) {
        Locked(b)
        return@SuijiTheme
    }
    NoticeHandler(b)
    val feedback = remember { SnackbarHostState() }
    LaunchedEffect(b.undo) {
        val post = b.undo ?: return@LaunchedEffect
        if (
            feedback.showSnackbar("已记账", "撤销", duration = SnackbarDuration.Long) ==
                SnackbarResult.ActionPerformed
        )
            b.undoPosting(post)
        if (b.undo == post) b.undo = null
    }
    LaunchedEffect(Unit) { Queue.resume(c) }
    Ledger(b, feedback)
    if (b.screenshot.isNotEmpty()) Screenshot(b)
}

@Composable
internal fun Ledger(b: Book, feedback: SnackbarHostState) {
    val state = rememberSaveableStateHolder()
    val ready = b.reports.isNotEmpty()
    Scaffold(
        snackbarHost = { SnackbarHost(feedback) },
        topBar = {
            Column(
                Modifier.fillMaxWidth().statusBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = Size.page).fillMaxWidth().padding(horizontal = Space.s16)
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (b.tab == 0) Brand()
                        else
                            Text(
                                destinations[b.tab].first,
                                Modifier.semantics { heading() },
                                style = fonts.headlineMedium,
                            )
                        Spacer(Modifier.weight(1f))
                        Tool(Symbol.Refresh, "刷新账本", !b.loading && !b.busy, b::refresh)
                        Tool(Symbol.Settings, "账本设置", b.config.length() > 0 && !b.busy) {
                            b.modal = "settings"
                        }
                    }
                    if (b.pendingSubmit && b.modal.isEmpty()) RetrySubmission(b)
                    if (b.refreshError.isNotBlank() && ready && b.matchesReport) {
                        NoticeLine("刷新失败，当前显示上次同步的内容。请检查网络后刷新。", true)
                    }
                }
                Box(Modifier.fillMaxWidth().height(Space.s4)) {
                    if (b.loading || b.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        bottomBar = { if (ready) LedgerNav(b) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = Size.page).fillMaxSize()) {
                if (!ready) {
                    Column(Modifier.align(Alignment.Center).verticalScroll(rememberScrollState())) {
                        if (b.loading) Text("正在读取账本…", style = fonts.bodyMedium, color = muted)
                        else
                            EmptyState(Symbol.Alert, "未能读取账本", b.refreshError) {
                                Button(b::refresh, shape = cornersUi.medium) { Text("重新连接") }
                                TextButton(b::signOut) { Text("重新登录") }
                            }
                    }
                } else
                    state.SaveableStateProvider(b.tab) {
                        when (b.tab) {
                            0 -> Dashboard(b)
                            1 -> History(b)
                            2 -> Inbox(b)
                            else -> Plans(b)
                        }
                    }
            }
        }
    }
    if (b.modal.isNotEmpty() && b.config.length() > 0) FormSheet(b)
}

@Composable
private fun LedgerNav(b: Book) {
    val pending = b.data("get_pending_and_anomalies").rows("pending").size
    Surface(color = palette.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizontalDivider()
            Row(
                Modifier.widthIn(max = Size.page)
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(horizontal = Space.s8, vertical = Space.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                destinations.forEachIndexed { index, (title, icon) ->
                    if (index == 2) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Surface(
                                onClick = { b.entry() },
                                enabled = !b.busy,
                                shape = cornersUi.large,
                                color = palette.primary,
                                contentColor = palette.onPrimary,
                                modifier =
                                    Modifier.width(Size.field)
                                        .heightIn(min = Size.field)
                                        .semantics { role = Role.Button },
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Glyph(Symbol.Plus)
                                    Text("记一笔", style = fonts.labelSmall)
                                }
                            }
                        }
                    }
                    val active = b.tab == index
                    val tint = if (active) palette.primary else muted
                    Column(
                        Modifier.weight(1f).heightIn(min = Size.field).selectable(
                            active,
                            role = Role.Tab,
                        ) {
                            b.tab = index
                            if (index == 2) b.refresh()
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement =
                            Arrangement.spacedBy(Space.s4, Alignment.CenterVertically),
                    ) {
                        BadgedBox(
                            badge = {
                                if (index == 2 && pending > 0)
                                    Badge { Text(if (pending > 99) "99+" else "$pending") }
                            }
                        ) {
                            Box(
                                Modifier.width(Size.tap)
                                    .height(Space.s32)
                                    .background(
                                        if (active) palette.secondaryContainer else palette.surface,
                                        cornersUi.large,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(icon, tint = tint)
                            }
                        }
                        Text(title, style = fonts.labelSmall, color = tint)
                    }
                }
            }
        }
    }
}

private val settingsPages =
    setOf("appearance", "accounts", "manage", "ops", "period", "privacy", "capture", "tokens")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormSheet(b: Book) {
    val child = b.modal in settingsPages
    val sheet =
        rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || !b.busy },
        )
    ModalBottomSheet(
        onDismissRequest = { if (!b.busy) b.close() },
        sheetState = sheet,
        containerColor = palette.surface,
        tonalElevation = Elevation.flat,
        sheetMaxWidth = Size.page,
        dragHandle = null,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (child)
                Tool(Symbol.Back, "返回账本设置", !b.busy) {
                    b.token = ""
                    b.modal = "settings"
                }
            Spacer(Modifier.weight(1f))
            BottomSheetDefaults.DragHandle(
                modifier = Modifier.padding(start = if (child) 0.dp else Size.tap)
            )
            Spacer(Modifier.weight(1f))
            Tool(Symbol.Close, "关闭", !b.busy, b::close)
        }
        if (b.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        key(b.modal, b.editing?.text("id")) {
            val scroll = rememberScrollState()
            val scope = rememberCoroutineScope()
            Column(
                Modifier.fillMaxWidth()
                    .imePadding()
                    .verticalScroll(scroll)
                    .padding(start = Space.s16, end = Space.s16, bottom = Space.s24),
                verticalArrangement = Arrangement.spacedBy(Space.s12),
            ) {
                when (b.modal) {
                    "settings" -> Settings(b)
                    "new" -> if (b.pendingSubmit) RetrySubmission(b) else EntryForm(b)
                    "budget" -> BudgetForm(b)
                    "rule" -> RuleForm(b) { scope.launch { scroll.scrollTo(0) } }
                    "trash" -> Trash(b)
                    "accounts" -> Accounts(b)
                    "manage" -> Manage(b)
                    "pools" -> Pools(b)
                    "ops" -> Operations(b)
                    "filters" -> Filters(b)
                    "appearance" -> HomeSettings(b)
                    "period" -> PeriodSettings(b)
                    "privacy" -> {
                        Heading("隐私与导出")
                        Privacy(b)
                    }
                    "capture" -> CaptureSettings(b)
                    "tokens" -> TokenSettings(b)
                }
            }
        }
    }
}
