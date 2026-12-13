package com.blockcolc.preview.world

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged

/** Supplies an Android InputConnection. The glyphs being edited are drawn by Filament. */
@Composable internal fun WorldIme(request: WorldHostAction, text: String, onText: (String) -> Unit, onDone: () -> Unit) {
    val change = rememberUpdatedState(onText)
    val done = rememberUpdatedState(onDone)
    key(request.id) {
        val handle = remember { arrayOfNulls<EditText>(1) }
        AndroidView(modifier = Modifier.size(1.dp), factory = { context ->
            EditText(context).apply {
                background = null
                setTextColor(android.graphics.Color.TRANSPARENT)
                setHintTextColor(android.graphics.Color.TRANSPARENT)
                highlightColor = android.graphics.Color.TRANSPARENT
                isCursorVisible = false
                setPadding(0,0,0,0)
                if(android.os.Build.VERSION.SDK_INT >= 26)
                    importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                setSingleLine(true)
                inputType = if (request.id == "cloud/password")
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                contentDescription = request.label
                setText(text)
                setSelection(length())
                doAfterTextChanged { change.value(it?.toString().orEmpty()) }
                setOnEditorActionListener { _, action, event ->
                    if (action == EditorInfo.IME_ACTION_DONE || event?.let { it.keyCode == KeyEvent.KEYCODE_ENTER && it.action == KeyEvent.ACTION_DOWN } == true) {
                        done.value(); true
                    } else false
                }
                handle[0] = this
                post {
                    if (isAttachedToWindow) {
                        requestFocus()
                        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
        })
        DisposableEffect(Unit) {
            onDispose {
                handle[0]?.let { field ->
                    (field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(field.windowToken, 0)
                    field.clearFocus()
                }
            }
        }
    }
}
