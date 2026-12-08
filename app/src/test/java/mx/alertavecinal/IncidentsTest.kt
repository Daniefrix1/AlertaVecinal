package mx.alertavecinal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import mx.alertavecinal.domain.*
import mx.alertavecinal.presentation.*
import org.junit.Assert.*
import org.junit.Test

private class FakeReports : IncidentRepository {
    val reports = MutableStateFlow(emptyList<IncidentReport>())
    var created: ReportDraft? = null
    override fun observe(user: String) = reports
    override suspend fun create(user: String, draft: ReportDraft) { created = draft }
    override suspend fun refresh(user: String, center: Coordinates, radiusKm: Int) = Unit
    override suspend fun vote(id: String) = Unit
    override suspend fun updateStatus(id: String, status: Status) = Unit
    override fun changes() = emptyFlow<Unit>()
}

private val center = Coordinates(19.43, -99.13)
private val draft = ReportDraft("  Bache grande  ", "  Está en el carril derecho.  ", Category.ROAD, center, "/photo.jpg")

class IncidentsTest {
    @Test fun normalizesAndEnqueuesValidDraft() = runTest {
        val repo = FakeReports()
        CreateReportUseCase(repo)("user", draft)
        assertEquals("Bache grande", repo.created?.title)
        assertEquals("Está en el carril derecho.", repo.created?.description)
    }

    @Test fun missingPhotoDoesNotReachRepository() = runTest {
        val repo = FakeReports()
        val error = runCatching { CreateReportUseCase(repo)("user", draft.copy(photo = "")) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertNull(repo.created)
    }

    @Test fun filtersByRadiusAndCategory() = runTest {
        val repo = FakeReports()
        val near = IncidentReport("near", "user", draft.title, draft.description, Category.ROAD,
            center, Status.PENDING, 0, draft.photo, false)
        repo.reports.value = listOf(near, near.copy(id = "far", coordinates = Coordinates(20.0, -99.13)),
            near.copy(id = "wrong-category", category = Category.LIGHT))
        val actual = GetNearbyIncidentsUseCase(repo)("user", center, UserPreferences(categories = setOf(Category.ROAD))).first()
        assertEquals(listOf(near), actual)
    }

    @Test fun distanceWorksAcrossAntimeridian() {
        assertEquals(22.24, Coordinates(0.0, 179.9).distanceTo(Coordinates(0.0, -179.9)), 0.1)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class IncidentViewModelTest {
    @Test fun signsInThenExposesLocationAndSavedPreferences() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val auth = object : AuthRepository {
            override val user = MutableStateFlow<String?>(null)
            override suspend fun signIn(email: String, password: String) { user.value = "user" }
            override suspend fun register(email: String, password: String) = false
            override suspend fun signOut() { user.value = null }
        }
        val preferences = object : PreferencesRepository {
            val current = MutableStateFlow(UserPreferences())
            override fun observe(user: String) = current
            override suspend fun save(user: String, preferences: UserPreferences) { current.value = preferences }
        }
        val location = object : LocationTracker {
            override suspend fun current() = center
        }
        val reports = FakeReports()
        val store = androidx.lifecycle.ViewModelStore()
        try {
            val model = IncidentViewModel(auth, preferences, location, reports,
                CreateReportUseCase(reports), GetNearbyIncidentsUseCase(reports))
            store.put("model", model)
            runCurrent()
            assertEquals(UiState.SignedOut, model.state.value)
            model.onEvent(UiEvent.Authenticate("demo@example.com", "password", false))
            runCurrent()
            model.onEvent(UiEvent.Locate)
            runCurrent()
            val settings = UserPreferences(radiusKm = 12, theme = Theme.DARK)
            model.onEvent(UiEvent.SavePreferences(settings))
            runCurrent()
            val community = model.state.value as UiState.Community
            assertEquals(center, community.coordinates)
            assertEquals(settings, community.preferences)
        } finally {
            store.clear()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
