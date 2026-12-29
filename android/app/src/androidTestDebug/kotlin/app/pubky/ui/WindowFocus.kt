package app.pubky.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry

// A dialog and a sheet are windows of their own. The system gives one the focus some time after its content is composed, which Compose's idling
// does not know of.

/** With the view that holds the node with [tag] in its window. */
internal fun <T> ComposeTestRule.onWindow(tag: String, read: (View) -> T): T {
    val root = onNodeWithTag(tag).fetchSemanticsNode().root as ViewRootForTest
    return runOnUiThread { read(root.view) }
}

/**
 * The system's Back, as when the reader presses it, once the window that shows the node with [tag] has the focus. The key goes to whichever
 * window has it, so one that is sent too early is taken by the window behind.
 */
internal fun ComposeTestRule.pressBackIn(tag: String) {
    waitUntil("the window of $tag has the focus", 10_000L) { onWindow(tag) { it.hasWindowFocus() } }
    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
}
