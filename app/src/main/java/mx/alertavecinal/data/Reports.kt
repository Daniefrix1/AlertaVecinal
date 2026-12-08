package mx.alertavecinal.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.location.LocationManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import androidx.exifinterface.media.ExifInterface
import androidx.work.*
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mx.alertavecinal.domain.*
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class Reports @Inject constructor(
    private val dao: IncidentDao,
    private val cloud: Cloud,
    @ApplicationContext private val context: Context
) : IncidentRepository {
    private val refreshLock = Mutex()

    override fun observe(user: String) = dao.observe(user).map { rows -> rows.map(IncidentEntity::toDomain) }

    override suspend fun create(user: String, draft: ReportDraft) {
        val id = UUID.randomUUID().toString()
        val file = withContext(Dispatchers.IO) {
            File(context.filesDir, "evidence/$id.jpg").apply {
                parentFile?.mkdirs()
                check(File(draft.photo).copyTo(this).length() in 1..2_097_152)
            }
        }
        dao.upsert(listOf(IncidentEntity(user, id, user, draft.title, draft.description, draft.category.name,
            draft.coordinates.latitude, draft.coordinates.longitude, Status.PENDING.name, 0, file.path, true)))
        enqueue(user)
    }

    fun enqueue(user: String) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf("user" to user))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "upload-$user", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    suspend fun upload(user: String) {
        dao.pending(user).forEach { row ->
            val file = File(row.photo)
            val photo = withContext(Dispatchers.IO) { file.readBytes() }
            val path = cloud.publish(row, photo)
            refreshLock.withLock { dao.upsert(listOf(row.copy(photo = path, pending = false))) }
            withContext(Dispatchers.IO) { file.delete() }
        }
    }

    override suspend fun refresh(user: String, center: Coordinates, radiusKm: Int) = refreshLock.withLock {
        dao.replaceCache(user, cloud.nearby(user, center, radiusKm))
    }

    override suspend fun vote(id: String) = cloud.vote(id)
    override suspend fun updateStatus(id: String, status: Status) = cloud.status(id, status)
    override fun changes() = cloud.changes()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface UploadDependencies {
    fun auth(): AuthRepository
    fun reports(): Reports
}

class UploadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val user = inputData.getString("user") ?: return Result.failure()
        val dependencies = EntryPointAccessors.fromApplication(applicationContext, UploadDependencies::class.java)
        if (dependencies.auth().user.first() != user) return Result.success()
        return try {
            dependencies.reports().upload(user)
            Result.success()
        } catch (error: CloudException) {
            if (error.statusCode >= 500 || error.statusCode == 429) Result.retry() else Result.failure()
        } catch (_: java.io.IOException) {
            Result.retry()
        } catch (_: IllegalStateException) {
            Result.failure()
        }
    }
}

class AndroidLocation @Inject constructor(
    @ApplicationContext private val context: Context
) : LocationTracker {
    @SuppressLint("MissingPermission")
    override suspend fun current(): Coordinates {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        check(fine || coarse) { "Concede permiso de ubicación." }
        val manager = context.getSystemService(LocationManager::class.java)
        val provider = when {
            fine && manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> error("Activa la ubicación del dispositivo.")
        }
        return withTimeoutOrNull(18_000) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                LocationManagerCompat.getCurrentLocation(manager, provider, signal, context.mainExecutor) { location ->
                    continuation.resume(location?.let { Coordinates(it.latitude, it.longitude) })
                }
            }
        } ?: error("No se obtuvo una ubicación. Vuelve a intentarlo.")
    }
}

class Photos @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cloud: Cloud
) {
    suspend fun prepare(uri: Uri): String = withContext(Dispatchers.IO) {
        fun input() = checkNotNull(context.contentResolver.openInputStream(uri)) { "No se pudo abrir la foto." }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        input().use { BitmapFactory.decodeStream(it, null, options) }
        check(options.outWidth > 0 && options.outHeight > 0) { "La imagen no es válida." }
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1280) {
            options.inSampleSize *= 2
        }
        options.inJustDecodeBounds = false
        val original = checkNotNull(input().use { BitmapFactory.decodeStream(it, null, options) })
        val exif = runCatching { input().use { ExifInterface(it) } }.getOrNull()
        val transform = Matrix().apply {
            if (exif?.isFlipped == true) postScale(-1f, 1f)
            postRotate((exif?.rotationDegrees ?: 0).toFloat())
        }
        val bitmap = Bitmap.createBitmap(original, 0, 0, original.width, original.height, transform, true)
        val directory = File(context.cacheDir, "drafts").apply { mkdirs() }
        val file = File.createTempFile("photo-", ".jpg", directory)
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 78, it)) }
            check(file.length() in 1..2_097_152) { "La imagen comprimida supera 2 MB." }
            file.path
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally {
            if (bitmap !== original) bitmap.recycle()
            original.recycle()
        }
    }

    suspend fun load(path: String): Bitmap? = withContext(Dispatchers.IO) {
        if (path.startsWith("/")) BitmapFactory.decodeFile(path)
        else cloud.photo(path).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
}
