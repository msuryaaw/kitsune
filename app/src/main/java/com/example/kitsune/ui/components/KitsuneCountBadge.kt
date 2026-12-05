package com.example.kitsune.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.kitsune.ui.theme.ComponentShapes

/**
 * Shared soft-orange rounded-rectangle badge for displaying item counts
 * consistently across Library and Bookmarks screens.
 */
@Composable
fun KitsuneCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
    badgeContentDescription: String? = "$count items"
) {
    Surface(
        modifier = modifier.then(
            if (badgeContentDescription != null) {
                Modifier.semantics { contentDescription = badgeContentDescription }
            } else {
                Modifier
            }
        ),
        shape = ComponentShapes.chip,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
