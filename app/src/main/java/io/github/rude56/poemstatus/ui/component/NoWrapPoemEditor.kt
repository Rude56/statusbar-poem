package io.github.rude56.poemstatus.ui.component

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.ArrowKeyMovementMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Compose measures only the bounded viewport; native multiline layout owns both scroll axes.
 * Unlike BasicTextField + horizontalScroll, a long hard line never becomes a Compose text width.
 * Android TextView still has its own finite layout-width limit; this is not an unlimited editor.
 */
@Composable
fun NoWrapPoemEditor(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    textColor: Color,
    hintColor: Color,
    cursorColor: Color,
    textSize: TextUnit = 16.sp,
    placeholder: String? = null,
    accessibilityLabel: String? = null,
) {
    val textSizePx = with(LocalDensity.current) { textSize.toPx() }
    AndroidView(
        modifier = modifier,
        factory = { context -> NoWrapPoemEditText(context) },
        update = { editor ->
            editor.bind(value, onValueChange, readOnly)
            editor.hint = placeholder
            editor.contentDescription = accessibilityLabel
            editor.setTextColor(textColor.toArgb())
            editor.setHintTextColor(hintColor.toArgb())
            if (editor.textSize != textSizePx) editor.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
            val accent = cursorColor.toArgb()
            editor.textCursorDrawable?.setTint(accent)
            editor.textSelectHandle?.setTint(accent)
            editor.textSelectHandleLeft?.setTint(accent)
            editor.textSelectHandleRight?.setTint(accent)
            editor.highlightColor = accent and 0x00ffffff or 0x55000000
        },
        onRelease = { it.onValueChange = {} },
    )
}

/** Kept separate from Compose so device tests can exercise the real Android text layout. */
internal class NoWrapPoemEditText(context: Context) : EditText(context) {
    internal var onValueChange: (String) -> Unit = {}
    private var syncingText = false
    private var readOnlyMode = false
    private val editingKeyListener: android.text.method.KeyListener

    init {
        backgroundTintList = ColorStateList.valueOf(AndroidColor.TRANSPARENT)
        setBackgroundColor(AndroidColor.TRANSPARENT)
        setPadding(0, 0, 0, 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        // Never use setSingleLine(true): it transforms real newlines into spaces.
        setHorizontallyScrolling(true)
        gravity = Gravity.TOP or Gravity.START
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        editingKeyListener = requireNotNull(keyListener)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!syncingText) onValueChange(s?.toString().orEmpty())
            }
        })
    }

    internal fun bind(value: String, onChange: (String) -> Unit, readOnly: Boolean) {
        onValueChange = onChange
        if (text.toString() != value) {
            val start = selectionStart.coerceAtLeast(0).coerceAtMost(value.length)
            val end = selectionEnd.coerceAtLeast(0).coerceAtMost(value.length)
            syncingText = true
            try {
                setText(value)
                setSelection(start, end)
            } finally {
                syncingText = false
            }
        }
        // Change editing configuration only when the mode changes, not on every recomposition.
        if (readOnlyMode != readOnly) {
            readOnlyMode = readOnly
            val start = selectionStart.coerceAtLeast(0)
            val end = selectionEnd.coerceAtLeast(0)
            syncingText = true
            try {
                setTextIsSelectable(readOnly)
                keyListener = if (readOnly) null else editingKeyListener
                if (!readOnly) setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
                movementMethod = ArrowKeyMovementMethod.getInstance()
                isFocusableInTouchMode = true
                isFocusable = true
                showSoftInputOnFocus = !readOnly
                isCursorVisible = !readOnly
                setSelection(start.coerceAtMost(text.length), end.coerceAtMost(text.length))
                // setTextIsSelectable may change TextView's movement/scroll settings.
                setHorizontallyScrolling(true)
            } finally {
                syncingText = false
            }
        }
    }
}
