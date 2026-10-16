package dev.medra.app.ui.home

import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
  private val apps = object : AppsRepository {
    override suspend fun launchable() = listOf(AppEntry("Gmail", "com.google.android.gm"), AppEntry("Maps", "com.google.android.apps.maps"))
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun showsTheAppsByDefault() = runTest {
    val state = HomeViewModel(apps).uiState.first { it is HomeUiState.Ready } as HomeUiState.Ready
    assertEquals(2, state.apps.size)
  }

  @Test
  fun leavesTheAppsOutWhenTheSettingSaysSo() = runTest {
    val state = HomeViewModel(apps, HomeSettings(showApps = false)).uiState.first { it is HomeUiState.Ready } as HomeUiState.Ready
    assertEquals(emptyList<AppEntry>(), state.apps)
  }

  @Test
  fun greetsByTheHour() {
    assertEquals(R.string.good_morning, greetingFor(9))
    assertEquals(R.string.good_afternoon, greetingFor(15))
    assertEquals(R.string.good_evening, greetingFor(22))
    assertEquals(R.string.good_evening, greetingFor(3))
  }
}
