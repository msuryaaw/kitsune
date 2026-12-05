package com.example.kitsune.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.kitsune.ui.theme.ButtonSizes
import com.example.kitsune.ui.theme.ComponentShapes
import com.example.kitsune.ui.theme.ControlSizes
import com.example.kitsune.ui.theme.IconSizes
import com.example.kitsune.ui.theme.KitsuneOutline
import com.example.kitsune.ui.theme.Spacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Global UI/UX Standardization design system tokens and contracts.
 */
class GlobalUiStandardizationTest {

    @Test
    fun primaryHeaderAndControlTokens_matchStandardizedDimensions() {
        assertEquals(56.dp, ControlSizes.toolbarHeight)
        assertEquals(48.dp, Spacing.controlMinHeight)
        assertEquals(48.dp, ButtonSizes.defaultHeight)
        assertEquals(1.dp, ControlSizes.borderWidth)
        assertEquals(16.dp, Spacing.screenHorizontalPadding)
        assertEquals(8.dp, Spacing.small)
        assertEquals(16.dp, Spacing.large)
        assertEquals(4.dp, Spacing.extraSmall)
        assertEquals(24.dp, IconSizes.large)
        assertEquals(20.dp, IconSizes.medium)
        assertEquals(16.dp, IconSizes.small)
    }

    @Test
    fun colorAndShapeTokens_useSemanticValues() {
        assertEquals(Color(0xFF3A322C), KitsuneOutline)
        assertTrue(ComponentShapes.card != ComponentShapes.button)
        assertEquals(ComponentShapes.chip, ComponentShapes.coverTile)
    }
}
