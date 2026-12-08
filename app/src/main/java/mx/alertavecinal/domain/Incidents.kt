package mx.alertavecinal.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlin.math.*

enum class Category(val title: String) {
    ROAD("Vialidad"), LIGHT("Alumbrado"), WASTE("Residuos"), WATER("Agua"), OTHER("Otros")
}

enum class Status(val title: String) {
    PENDING("Pendiente"), REVIEW("En revisión"), RESOLVED("Resuelto")
}

enum class Theme(val title: String) { SYSTEM("Sistema"), LIGHT("Claro"), DARK("Oscuro") }

data class Coordinates(val latitude: Double, val longitude: Double) {
    init {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }

    fun distanceTo(other: Coordinates): Double {
        val p1 = Math.toRadians(latitude)
        val p2 = Math.toRadians(other.latitude)
        val delta = Math.toRadians(other.longitude - longitude)
        val a = sin((p2 - p1) / 2).pow(2) + cos(p1) * cos(p2) * sin(delta / 2).pow(2)
        return 6371.0 * 2 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}

data class UserPreferences(
    val radiusKm: Int = 5,
    val categories: Set<Category> = Category.entries.toSet(),
    val theme: Theme = Theme.SYSTEM
)

data class ReportDraft(
    val title: String,
    val description: String,
    val category: Category,
    val coordinates: Coordinates,
    val photo: String
)

data class IncidentReport(
    val id: String,
    val author: String,
    val title: String,
    val description: String,
    val category: Category,
    val coordinates: Coordinates,
    val status: Status,
    val votes: Int,
    val photo: String,
    val pendingSync: Boolean
)

interface IncidentRepository {
    fun observe(user: String): Flow<List<IncidentReport>>
    suspend fun create(user: String, draft: ReportDraft)
    suspend fun refresh(user: String, center: Coordinates, radiusKm: Int)
    suspend fun vote(id: String)
    suspend fun updateStatus(id: String, status: Status)
    fun changes(): Flow<Unit>
}

interface PreferencesRepository {
    fun observe(user: String): Flow<UserPreferences>
    suspend fun save(user: String, preferences: UserPreferences)
}

interface AuthRepository {
    val user: Flow<String?>
    suspend fun signIn(email: String, password: String)
    suspend fun register(email: String, password: String): Boolean
    suspend fun signOut()
}

interface LocationTracker {
    suspend fun current(): Coordinates
}

class CreateReportUseCase(private val repository: IncidentRepository) {
    suspend operator fun invoke(user: String, draft: ReportDraft) {
        val normalized = draft.copy(title = draft.title.trim(), description = draft.description.trim())
        require(normalized.title.length in 5..100) { "Escribe un título de 5 a 100 caracteres." }
        require(normalized.description.length in 10..1000) { "Escribe una descripción de 10 a 1000 caracteres." }
        require(normalized.photo.isNotBlank()) { "Agrega una fotografía." }
        repository.create(user, normalized)
    }
}

class GetNearbyIncidentsUseCase(private val repository: IncidentRepository) {
    operator fun invoke(user: String, center: Coordinates?, preferences: UserPreferences) =
        repository.observe(user).map { reports ->
            reports.filter {
                it.category in preferences.categories &&
                    (center == null || center.distanceTo(it.coordinates) <= preferences.radiusKm)
            }
        }
}
