package app.sideline.tv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w960dp-h540dp-land-mdpi")
class ChannelListingTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun bothLinesFitAndGuideUpdatesKeepTheRowStable() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val title = mutableStateOf<String?>(null)
        val fraction = mutableStateOf<Float?>(null)
        val bar = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        host.get().setContent {
            SidelineTheme {
                ChannelListing("US: BBC America", title.value, fraction.value, Modifier.width(330.dp).testTag("row"))
            }
        }
        fun bounds() = ui.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot
        val empty = bounds()
        ui.onNode(bar).assertDoesNotExist()
        ui.runOnIdle { title.value = "Movie · Young Frankenstein" }
        ui.onNode(bar).assertDoesNotExist()
        ui.runOnIdle { fraction.value = .5f }
        val name = ui.onNodeWithText("US: BBC America").fetchSemanticsNode().boundsInRoot
        val programme = ui.onNodeWithText("Movie · Young Frankenstein").fetchSemanticsNode().boundsInRoot
        val track = ui.onNode(bar).fetchSemanticsNode()
        assertEquals(.5f,track.config[SemanticsProperties.ProgressBarRangeInfo].current,0f)
        assertTrue(programme.top >= name.bottom)
        assertTrue(programme.height >= 12f)
        assertTrue(track.boundsInRoot.top >= programme.bottom)
        assertTrue(track.boundsInRoot.bottom <= bounds().bottom)
        assertEquals(empty.height,bounds().height,0f)
        ui.runOnIdle { title.value = "A very long programme title ".repeat(6); fraction.value = 0f }
        assertEquals(empty.height,bounds().height,0f)
        host.close()
    }
}
