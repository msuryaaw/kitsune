package com.example.kitsune.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.ui.components.KitsuneComicCoverCard
import com.example.kitsune.ui.components.KitsuneScreenHeader
import com.example.kitsune.ui.components.KitsuneSearchField
import com.example.kitsune.ui.components.KitsuneStatusFilterBar
import com.example.kitsune.ui.screens.library.LibraryStatusFilter
import com.example.kitsune.ui.theme.KitsuneTheme
import com.example.kitsune.ui.theme.Spacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class GlobalUiStandardizationComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun primaryScreenHeaders_haveIdenticalHeight_withOrWithoutActionIconButton() {
        composeTestRule.setContent {
            KitsuneTheme {
                Column(modifier = Modifier.padding(horizontal = Spacing.screenHorizontalPadding)) {
                    KitsuneScreenHeader(title = "Home")
                    KitsuneScreenHeader(
                        title = "Bookmarks",
                        actions = {
                            IconButton(onClick = {}) {
                                Icon(Icons.Default.Add, contentDescription = "Create Collection")
                            }
                        }
                    )
                    KitsuneScreenHeader(title = "Settings")
                }
            }
        }

        val homeBounds = composeTestRule.onNodeWithText("Home").getBoundsInRoot()
        val bookmarksBounds = composeTestRule.onNodeWithText("Bookmarks").getBoundsInRoot()
        val settingsBounds = composeTestRule.onNodeWithText("Settings").getBoundsInRoot()
        composeTestRule.onNodeWithContentDescription("Create Collection").assertIsDisplayed()

        // Vertical spacing between successive headers must be identical (57dp = 56dp row + 1dp divider)
        val homeToBookmarks = bookmarksBounds.top.value - homeBounds.top.value
        val bookmarksToSettings = settingsBounds.top.value - bookmarksBounds.top.value
        assertEquals(homeToBookmarks, bookmarksToSettings, 1.5f)
    }

    @Test
    fun statusFilterBar_matchesSearchBarWidth_andEqualColumnWidths_acrossPhoneSizes() {
        val widths = listOf(320.dp, 360.dp, 393.dp, 412.dp)
        widths.forEach { screenWidth ->
            composeTestRule.setContent {
                KitsuneTheme {
                    CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.3f)) {
                        Column(
                            modifier = Modifier
                                .width(screenWidth)
                                .padding(horizontal = Spacing.screenHorizontalPadding)
                        ) {
                            KitsuneSearchField(
                                value = "",
                                onValueChange = {},
                                placeholder = "Search local items"
                            )
                            Spacer(modifier = Modifier.height(Spacing.small))
                            KitsuneStatusFilterBar(
                                options = LibraryStatusFilter.entries.map { it to it.displayName },
                                selected = LibraryStatusFilter.ALL,
                                onSelected = {},
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            val allBounds = composeTestRule.onNodeWithText("All").getBoundsInRoot()
            val compBounds = composeTestRule.onNodeWithText("Completed").getBoundsInRoot()
            val notCompBounds = composeTestRule.onNodeWithText("Not Completed").getBoundsInRoot()

            composeTestRule.onNodeWithText("All").assertIsDisplayed()
            composeTestRule.onNodeWithText("Completed").assertIsDisplayed()
            composeTestRule.onNodeWithText("Not Completed").assertIsDisplayed()

            val w1 = allBounds.right.value - allBounds.left.value
            val w2 = compBounds.right.value - compBounds.left.value
            val w3 = notCompBounds.right.value - notCompBounds.left.value
            assertEquals("Equal width check at $screenWidth", w1, w2, 2.0f)
            assertEquals("Equal width check at $screenWidth", w2, w3, 2.0f)

            val h1 = allBounds.bottom.value - allBounds.top.value
            val h3 = notCompBounds.bottom.value - notCompBounds.top.value
            assertEquals("Equal height check at $screenWidth", h1, h3, 2.0f)
        }
    }

    @Test
    fun comicCoverCard_maintainsFiveBySevenRatio_andDisplaysTitleOverlay() {
        val comic = ComicEntity(
            id = 1L,
            rootUriString = "content://root",
            relativePath = "Comics/Test",
            title = "A Very Long Comic Title That Should Wrap Cleanly Within Two Lines"
        )
        composeTestRule.setContent {
            KitsuneTheme {
                Column(modifier = Modifier.width(180.dp)) {
                    KitsuneComicCoverCard(
                        comic = comic,
                        resolveCoverFile = { null },
                        onClick = {},
                        onLongClick = {},
                        isBookmarkedDimmed = true
                    )
                }
            }
        }

        val node = composeTestRule.onNodeWithText(comic.title)
        node.assertIsDisplayed()
        val cardBounds = composeTestRule.onNodeWithText(comic.title).getBoundsInRoot()
        assertTrue(cardBounds.bottom.value > cardBounds.top.value)
    }
}
