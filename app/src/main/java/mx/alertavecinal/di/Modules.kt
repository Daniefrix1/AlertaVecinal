package mx.alertavecinal.di

import android.content.Context
import androidx.room.Room
import dagger.*
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import mx.alertavecinal.data.*
import mx.alertavecinal.domain.*
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CloudModule {
    @Provides @Singleton fun http(): OkHttpClient = OkHttpClient.Builder().build()
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides @Singleton fun database(@ApplicationContext context: Context): IncidentDatabase =
        Room.databaseBuilder(context, IncidentDatabase::class.java, "incidents.db").build()
    @Provides fun incidents(database: IncidentDatabase): IncidentDao = database.incidents()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LocationModule {
    @Binds abstract fun tracker(source: AndroidLocation): LocationTracker
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds abstract fun incidents(source: Reports): IncidentRepository
    @Binds abstract fun preferences(source: LocalPreferences): PreferencesRepository
    @Binds abstract fun auth(source: Cloud): AuthRepository

    companion object {
        @Provides fun create(repo: IncidentRepository) = CreateReportUseCase(repo)
        @Provides fun nearby(repo: IncidentRepository) = GetNearbyIncidentsUseCase(repo)
    }
}
