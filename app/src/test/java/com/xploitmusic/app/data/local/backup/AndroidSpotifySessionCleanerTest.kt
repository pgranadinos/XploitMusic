package com.xploitmusic.app.data.local.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.DataStoreSpotifyTokenStore
import com.xploitmusic.app.data.local.SpotifyWebSessionStore
import com.xploitmusic.app.data.local.entity.SpotifyTokenEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidSpotifySessionCleanerTest {

    private lateinit var context: Context
    private lateinit var tokenStore: DataStoreSpotifyTokenStore
    private lateinit var cleaner: AndroidSpotifySessionCleaner

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        context = ApplicationProvider.getApplicationContext()
        tokenStore = DataStoreSpotifyTokenStore(context)
        cleaner = AndroidSpotifySessionCleaner(context, tokenStore)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `tokens live outside the backup and clear wipes tokens and web cookie`() = runBlocking {
        tokenStore.saveToken(
            SpotifyTokenEntity(
                id = 1,
                accessToken = "access",
                refreshToken = "refresh",
                expiresAt = 999L,
                spotifyUserId = "user",
                displayName = "Paolo",
                avatarUrl = ""
            )
        )

        // El token queda en noBackupFilesDir, que Android nunca respalda.
        val tokenFile = File(context.noBackupFilesDir, "datastore/spotify_session.preferences_pb")
        assertThat(tokenFile.exists()).isTrue()
        assertThat(tokenStore.tokenFlow.first()).isNotNull()

        SpotifyWebSessionStore(context).saveCookie("AQBcookie")
        assertThat(SpotifyWebSessionStore(context).cookie()).isEqualTo("AQBcookie")

        cleaner.clear()

        assertThat(tokenStore.tokenFlow.first()).isNull()
        assertThat(SpotifyWebSessionStore(context).cookie()).isNull()
    }
}
