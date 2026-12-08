package mx.alertavecinal.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mx.alertavecinal.BuildConfig
import mx.alertavecinal.domain.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

internal fun json(vararg values: Pair<String, Any?>) = JSONObject(mapOf(*values))

data class Session(val user: String, val access: String, val refresh: String, val expires: Long) {
    fun encode() = json("user" to user, "access" to access, "refresh" to refresh, "expires" to expires)
}

private class SessionVault(context: Context) {
    private val preferences = context.getSharedPreferences("secure_session", Context.MODE_PRIVATE)
    private val alias = "alertavecinal.session"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
    }

    fun read(): Session? = runCatching {
        val encoded = preferences.getString("session", null) ?: return null
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val obj = JSONObject(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
        Session(obj.getString("user"), obj.getString("access"), obj.getString("refresh"), obj.getLong("expires"))
    }.getOrNull()

    fun write(session: Session?) {
        val edit = preferences.edit()
        if (session == null) {
            edit.remove("session")
        } else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val bytes = cipher.iv + cipher.doFinal(session.encode().toString().encodeToByteArray())
            edit.putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        check(edit.commit()) { "No se pudo guardar la sesión." }
    }
}

class CloudException(val statusCode: Int) : java.io.IOException("Supabase respondió con el código $statusCode.")

@Singleton
class Cloud @Inject constructor(
    @ApplicationContext context: Context,
    private val http: OkHttpClient
) : AuthRepository {
    private val vault = SessionVault(context)
    private val current = MutableStateFlow(vault.read())
    private val lock = Mutex()
    override val user = current.map { it?.user }.distinctUntilChanged()

    private val base get() = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val key get() = BuildConfig.SUPABASE_KEY

    private suspend fun call(
        path: String,
        method: String = "GET",
        token: String? = null,
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap()
    ): ByteArray = withContext(Dispatchers.IO) {
        check(base.startsWith("https://") && key.isNotBlank()) { "Configura la URL y la clave publicable de Supabase." }
        val request = Request.Builder().url(base + path).header("apikey", key)
            .method(method, body)
        token?.let { request.header("Authorization", "Bearer $it") }
        headers.forEach { (name, value) -> request.header(name, value) }
        http.newCall(request.build()).execute().use {
            if (!it.isSuccessful) throw CloudException(it.code)
            it.body?.bytes() ?: byteArrayOf()
        }
    }

    private fun JSONObject.body() = toString().toRequestBody("application/json".toMediaType())

    private suspend fun setSession(raw: JSONObject) {
        val session = Session(raw.getJSONObject("user").getString("id"),
            raw.getString("access_token"), raw.getString("refresh_token"),
            System.currentTimeMillis() / 1000 + raw.getLong("expires_in"))
        withContext(Dispatchers.IO) { vault.write(session) }
        current.value = session
    }

    override suspend fun register(email: String, password: String): Boolean = lock.withLock {
        val response = JSONObject(call("/auth/v1/signup", "POST",
            body = json("email" to email, "password" to password).body()).decodeToString())
        val signedIn = !response.isNull("access_token") && response.optString("access_token").isNotBlank()
        if (signedIn) setSession(response)
        signedIn
    }

    override suspend fun signIn(email: String, password: String) = lock.withLock {
        setSession(JSONObject(call("/auth/v1/token?grant_type=password", "POST",
            body = json("email" to email, "password" to password).body()).decodeToString()))
    }

    override suspend fun signOut() = lock.withLock {
        withContext(Dispatchers.IO) { vault.write(null) }
        current.value = null
    }

    private suspend fun session(expectedUser: String? = null): Session = lock.withLock {
        val session = checkNotNull(current.value) { "Inicia sesión." }
        check(expectedUser == null || session.user == expectedUser)
        if (session.expires < System.currentTimeMillis() / 1000 + 60) {
            try {
                setSession(JSONObject(call("/auth/v1/token?grant_type=refresh_token", "POST",
                    body = json("refresh_token" to session.refresh).body()).decodeToString()))
            } catch (error: CloudException) {
                if (error.statusCode in setOf(400, 401, 403)) {
                    withContext(Dispatchers.IO) { vault.write(null) }
                    current.value = null
                }
                throw error
            }
        }
        checkNotNull(current.value)
    }

    suspend fun nearby(user: String, center: Coordinates, radius: Int): List<IncidentEntity> {
        val items = JSONArray(call("/rest/v1/rpc/nearby", "POST", session(user).access,
            json("latitude" to center.latitude, "longitude" to center.longitude, "radius_km" to radius)
                .body()).decodeToString())
        return List(items.length()) { index ->
            val row = items.getJSONObject(index)
            IncidentEntity(user, row.getString("id"), row.getString("author_id"), row.getString("title"),
                row.getString("description"), row.getString("category"), row.getDouble("latitude"),
                row.getDouble("longitude"), row.getString("status"), row.getInt("votes"),
                row.getString("photo_path"), false)
        }
    }

    suspend fun publish(report: IncidentEntity, photo: ByteArray): String {
        val token = session(report.viewer).access
        val path = "${report.author}/${report.id}.jpg"
        try {
            call("/storage/v1/object/incident-photos/$path", "POST", token,
                photo.toRequestBody("image/jpeg".toMediaType()))
        } catch (error: CloudException) {
            if (error.statusCode !in setOf(400, 409)) throw error
            // A previous attempt may have uploaded the same immutable object.
            call("/storage/v1/object/incident-photos/$path", token = token)
        }
        val payload = json("id" to report.id, "author_id" to report.author, "title" to report.title,
            "description" to report.description, "category" to report.category, "latitude" to report.latitude,
            "longitude" to report.longitude, "photo_path" to path)
        call("/rest/v1/incidents?on_conflict=id", "POST", token, payload.body(),
            mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal"))
        return path
    }

    suspend fun photo(path: String): ByteArray {
        require(path.matches(Regex("[a-f0-9-]{36}/[a-f0-9-]{36}[.]jpg")))
        return call("/storage/v1/object/authenticated/incident-photos/$path", token = session().access)
    }

    suspend fun vote(id: String) {
        call("/rest/v1/rpc/confirm_incident", "POST", session().access, json("report_id" to id).body())
    }

    suspend fun status(id: String, status: Status) {
        require(id.matches(Regex("[a-f0-9-]{36}")))
        val response = call("/rest/v1/incidents?id=eq.$id", "PATCH", session().access,
            json("status" to status.name).body(), mapOf("Prefer" to "return=representation"))
        check(JSONArray(response.decodeToString()).length() == 1) { "Solo el autor puede cambiar el estado." }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun changes(): Flow<Unit> = channelFlow {
        while (currentCoroutineContext().isActive) {
            try {
                val active = session()
                val ttl = (active.expires - System.currentTimeMillis() / 1000 - 55).coerceAtLeast(5)
                withTimeoutOrNull(ttl * 1000) { subscribe(active).collect { send(Unit) } }
            } catch (_: java.io.IOException) {
                // Keep Room available and reconnect after a transient failure.
            }
            delay(4_000)
        }
    }

    private fun subscribe(session: Session) = callbackFlow {
        check(base.startsWith("https://"))
        val endpoint = base + "/realtime/v1/websocket?vsn=1.0.0&apikey=" +
            java.net.URLEncoder.encode(key, "UTF-8")
        val topic = "realtime:public:incidents"
        val socket = http.newWebSocket(Request.Builder().url(endpoint).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val config = json("postgres_changes" to JSONArray().put(
                    json("event" to "*", "schema" to "public", "table" to "incidents")))
                webSocket.send(json("topic" to topic, "event" to "phx_join", "ref" to "1",
                    "payload" to json("config" to config, "access_token" to session.access)).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("event")) {
                    "postgres_changes" -> trySend(Unit)
                    "phx_reply" -> if (msg.optString("ref") == "1") {
                        if (msg.optJSONObject("payload")?.optString("status") == "ok") trySend(Unit)
                        else close()
                    }
                    "phx_error", "phx_close" -> close()
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
        })
        val heartbeat = launch {
            var ref = 1
            while (isActive) {
                delay(25_000)
                if (!socket.send(json("topic" to "phoenix", "event" to "heartbeat",
                        "ref" to (++ref).toString(), "payload" to JSONObject()).toString())) close()
            }
        }
        awaitClose { heartbeat.cancel(); socket.cancel() }
    }.conflate()
}
