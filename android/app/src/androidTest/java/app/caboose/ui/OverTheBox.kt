package app.caboose.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp

/**
 * Brings this into sight over the box at the foot of [page]. The page goes on behind the box, so what [performScrollTo] brings to its lower
 * edge can lie under it, where a tap types.
 */
internal fun SemanticsNodeInteraction.scrollOverTheBox(page: ComposeTestRule): SemanticsNodeInteraction {
    performScrollTo()
    val box = page.onAllNodes(hasContentDescription("Message") or SemanticsMatcher.expectValue(SemanticsProperties.TraversalIndex, 1f)).fetchSemanticsNodes().minOfOrNull { it.boundsInRoot.top } ?: return this
    val under = fetchSemanticsNode().run { positionInRoot.y + size.height } - box + with(page.density) { 24.dp.toPx() }
    if (under > 0) { page.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, under) }; page.waitForIdle() }
    return this
}
