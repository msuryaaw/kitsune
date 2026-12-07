package com.example.kitsune.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.ui.theme.ComponentShapes
import com.example.kitsune.ui.theme.ControlSizes
import com.example.kitsune.ui.theme.IconSizes
import com.example.kitsune.ui.theme.KitsuneTextPrimary
import com.example.kitsune.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared 5:7 comic cover grid card used by both Library and Bookmark Collection Detail.
 *
 * Layer order:
 * 1. Original sharp cover image (or placeholder)
 * 2. Optional Library bookmark membership dimming (0.45f black)
 * 3. Smooth progressive dark bottom gradient (no blur, no solid rectangle)
 * 4. Compact bottom-start title text (12.sp SemiBold, max 2 lines, ellipsis)
 * 5. Selection indicator when selected
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KitsuneComicCoverCard(
    comic: ComicEntity,
    resolveCoverFile: suspend (Long) -> File?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    isBookmarkedDimmed: Boolean = false,
    membershipContentDescription: String? = null
) {
    val context = LocalContext.current

    // Resolve cached cover file off main thread; key excludes selection/bookmark state so overlays never re-trigger loading.
    val coverFile by produceState<File?>(
        initialValue = null,
        key1 = comic.id,
        key2 = comic.coverEntryPath,
        key3 = comic.lastScannedAt
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { resolveCoverFile(comic.id) }.getOrNull()
        }
    }

    val imageRequest = remember(coverFile, comic.id, comic.lastScannedAt) {
        coverFile?.let { file ->
            ImageRequest.Builder(context)
                .data(file)
                .size(360, 504) // 5:7 aspect target
                .memoryCacheKey("cover_${comic.id}_${comic.lastScannedAt}")
                .crossfade(false)
                .build()
        }
    }
    val painter = rememberAsyncImagePainter(model = imageRequest)
    val isImageReady = coverFile != null && painter.state is AsyncImagePainter.State.Success

    val bottomDarkGradientBrush = remember {
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.38f to Color.Transparent,
            0.68f to Color.Black.copy(alpha = 0.48f),
            1.0f to Color.Black.copy(alpha = 0.88f)
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(5f / 7f)
            .then(
                if (membershipContentDescription != null) {
                    Modifier.semantics { contentDescription = membershipContentDescription }
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        border = if (isSelected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(ControlSizes.borderWidth, MaterialTheme.colorScheme.outline)
        }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 1. Original cover or placeholder
            if (coverFile != null) {
                Image(
                    painter = painter,
                    contentDescription = "Cover for ${comic.title}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (!isImageReady) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(IconSizes.emphasized)
                        )
                    }
                }
            }

            // 2. Bookmark membership dimming (Library only)
            if (isBookmarkedDimmed) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                )
            }

            // 3. Smooth progressive dark gradient at bottom (no blur, no solid rectangle)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bottomDarkGradientBrush)
            )

            // 4. Compact title overlay at bottom-start
            Text(
                text = comic.title,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = KitsuneTextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.small, vertical = Spacing.small)
            )

            // 5. Selection indicator
            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(Spacing.small)
                        .size(IconSizes.large)
                )
            }
        }
    }
}
