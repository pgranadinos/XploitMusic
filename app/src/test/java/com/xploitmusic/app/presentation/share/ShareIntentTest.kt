package com.xploitmusic.app.presentation.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.R
import com.xploitmusic.app.domain.model.Song
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Suppress("DEPRECATION")
class ShareIntentTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val song = Song(
        id = "abc123xyz",
        title = "Canción de prueba",
        artist = "Artista",
        thumbnailUrl = "",
        durationSeconds = 180
    )

    @Test
    fun `card with audio shares both image and audio URIs`() {
        val imageUri = Uri.parse("content://share.test/share/share_1.png")
        val audioUri = Uri.parse("content://share.test/share/audio_abc123xyz.m4a")

        val intent = buildCardWithAudioShareIntent(context, song, imageUri, audioUri)

        assertThat(intent.action).isEqualTo(Intent.ACTION_SEND_MULTIPLE)
        assertThat(intent.type).isEqualTo("*/*")
        assertThat(intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
            .containsExactly(imageUri, audioUri)
            .inOrder()
        assertThat(intent.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo(buildShareText(song))
        assertThat(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
        assertThat(intent.clipData?.itemCount).isEqualTo(2)
        assertThat(intent.clipData?.getItemAt(0)?.uri).isEqualTo(imageUri)
        assertThat(intent.clipData?.getItemAt(1)?.uri).isEqualTo(audioUri)
    }

    @Test
    fun `video share sends an mp4 with read permission`() {
        val videoUri = Uri.parse("content://share.test/share/video_abc123.mp4")

        val intent = buildVideoShareIntent(context, song, videoUri)

        assertThat(intent.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(intent.type).isEqualTo("video/mp4")
        assertThat(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)).isEqualTo(videoUri)
        assertThat(intent.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo(buildShareText(song))
        assertThat(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
        assertThat(intent.clipData?.getItemAt(0)?.uri).isEqualTo(videoUri)
    }

    @Test
    fun `cover share sends only the PNG card`() {
        val imageUri = Uri.parse("content://share.test/share/share_1.png")

        val intent = buildCoverShareIntent(context, song, imageUri)

        assertThat(intent.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(intent.type).isEqualTo("image/png")
        assertThat(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)).isEqualTo(imageUri)
        assertThat(intent.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo(buildShareText(song))
        assertThat(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
        assertThat(intent.clipData?.itemCount).isEqualTo(1)
    }

    @Test
    fun `share chooser opens the target in a new task`() {
        val target = buildVideoShareIntent(
            context,
            song,
            Uri.parse("content://share.test/share/video_abc123.mp4")
        )

        val chooser = createShareChooser(target)

        assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
        assertThat(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)).isEqualTo(target)
        assertThat(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
    }

    @Test
    fun `file paths expose the share cache and downloads directory`() {
        val parser = context.resources.getXml(R.xml.file_paths)
        val paths = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                var name: String? = null
                var path: String? = null
                for (i in 0 until parser.attributeCount) {
                    when (parser.getAttributeName(i)) {
                        "name" -> name = parser.getAttributeValue(i)
                        "path" -> path = parser.getAttributeValue(i)
                    }
                }
                if (name != null && path != null) {
                    paths += "${parser.name}:$name:$path"
                }
            }
            event = parser.next()
        }

        assertThat(paths).containsExactly(
            "files-path:logs:logs/",
            "files-path:downloads:downloads/",
            "cache-path:share_cache:share/"
        ).inOrder()
    }
}
