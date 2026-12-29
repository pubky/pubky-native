package app.pubky.ui

import android.text.InputType
import android.view.View
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.view.Window
import android.view.WindowManager.LayoutParams
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * Whether the user has closed the keyboard of a dialog with a text, for the dialog that takes its place when the activity is rebuilt for another
 * configuration, as by a rotation. Kept beside the text and in no saved state: a draft that a new process opens comes with the keyboard.
 */
internal class ClosedKeyboard {
    /** It was up, and is not although the window has had the focus for [SETTLED_MILLIS]. What closes it otherwise takes the focus: a menu, a picker, a question, another app. */
    var isClosed = false

    /** Only from one activity to the next. */
    var staysClosed = false
}

/** What [keyboardOnOpening] says of a field: its [modifier], and whether the keyboard [comes] with the focus. */
internal class KeyboardOnOpening(val modifier: Modifier, val comes: Boolean)

/**
 * For the text field that has the focus from the moment the dialog it is in opens. The keyboard comes with it, unless [closed] says that it stays closed.
 *
 * Then the field has the focus, so that a hardware keyboard types, but takes nothing from an input method until it is tapped.
 */
@Composable
internal fun keyboardOnOpening(closed: ClosedKeyboard): KeyboardOnOpening {
    val view = LocalView.current
    val activity = LocalActivity.current
    val field = remember { FocusRequester() }
    var comes by remember { mutableStateOf(!closed.staysClosed) }
    var wasUp by remember { mutableStateOf(false) }
    DisposableEffect(closed) {
        closed.isClosed = closed.staysClosed
        closed.staysClosed = false
        onDispose { closed.staysClosed = closed.isClosed && activity?.isChangingConfigurations == true }
    }
    val isUp = WindowInsets.isImeVisible
    val hasWindowFocus = LocalWindowInfo.current.isWindowFocused
    DisposableEffect(closed, isUp, hasWindowFocus) {
        val close = Runnable { closed.isClosed = true }
        if (isUp) {
            wasUp = true
            comes = true
            closed.isClosed = false
        } else if (wasUp && hasWindowFocus) {
            view.postDelayed(close, SETTLED_MILLIS)
        }
        onDispose { view.removeCallbacks(close) }
    }
    val opens = comes
    val modifier = Modifier
        .then(KeyboardOnOpeningElement(takesText = opens))
        .focusRequester(field)
        // A tap by TalkBack only shows the keyboard where the field has the focus, which without an input method to talk to brings none.
        .semantics {
            if (!opens) {
                onClick {
                    field.requestFocus()
                    comes = true
                    true
                }
            }
        }
    return KeyboardOnOpening(modifier, opens)
}

/** The keyboard and the window focus go one after the other, in either order. */
private const val SETTLED_MILLIS = 500L

/**
 * As a window gets the window focus, the system hides the keyboard if the window does not say what becomes of it, and one that is up, as after a
 * rotation, also if nothing in the window takes text. Compose's field starts to take text, and shows the keyboard, at that same moment.
 * Whichever of the two reached the main thread last won. So before that moment the window says that the keyboard stays as it is, and with
 * [takesText] there is something that takes text, whose place the field then takes. Not for a field that is read-only: it would never take it.
 */
private data class KeyboardOnOpeningElement(private val takesText: Boolean) : ModifierNodeElement<KeyboardOnOpeningNode>() {
    override fun create() = KeyboardOnOpeningNode(takesText)

    /** What matters is how it opened. */
    override fun update(node: KeyboardOnOpeningNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "keyboardOnOpening"
    }
}

private class KeyboardOnOpeningNode(private val takesText: Boolean) :
    Modifier.Node(),
    PlatformTextInputModifierNode {
    private var view: View? = null
    private var window: Window? = null

    /** Each time, just before the system reads it: Compose's Dialog sets a mode without this again whenever it is composed. */
    private val leavesKeyboard = OnWindowFocusChangeListener { isFocused ->
        if (isFocused) window?.run { setSoftInputMode(attributes.softInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST or LayoutParams.SOFT_INPUT_STATE_UNCHANGED) }
    }

    override fun onAttach() {
        val view = requireView()
        // Any other window has the focus already.
        window = (view.parent as? DialogWindowProvider)?.window ?: return
        this.view = view
        view.viewTreeObserver.addOnWindowFocusChangeListener(leavesKeyboard)
        if (view.hasWindowFocus() || !takesText) return
        // At once: later may be after the window focus.
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            establishTextInputSession {
                startInputMethod(
                    PlatformTextInputMethodRequest { editor ->
                        // As Compose's field: one without a type has the keyboard close itself where it would fill a low screen.
                        editor.inputType = InputType.TYPE_CLASS_TEXT
                        editor.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
                        BaseInputConnection(view, false)
                    },
                )
            }
        }
    }

    override fun onDetach() {
        view?.viewTreeObserver?.removeOnWindowFocusChangeListener(leavesKeyboard)
        view = null
        window = null
    }
}
