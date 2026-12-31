package cn.suiji.ledger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

// One grid for navigation, actions and transaction types. The parent supplies the hit target.
enum class Symbol(data: String) {
    Overview("M4 12V19Q4 21 6 21H18Q20 21 20 19V5Q20 3 18 3H6Q4 3 4 5Z M8 16V12 M12 16V8 M16 16V10"),
    Receipt("M5 21V5Q5 3 7 3H17Q19 3 19 5V21L15.5 18.5L12 21L8.5 18.5Z M9 8H15 M9 12H13"),
    Inbox("M3 12L6 4H18L21 12V18Q21 20 19 20H5Q3 20 3 18Z M3 12H8L10 15H14L16 12H21"),
    Calendar("M3 8V6Q3 4 5 4H19Q21 4 21 6V18Q21 20 19 20H5Q3 20 3 18Z M7 2V6 M17 2V6 M3 9H21 M9 14L11 16L15 12"),
    Settings("M10 3L10.5 2H13.5L14.5 4.5L17 6L19.5 5.8L21.5 9L20 11V13L21.5 15L19.5 18.2L17 18L14.5 19.5L13.5 22H10.5L9.5 19.5L7 18L4.5 18.2L2.5 15L4 13V11L2.5 9L4.5 5.8L7 6L9.5 4.5Z M15.5 12A3.5 3.5 0 1 1 8.5 12A3.5 3.5 0 1 1 15.5 12Z"),
    Refresh("M20 10A8.5 8.5 0 1 0 19.5 16 M20 4V10H14"),
    Shield("M12 2L20 5V11Q20 18 12 22Q4 18 4 11V5Z M8.5 12L11 14.5L15.5 10"),
    Server("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12 M3 12H21 M12 3C6 7 6 17 12 21C18 17 18 7 12 3Z"),
    Lock("M5 12Q5 10 7 10H17Q19 10 19 12V19Q19 21 17 21H7Q5 21 5 19Z M8 10V7A4 4 0 0 1 16 7V10 M12 14V17"),
    Show("M2 12Q12 -3 22 12Q12 27 2 12Z M15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12Z"),
    Hide("M3 3L21 21 M10 5Q17 4 22 12L19 16 M15 19Q7 21 2 12L5 8 M9 10Q8 15 14 15"),
    Arrow("M3 12H20 M14 6L20 12L14 18"),
    Back("M14 6L8 12L14 18"), Next("M10 6L16 12L10 18"),
    Down("M6 9L12 15L18 9"), Up("M6 15L12 9L18 15"),
    Plus("M12 5V19 M5 12H19"), Close("M6 6L18 18 M6 18L18 6"),
    Check("M4 12L10 18L20 6"),
    DeleteKey("M3 12L9 5H20Q22 5 22 7V17Q22 19 20 19H9Z M12 9L18 15 M12 15L18 9"),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10 M15 15L21 21"),
    Filter("M3 5H21L14 13V19L10 21V13Z"),
    Wallet("M20 9V7Q20 6 19 6H5Q3 6 3 8V18Q3 20 5 20H19Q20 20 20 19V16 M3 9V7Q3 5 6 4.5L16 2V6 M21 11H16A2.5 2.5 0 0 0 16 16H21Z"),
    Tag("M3 3H12L21 12L12 21L3 12Z M8 8H8.5"),
    Camera("M3 8V4H8 M16 4H21V8 M3 16V20H8 M16 20H21V16 M7 12H17 M12 7V17"),
    Key("M13 14A6 6 0 1 1 10 11L18 3H21V7H18V10H16Z"),
    Expense("M6 18L18 6 M8 6H18V16"), Income("M18 6L6 18 M16 18H6V8"),
    Refund("M9 4L4 9L9 14 M5 9H15A5 5 0 1 1 15 19H10"),
    Transfer("M3 7H20L16 3 M21 17H4L8 21"),
    Alert("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12 M12 7V13 M12 17V17.2"),
    Archive("M3 4H21V9H3Z M5 9V20H19V9 M10 13H14");

    val path by lazy { PathParser().parsePathString(data).toPath() }
}

@Composable
fun Glyph(symbol: Symbol, description: String? = null, tint: Color = LocalContentColor.current, size: Dp = Size.icon) {
    val label = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(label.size(size)) {
        scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(symbol.path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
