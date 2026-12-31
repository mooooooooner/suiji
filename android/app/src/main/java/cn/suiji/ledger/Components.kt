@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package cn.suiji.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import org.json.JSONObject

@Composable
fun Page(content: LazyListScope.() -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding =
            PaddingValues(start = Space.s16, end = Space.s16, top = Space.s8, bottom = Space.s32),
        verticalArrangement = Arrangement.spacedBy(Space.s12),
        content = content,
    )
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = cornersUi.large, color = palette.surface) {
        Column(
            Modifier.padding(Space.s16),
            verticalArrangement = Arrangement.spacedBy(Space.s12),
            content = content,
        )
    }
}

@Composable
fun Heading(text: String, action: (@Composable () -> Unit)? = null) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (action != null && maxWidth.value < 240 * LocalDensity.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s4)) {
                Text(text, Modifier.semantics { heading() }, style = titleStyle)
                action()
            }
        } else
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s8),
            ) {
                Text(text, Modifier.weight(1f).semantics { heading() }, style = titleStyle)
                action?.invoke()
            }
    }
}

@Composable
fun Line(name: String, value: String, emphasis: Boolean = false, danger: Boolean = false) {
    val style = if (emphasis) fonts.titleMedium else fonts.bodyMedium
    val ink = if (danger) palette.error else if (emphasis) palette.primary else palette.onSurface
    BoxWithConstraints(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        val measurer = rememberTextMeasurer()
        val stack =
            measurer.measure(value, style, softWrap = false).size.width +
                measurer.measure(name, style, softWrap = false).size.width +
                with(LocalDensity.current) { Space.s12.roundToPx() } > constraints.maxWidth
        @Composable
        fun label(modifier: Modifier) =
            Text(name, modifier, color = if (emphasis) ink else muted, style = style)
        if (stack)
            Column {
                label(Modifier)
                Text(value, color = ink, style = style)
            }
        else
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s12),
            ) {
                label(Modifier.weight(1f))
                Text(value, color = ink, style = style, textAlign = TextAlign.End)
            }
    }
}

@Composable
fun PrimaryAction(
    label: String,
    enabled: Boolean = true,
    busy: Boolean = false,
    icon: Symbol? = null,
    action: () -> Unit,
) {
    Button(
        onClick = action,
        enabled = enabled && !busy,
        shape = cornersUi.medium,
        elevation = null,
        colors =
            ButtonDefaults.buttonColors(
                disabledContainerColor = palette.surfaceContainerHighest,
                disabledContentColor = muted,
            ),
        modifier = Modifier.fillMaxWidth().heightIn(min = Size.field),
        contentPadding = PaddingValues(horizontal = Space.s16, vertical = Space.s12),
    ) {
        if (busy) {
            CircularProgressIndicator(
                Modifier.size(Size.smallIcon),
                strokeWidth = StrokeWidth.emphasis,
                color = muted,
            )
            Spacer(Modifier.width(Space.s8))
        }
        Text(label, textAlign = TextAlign.Center)
        if (icon != null && !busy) {
            Spacer(Modifier.width(Space.s8))
            Glyph(icon, size = Size.smallIcon)
        }
    }
}

@Composable
fun Tool(symbol: Symbol, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(Size.tap)) {
        Glyph(symbol, label)
    }
}

@Composable
fun MenuRow(title: String, symbol: Symbol, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = Size.tap)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s12),
    ) {
        Glyph(symbol, tint = palette.primary)
        Text(title, Modifier.weight(1f), style = fonts.bodyLarge)
        Glyph(Symbol.Next, tint = muted, size = Size.smallIcon)
    }
}

@Composable
fun ConfirmAction(label: String, explanation: String, enabled: Boolean = true, action: () -> Unit) {
    var ask by remember(label) { mutableStateOf(false) }
    TextButton(
        { ask = true },
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = palette.error),
    ) {
        Text(label)
    }
    if (ask)
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("$label？") },
            text = { Text(explanation) },
            confirmButton = {
                TextButton(
                    {
                        ask = false
                        action()
                    },
                    enabled = enabled,
                ) {
                    Text(label, color = palette.error)
                }
            },
            dismissButton = { TextButton({ ask = false }) { Text("取消") } },
        )
}

@Composable
fun Field(
    value: String,
    label: String,
    type: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
        shape = cornersUi.medium,
        keyboardOptions = KeyboardOptions(keyboardType = type),
    )
}

@Composable
fun Selector(
    label: String,
    value: String,
    icon: Symbol = Symbol.Down,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    Surface(
        onClick = click,
        enabled = enabled,
        shape = cornersUi.medium,
        border =
            BorderStroke(
                StrokeWidth.normal,
                if (enabled) palette.outline else palette.outlineVariant,
            ),
        color = if (enabled) palette.surface else palette.surfaceContainer,
        contentColor = if (enabled) palette.onSurface else muted,
        modifier = Modifier.fillMaxWidth().heightIn(min = Size.field),
    ) {
        Row(
            Modifier.padding(horizontal = Space.s12, vertical = Space.s8),
            horizontalArrangement = Arrangement.spacedBy(Space.s4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = muted, style = fonts.bodySmall)
                Text(
                    value,
                    style = fonts.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Glyph(icon, tint = muted, size = Size.smallIcon)
        }
    }
}

@Composable
fun DateField(label: String, value: String, optional: Boolean = false, choose: (String) -> Unit) {
    val c = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Selector(label, value.ifEmpty { "不限" }, Symbol.Calendar) {
                val d = runCatching { LocalDate.parse(value) }.getOrElse { LocalDate.now(zone) }
                android.app
                    .DatePickerDialog(
                        c,
                        { _, y, m, day -> choose(LocalDate.of(y, m + 1, day).toString()) },
                        d.year,
                        d.monthValue - 1,
                        d.dayOfMonth,
                    )
                    .show()
            }
        }
        if (optional && value.isNotBlank()) Tool(Symbol.Close, "清除$label") { choose("") }
    }
}

@Composable
fun Pick(title: String, items: List<JSONObject>, id: String, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val label = items.find { it.text("id") == id }?.text("name")
        Selector(
            title,
            label ?: if (items.isEmpty()) "暂无选项" else "请选择",
            enabled = items.isNotEmpty(),
        ) {
            expanded = true
        }
        if (items.size > 8) {
            if (expanded)
                ChoiceDialog(title, items, id, { expanded = false }) { key ->
                    expanded = false
                    choose(key)
                }
            return@Box
        }
        DropdownMenu(
            expanded,
            { expanded = false },
            Modifier.heightIn(max = 384.dp),
            containerColor = palette.surface,
            shadowElevation = Elevation.popup,
        ) {
            items.forEach { item ->
                val active = item.text("id") == id
                DropdownMenuItem(
                    text = { Text(item.text("name")) },
                    trailingIcon = {
                        if (active)
                            Glyph(Symbol.Check, tint = palette.primary, size = Size.smallIcon)
                    },
                    modifier = Modifier.semantics { selected = active },
                    onClick = {
                        choose(item.text("id"))
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<JSONObject>,
    id: String,
    close: () -> Unit,
    choose: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = options.filter { it.text("name").contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        confirmButton = { TextButton(close) { Text("取消") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s8)) {
                Field(query, "搜索选项") { query = it }
                if (matches.isEmpty()) Text("没有匹配的选项", color = muted)
                else
                    key(query) {
                        val start =
                            if (query.isBlank())
                                matches.indexOfFirst { it.text("id") == id }.coerceAtLeast(0)
                            else 0
                        LazyColumn(
                            Modifier.selectableGroup(),
                            state = rememberLazyListState(start),
                        ) {
                            items(matches) { item ->
                                val active = item.text("id") == id
                                Row(
                                    Modifier.fillMaxWidth()
                                        .heightIn(min = Size.tap)
                                        .selectable(active, role = Role.RadioButton) {
                                            choose(item.text("id"))
                                        }
                                        .padding(vertical = Space.s8),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        item.text("name"),
                                        Modifier.weight(1f),
                                        color = if (active) palette.primary else palette.onSurface,
                                    )
                                    if (active)
                                        Glyph(
                                            Symbol.Check,
                                            tint = palette.primary,
                                            size = Size.smallIcon,
                                        )
                                }
                            }
                        }
                    }
            }
        },
    )
}

@Composable
fun Chips(values: List<String>, selected: String, choose: (String) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Space.s8),
    ) {
        values.forEach { name ->
            val active = name == selected
            Box(
                Modifier.heightIn(min = Size.tap).selectable(active, role = Role.RadioButton) {
                    if (!active) choose(name)
                },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = if (active) palette.primary else palette.surfaceContainer,
                    contentColor = if (active) palette.onPrimary else muted,
                    shape = cornersUi.small,
                ) {
                    Text(
                        name,
                        Modifier.padding(horizontal = Space.s12, vertical = Space.s8),
                        style = if (active) fonts.titleSmall else fonts.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
fun SwitchRow(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = Size.tap)
            .toggleable(value, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(Space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f))
        Switch(value, null)
    }
}

@Composable
fun Disclosure(label: String, expanded: Boolean, toggle: () -> Unit) {
    val state = if (expanded) "已展开" else "已收起"
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = Size.tap)
            .semantics { stateDescription = state }
            .clickable(role = Role.Button, onClick = toggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = fonts.labelMedium, color = palette.primary)
        Glyph(
            if (expanded) Symbol.Up else Symbol.Down,
            tint = palette.primary,
            size = Size.smallIcon,
        )
    }
}

@Composable
fun EmptyState(
    symbol: Symbol,
    title: String,
    hint: String = "",
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(Space.s24),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.s8),
    ) {
        Surface(shape = cornersUi.large, color = palette.secondaryContainer) {
            Box(Modifier.padding(Space.s12)) { Glyph(symbol) }
        }
        Text(title, style = fonts.titleMedium, textAlign = TextAlign.Center)
        if (hint.isNotBlank())
            Text(hint, color = muted, style = fonts.bodyMedium, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

@Composable
fun NoticeLine(message: String, error: Boolean = false) {
    Surface(
        shape = cornersUi.medium,
        color = if (error) palette.errorContainer else palette.tertiaryContainer,
        contentColor = if (error) palette.onErrorContainer else palette.onTertiaryContainer,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(Space.s12).semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
            },
            horizontalArrangement = Arrangement.spacedBy(Space.s8),
        ) {
            Glyph(Symbol.Alert, size = Size.smallIcon)
            Text(message, style = fonts.bodyMedium)
        }
    }
}
