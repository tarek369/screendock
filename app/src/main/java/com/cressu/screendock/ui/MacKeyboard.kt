package com.cressu.screendock.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.cressu.screendock.touch.TouchEvent
import com.cressu.screendock.ui.theme.Palette

/** Pure keyboard rules (unit-tested): what to send for typed text and hardware keys. */
object MacKeys {
    /** Invisible text the field keeps so a backspace on "empty" input is still seen. */
    const val SENTINEL = "​​"

    /** Android hardware key codes -> helper key names. */
    val named: Map<Int, String> = mapOf(
        AndroidKeyEvent.KEYCODE_DEL to "backspace",
        AndroidKeyEvent.KEYCODE_FORWARD_DEL to "delete",
        AndroidKeyEvent.KEYCODE_ENTER to "enter",
        AndroidKeyEvent.KEYCODE_NUMPAD_ENTER to "enter",
        AndroidKeyEvent.KEYCODE_TAB to "tab",
        AndroidKeyEvent.KEYCODE_ESCAPE to "esc",
        AndroidKeyEvent.KEYCODE_DPAD_LEFT to "left",
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT to "right",
        AndroidKeyEvent.KEYCODE_DPAD_UP to "up",
        AndroidKeyEvent.KEYCODE_DPAD_DOWN to "down",
        AndroidKeyEvent.KEYCODE_MOVE_HOME to "home",
        AndroidKeyEvent.KEYCODE_MOVE_END to "end",
        AndroidKeyEvent.KEYCODE_PAGE_UP to "pageup",
        AndroidKeyEvent.KEYCODE_PAGE_DOWN to "pagedown",
    )

    /**
     * The field changed from [SENTINEL] to [newText]: what to send. With sticky [mods] a single
     * letter/digit becomes a shortcut ("char:c" + mods); newlines become Enter.
     */
    fun forTextChange(newText: String, mods: List<String>): List<TouchEvent> {
        if (newText.length < SENTINEL.length) {
            return List(SENTINEL.length - newText.length) { TouchEvent.Key("backspace") }
        }
        val inserted = if (newText.startsWith(SENTINEL)) newText.substring(SENTINEL.length) else newText.replace("​", "")
        if (inserted.isEmpty()) return emptyList()
        if (mods.isNotEmpty() && inserted.length == 1 && inserted[0].isLetterOrDigit()) {
            return listOf(TouchEvent.Key("char:${inserted.lowercase()}", mods))
        }
        val out = mutableListOf<TouchEvent>()
        inserted.split('\n').forEachIndexed { i, part ->
            if (i > 0) out += TouchEvent.Key("enter")
            part.chunked(64).forEach { if (it.isNotEmpty()) out += TouchEvent.Text(it) }
        }
        return out
    }
}

/**
 * Keyboard for the mirrored Mac: opens the tablet's keyboard (password-style input, so every key
 * is sent at once without suggestions) plus a strip with Esc, Tab, arrows and sticky ⌘ ⌥ ⌃ ⇧.
 * A hardware keyboard on the tablet works too (shortcuts included).
 */
@Composable
fun MacKeyboardBar(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val ime = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(MacKeys.SENTINEL, TextRange(MacKeys.SENTINEL.length))) }
    var mods by remember { mutableStateOf(emptyList<String>()) }
    fun send(events: List<TouchEvent>) = events.forEach(com.cressu.screendock.service.AirPlayService::sendMacTouch)
    fun key(name: String) { send(listOf(TouchEvent.Key(name, mods))); mods = emptyList() }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        ime?.show()
    }

    Box(
        modifier
            .fillMaxWidth()
            .imePadding()
            .background(Palette.bgRaised.copy(alpha = 0.94f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyCap("esc") { key("esc") }
            KeyCap("tab ⇥") { key("tab") }
            KeyCap("←") { key("left") }
            KeyCap("↑") { key("up") }
            KeyCap("↓") { key("down") }
            KeyCap("→") { key("right") }
            listOf("cmd" to "⌘", "alt" to "⌥", "ctrl" to "⌃", "shift" to "⇧").forEach { (m, label) ->
                KeyCap(label, active = m in mods) { mods = if (m in mods) mods - m else mods + m }
            }
            KeyCap("⌨ ✕") { ime?.hide(); onClose() }
            // The invisible field that receives the tablet keyboard's input.
            BasicTextField(
                value = value,
                onValueChange = { v ->
                    send(MacKeys.forTextChange(v.text, mods))
                    if (v.text != MacKeys.SENTINEL) mods = emptyList()
                    value = TextFieldValue(MacKeys.SENTINEL, TextRange(MacKeys.SENTINEL.length))
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { key("enter") }),
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val named = MacKeys.named[e.key.nativeKeyCode]
                        val held = buildList {
                            if (e.isMetaPressed) add("cmd")
                            if (e.isAltPressed) add("alt")
                            if (e.isCtrlPressed) add("ctrl")
                            if (e.isShiftPressed) add("shift")
                        }
                        when {
                            named != null -> { send(listOf(TouchEvent.Key(named, held + mods))); mods = emptyList(); true }
                            (e.isMetaPressed || e.isCtrlPressed || e.isAltPressed) && e.utf16CodePoint > 0 -> {
                                val c = e.utf16CodePoint.toChar().lowercaseChar()
                                if (c.isLetterOrDigit()) { send(listOf(TouchEvent.Key("char:$c", held))); true } else false
                            }
                            else -> false
                        }
                    },
            )
        }
    }
}

@Composable
private fun KeyCap(label: String, active: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .background(if (active) Palette.accent else Palette.white.copy(alpha = 0.08f))
            .border(1.dp, Palette.white.copy(alpha = 0.14f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (active) Palette.onAccent else Palette.textPrimary)
    }
}
