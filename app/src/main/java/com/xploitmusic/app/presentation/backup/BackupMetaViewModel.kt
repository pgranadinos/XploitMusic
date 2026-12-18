package com.xploitmusic.app.presentation.backup

import androidx.lifecycle.ViewModel
import com.xploitmusic.app.domain.repository.BackupSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class BackupMetaViewModel @Inject constructor(
    private val backupSettings: BackupSettings
) : ViewModel() {

    val lastExportAt: StateFlow<Long?> = backupSettings.lastExportAt

    fun recordExport() {
        backupSettings.setLastExportAt(System.currentTimeMillis())
    }
}
