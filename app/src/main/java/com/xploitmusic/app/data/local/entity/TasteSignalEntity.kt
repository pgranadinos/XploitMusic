package com.xploitmusic.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Evento crudo del perfil de gusto. No guarda peso: los pesos se calculan
 * al leer con TasteSignalPolicy.
 */
@Entity(
    tableName = "taste_signals",
    indices = [
        Index(value = ["songId"]),
        Index(value = ["occurredAt"])
    ]
)
data class TasteSignalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String? = null,
    val type: String,
    val occurredAt: Long,
    val genre: String? = null,
    val originalTag: String? = null
)
