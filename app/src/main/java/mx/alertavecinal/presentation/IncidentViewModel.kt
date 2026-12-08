package mx.alertavecinal.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import mx.alertavecinal.domain.*
import javax.inject.Inject

sealed interface UiState {
    data object Loading : UiState
    data object SignedOut : UiState
    data class Community(
        val user: String,
        val preferences: UserPreferences,
        val coordinates: Coordinates?,
        val reports: List<IncidentReport>
    ) : UiState
}

sealed interface UiEvent {
    data class Authenticate(val email: String, val password: String, val register: Boolean) : UiEvent
    data object Locate : UiEvent
    data object Refresh : UiEvent
    data object SignOut : UiEvent
    data class SavePreferences(val value: UserPreferences) : UiEvent
    data class Submit(val draft: ReportDraft, val onSaved: () -> Unit) : UiEvent
    data class Vote(val id: String) : UiEvent
    data class ChangeStatus(val id: String, val status: Status) : UiEvent
}

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class IncidentViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val preferences: PreferencesRepository,
    private val location: LocationTracker,
    private val repository: IncidentRepository,
    private val create: CreateReportUseCase,
    private val nearby: GetNearbyIncidentsUseCase
) : ViewModel() {
    private val position = MutableStateFlow<Coordinates?>(null)
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    val state: StateFlow<UiState> = auth.user.flatMapLatest { user ->
        if (user == null) flowOf(UiState.SignedOut)
        else combine(preferences.observe(user), position, ::Pair)
            .flatMapLatest { (settings, center) ->
                nearby(user, center, settings).map { UiState.Community(user, settings, center, it) }
            }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, UiState.Loading)

    init {
        viewModelScope.launch {
            auth.user.collectLatest { user ->
                if (user == null) return@collectLatest
                combine(preferences.observe(user).map { it.radiusKm }.distinctUntilChanged(), position, ::Pair)
                    .collectLatest { (radius, center) ->
                        if (center == null) return@collectLatest
                        refreshQuietly(user, center, radius)
                        repository.changes().collect { refreshQuietly(user, center, radius) }
                    }
            }
        }
    }

    fun clearMessage() { _message.value = null }

    fun onEvent(event: UiEvent) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val community = state.value as? UiState.Community
                when (event) {
                    is UiEvent.Authenticate -> {
                        require(event.email.contains('@') && event.password.length >= 6) {
                            "Indica un correo válido y una contraseña de al menos 6 caracteres."
                        }
                        if (event.register) {
                            if (!auth.register(event.email.trim(), event.password)) {
                                _message.value = "Confirma tu correo y después inicia sesión."
                            }
                        } else auth.signIn(event.email.trim(), event.password)
                    }
                    UiEvent.Locate -> position.value = location.current()
                    UiEvent.Refresh -> community?.let { refresh(it) }
                    UiEvent.SignOut -> {
                        auth.signOut()
                        position.value = null
                    }
                    is UiEvent.SavePreferences -> community?.let { preferences.save(it.user, event.value) }
                    is UiEvent.Submit -> community?.let {
                        create(it.user, event.draft)
                        _message.value = "Reporte guardado. Se sincronizará al recuperar conexión."
                        event.onSaved()
                    }
                    is UiEvent.Vote -> {
                        repository.vote(event.id)
                        community?.let { refresh(it) }
                    }
                    is UiEvent.ChangeStatus -> {
                        repository.updateStatus(event.id, event.status)
                        community?.let { refresh(it) }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: java.io.IOException) {
                _message.value = "No se completó la operación en Supabase. Revisa la conexión y la configuración."
            } catch (error: Exception) {
                _message.value = error.message ?: "No fue posible completar la operación."
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun refresh(state: UiState.Community) {
        val center = checkNotNull(state.coordinates) { "Obtén tu ubicación para actualizar el mapa." }
        repository.refresh(state.user, center, state.preferences.radiusKm)
    }

    private suspend fun refreshQuietly(user: String, center: Coordinates, radius: Int) {
        try {
            repository.refresh(user, center, radius)
        } catch (_: java.io.IOException) {
            // The existing Room snapshot remains readable.
        } catch (error: IllegalStateException) {
            _message.value = error.message
        }
    }
}
