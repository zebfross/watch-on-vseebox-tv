package app.ember.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType

/** A centred panel over a dimmed screen; BACK closes it. */
@Composable
fun EmberDialog(
    title: String,
    onDismiss: () -> Unit,
    initialFocus: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(440.dp).background(Ember.surfaceContainer, Rounded).border(1.dp, Ember.outlineVariant, Rounded).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = EmberType.headlineMd, color = Ember.onSurface)
            content()
        }
        if (initialFocus != null) FocusWhenWindowFocused(initialFocus)
    }
}

/**
 * Focus [focus] once the dialog's window has focus. The dialog subcomposes
 * in its own window, which takes focus a frame or two after it first
 * appears; a request made before then is dropped, leaving the remote with
 * nothing focused, so the arrows have nowhere to move from.
 */
@Composable
private fun FocusWhenWindowFocused(focus: FocusRequester) {
    val view = LocalView.current
    LaunchedEffect(focus) {
        repeat(60) {
            withFrameNanos { }
            if (view.hasWindowFocus() && runCatching { focus.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
        }
    }
}

/**
 * A text box that works with a remote: it's focusable like everything else,
 * shows a cyan ring when focused, and OK opens the on-screen keyboard.
 */
@Composable
fun EmberTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onSubmit: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        value = field,
        onValueChange = { field = it; onValueChange(it.text) },
        singleLine = true,
        textStyle = EmberType.bodyMd.copy(color = Ember.onSurface, fontSize = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp)),
        cursorBrush = SolidColor(Ember.primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }, onGo = { onSubmit() }, onSearch = { onSubmit() }, onNext = { onSubmit() }),
        // Text fields keep UP/DOWN for themselves; on a TV those must move
        // focus, or the remote can never leave the box.
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                    Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                    else -> false
                }
            },
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth()
                    .background(if (focused) Ember.surfaceHighest else Ember.surfaceHigh, Rounded)
                    .border(2.dp, if (focused) Ember.primary else Ember.outlineVariant, Rounded)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                if (value.isEmpty()) Text(placeholder, style = EmberType.bodyMd, color = Ember.outline)
                inner()
            }
        },
    )
}

/** Asks for a short piece of text, such as a list name. */
@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    placeholder: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    val submit = { if (text.isNotBlank()) onConfirm(text.trim().take(60)) }
    EmberDialog(title, onDismiss, initialFocus = focus) {
        EmberTextField(text, { text = it.take(60) }, placeholder, Modifier.fillMaxWidth().focusRequester(focus), onSubmit = submit)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton(confirm, submit, kind = ButtonKind.Primary)
            EmberButton("Cancel", onDismiss)
        }
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    EmberDialog(title, onDismiss, initialFocus = focus) {
        Text(body, style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton("Cancel", onDismiss, Modifier.focusRequester(focus))
            EmberButton(confirm, onConfirm, kind = ButtonKind.Danger, icon = Icons.DELETE)
        }
    }
}
