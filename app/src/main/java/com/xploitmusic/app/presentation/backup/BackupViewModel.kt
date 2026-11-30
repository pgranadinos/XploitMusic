package com.xploitmusic.app.presentation.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xploitmusic.app.data.local.backup.BackupFileAccess
import com.xploitmusic.app.data.local.backup.BackupManager
import com.xploitmusic.app.data.local.backup.BackupRoot
import com.xploitmusic.app.data.local.backup.BackupSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface BackupUiState {
    data object Idle : BackupUiState
    data object Working : BackupUiState
    data object Exported : BackupUiState
    data class ImportPreview(val summary: BackupSummary) : BackupUiState
    data object Imported : BackupUiState
    data class Error(val message: String) : BackupUiState
}

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backupManager: BackupManager,
    private val fileAccess: BackupFileAccess
) : ViewModel() {

    private val _uiState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val uiState = _uiState.asStateFlow()

    private var pendingImport: BackupRoot? = null

    fun export(uri: String) {
        if (_uiState.value == BackupUiState.Working) return
        _uiState.value = BackupUiState.Working
        viewModelScope.launch {
            runCatching {
                val json = backupManager.exportJson()
                fileAccess.writeText(uri, json)
            }.onSuccess {
                _uiState.value = BackupUiState.Exported
            }.onFailure { error ->
                _uiState.value = BackupUiState.Error(
                    error.message ?: "No se pudo exportar la copia"
                )
            }
        }
    }

    /**
     * Lee y valida el archivo completo. No toca la base de datos: solo deja la
     * copia pendiente y publica el resumen para el diálogo de confirmación.
     */
    fun prepareImport(uri: String) {
        if (_uiState.value == BackupUiState.Working) return
        _uiState.value = BackupUiState.Working
        viewModelScope.launch {
            runCatching {
                val json = fileAccess.readText(uri)
                backupManager.parseAndValidateJson(json).getOrThrow()
            }.onSuccess { (root, summary) ->
                pendingImport = root
                _uiState.value = BackupUiState.ImportPreview(summary)
            }.onFailure { error ->
                pendingImport = null
                _uiState.value = BackupUiState.Error(
                    error.message ?: "El archivo no es una copia válida"
                )
            }
        }
    }

    fun confirmImport() {
        val root = pendingImport ?: return
        if (_uiState.value == BackupUiState.Working) return
        _uiState.value = BackupUiState.Working
        viewModelScope.launch {
            backupManager.importJsonMerge(root)
                .onSuccess {
                    pendingImport = null
                    _uiState.value = BackupUiState.Imported
                }
                .onFailure { error ->
                    _uiState.value = BackupUiState.Error(
                        error.message ?: "No se pudo importar la copia"
                    )
                }
        }
    }

    fun cancelImport() {
        pendingImport = null
        _uiState.value = BackupUiState.Idle
    }

    fun dismissMessage() {
        _uiState.value = BackupUiState.Idle
    }
}
