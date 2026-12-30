package com.xploitmusic.app.presentation.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("DEPRECATION")
class SessionLogShareIntentTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `C4 - chooser comparte log con ACTION_SEND text plain URI FileProvider y permiso de lectura`() {
        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(shareDir, "playback_audit_20261230_120000.log").apply {
            writeText("log de prueba\n")
        }
        val authority = "${context.packageName}.fileprovider"
        val expectedUri = Uri.parse("content://$authority/share_cache/${file.name}")
        val shareDirPrefix = shareDir.canonicalPath + File.separator
        val capturedContext = slot<Context>()
        val capturedAuthority = slot<String>()
        val capturedFile = slot<File>()

        mockkStatic(FileProvider::class)
        try {
            every {
                FileProvider.getUriForFile(
                    capture(capturedContext),
                    capture(capturedAuthority),
                    capture(capturedFile)
                )
            } returns expectedUri

            val chooser = buildSessionLogShareChooser(context, file)
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)

            assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
            assertThat(send).isNotNull()
            val intent = send!!
            assertThat(intent.action).isEqualTo(Intent.ACTION_SEND)
            assertThat(intent.type).isEqualTo("text/plain")
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            assertThat(uri).isNotNull()
            assertThat(uri!!.scheme).isEqualTo("content")
            assertThat(uri.authority).isEqualTo(authority)
            assertThat(uri).isEqualTo(expectedUri)
            assertThat(intent.getStringExtra(Intent.EXTRA_SUBJECT))
                .isEqualTo("Log de sesión XploitMusic")
            assertThat(intent.clipData?.itemCount).isEqualTo(1)
            assertThat(intent.clipData?.getItemAt(0)?.uri).isEqualTo(uri)
            assertThat(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
            assertThat(capturedContext.captured).isSameInstanceAs(context)
            assertThat(capturedAuthority.captured).isEqualTo("${context.packageName}.fileprovider")
            assertThat(capturedAuthority.captured).isEqualTo(authority)
            assertThat(capturedFile.captured.canonicalPath).startsWith(shareDirPrefix)
            assertThat(capturedFile.captured).isEqualTo(file)
            assertThat(uri).isEqualTo(expectedUri)
            assertThat(intent.clipData?.getItemAt(0)?.uri).isEqualTo(expectedUri)
            verify(exactly = 1) {
                FileProvider.getUriForFile(context, authority, file)
            }
        } finally {
            unmockkStatic(FileProvider::class)
        }
    }
}
