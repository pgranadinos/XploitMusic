package com.xploitmusic.app.presentation.share

import android.content.Context
import android.graphics.Bitmap
import android.media.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

private data class PreloadedAudioSample(
    val data: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int
)

/** Duración de un frame de video para [frameRate] fps (mínimo 1 µs). */
internal fun frameDurationUsFor(frameRate: Int): Long =
    (1_000_000.0 / frameRate).toLong().coerceAtLeast(1L)

/**
 * Cantidad de frames de video necesarios para cubrir [effectiveDurationUs] de audio.
 * El último frame se emite con EOS, por eso se suma uno al techo de la división.
 */
internal fun totalVideoFramesFor(effectiveDurationUs: Long, frameDurationUs: Long): Int =
    ((effectiveDurationUs + frameDurationUs - 1) / frameDurationUs).toInt() + 1

@Singleton
class StoryClipExporter @Inject constructor(
    @ApplicationContext private val context: Context
) {

    suspend fun export(
        cover: Bitmap,
        audioFile: File,
        audioMime: String,
        clipStartMs: Long,
        clipDurationMs: Long,
        outputFile: File,
        onProgress: (Int) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        var extractor: MediaExtractor? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null

        try {
            ensureActive()
            onProgress(10)

            // 1. Extract audio samples
            extractor = MediaExtractor()
            extractor.setDataSource(audioFile.absolutePath)

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                return@withContext Result.failure(IllegalArgumentException("No audio track found in file"))
            }

            val mimeType = audioFormat.getString(MediaFormat.KEY_MIME) ?: ""
            if (!mimeType.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Audio format $mimeType is not AAC (declared as $audioMime)")
                )
            }

            extractor.selectTrack(audioTrackIndex)

            val clipStartUs = clipStartMs * 1000L
            val clipDurationUs = clipDurationMs * 1000L
            val clipEndUs = clipStartUs + clipDurationUs

            extractor.seekTo(clipStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val preloadedSamples = mutableListOf<PreloadedAudioSample>()
            val maxBufferCapacity = 1024 * 512
            val buffer = ByteBuffer.allocateDirect(maxBufferCapacity)

            var firstSampleTimeUs = -1L
            var lastSampleTimeUs = 0L

            while (true) {
                ensureActive()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs >= clipEndUs) break

                if (sampleTimeUs >= clipStartUs) {
                    if (firstSampleTimeUs < 0) firstSampleTimeUs = sampleTimeUs
                    val relPts = sampleTimeUs - clipStartUs
                    if (relPts >= 0) {
                        val flags = extractor.sampleFlags
                        val bytes = ByteArray(sampleSize)
                        buffer.position(0)
                        buffer.get(bytes, 0, sampleSize)
                        preloadedSamples.add(PreloadedAudioSample(bytes, relPts, flags))
                        lastSampleTimeUs = relPts
                    }
                }
                extractor.advance()
            }

            if (preloadedSamples.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("No audio samples found inside the clip window")
                )
            }

            val effectiveDurationUs = if (lastSampleTimeUs > 0) {
                minOf(clipDurationUs, lastSampleTimeUs + 20_000L)
            } else {
                return@withContext Result.failure(
                    IllegalStateException("Audio samples inside the clip window have no valid duration")
                )
            }
            if (effectiveDurationUs < 5_000_000L) {
                return@withContext Result.failure(IllegalArgumentException("Effective audio clip duration is too short (< 5s)"))
            }

            onProgress(30)

            // 2. Select an AVC encoder and size actually supported by this device
            val spec = selectVideoEncoder(1080, 1920) ?: selectVideoEncoder(720, 1280)
                ?: return@withContext Result.failure(
                    IllegalStateException("No AVC encoder with YUV420Flexible support for 1080x1920 or 720x1280")
                )

            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, spec.width, spec.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, spec.bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, spec.frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = MediaCodec.createByCodecName(spec.name)
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            android.util.Log.d(
                "StoryClipExporter",
                "Encoder=${spec.name} ${spec.width}x${spec.height} ${spec.frameRate}fps " +
                    "${spec.bitrate}bps audioSamples=${preloadedSamples.size}"
            )

            onProgress(40)

            // Prepare YUV420 frame from cover bitmap
            val scaledCover = if (cover.width != spec.width || cover.height != spec.height) {
                Bitmap.createScaledBitmap(cover, spec.width, spec.height, true)
            } else {
                cover
            }

            val frameDurationUs = frameDurationUsFor(spec.frameRate)
            val totalVideoFrames = totalVideoFramesFor(effectiveDurationUs, frameDurationUs)
            // The cover never changes between frames, so the YUV conversion is done once and
            // blitted into each encoder input buffer (the per-pixel loop is the expensive part).
            var yuvFrame: YuvFrameData? = null
            val encodeStartedAtNs = System.nanoTime()

            // Prepare encoded video frames and audio track writing to MediaMuxer
            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val muxerAudioTrackIndex = muxer.addTrack(audioFormat)
            var muxerVideoTrackIndex = -1
            var muxerStarted = false

            val bufferInfo = MediaCodec.BufferInfo()
            var videoFrameIndex = 0
            var isInputDone = false
            var isOutputDone = false
            var nullInputFrames = 0
            val deadlineNs = System.nanoTime() + 25_000_000_000L // hard guard against encoder stalls

            while (!isOutputDone) {
                ensureActive()
                if (System.nanoTime() > deadlineNs) {
                    throw IllegalStateException("Video encoding timed out")
                }

                // Feed input frames
                if (!isInputDone) {
                    val inputBufferIndex = encoder.dequeueInputBuffer(10_000L)
                    if (inputBufferIndex >= 0) {
                        val inputBuffer = encoder.getInputBuffer(inputBufferIndex)
                        val inputImage = encoder.getInputImage(inputBufferIndex)

                        if (inputBuffer == null || inputImage == null) {
                            nullInputFrames++
                            if (nullInputFrames > 100) {
                                throw IllegalStateException("Encoder did not provide a YUV420 input image")
                            }
                        } else {
                            nullInputFrames = 0
                            val layouts = inputImage.planeLayouts()
                            val cachedFrame = yuvFrame
                            if (cachedFrame != null &&
                                cachedFrame.matches(
                                    inputImage.width,
                                    inputImage.height,
                                    layouts[0],
                                    layouts[1],
                                    layouts[2]
                                )
                            ) {
                                cachedFrame.blit(
                                    inputImage.planes[0].buffer,
                                    inputImage.planes[1].buffer,
                                    inputImage.planes[2].buffer
                                )
                            } else {
                                val built = buildYuvFrame(scaledCover, inputImage)
                                yuvFrame = built
                                built.blit(
                                    inputImage.planes[0].buffer,
                                    inputImage.planes[1].buffer,
                                    inputImage.planes[2].buffer
                                )
                            }
                            val ptsUs = videoFrameIndex * frameDurationUs
                            val flags = if (videoFrameIndex >= totalVideoFrames - 1) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0

                            encoder.queueInputBuffer(
                                inputBufferIndex,
                                0,
                                inputBuffer.capacity(),
                                ptsUs,
                                flags
                            )
                            videoFrameIndex++
                            if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                isInputDone = true
                            }
                        }
                    }
                }

                // Drain output buffers
                val outputBufferIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFormat = encoder.outputFormat
                    muxerVideoTrackIndex = muxer.addTrack(newFormat)
                    muxer.start()
                    muxerStarted = true

                    // Write preloaded audio samples once muxer starts
                    val audioBuffer = ByteBuffer.allocateDirect(maxBufferCapacity)
                    val audioBufferInfo = MediaCodec.BufferInfo()
                    for (sample in preloadedSamples) {
                        audioBuffer.clear()
                        audioBuffer.put(sample.data)
                        audioBufferInfo.set(0, sample.data.size, sample.presentationTimeUs, sample.flags)
                        muxer.writeSampleData(muxerAudioTrackIndex, audioBuffer, audioBufferInfo)
                    }
                } else if (outputBufferIndex >= 0) {
                    val encodedBuffer = encoder.getOutputBuffer(outputBufferIndex)
                    if (encodedBuffer != null && muxerStarted && muxerVideoTrackIndex >= 0) {
                        if (bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            muxer.writeSampleData(muxerVideoTrackIndex, encodedBuffer, bufferInfo)
                        }
                    }
                    encoder.releaseOutputBuffer(outputBufferIndex, false)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isOutputDone = true
                    }
                }

                val progressPercent = 40 + (videoFrameIndex.toFloat() / totalVideoFrames * 50).toInt().coerceIn(0, 50)
                onProgress(progressPercent)
            }

            android.util.Log.d(
                "StoryClipExporter",
                "Encoded ${videoFrameIndex} frames at ${spec.frameRate}fps in " +
                    "${(System.nanoTime() - encodeStartedAtNs) / 1_000_000}ms " +
                    "(yuvCached=${yuvFrame != null} chroma=${yuvFrame?.chromaMode})"
            )

            onProgress(95)
            Result.success(outputFile)
        } catch (e: Exception) {
            if (outputFile.exists()) outputFile.delete()
            Result.failure(e)
        } finally {
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { extractor?.release() } catch (_: Exception) {}
        }
    }

    private data class VideoEncoderSpec(
        val name: String,
        val width: Int,
        val height: Int,
        val bitrate: Int,
        val frameRate: Int
    )

    /**
     * Picks the first AVC encoder that reports support for the requested size with a
     * YUV420Flexible color format, clamping bitrate and frame rate to its capabilities.
     */
    private fun selectVideoEncoder(width: Int, height: Int): VideoEncoderSpec? {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in codecList.codecInfos) {
            if (!info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue

            val caps = try {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            } catch (_: Exception) {
                continue
            }
            if (!caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)) continue

            val videoCaps = caps.videoCapabilities ?: continue
            if (!videoCaps.isSizeSupported(width, height)) continue

            val frameRate = try {
                videoCaps.getSupportedFrameRatesFor(width, height).clamp(5.0).toInt().coerceAtLeast(1)
            } catch (_: Exception) {
                5
            }
            val bitrate = videoCaps.bitrateRange.clamp(2_000_000)

            return VideoEncoderSpec(info.name, width, height, bitrate, frameRate)
        }
        return null
    }

    private fun Image.planeLayouts(): List<YuvPlaneLayout> {
        val planes = planes
        if (planes.size < 3) {
            throw IllegalStateException("YUV420 image does not expose 3 planes")
        }
        return listOf(
            YuvPlaneLayout(planes[0].rowStride, planes[0].pixelStride),
            YuvPlaneLayout(planes[1].rowStride, planes[1].pixelStride),
            YuvPlaneLayout(planes[2].rowStride, planes[2].pixelStride)
        )
    }

    private fun buildYuvFrame(bitmap: Bitmap, image: Image): YuvFrameData {
        val layouts = image.planeLayouts()
        val argb = IntArray(image.width * image.height)
        bitmap.getPixels(argb, 0, image.width, 0, 0, image.width, image.height)
        return YuvFrameData.build(
            argb = argb,
            width = image.width,
            height = image.height,
            yLayout = layouts[0],
            uLayout = layouts[1],
            vLayout = layouts[2]
        )
    }
}
