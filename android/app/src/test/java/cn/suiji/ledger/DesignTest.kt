package cn.suiji.ledger

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignTest {
    private fun checkContrast(ink: Color, background: Color, minimum: Float = 4.5f) {
        val a = ink.luminance()
        val b = background.luminance()
        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        assertTrue("$ink on $background has contrast $ratio", ratio >= minimum)
    }

    @Test
    fun dayAndNightControls() {
        for (colors in listOf(day, night)) with(colors) {
            checkContrast(onSurface, surface)
            checkContrast(onSurfaceVariant, background)
            checkContrast(onSurfaceVariant, surfaceContainerHighest)
            checkContrast(onPrimary, primary)
            checkContrast(primary, secondaryContainer)
            checkContrast(primary, surface)
            checkContrast(outline, surface, 3f)
            checkContrast(outline, background, 3f)
            checkContrast(error, surface)
            checkContrast(tertiary, surface)
            checkContrast(onErrorContainer, errorContainer)
            checkContrast(onTertiaryContainer, tertiaryContainer)
        }
        checkContrast(Hero.soft, Hero.base.copy(alpha = .82f).compositeOver(Color.White))
    }

    @Test
    fun heatmapNumbersStayLegibleAcrossTheWholeScale() {
        for (palette in listOf(day, night)) {
            checkContrast(palette.onSurface, palette.surfaceContainerHighest)
            for (tint in listOf(palette.primary, palette.error)) {
                for (alpha in 71..255) {
                    val fill = tint.copy(alpha = alpha / 255f).compositeOver(palette.surface)
                    checkContrast(chartInk(fill), fill)
                }
            }
        }
    }
}
