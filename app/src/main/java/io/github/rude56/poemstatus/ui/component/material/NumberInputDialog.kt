package io.github.rude56.poemstatus.ui.component.material

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.github.rude56.poemstatus.R

@Composable
internal fun NumberInputDialog(
    title: String,
    value: Int,
    range: IntRange,
    unit: String,
    onDismissRequest: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(value.toString()) }
    val parsed = draft.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.filter(Char::isDigit).take(6) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                suffix = { Text(unit) },
                supportingText = { Text(stringResource(R.string.settings_number_range, range.first, range.last)) },
            )
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = {
                    if (parsed != null) onConfirm(parsed.coerceIn(range))
                    onDismissRequest()
                },
            ) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}
