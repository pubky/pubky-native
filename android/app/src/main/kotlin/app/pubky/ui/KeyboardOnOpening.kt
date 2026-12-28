package app.pubky.ui

import android.text.InputType
import android.view.View
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.view.Window
import android.view.WindowManager.LayoutParams
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * For the text field that has the focus, and with it the keyboard, from the moment the dialog it is in opens.
 *
 * As a window gets the window focus, the system hides the keyboard if the window does not say what becomes of it, and one that is up, as after a
 * rotation, also if nothing in the window takes text. Compose's field starts to take text, and shows the keyboard, at that same moment.
 * Whichever of the two reached the main thread last won. So before that moment the window says that the keyboard stays as it is, and
 * there is something that takes text, whose place the field then takes. Not for a field that is read-only: it would never take it.
 */
internal fun Modifier.keyboardOnOpening(): Modifier = this then KeyboardOnOpeningElement

private data object KeyboardOnOpeningElement : ModifierNodeElement<KeyboardOnOpeningNode>() {
    override fun create() = KeyboardOnOpeningNode()

    override fun update(node: KeyboardOnOpeningNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "keyboardOnOpening"
    }
}

private class KeyboardOnOpeningNode :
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
        if (view.hasWindowFocus()) return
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
