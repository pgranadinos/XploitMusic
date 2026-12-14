package com.xploitmusic.app.presentation.home

import com.xploitmusic.app.data.provider.youtubemusic.YouTubeMusicClient
import com.xploitmusic.app.data.repository.TasteSignalRecorder
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.PlayHistoryRepository
import com.xploitmusic.app.domain.repository.SearchHistoryRepository
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.SearchSongsUseCase
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * S1 búsqueda: el ViewModel de la pantalla de búsqueda registra la señal
 * al hacer clic en un resultado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelSearchSignalTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `clic en resultado registra SEARCH_CLICK desde el ViewModel`() = runTest(testDispatcher) {
        val recorder = mockk<TasteSignalRecorder>(relaxed = true)
        val favoritesRepository = mockk<FavoritesRepository>(relaxed = true) {
            every { getFavorites() } returns emptyFlow()
            every { getMostPlayed() } returns emptyFlow()
            every { getRecents() } returns emptyFlow()
        }
        val searchHistoryRepository = mockk<SearchHistoryRepository>(relaxed = true) {
            every { getRecentSearches() } returns emptyFlow()
        }
        val viewModel = HomeViewModel(
            searchSongsUseCase = mockk<SearchSongsUseCase>(relaxed = true),
            favoritesRepository = favoritesRepository,
            streamRepository = mockk<StreamRepository>(relaxed = true),
            searchHistoryRepository = searchHistoryRepository,
            playHistoryRepository = mockk<PlayHistoryRepository>(relaxed = true),
            youTubeMusicClient = mockk<YouTubeMusicClient>(relaxed = true),
            tasteSignalRecorder = recorder
        )
        runCurrent()

        val song = Song("song_1", "Song", "Artist", "", 180, genre = "Pop")
        viewModel.recordSearchClick(song)
        runCurrent()

        coVerify(exactly = 1) { recorder.recordSearchClick(song) }
    }
}
