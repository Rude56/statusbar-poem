package io.github.rude56.poemstatus.ui.screen.edit

import androidx.compose.runtime.Immutable

@Immutable
data class PoemEditUiState(
    val text: String,
    val error: String?,
    val isNew: Boolean,
)

@Immutable
data class PoemEditActions(
    val onTextChange: (String) -> Unit,
    val onCancel: () -> Unit,
    val onSave: () -> Unit,
    val onDelete: () -> Unit,
    val onImeDone: () -> Unit,
)
