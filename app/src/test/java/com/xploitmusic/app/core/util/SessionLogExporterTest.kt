package com.xploitmusic.app.core.util

import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.TimeZone

class SessionLogExporterTest {

    @get:Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    @Before
    fun setUp() {
        temporaryFolder.create()
    }

    private fun writeLog(name: String, content: String): File =
        temporaryFolder.newFile(name).apply { writeText(content) }

    @Test
    fun `exportFileName incluye fecha y hora en la zona indicada`() {
        val name = SessionLogExporter.exportFileName(
            timestampMs = 1_700_000_000_000L,
            timeZone = TimeZone.getTimeZone("UTC")
        )

        assertThat(name).isEqualTo("playback_audit_20231114_221320.log")
    }

    @Test
    fun `isEmptyLog trata null inexistente y vacio como vacios`() {
        val missing = temporaryFolder.newFile("missing.log").apply { delete() }
        val empty = temporaryFolder.newFile("empty.log")

        assertThat(SessionLogExporter.isEmptyLog(null)).isTrue()
        assertThat(SessionLogExporter.isEmptyLog(missing)).isTrue()
        assertThat(SessionLogExporter.isEmptyLog(empty)).isTrue()
    }

    @Test
    fun `isEmptyLog es falso cuando hay contenido`() {
        val file = writeLog("content.log", "linea de log\n")

        assertThat(SessionLogExporter.isEmptyLog(file)).isFalse()
    }

    @Test
    fun `concatena rotado y actual en ese orden`() {
        val rotated = writeLog("rotated.log", "viejo\n")
        val current = writeLog("current.log", "nuevo\n")
        val cacheDir = temporaryFolder.newFolder("cacheConcat")

        val exported = SessionLogExporter.copyToShareCache(
            cacheDir = cacheDir,
            currentLog = current,
            rotatedLog = rotated,
            timestampMs = 1_700_000_000_000L
        )

        assertThat(exported).isNotNull()
        assertThat(exported!!.readText()).isEqualTo("viejo\nnuevo\n")
    }

    @Test
    fun `sin rotado copia solo el actual`() {
        val current = writeLog("current2.log", "solo actual\n")
        val cacheDir = temporaryFolder.newFolder("cacheSinRotado")

        val exported = SessionLogExporter.copyToShareCache(
            cacheDir = cacheDir,
            currentLog = current,
            rotatedLog = null,
            timestampMs = 1_700_000_000_000L
        )

        assertThat(exported!!.readText()).isEqualTo("solo actual\n")
    }

    @Test
    fun `trunca por limite conservando el final y anota omitidos`() {
        val rotated = writeLog("rotated2.log", "R".repeat(80))
        val current = writeLog("current2.log", "C".repeat(80))
        val cacheDir = temporaryFolder.newFolder("cacheTrunc")
        val maxBytes = 100L

        val exported = SessionLogExporter.copyToShareCache(
            cacheDir = cacheDir,
            currentLog = current,
            rotatedLog = rotated,
            timestampMs = 1_700_000_000_000L,
            maxBytes = maxBytes
        )

        val bytes = exported!!.readBytes()
        val text = bytes.toString(Charsets.UTF_8)
        val header = text.substringBefore("\n")
        val omitted = Regex("\\d+").find(header)!!.value.toLong()
        val kept = bytes.size - (header.toByteArray(Charsets.UTF_8).size + 1)

        assertThat(bytes.size.toLong()).isAtMost(maxBytes)
        assertThat(text).startsWith("[omitidos ")
        assertThat(text).contains(" bytes del inicio]")
        assertThat(text).doesNotContain("R")
        assertThat(omitted + kept).isEqualTo(160L)
    }

    @Test
    fun `limpia solo las copias previas de playback_audit`() {
        val cacheDir = temporaryFolder.newFolder("cacheLimpieza")
        val shareDir = File(cacheDir, "share").apply { mkdirs() }
        val oldExport = File(shareDir, "playback_audit_20200101_000000.log").apply {
            writeText("viejo")
        }
        val otherExport = File(shareDir, "playback_audit_manual.txt").apply {
            writeText("no tocar")
        }
        val otherFile = File(shareDir, "otra_cosa.log").apply {
            writeText("no tocar")
        }
        val current = writeLog("current3.log", "nuevo")

        val exported = SessionLogExporter.copyToShareCache(
            cacheDir = cacheDir,
            currentLog = current,
            timestampMs = 1_700_000_000_000L
        )

        assertThat(oldExport.exists()).isFalse()
        assertThat(otherExport.exists()).isTrue()
        assertThat(otherFile.exists()).isTrue()
        assertThat(exported!!.exists()).isTrue()
    }

    @Test
    fun `sin logs devuelve null`() {
        val cacheDir = temporaryFolder.newFolder("cacheVacio")

        assertThat(
            SessionLogExporter.copyToShareCache(
                cacheDir = cacheDir,
                currentLog = null,
                rotatedLog = null
            )
        ).isNull()
    }

    @Test
    fun `C2 - valor por defecto 4 MiB conserva el final y marca omitidos`() {
        val tail = "FINAL-C2\n"
        val totalBytes = 4L * 1024L * 1024L + 1024L
        val content = "A".repeat((totalBytes - tail.length).toInt()) + tail
        val current = writeLog("currentC2Default.log", content)
        val cacheDir = temporaryFolder.newFolder("cacheC2Default")

        val exported = SessionLogExporter.copyToShareCache(
            cacheDir = cacheDir,
            currentLog = current
        )

        assertThat(exported).isNotNull()
        val bytes = exported!!.readBytes()
        val text = bytes.toString(Charsets.UTF_8)
        val header = text.substringBefore("\n")
        val omitted = Regex("\\d+").find(header)!!.value.toLong()
        val kept = bytes.size.toLong() - (header.toByteArray(Charsets.UTF_8).size + 1)

        assertThat(bytes.size.toLong()).isAtMost(SessionLogExporter.MAX_EXPORT_BYTES)
        assertThat(text).startsWith("[omitidos ")
        assertThat(header).endsWith(" bytes del inicio]")
        assertThat(omitted + kept).isEqualTo(totalBytes)
        assertThat(text).endsWith(tail)
    }
}
