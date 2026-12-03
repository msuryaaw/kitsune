package com.example.kitsune.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared spacing scale tokens based on 4dp increments for Phase 11 & Phase 12 Warm Dark Design System.
 */
object Spacing {
    val none: Dp = 0.dp
    val extraSmall: Dp = 4.dp
    val small: Dp = 8.dp
    val medium: Dp = 12.dp
    val large: Dp = 16.dp
    val extraLarge: Dp = 24.dp
    val huge: Dp = 32.dp

    // Standard control and layout dimensions
    val minInteractiveTouchTarget: Dp = 48.dp
    val buttonMinHeight: Dp = 48.dp
    val controlMinHeight: Dp = 48.dp
    val toolbarMinHeight: Dp = 56.dp
    val screenHorizontalPadding: Dp = 16.dp
    val screenVerticalPadding: Dp = 16.dp
}

/**
 * Semantic button height & padding tokens.
 */
object ButtonSizes {
    val compactHeight: Dp = 40.dp
    val defaultHeight: Dp = 48.dp
    val largeHeight: Dp = 48.dp
    val horizontalPadding: Dp = 16.dp
    val largeHorizontalPadding: Dp = 20.dp
    val iconSpacing: Dp = 8.dp
}

/**
 * Semantic icon glyph size tokens by visual role.
 */
object IconSizes {
    val small: Dp = 16.dp
    val medium: Dp = 20.dp
    val large: Dp = 24.dp
    val emphasized: Dp = 28.dp
}

/**
 * Semantic icon container size tokens.
 */
object IconContainerSizes {
    val medium: Dp = 36.dp
    val large: Dp = 56.dp
}

/**
 * Semantic control & card size tokens.
 */
object ControlSizes {
    val searchFieldHeight: Dp = 48.dp
    val segmentedHeight: Dp = 44.dp
    val toolbarHeight: Dp = 56.dp
    val touchTargetMin: Dp = 48.dp
    val borderWidth: Dp = 1.dp
}

object CardSizes {
    val standardPadding: Dp = 12.dp
    val featuredPadding: Dp = 16.dp
}
