package app.pubky.ui

import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import app.pubky.AppContainer
import app.pubky.compose.Composer
import app.pubky.compose.ComposerDraftStore
import app.pubky.compose.ComposerRig
import app.pubky.debug.ScriptedWrites
import app.pubky.debug.SyntheticNexus
import app.pubky.debug.syntheticHomeFeed
import app.pubky.support.SupportForms
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * What lets the keyboard come with a dialog, on which the system decides as the window gets the focus. Not whether it comes: without this it does too,
 * whenever the app is slow enough. No keyboard opens here.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class KeyboardOnOpeningTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val rig = ComposerRig()
    private val root = File(context.cacheDir, "keyboard-${UUID.randomUUID()}")
    private val scope = MainScope()

    @After
    fun cleanUp() {
        rig.close()
        scope.cancel()
        root.deleteRecursively()
    }

    @Test
    fun theComposerTakesTextAndLeavesTheKeyboardAsItIsByTheTimeItsWindowHasTheFocus() = assertReadyForTheFocus { Composer(rig.model) {} }

    @Test
    fun soDoesFeedback() {
        val writes = ScriptedWrites(latencyMillis = 0)
        val feed = syntheticHomeFeed(root, SyntheticNexus(latencyMillis = 0), login = writes.login, composers = writes.composers(ComposerDraftStore(File(root, "drafts")), scope))
        val support = checkNotNull(checkNotNull(AppContainer(feed).feed(context)).composers?.support)
        compose.runOnUiThread { support.openFeedback() }
        assertReadyForTheFocus { SupportForms(support) }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun assertReadyForTheFocus(dialog: @Composable () -> Unit) {
        val focusedAsItAsked = mutableListOf<Boolean>()
        compose.setContent {
            rig.Around {
                InterceptPlatformTextInput(
                    interceptor = { _, _ ->
                        focusedAsItAsked += newestWindow().hasWindowFocus()
                        awaitCancellation()
                    },
                    content = dialog,
                )
            }
        }
        compose.waitUntil("the dialog has the window focus and its field takes text", 10_000) {
            compose.runOnUiThread { newestWindow().hasWindowFocus() } && true in focusedAsItAsked
        }
        assertFalse("something takes text before that", focusedAsItAsked.first())
        val mode = compose.runOnUiThread { (newestWindow().layoutParams as LayoutParams).softInputMode }
        assertEquals("the keyboard stays as it is", LayoutParams.SOFT_INPUT_STATE_UNCHANGED, mode and LayoutParams.SOFT_INPUT_MASK_STATE)
    }

    private fun newestWindow() = WindowInspector.getGlobalWindowViews().last()
}
