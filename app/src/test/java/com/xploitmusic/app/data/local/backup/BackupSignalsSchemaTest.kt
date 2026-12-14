package com.xploitmusic.app.data.local.backup

import com.google.gson.Gson
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.repository.AutoplaySettings
import com.xploitmusic.app.domain.repository.ThemeSettings
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.Test

class BackupSignalsSchemaTest {

    private val gson = Gson()

    private fun manager(): BackupManager = BackupManager(
        database = mockk<XploitDatabase>(relaxed = true),
        autoplaySettings = mockk<AutoplaySettings>(relaxed = true),
        themeSettings = mockk<ThemeSettings>(relaxed = true),
        sessionCleaner = mockk<SpotifySessionCleaner>(relaxed = true),
        offlineManager = mockk<OfflineManager>(relaxed = true)
    )

    @Test
    fun `v2 con tasteSignals se serializa y deserializa`() {
        val root = BackupRoot(
            schemaVersion = 2,
            tasteSignals = listOf(
                BackupTasteSignalItem(
                    songId = "song_1",
                    type = "FAVORITE",
                    occurredAt = 1_700_000_000_000L,
                    genre = "Pop",
                    originalTag = "pop"
                )
            )
        )

        val json = gson.toJson(root)
        val parsed = gson.fromJson(json, BackupRoot::class.java)

        assertThat(parsed.schemaVersion).isEqualTo(2)
        assertThat(parsed.tasteSignals).hasSize(1)
        assertThat(parsed.tasteSignals[0].songId).isEqualTo("song_1")
        assertThat(parsed.tasteSignals[0].type).isEqualTo("FAVORITE")
        assertThat(parsed.tasteSignals[0].occurredAt).isEqualTo(1_700_000_000_000L)
        assertThat(parsed.tasteSignals[0].genre).isEqualTo("Pop")
        assertThat(parsed.tasteSignals[0].originalTag).isEqualTo("pop")
    }

    @Test
    fun `v2 con tasteSignals pasa la validacion de importacion`() {
        val json = gson.toJson(
            BackupRoot(
                schemaVersion = 2,
                tasteSignals = listOf(
                    BackupTasteSignalItem(songId = null, type = "SEARCH_CLICK", occurredAt = 42L)
                )
            )
        )

        val result = manager().parseAndValidateJson(json)

        assertThat(result.isSuccess).isTrue()
        val root = result.getOrThrow().first
        assertThat(root.schemaVersion).isEqualTo(2)
        assertThat(root.tasteSignals).hasSize(1)
    }

    @Test
    fun `v1 sin tasteSignals sigue importando`() {
        val json = """{"schemaVersion":1,"favorites":[],"playlists":[]}"""

        val result = manager().parseAndValidateJson(json)

        assertThat(result.isSuccess).isTrue()
        val root = result.getOrThrow().first
        assertThat(root.schemaVersion).isEqualTo(1)
        assertThat(root.tasteSignals).isEmpty()
    }

    @Test
    fun `version 3 se rechaza`() {
        val json = """{"schemaVersion":3,"favorites":[],"playlists":[]}"""

        val result = manager().parseAndValidateJson(json)

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(result.exceptionOrNull()?.message).contains("Versión de esquema no soportada")
    }
}
