package dev.ytkara.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A text field the remote can move past. On Fire TV the keyboard pops up whenever a text field
 * gains focus, and Back on the keyboard clears focus altogether, so a plain field traps the
 * D-pad. Here the D-pad focuses a box drawn like the field; OK on it focuses the real field and
 * opens the keyboard. The keyboard's action key calls [onSubmit]; either way, when typing ends
 * focus comes back to the box. Put [Modifier.focusRequester] on [modifier] to focus the box.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    imeAction: ImeAction,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 18.sp,
    fontWeight: FontWeight? = null,
    background: Color = Kara.Surface,
    shape: Shape = RoundedCornerShape(14.dp),
    horizontalPadding: Dp = 18.dp,
    verticalPadding: Dp = 10.dp,
    /** False when [onSubmit] moves focus somewhere itself. Back always returns focus to the box. */
    refocusAfterSubmit: Boolean = true,
) {
    var editing by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    /** Bumped when typing ends, to put focus back on the box once the focus change settles. */
    var refocus by remember { mutableIntStateOf(0) }
    var submitted by remember { mutableStateOf(false) }
    val box = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(editing) {
        if (editing) {
            field.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(refocus) {
        if (refocus > 0) runCatching { box.requestFocus() }
    }

    fun submit() {
        submitted = true
        onSubmit()
        editing = false
    }

    Box(
        modifier
            .focusRequester(box)
            .onFocusChanged { focused = it.hasFocus }
            .clip(shape)
            .background(background)
            .then(if (focused) Modifier.border(3.dp, Kara.Accent, shape) else Modifier.border(2.dp, Kara.SurfaceHigh, shape))
            .clickable(enabled = !editing) { editing = true },
    ) {
        var fieldFocused by remember { mutableStateOf(false) }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = Kara.Text, fontSize = fontSize, fontWeight = fontWeight),
            cursorBrush = SolidColor(Kara.Pink),
            keyboardOptions = KeyboardOptions(imeAction = imeAction),
            // The Fire TV keyboard labels its action key "Next"; whatever it sends, submit.
            keyboardActions = KeyboardActions(
                onSearch = { submit() }, onNext = { submit() }, onDone = { submit() },
                onGo = { submit() }, onSend = { submit() },
            ),
            modifier = Modifier
                .focusRequester(field)
                // Only reachable through OK on the box, never by moving the D-pad.
                .focusProperties { canFocus = editing }
                .onFocusChanged {
                    val was = fieldFocused
                    fieldFocused = it.isFocused
                    // Typing ended (the action key, or Back clearing focus): back to the box.
                    if (was && !it.isFocused) {
                        editing = false
                        if (!submitted || refocusAfterSubmit) refocus++
                        submitted = false
                    }
                }
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = Kara.TextDim, fontSize = fontSize, fontWeight = fontWeight)
                inner()
            },
        )
    }
}

