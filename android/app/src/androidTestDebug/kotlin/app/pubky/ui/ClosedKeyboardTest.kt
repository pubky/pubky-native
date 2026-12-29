package app.pubky.ui

import android.content.Intent
import android.os.SystemClock
import android.view.View
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pubky.MainActivity
import app.pubky.compose.Composers
import app.pubky.debug.AccountLaunches
import app.pubky.debug.AccountScript
import app.pubky.debug.DebugPubkyApplication
import app.pubky.debug.ScriptedWrites
import app.pubky.support.SupportTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The device's own keyboard in the debug app, whose activity is built again. CI's emulator shows one (`theDevicesOwnKeyboardLeavesTheCaretsLine`);
 * a device that is set to show none fails these.
 */
@RunWith(AndroidJUnit4::class)
class ClosedKeyboardTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DebugPubkyApplication
    private var scenario: ActivityScenario<MainActivity>? = null

    /** The tests share one process: the next one finds no composer and no form. */
    @After
    fun leave() {
        if (scenario != null) {
            onComposers {
                open?.discard()
                close()
                support?.feedback?.discard()
            }
        }
        scenario?.close()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theComposersStaysClosedAndATapBringsIt() {
        val activity = openComposer()
        val field = compose.onNodeWithTag(TEXT)
        field.performTextInput("Half a thought")
        field.performTextInputSelection(TextRange(4))
        closeKeyboard(TEXT) { checkNotNull(open).closedKeyboard }

        activity.recreate()
        assertStaysClosed(TEXT)
        // As a hardware keyboard types, where the caret was.
        field.performKeyInput { pressKey(Key.X) }
        waitFor("the letter") { typed(TEXT) == "Halfx a thought" }
        assertStaysClosed(TEXT)

        compose.tapInPlace(TEXT)
        awaitKeyboard(TEXT)
        assertEquals("Halfx a thought", typed(TEXT))
        // One that is open again is there again.
        activity.recreate()
        awaitKeyboard(TEXT)
    }

    @Test
    fun feedbacksStaysClosedAndAnAccessibilityServicesClickBringsIt() {
        val activity = launch()
        onComposers { checkNotNull(support).openFeedback() }
        awaitKeyboard(FEEDBACK)
        activity.recreate()
        awaitKeyboard(FEEDBACK)
        compose.onNodeWithTag(FEEDBACK).performTextInput("Love it")
        closeKeyboard(FEEDBACK) { checkNotNull(support?.feedback).form.closedKeyboard }

        activity.recreate()
        assertStaysClosed(FEEDBACK)
        compose.onNodeWithTag(FEEDBACK).performSemanticsAction(SemanticsActions.OnClick)
        awaitKeyboard(FEEDBACK)
        assertEquals("Love it", typed(FEEDBACK))
    }

    /** What the next activity would be told. That the keyboard then comes back from under the question is not looked at. */
    @Test
    fun aQuestionThatPutsTheKeyboardAwayIsNotTheUserClosingIt() {
        openComposer()
        compose.onNodeWithTag(TEXT).performTextInput("Unsent")
        compose.tapInPlace(TestTags.COMPOSER_CANCEL)
        waitFor("the question, without the keyboard") { exists(TestTags.COMPOSER_KEEP_EDITING) && !isKeyboardUp(TEXT) }
        hold(1_500) { assertFalse("closed by the user", onComposers { checkNotNull(open).closedKeyboard.isClosed }) }
    }

    private fun openComposer(): ActivityScenario<MainActivity> {
        val activity = launch()
        compose.onNodeWithTag(TestTags.HOME_COMPOSE).performClick()
        awaitKeyboard(TEXT)
        return activity
    }

    private fun launch(): ActivityScenario<MainActivity> {
        val intent = Intent(application, MainActivity::class.java)
            .putExtra(AccountScript.EXTRA, AccountLaunches.FEED)
            .putExtra(ScriptedWrites.EXTRA, ScriptedWrites.Script.SUCCESS.value)
        return ActivityScenario.launch<MainActivity>(intent).also {
            scenario = it
            waitFor("Home") { exists(TestTags.HOME_COMPOSE) }
        }
    }

    /** As the keyboard's own key does, without a system back that would close the dialog if it came too early. Until the app has taken note. */
    private fun closeKeyboard(tag: String, closed: Composers.() -> ClosedKeyboard) {
        onWindow(tag) { WindowCompat.getInsetsController((it.parent as DialogWindowProvider).window, it).hide(WindowInsetsCompat.Type.ime()) }
        waitFor("the keyboard is closed") { !isKeyboardUp(tag) && onComposers { closed().isClosed } }
    }

    /** Up for a whole second: a new window can first be told of the keyboard of the old one. */
    private fun awaitKeyboard(tag: String) {
        var since = 0L
        waitFor("the keyboard of $tag") {
            val now = SystemClock.uptimeMillis()
            if (!exists(tag) || !onWindow(tag) { it.hasWindowFocus() && it.onCheckIsTextEditor() } || !isKeyboardUp(tag)) since = 0L else if (since == 0L) since = now
            since != 0L && now - since >= 1_000
        }
    }

    /** Neither up nor asked for: a keyboard is only asked for by a field that takes text from it, so one that is merely late fails this too. */
    private fun assertStaysClosed(tag: String) {
        waitFor("$tag has the focus") {
            exists(tag) && onWindow(tag) { it.hasWindowFocus() } && compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Focused]
        }
        hold(3_000) {
            assertFalse("the keyboard came", isKeyboardUp(tag))
            assertFalse("the keyboard is asked for", onWindow(tag) { it.onCheckIsTextEditor() })
        }
        compose.onNodeWithTag(tag).assertIsFocused()
    }

    private fun hold(millis: Long, check: () -> Unit) {
        val end = SystemClock.uptimeMillis() + millis
        while (SystemClock.uptimeMillis() < end) {
            compose.waitForIdle()
            check()
            SystemClock.sleep(50)
        }
    }

    private fun isKeyboardUp(tag: String) = onWindow(tag) { ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime()) == true }

    /** With the view that holds the node with [tag] in its window. */
    private fun <T> onWindow(tag: String, read: (View) -> T): T {
        val root = compose.onNodeWithTag(tag).fetchSemanticsNode().root as ViewRootForTest
        return compose.runOnUiThread { read(root.view) }
    }

    private fun <T> onComposers(read: Composers.() -> T): T = compose.runOnUiThread { checkNotNull(application.container.feed(application)?.composers).read() }

    private fun typed(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun waitFor(what: String, condition: () -> Boolean) = compose.waitUntil(what, 20_000L, condition)

    private companion object {
        const val TEXT = TestTags.COMPOSER_TEXT
        const val FEEDBACK = SupportTags.FEEDBACK_TEXT
    }
}
