package com.xploitmusic.app.core.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class PlaybackCacheDataSourceTest {

    private lateinit var cache: SimpleCache
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        cacheDir = File(context.cacheDir, "cache_test_${System.nanoTime()}")
        cache = SimpleCache(
            cacheDir,
            NoOpCacheEvictor(),
            StandaloneDatabaseProvider(context)
        )
    }

    @After
    fun tearDown() {
        cache.release()
        cacheDir.deleteRecursively()
    }

    @Test
    fun `fully cached song plays with a dead upstream`() {
        val audio = ByteArray(64 * 1024) { (it % 251).toByte() }
        val key = "song_abc123"
        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse("https://stream.example/audio?id=1"))
            .setKey(key)
            .setLength(audio.size.toLong())
            .build()

        writeToCache(dataSpec, audio)

        assertThat(cache.isCached(key, 0, audio.size.toLong())).isTrue()

        val offline = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory { FailingDataSource() }
            .createDataSource()
        assertThat(offline.open(dataSpec)).isEqualTo(audio.size.toLong())
        assertThat(readAll(offline)).isEqualTo(audio)
        offline.close()
    }

    @Test
    fun `a refreshed url reuses the cached bytes of the same song`() {
        val audio = ByteArray(32 * 1024) { (it % 97).toByte() }
        val key = "song_xyz"
        val firstUrl = DataSpec.Builder()
            .setUri(Uri.parse("https://stream.example/audio?id=old"))
            .setKey(key)
            .setLength(audio.size.toLong())
            .build()
        writeToCache(firstUrl, audio)

        val refreshedUrl = DataSpec.Builder()
            .setUri(Uri.parse("https://stream.example/audio?id=new&expires=999"))
            .setKey(key)
            .setLength(audio.size.toLong())
            .build()

        assertThat(cache.isCached(key, 0, audio.size.toLong())).isTrue()

        val offline = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory { FailingDataSource() }
            .createDataSource()
        assertThat(offline.open(refreshedUrl)).isEqualTo(audio.size.toLong())
        assertThat(readAll(offline)).isEqualTo(audio)
        offline.close()
    }

    @Test
    fun `synthetic cache uri plays from cache without touching upstream`() {
        val audio = ByteArray(16 * 1024) { (it % 89).toByte() }
        val key = "song_synthetic"
        val realUrl = DataSpec.Builder()
            .setUri(Uri.parse("https://stream.example/audio?id=old"))
            .setKey(key)
            .setLength(audio.size.toLong())
            .build()
        writeToCache(realUrl, audio)

        val remote = RecordingFactory(FailingDataSource())
        val local = RecordingFactory(FailingDataSource())
        val cacheOnly = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory { FailingDataSource(PLAYBACK_CACHE_UNAVAILABLE_MESSAGE) }
        val dataSource = PlaybackCacheDataSourceFactory(remote, local, cacheOnly).createDataSource()
        val synthetic = DataSpec.Builder()
            .setUri(Uri.parse(playbackCacheUriFor("synthetic")))
            .setKey(key)
            .setLength(audio.size.toLong())
            .build()

        assertThat(dataSource.open(synthetic)).isEqualTo(audio.size.toLong())
        assertThat(readAll(dataSource)).isEqualTo(audio)
        dataSource.close()
        assertThat(remote.created).isEqualTo(0)
        assertThat(local.created).isEqualTo(0)
    }

    @Test
    fun `evicted synthetic cache uri fails with a controlled message and no upstream`() {
        val remote = RecordingFactory(FailingDataSource())
        val local = RecordingFactory(FailingDataSource())
        val cacheOnly = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory { FailingDataSource(PLAYBACK_CACHE_UNAVAILABLE_MESSAGE) }
        val dataSource = PlaybackCacheDataSourceFactory(remote, local, cacheOnly).createDataSource()
        val synthetic = DataSpec.Builder()
            .setUri(Uri.parse(playbackCacheUriFor("missing")))
            .setKey("song_missing")
            .build()

        val failure = runCatching { dataSource.open(synthetic) }.exceptionOrNull()

        assertThat(failure.containsMessage(PLAYBACK_CACHE_UNAVAILABLE_MESSAGE)).isTrue()
        assertThat(remote.created).isEqualTo(0)
        assertThat(local.created).isEqualTo(0)
    }

    @Test
    fun `local files never touch the playback cache`() {
        val remote = RecordingFactory(FailingDataSource())
        val local = RecordingFactory(BytesDataSource(ByteArray(16), Uri.parse("file:///music/a.m4a")))
        val cacheOnly = RecordingFactory(FailingDataSource())
        val dataSource = PlaybackCacheDataSourceFactory(remote, local, cacheOnly).createDataSource()

        dataSource.open(
            DataSpec.Builder()
                .setUri(Uri.parse("file:///music/a.m4a"))
                .build()
        )

        assertThat(local.created).isEqualTo(1)
        assertThat(remote.created).isEqualTo(0)
        assertThat(cacheOnly.created).isEqualTo(0)
        dataSource.close()
    }

    @Test
    fun `remote urls go through the cache factory`() {
        val remote = RecordingFactory(BytesDataSource(ByteArray(16), Uri.parse("https://a/b")))
        val local = RecordingFactory(FailingDataSource())
        val cacheOnly = RecordingFactory(FailingDataSource())
        val dataSource = PlaybackCacheDataSourceFactory(remote, local, cacheOnly).createDataSource()

        dataSource.open(
            DataSpec.Builder()
                .setUri(Uri.parse("https://stream.example/audio"))
                .build()
        )

        assertThat(remote.created).isEqualTo(1)
        assertThat(local.created).isEqualTo(0)
        assertThat(cacheOnly.created).isEqualTo(0)
        dataSource.close()
    }

    private fun Throwable?.containsMessage(text: String): Boolean {
        var cause: Throwable? = this
        while (cause != null) {
            if (cause.message?.contains(text, ignoreCase = true) == true) return true
            cause = cause.cause
        }
        return false
    }

    private fun writeToCache(dataSpec: DataSpec, audio: ByteArray) {
        val online = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory { BytesDataSource(audio, dataSpec.uri) }
            .createDataSource()
        CacheWriter(online, dataSpec, ByteArray(4 * 1024), null).cache()
        online.close()
    }

    private fun readAll(dataSource: DataSource): ByteArray {
        val buffer = ByteArray(8 * 1024)
        val output = java.io.ByteArrayOutputStream()
        while (true) {
            val read = dataSource.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private class RecordingFactory(private val source: DataSource) : DataSource.Factory {
        var created = 0
        override fun createDataSource(): DataSource {
            created++
            return source
        }
    }

    private class BytesDataSource(
        private val bytes: ByteArray,
        private val uri: Uri
    ) : DataSource {
        private var position = 0
        private var end = 0

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            position = dataSpec.position.toInt()
            end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                bytes.size
            } else {
                (position + dataSpec.length).toInt().coerceAtMost(bytes.size)
            }
            return (end - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length, end - position)
            System.arraycopy(bytes, position, buffer, offset, count)
            position += count
            return count
        }

        override fun getUri(): Uri = uri

        override fun close() = Unit
    }

    private class FailingDataSource(
        private val message: String = "sin red"
    ) : DataSource {
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long = throw IOException(message)
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            throw IOException(message)
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }
}
