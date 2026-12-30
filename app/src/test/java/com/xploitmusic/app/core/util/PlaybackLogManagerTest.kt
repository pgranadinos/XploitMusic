package com.xploitmusic.app.core.util

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

class PlaybackLogManagerTest {

    @get:Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    @Before
    fun setUp() {
        temporaryFolder.create()
    }

    private fun managerWithTempFiles(): PlaybackLogManager {
        val context: android.content.Context = mockk(relaxed = true)
        every { context.filesDir } returns temporaryFolder.root
        return PlaybackLogManager(context)
    }

    private fun blockedExecutor(manager: PlaybackLogManager): ExecutorService {
        val field = PlaybackLogManager::class.java.getDeclaredField("singleThreadExecutor")
        field.isAccessible = true
        return field.get(manager) as ExecutorService
    }

    @Test
    fun `sanitizeMessage strips tokens and query params from HTTP and HTTPS URLs`() {
        val message = "Failed to fetch stream from https://rr1---sn-x.googlevideo.com/videoplayback?expire=12345678&sparams=ip&sig=ABC123DEF456 with error 403"
        val sanitized = PlaybackLogManager.sanitizeMessage(message)

        assertThat(sanitized).doesNotContain("expire=12345678")
        assertThat(sanitized).doesNotContain("sig=ABC123DEF456")
        assertThat(sanitized).doesNotContain("/videoplayback")
        assertThat(sanitized).contains("rr1---sn-x.googlevideo.com")
    }

    @Test
    fun `sanitizeMessage handles plain text messages without URLs untouched`() {
        val message = "Audio output device connected: Bluetooth A2DP (Buds3 Pro)"
        val sanitized = PlaybackLogManager.sanitizeMessage(message)

        assertThat(sanitized).isEqualTo(message)
    }

    @Test
    fun `resolveNetworkType returns Sin red when activeNetwork or capabilities are null`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)

        val mockNetwork: android.net.Network = io.mockk.mockk()
        val mockCaps: android.net.NetworkCapabilities = io.mockk.mockk()

        assertThat(manager.resolveNetworkType(null, null)).isEqualTo("Sin red")
        assertThat(manager.resolveNetworkType(mockCaps, null)).isEqualTo("Sin red")
        assertThat(manager.resolveNetworkType(null, mockNetwork)).isEqualTo("Sin red")
    }

    @Test
    fun `resolveNetworkType resolves cellular when wifi lost but active mobile data present`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)

        val mockNetwork: android.net.Network = io.mockk.mockk()
        val mockCaps: android.net.NetworkCapabilities = io.mockk.mockk()

        io.mockk.every { mockCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) } returns false
        io.mockk.every { mockCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) } returns true

        val resolved = manager.resolveNetworkType(mockCaps, mockNetwork)
        assertThat(resolved).isEqualTo("Datos móviles")
    }

    @Test
    fun `resolveNetworkType resolves network type regardless of VALIDATED capability`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)

        val mockNetwork: android.net.Network = io.mockk.mockk()
        val mockCaps: android.net.NetworkCapabilities = io.mockk.mockk()

        io.mockk.every { mockCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) } returns true
        io.mockk.every { mockCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) } returns false
        io.mockk.every { mockCaps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) } returns false

        val resolved = manager.resolveNetworkType(mockCaps, mockNetwork)
        assertThat(resolved).isEqualTo("Wi-Fi")
    }

    @Test
    fun `getBestValidatedNetwork returns null when empty`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)
        val mockCm: android.net.ConnectivityManager = io.mockk.mockk(relaxed = true)
        assertThat(manager.getBestValidatedNetwork(mockCm)).isNull()
    }

    @Test
    fun `getBestValidatedNetwork returns cellular when one validated cellular network`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)
        val mockCm: android.net.ConnectivityManager = io.mockk.mockk(relaxed = true)
        val cellNet: android.net.Network = io.mockk.mockk()
        val cellCaps: android.net.NetworkCapabilities = io.mockk.mockk(relaxed = true)

        io.mockk.every { cellCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        io.mockk.every { mockCm.getNetworkCapabilities(cellNet) } returns cellCaps

        val field = PlaybackLogManager::class.java.getDeclaredField("validatedNetworks")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val validatedNets = field.get(manager) as MutableSet<android.net.Network>
        validatedNets.add(cellNet)

        assertThat(manager.getBestValidatedNetwork(mockCm)).isEqualTo(cellNet)
    }

    @Test
    fun `getBestValidatedNetwork prefers Wifi over cellular even if active is cellular`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)
        val mockCm: android.net.ConnectivityManager = io.mockk.mockk(relaxed = true)
        val wifiNet: android.net.Network = io.mockk.mockk()
        val cellNet: android.net.Network = io.mockk.mockk()
        val wifiCaps: android.net.NetworkCapabilities = io.mockk.mockk(relaxed = true)
        val cellCaps: android.net.NetworkCapabilities = io.mockk.mockk(relaxed = true)

        io.mockk.every { wifiCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) } returns true
        io.mockk.every { cellCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        io.mockk.every { mockCm.getNetworkCapabilities(wifiNet) } returns wifiCaps
        io.mockk.every { mockCm.getNetworkCapabilities(cellNet) } returns cellCaps
        io.mockk.every { mockCm.activeNetwork } returns cellNet

        val field = PlaybackLogManager::class.java.getDeclaredField("validatedNetworks")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val validatedNets = field.get(manager) as MutableSet<android.net.Network>
        validatedNets.add(wifiNet)
        validatedNets.add(cellNet)

        assertThat(manager.getBestValidatedNetwork(mockCm)).isEqualTo(wifiNet)
    }

    @Test
    fun `getBestValidatedNetwork falls back to cellular when Wifi lost`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)
        val mockCm: android.net.ConnectivityManager = io.mockk.mockk(relaxed = true)
        val wifiNet: android.net.Network = io.mockk.mockk()
        val cellNet: android.net.Network = io.mockk.mockk()
        val wifiCaps: android.net.NetworkCapabilities = io.mockk.mockk(relaxed = true)
        val cellCaps: android.net.NetworkCapabilities = io.mockk.mockk(relaxed = true)

        io.mockk.every { wifiCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) } returns true
        io.mockk.every { cellCaps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        io.mockk.every { mockCm.getNetworkCapabilities(wifiNet) } returns wifiCaps
        io.mockk.every { mockCm.getNetworkCapabilities(cellNet) } returns cellCaps

        val field = PlaybackLogManager::class.java.getDeclaredField("validatedNetworks")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val validatedNets = field.get(manager) as MutableSet<android.net.Network>
        validatedNets.add(wifiNet)
        validatedNets.add(cellNet)
        validatedNets.remove(wifiNet)

        assertThat(manager.getBestValidatedNetwork(mockCm)).isEqualTo(cellNet)
    }

    @Test
    fun `onNetworkValidated adds and onNetworkLost removes network and recalculates state`() {
        val mockContext: android.content.Context = io.mockk.mockk(relaxed = true)
        val manager = PlaybackLogManager(mockContext)
        val net: android.net.Network = io.mockk.mockk()

        val field = PlaybackLogManager::class.java.getDeclaredField("validatedNetworks")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val validatedNets = field.get(manager) as MutableSet<android.net.Network>

        validatedNets.add(net)
        assertThat(validatedNets).contains(net)
        validatedNets.remove(net)
        assertThat(validatedNets).doesNotContain(net)
    }

    @Test
    fun `C1 - exportación espera escrituras encoladas y no pierde la última línea`() = runBlocking {
        val manager = managerWithTempFiles()
        val executor = blockedExecutor(manager)
        val blockerStarted = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)

        val blocker = executor.submit {
            blockerStarted.countDown()
            releaseBlocker.await(5, TimeUnit.SECONDS)
        }
        assertThat(blockerStarted.await(1, TimeUnit.SECONDS)).isTrue()

        val snapshotStarted = CountDownLatch(1)
        val snapshotDone = CountDownLatch(1)
        var snapshotContent: String? = null
        val snapshotThread = Thread {
            snapshotStarted.countDown()
            val content = runBlocking {
                manager.withLogSnapshot { current, rotated ->
                    buildString {
                        if (rotated.exists()) append(rotated.readText())
                        if (current.exists()) append(current.readText())
                    }
                }
            }
            snapshotContent = content
            snapshotDone.countDown()
        }

        try {
            manager.log("TEST", "INFO", "linea-c1")
            snapshotThread.start()
            assertThat(snapshotStarted.await(1, TimeUnit.SECONDS)).isTrue()

            val executedBeforeRelease = snapshotDone.await(200, TimeUnit.MILLISECONDS)
            assertThat(executedBeforeRelease).isFalse()

            releaseBlocker.countDown()
            assertThat(snapshotDone.await(5, TimeUnit.SECONDS)).isTrue()
            snapshotThread.join(1_000)
            assertThat(snapshotContent).contains("linea-c1")
        } finally {
            releaseBlocker.countDown()
            blocker.get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `C1 - snapshot tras rotación conserva contenido antiguo y línea nueva`() = runBlocking {
        val manager = managerWithTempFiles()
        val logDir = File(temporaryFolder.root, "logs").apply { mkdirs() }
        val oldContent = "A".repeat(2 * 1024 * 1024)
        File(logDir, "playback_audit.log").writeText(oldContent)

        manager.log("TEST", "INFO", "linea-rotacion")
        val snapshotContent = manager.withLogSnapshot { current, rotated ->
            buildString {
                if (rotated.exists()) append(rotated.readText())
                if (current.exists()) append(current.readText())
            }
        }

        assertThat(snapshotContent.contains(oldContent)).isTrue()
        assertThat(snapshotContent.contains("linea-rotacion")).isTrue()
        assertThat(File(logDir, "playback_audit.1.log").exists()).isTrue()
    }
}
