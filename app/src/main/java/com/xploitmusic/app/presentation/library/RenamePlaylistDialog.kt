package com.xploitmusic.app.presentation.library

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RenamePlaylistDialog(
    playlistId: Long,
    currentName: String,
    onDismiss: () -> Unit,
    onSave: suspend (String) -> Boolean,
) {
    var name by rememberSaveable(playlistId) { mutableStateOf(currentName) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val canSave = !saving && name.isNotBlank() && name.trim() != currentName
    val submit: () -> Unit = {
        if (canSave) {
            saving = true
            scope.launch {
                try {
                    if (onSave(name.trim())) onDismiss()
                    else error = "No se pudo guardar. La playlist puede haber sido eliminada."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = "No se pudo guardar el nombre. Intenta de nuevo."
                } finally {
                    saving = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Cambiar nombre") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; error = null },
                enabled = !saving,
                singleLine = true,
                label = { Text("Nombre de la playlist") },
                isError = error != null,
                supportingText = { error?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        submit()
                        keyboardController?.hide()
                    }
                ),
                modifier = Modifier.focusRequester(focusRequester)
            )
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = submit
            ) { Text(if (saving) "Guardando…" else "Guardar") }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
