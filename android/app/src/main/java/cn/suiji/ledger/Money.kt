package cn.suiji.ledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

fun fen(text: String): Long? = runCatching {
    require(text.length in 1..64 && Regex("""\d+(?:\.\d{1,2})?(?:[+-]\d+(?:\.\d{1,2})?)*""").matches(text))
    val total = Regex("""[+-]?\d+(?:\.\d{1,2})?""").findAll(text)
        .fold(BigDecimal.ZERO) { a, m -> a + BigDecimal(m.value) }
    total.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
}.getOrNull()?.takeIf { it in 0L..1_000_000_000_000L }

fun decimal(n: Long) = BigDecimal.valueOf(n, 2).toPlainString()
fun yuan(n: Long) = String.format(Locale.CHINA, "¥%,.2f", BigDecimal.valueOf(n, 2))

// Build only valid expression prefixes. A trailing operator or dot is still editable.
fun amountKey(value: String, key: Char): String {
    if (key == '清') return ""
    if (key == '⌫') return value.dropLast(1)
    val part = value.substringAfterLast('+').substringAfterLast('-')
    val result = when {
        key == '+' || key == '-' -> when {
            value.isEmpty() || value.endsWith('.') -> value
            part.isEmpty() -> value.dropLast(1) + key
            else -> value + key
        }
        key == '.' -> when {
            '.' in part -> value
            part.isEmpty() -> value + "0."
            else -> value + key
        }
        key !in '0'..'9' || part.substringAfter('.', "").length >= 2 -> value
        part == "0" -> value.dropLast(1) + key
        else -> value + key
    }
    return if (result.length <= 24) result else value
}
