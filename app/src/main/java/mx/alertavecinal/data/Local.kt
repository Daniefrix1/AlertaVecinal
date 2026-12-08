package mx.alertavecinal.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import mx.alertavecinal.domain.*
import javax.inject.Inject

@Entity(tableName = "incidents", primaryKeys = ["viewer", "id"])
data class IncidentEntity(
    val viewer: String,
    val id: String,
    val author: String,
    val title: String,
    val description: String,
    val category: String,
    val latitude: Double,
    val longitude: Double,
    val status: String,
    val votes: Int,
    val photo: String,
    val pending: Boolean
) {
    fun toDomain() = IncidentReport(id, author, title, description, Category.valueOf(category),
        Coordinates(latitude, longitude), Status.valueOf(status), votes, photo, pending)
}

@Dao
interface IncidentDao {
    @Query("SELECT * FROM incidents WHERE viewer = :viewer ORDER BY pending DESC, title")
    fun observe(viewer: String): Flow<List<IncidentEntity>>

    @Query("SELECT * FROM incidents WHERE viewer = :viewer AND pending")
    suspend fun pending(viewer: String): List<IncidentEntity>

    @Upsert suspend fun upsert(rows: List<IncidentEntity>)

    @Query("DELETE FROM incidents WHERE viewer = :viewer AND NOT pending")
    suspend fun clearCache(viewer: String)

    @Transaction
    suspend fun replaceCache(viewer: String, rows: List<IncidentEntity>) {
        val queued = pending(viewer).map { it.id }.toSet()
        clearCache(viewer)
        upsert(rows.filterNot { it.id in queued })
    }

    @Query("DELETE FROM incidents WHERE viewer = :viewer")
    suspend fun clear(viewer: String)
}

@Database(entities = [IncidentEntity::class], version = 1)
abstract class IncidentDatabase : RoomDatabase() {
    abstract fun incidents(): IncidentDao
}

private val Context.preferences by preferencesDataStore("preferences")

class LocalPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) : PreferencesRepository {
    override fun observe(user: String) = context.preferences.data.map { data ->
        UserPreferences(
            data[intPreferencesKey("${user}_radius")] ?: 5,
            data[stringSetPreferencesKey("${user}_categories")]?.mapNotNull { value ->
                Category.entries.find { it.name == value }
            }?.toSet() ?: Category.entries.toSet(),
            Theme.entries.find { it.name == data[stringPreferencesKey("${user}_theme")] } ?: Theme.SYSTEM
        )
    }

    override suspend fun save(user: String, preferences: UserPreferences) {
        context.preferences.edit {
            it[intPreferencesKey("${user}_radius")] = preferences.radiusKm.coerceIn(1, 50)
            it[stringSetPreferencesKey("${user}_categories")] = preferences.categories.map(Category::name).toSet()
            it[stringPreferencesKey("${user}_theme")] = preferences.theme.name
        }
    }
}
