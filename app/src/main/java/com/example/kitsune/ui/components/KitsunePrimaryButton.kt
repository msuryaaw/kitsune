package com.example.kitsune.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.kitsune.ui.theme.ButtonSizes
import com.example.kitsune.ui.theme.ComponentShapes
import com.example.kitsune.ui.theme.IconSizes
import com.example.kitsune.ui.theme.KitsuneTextDisabled
import com.example.kitsune.ui.theme.Spacing

/**
 * Shared primary action button per Warm Dark Design System.
 * Features warm orange fill, rounded pill ends, min height 48dp, and high contrast label.
 */
@Composable
fun KitsunePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ButtonSizes.largeHeight),
        shape = ComponentShapes.button,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = KitsuneTextDisabled
        ),
        contentPadding = PaddingValues(horizontal = ButtonSizes.largeHorizontalPadding, vertical = 12.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(IconSizes.medium)
            )
            Spacer(modifier = Modifier.width(ButtonSizes.iconSpacing))
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}
