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
