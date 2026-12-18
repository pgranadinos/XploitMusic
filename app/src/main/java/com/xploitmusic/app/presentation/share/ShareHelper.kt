package com.xploitmusic.app.presentation.share

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.FileProvider
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.xploitmusic.app.core.theme.AppTheme
import com.xploitmusic.app.core.theme.XploitMusicTheme
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.ShareMode
import com.xploitmusic.app.domain.repository.ShareSettings
import com.xploitmusic.app.domain.repository.ThemeSettings
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SharePreferencesEntryPoint {
    fun shareSettings(): ShareSettings
    fun themeSettings(): ThemeSettings
    fun shareAudioResolver(): ShareAudioResolver
    fun storyClipExporter(): StoryClipExporter
}

fun buildShareText(song: Song): String {
    return "${song.title} — ${song.artist}\nhttps://music.youtube.com/watch?v=${song.id}"
}

internal fun buildCoverShareIntent(
    context: Context,
    song: Song,
    imageUri: Uri
): Intent = Intent(Intent.ACTION_SEND).apply {
    type = "image/png"
    putExtra(Intent.EXTRA_STREAM, imageUri)
    putExtra(Intent.EXTRA_TEXT, buildShareText(song))
    clipData = android.content.ClipData.newUri(context.contentResolver, "share", imageUri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun buildCardWithAudioShareIntent(
    context: Context,
    song: Song,
    imageUri: Uri,
    audioUri: Uri
): Intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
    type = "*/*"
    putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(imageUri, audioUri))
    putExtra(Intent.EXTRA_TEXT, buildShareText(song))
    clipData = android.content.ClipData.newUri(context.contentResolver, "share", imageUri).apply {
        addItem(android.content.ClipData.Item(audioUri))
    }
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun buildVideoShareIntent(
    context: Context,
    song: Song,
    videoUri: Uri
): Intent = Intent(Intent.ACTION_SEND).apply {
    type = "video/mp4"
    putExtra(Intent.EXTRA_STREAM, videoUri)
    putExtra(Intent.EXTRA_TEXT, buildShareText(song))
    clipData = android.content.ClipData.newUri(context.contentResolver, "share", videoUri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun createShareChooser(intent: Intent): Intent =
    Intent.createChooser(intent, "Compartir canción").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

internal data class AudioFailureFallback(val shareCover: Boolean, val message: String)

internal fun audioFailureFallback(shareMode: ShareMode): AudioFailureFallback =
    if (shareMode == ShareMode.AUDIO) {
        AudioFailureFallback(
            shareCover = false,
            message = "No se pudo preparar el audio. No se compartió."
        )
    } else {
        AudioFailureFallback(
            shareCover = true,
            message = "No se pudo preparar el audio. Compartiendo portada…"
        )
    }

@Composable
private fun ShareCardContent(song: Song, isArena: Boolean, coverBitmap: Bitmap?, lyricSnippet: String?) {
    CompositionLocalProvider(LocalDensity provides Density(3.0f)) {
        XploitMusicTheme(themeMode = if (isArena) AppTheme.ARENA else AppTheme.NOCHE) {
            ShareCard(song = song, isArena = isArena, coverBitmap = coverBitmap, lyricSnippet = lyricSnippet)
        }
    }
}

object ShareHelper {
    private val helperScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val shareInFlight = AtomicBoolean(false)

    fun shareSong(
        context: Context,
        song: Song,
        lyricSnippet: String? = null,
        startPositionMs: Long = 0L,
        onStatus: (String) -> Unit = {}
    ) {
        // A second tap while the clip is being prepared must not start another download/export.
        if (!shareInFlight.compareAndSet(false, true)) {
            onStatus("Ya se está preparando el clip…")
            return
        }

        helperScope.launch(Dispatchers.Main) {
            try {
                val entryPoint = EntryPointAccessors.fromApplication(
                    context.applicationContext,
                    SharePreferencesEntryPoint::class.java
                )
                val shareMode = entryPoint.shareSettings().readShareMode()
                val isArena = entryPoint.themeSettings().themeMode.first() == AppTheme.ARENA
                var renderedCard: File? = null

                if (shareMode == ShareMode.AUDIO) {
                    onStatus("Preparando audio…")

                    val clipDurationSeconds = entryPoint.shareSettings().readClipDurationSeconds()
                    val clipDurationMs = clipDurationSeconds * 1000L
                    val songDurationMs = song.durationSeconds * 1000L

                    val clipWindow = computeClipWindow(startPositionMs, songDurationMs, clipDurationMs)

                    // The card does not depend on the audio: render it while the audio is resolved.
                    val cardDeferred = async {
                        renderShareCardBitmap(
                            context = context,
                            song = song,
                            isArena = isArena,
                            coverBitmap = loadCoverBitmap(context, song),
                            lyricSnippet = lyricSnippet
                        )
                    }

                    val startedAt = System.currentTimeMillis()
                    var lastAudioPercent = -1
                    val audioResult = withTimeoutOrNull(45_000L) {
                        entryPoint.shareAudioResolver().resolve(
                            song,
                            requiredEndMs = clipWindow?.last ?: songDurationMs
                        ) { percent ->
                            if (percent == 100) {
                                onStatus("Audio listo")
                            } else if (percent >= lastAudioPercent + 20) {
                                lastAudioPercent = percent
                                onStatus("Descargando audio… $percent %")
                            }
                        }
                    } ?: Result.failure(IllegalStateException("Audio resolution timed out"))
                    Log.d(
                        "ShareHelper",
                        "AUDIO: window=$clipWindow song=${songDurationMs}ms clip=${clipDurationMs}ms " +
                            "audioOk=${audioResult.isSuccess} " +
                            "source=${audioResult.getOrNull()?.file?.absolutePath} " +
                            "mime=${audioResult.getOrNull()?.mime} " +
                            "error=${audioResult.exceptionOrNull()?.message} " +
                            "(${System.currentTimeMillis() - startedAt}ms)"
                    )

                    if (audioResult.isSuccess && clipWindow != null) {
                        val audioSource = audioResult.getOrThrow()
                        val cardFile = cardDeferred.await()
                        renderedCard = cardFile

                        val isAac = audioSource.mime.contains("mp4", ignoreCase = true) ||
                            audioSource.mime.contains("aac", ignoreCase = true)
                        val exportType = decideExportType(hasAudio = true, isAac = isAac, isEncoderAvailable = true)
                        Log.d("ShareHelper", "AUDIO: exportType=$exportType isAac=$isAac")

                        if (exportType == ShareExportType.VIDEO) {
                            val cachedVideo = cachedVideoFile(context, song, isArena, clipWindow, lyricSnippet)
                            if (cachedVideo.exists() && cachedVideo.length() > 0L) {
                                Log.d(
                                    "ShareHelper",
                                    "AUDIO: reusing ${cachedVideo.name} (${cachedVideo.length()} bytes)"
                                )
                                onStatus("Compartiendo video…")
                                shareVideo(context, song, cachedVideo)
                                return@launch
                            }
                            onStatus("Generando video…")
                        }
                        if (exportType == ShareExportType.VIDEO &&
                            exportVideo(
                                context = context,
                                entryPoint = entryPoint,
                                song = song,
                                cardFile = cardFile,
                                audioSource = audioSource,
                                clipWindow = clipWindow,
                                isArena = isArena,
                                lyricSnippet = lyricSnippet,
                                onStatus = onStatus
                            )
                        ) {
                            return@launch
                        }

                        onStatus("Compartiendo tarjeta y audio…")
                        shareCardWithAudio(context, song, cardFile, audioSource.file)
                        return@launch
                    }

                    val fallback = audioFailureFallback(shareMode)
                    onStatus(fallback.message)
                    if (!fallback.shareCover) return@launch
                    renderedCard = cardDeferred.await()
                }

                // Default COVER mode or fallback PNG share flow
                val bitmapFile = renderedCard
                    ?: renderShareCardBitmap(
                        context = context,
                        song = song,
                        isArena = isArena,
                        coverBitmap = loadCoverBitmap(context, song),
                        lyricSnippet = lyricSnippet
                    )
                shareCoverCard(context, song, bitmapFile)
            } catch (e: Exception) {
                Log.e("ShareHelper", "Error sharing song: ${e.message}", e)
                onStatus("Error al compartir canción")
            } finally {
                shareInFlight.set(false)
            }
        }
    }

    private suspend fun loadCoverBitmap(context: Context, song: Song): Bitmap? {
        if (song.thumbnailUrl.isNullOrBlank()) return null
        val request = ImageRequest.Builder(context)
            .data(song.thumbnailUrl)
            .allowHardware(false)
            .build()
        val result = withTimeoutOrNull(3000L) {
            context.imageLoader.execute(request)
        }
        return if (result is SuccessResult) (result.drawable as? BitmapDrawable)?.bitmap else null
    }

    /**
     * Exports the story clip and shares it as video/mp4.
     * Returns false when the export could not be produced so the caller can fall back.
     */
    private suspend fun exportVideo(
        context: Context,
        entryPoint: SharePreferencesEntryPoint,
        song: Song,
        cardFile: File,
        audioSource: AudioSource,
        clipWindow: LongRange,
        isArena: Boolean,
        lyricSnippet: String?,
        onStatus: (String) -> Unit
    ): Boolean {
        val mp4File = cachedVideoFile(context, song, isArena, clipWindow, lyricSnippet)
        // Export to a temporary name so a cancelled export can never be reused as a valid cache entry.
        val tempFile = File(mp4File.parentFile, "${mp4File.name}.part")
        if (tempFile.exists()) tempFile.delete()

        val coverBmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(cardFile.absolutePath) }
        if (coverBmp == null) {
            Log.w("ShareHelper", "AUDIO: could not decode the rendered card at ${cardFile.absolutePath}")
            return false
        }
        Log.d(
            "ShareHelper",
            "AUDIO: exporting ${clipWindow.first}..${clipWindow.last} from ${audioSource.file.absolutePath} " +
                "(${audioSource.mime}) to ${mp4File.name}"
        )

        var lastExportPercent = -1
        val exportResult = try {
            withTimeoutOrNull(30_000L) {
                entryPoint.storyClipExporter().export(
                    cover = coverBmp,
                    audioFile = audioSource.file,
                    audioMime = audioSource.mime,
                    clipStartMs = clipWindow.first,
                    clipDurationMs = clipWindow.last - clipWindow.first,
                    outputFile = tempFile,
                    onProgress = { percent ->
                        if (percent >= lastExportPercent + 10) {
                            lastExportPercent = percent
                            onStatus("Generando video… $percent %")
                        }
                    }
                )
            } ?: Result.failure(IllegalStateException("Story clip export timed out"))
        } finally {
            coverBmp.recycle()
        }
        Log.d(
            "ShareHelper",
            "AUDIO: export finished ok=${exportResult.isSuccess} " +
                "size=${if (tempFile.exists()) tempFile.length() else 0} " +
                "error=${exportResult.exceptionOrNull()?.message}"
        )

        if (exportResult.isFailure) {
            Log.w("ShareHelper", "Story clip export failed: ${exportResult.exceptionOrNull()?.message}")
            tempFile.delete()
            return false
        }

        if (mp4File.exists()) mp4File.delete()
        if (!tempFile.renameTo(mp4File)) {
            tempFile.delete()
            return false
        }

        shareVideo(context, song, mp4File)
        return true
    }

    private fun cachedVideoFile(
        context: Context,
        song: Song,
        isArena: Boolean,
        clipWindow: LongRange,
        lyricSnippet: String?
    ): File = File(
        getShareCacheDir(context),
        buildVideoCacheName(
            songId = song.id,
            isArena = isArena,
            clipStartMs = clipWindow.first,
            clipDurationMs = clipWindow.last - clipWindow.first,
            lyricSnippet = lyricSnippet
        )
    )

    private fun shareVideo(context: Context, song: Song, videoFile: File) {
        val videoUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            videoFile
        )
        context.startActivity(createShareChooser(buildVideoShareIntent(context, song, videoUri)))
    }

    private fun shareCardWithAudio(context: Context, song: Song, cardFile: File, audioFile: File) {
        val imageUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cardFile)
        val audioUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", audioFile)
        context.startActivity(
            createShareChooser(buildCardWithAudioShareIntent(context, song, imageUri, audioUri))
        )
    }

    private fun shareCoverCard(context: Context, song: Song, bitmapFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            bitmapFile
        )
        context.startActivity(createShareChooser(buildCoverShareIntent(context, song, uri)))
    }

    private suspend fun renderShareCardBitmap(
        context: Context,
        song: Song,
        isArena: Boolean,
        coverBitmap: Bitmap?,
        lyricSnippet: String?
    ): File = withContext(Dispatchers.IO) {
        val shareDir = getShareCacheDir(context)
        val bitmapFile = File(shareDir, "share_${System.currentTimeMillis()}.png")

        withContext(Dispatchers.Main) {
            val activity = findActivity(context)
            val decorView = activity?.window?.decorView as? ViewGroup
                ?: (context as? Activity)?.window?.decorView as? ViewGroup

            if (decorView == null) {
                Log.e("ShareHelper", "No Activity or decorView available for rendering ComposeView offscreen")
                return@withContext
            }

            val composeView = ComposeView(context).apply {
                translationX = 10000f
                translationY = 10000f
                setContent {
                    ShareCardContent(song = song, isArena = isArena, coverBitmap = coverBitmap, lyricSnippet = lyricSnippet)
                }
            }

            try {
                decorView.addView(composeView, ViewGroup.LayoutParams(1080, 1920))

                withContext(AndroidUiDispatcher.Main) {
                    var frameCount = 0
                    val frameStartMs = System.currentTimeMillis()
                    val timeoutMs = 1000L
                    while ((composeView.childCount == 0 || frameCount < 2) && (System.currentTimeMillis() - frameStartMs) < timeoutMs) {
                        withFrameNanos { }
                        frameCount++
                    }
                }

                val widthPx = 1080
                val heightPx = 1920
                composeView.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
                )
                composeView.layout(0, 0, widthPx, heightPx)

                val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                composeView.draw(canvas)

                FileOutputStream(bitmapFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                bitmap.recycle()
            } finally {
                decorView.removeView(composeView)
            }
        }
        bitmapFile
    }

    private fun getShareCacheDir(context: Context): File {
        val dir = File(context.cacheDir, "share")
        if (dir.exists()) {
            val now = System.currentTimeMillis()
            val expiryMs = 60 * 60 * 1000L // 60 minutes
            dir.listFiles()?.forEach { file ->
                if (now - file.lastModified() > expiryMs) {
                    file.delete()
                }
            }
        } else {
            dir.mkdirs()
        }
        return dir
    }

    private fun findActivity(context: Context): Activity? {
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}
