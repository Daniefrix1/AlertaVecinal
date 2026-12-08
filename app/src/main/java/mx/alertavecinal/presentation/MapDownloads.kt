package mx.alertavecinal.presentation

import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal object MapDownloads {
    private class Budget {
        val requests = AtomicInteger(0)
        val bytes = AtomicLong(0)
    }

    private val active = AtomicReference<Budget?>(null)

    fun start(): Boolean = active.compareAndSet(null, Budget())
    fun finish() { active.set(null) }

    fun configure() {
        val dispatcher = Dispatcher().apply {
            maxRequests = 4
            maxRequestsPerHost = 4
        }
        val client = OkHttpClient.Builder().dispatcher(dispatcher).addInterceptor { chain ->
            val budget = active.get()
            if (budget != null &&
                (budget.requests.incrementAndGet() > 1_500 || budget.bytes.get() >= 45_000_000)) {
                throw IOException("Se alcanzó el límite de descarga del mapa.")
            }
            val response = chain.proceed(chain.request().newBuilder()
                .header("User-Agent", "AlertaVecinal-Android/1.0").build())
            if (budget != null && response.isSuccessful) {
                try {
                    val size = response.peekBody(1_000_001).contentLength()
                    if (size > 1_000_000 || budget.bytes.addAndGet(size) > 45_000_000) {
                        throw IOException("Se alcanzó el límite de descarga del mapa.")
                    }
                } catch (error: IOException) {
                    response.close()
                    throw error
                }
            }
            response
        }.build()
        HttpRequestUtil.setOkHttpClient(client)
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
    }
}
