package dev.medra.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class HomeViewModel(apps: AppsRepository, val settings: HomeSettings = HomeSettings()) : ViewModel() {
  val uiState: StateFlow<HomeUiState> =
    flow { emit(apps.launchable()) }
      .map<List<AppEntry>, HomeUiState> { HomeUiState.Ready(if (settings.showApps) it else emptyList()) }
      .catch { emit(HomeUiState.Error(it)) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState.Loading)
}

sealed interface HomeUiState {
  data object Loading : HomeUiState

  data class Error(val throwable: Throwable) : HomeUiState

  data class Ready(val apps: List<AppEntry>) : HomeUiState
}
