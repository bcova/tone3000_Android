package com.bcova.namplayer.t3k

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.util.Log
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** JSON settings for TONE3000 responses: tolerant of extra fields and nulls. */
val T3kJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

/** A problem talking to TONE3000, with a message that's safe to show the user. */
class T3kException(message: String, val status: Int = 0) : IOException(message)

/** Signed out (refresh token expired or revoked): the user has to sign in again. */
class SignedOutException : IOException("Please sign in to TONE3000 again.")

/**
 * Talks to the TONE3000 API.
 *
 * Uses the OAuth prompt flows, the bounded lists (favorited, downloaded, created, trending,
 * latest), tone/model lookups, and full-catalog search (/tones/search, /tags, /makes), which
 * TONE3000 approved for this free app by email (Nov 2026). See README.
 */
class T3kClient(private val tokens: TokenStore) {

    private val json = T3kJson
    private val refreshLock = Mutex()

    // ---- Auth

    suspend fun exchangeCode(code: String, verifier: String) {
        val session: Session = postForm(
            "/api/v1/oauth/token",
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "code_verifier" to verifier,
                "redirect_uri" to T3kConfig.REDIRECT_URI,
                "client_id" to T3kConfig.CLIENT_ID,
            ),
        )
        tokens.save(session)
    }

    fun signOut() = tokens.clearTokens()

    // ---- Sign in with a code (no browser redirect needed; see https://www.tone3000.com/api#device-authorization)

    suspend fun startDeviceSignIn(): DeviceCode =
        postForm("/api/v1/oauth/device_authorization", mapOf("client_id" to T3kConfig.CLIENT_ID))

    /**
     * Asks once whether the user has entered the code yet. Returns null when signed in (tokens
     * saved), else TONE3000's answer: "authorization_pending", "slow_down", "access_denied",
     * "expired_token" or another error code.
     */
    suspend fun pollDeviceSignIn(deviceCode: String): String? = withContext(Dispatchers.IO) {
        val (status, body) = postFormRaw(
            "/api/v1/oauth/token",
            mapOf(
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                "device_code" to deviceCode,
                "client_id" to T3kConfig.CLIENT_ID,
            ),
        )
        if (status in 200..299) {
            tokens.save(decode<Session>(body))
            null
        } else {
            runCatching { json.decodeFromString<OAuthError>(body).error }.getOrNull() ?: "http_$status"
        }
    }

    private fun postFormRaw(path: String, form: Map<String, String>): Pair<Int, String> {
        val conn = (URL(T3kConfig.BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val body = form.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }

    @kotlinx.serialization.Serializable
    private data class OAuthError(val error: String? = null)

    // ---- Endpoints

    suspend fun currentUser(): T3kUser = get("/api/v1/user")

    // [gear] narrows a list to one gear type ("pedal", "amp"…); null = everything.
    suspend fun favorited(page: Int = 1, gear: String? = null): Paginated<Tone> =
        get("/api/v1/tones/favorited?page=$page&page_size=25${gearParam(gear)}")
    suspend fun downloaded(page: Int = 1, gear: String? = null): Paginated<Tone> =
        get("/api/v1/tones/downloaded?page=$page&page_size=25${gearParam(gear)}")
    suspend fun created(page: Int = 1, gear: String? = null): Paginated<Tone> =
        get("/api/v1/tones/created?page=$page&page_size=25${gearParam(gear)}")
    suspend fun trending(gear: String? = null): List<Tone> =
        get<DataList<Tone>>("/api/v1/tones/trending${gearParam(gear).replaceFirst('&', '?')}").data

    private fun gearParam(gear: String?) = if (gear == null) "" else "&gear=${URLEncoder.encode(gear, "UTF-8")}"
    suspend fun latest(): List<Tone> = get<DataList<Tone>>("/api/v1/tones/latest").data

    suspend fun tone(id: String): Tone = get("/api/v1/tones/$id")

    /** Favorite or unfavorite a tone for the signed-in user. Both calls are safe to repeat. */
    suspend fun setFavorite(toneId: String, favorite: Boolean) {
        if (!T3kConfig.IN_APP_FAVORITES) throw T3kException("In-app favorites are turned off in this build.")
        send(if (favorite) "PUT" else "DELETE", "/api/v1/tones/$toneId/favorite")
    }

    // ---- Creators, similar tones, search by audio (public API endpoints; see tone3000.com/api)

    /** Creators with public tones. sort: tones | downloads | favorites | models. 10 per page (API max). */
    suspend fun users(sort: String, query: String, page: Int): Paginated<PublicUser> =
        get("/api/v1/users?sort=${enc(sort)}&page=$page&page_size=10" + if (query.isBlank()) "" else "&query=${enc(query.trim())}")

    /** Captures that sound like an A2 model (the "Related tones" search). */
    suspend fun similarToModel(modelId: String, limit: Int = 12): List<SimilarModel> =
        postJson<DataList<SimilarModel>>("/api/v1/models/similar", """{"model_id":${modelId.toLongOrNull() ?: "\"$modelId\""},"limit":$limit}""").data

    /** Captures that sound like a clip's vector. [gears] narrows to gear types (empty = all). */
    suspend fun similarToEmbedding(embedding: List<Double>, gears: Set<String>, limit: Int = 24): List<SimilarModel> {
        val vector = embedding.joinToString(",", "[", "]")
        val gearJson = if (gears.isEmpty()) "" else gears.joinToString(",", ",\"gear\":[", "]") { "\"$it\"" }
        return postJson<DataList<SimilarModel>>("/api/v1/models/similar", """{"embedding":$vector,"limit":$limit$gearJson}""").data
    }

    /**
     * Search by audio, step 1 and 2: upload a mono 48 kHz 24-bit WAV (2–60 s), then get its vector.
     * The clip is sent to TONE3000 and stored there.
     */
    suspend fun embedAudio(wav: File): AudioEmbedding {
        val upload: AudioUpload = postJson(
            "/api/v1/uploads",
            """{"kind":"audio","filename":"clip.wav","size_bytes":${wav.length()}}""",
        )
        withContext(Dispatchers.IO) {
            // A pre-signed storage URL: its own headers, no TONE3000 token.
            val conn = (URL(upload.url).openConnection() as HttpURLConnection).apply {
                requestMethod = upload.method
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS * 3
                setFixedLengthStreamingMode(wav.length())
                upload.headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                conn.outputStream.use { out -> wav.inputStream().use { it.copyTo(out) } }
                if (conn.responseCode !in 200..299) throw T3kException("Uploading the clip failed (HTTP ${conn.responseCode}).", conn.responseCode)
            } finally {
                conn.disconnect()
            }
        }
        return try {
            postJson("/api/v1/embeddings", """{"audio":{"upload_id":"${upload.uploadId}"}}""")
        } catch (e: T3kException) {
            throw when (e.status) {
                422 -> T3kException("That clip is silent (or nearly). Pick a part where the guitar plays.", 422)
                503 -> T3kException("TONE3000's audio matcher is busy. Try again in a minute.", 503)
                else -> e
            }
        }
    }

    // ---- Full-catalog search (approved for this app by TONE3000 by email, Nov 2026; see README).

    suspend fun search(filters: SearchFilters, page: Int): Paginated<Tone> {
        requireFullSearch()
        return get("/api/v1/tones/search?" + filters.toQuery(page))
    }

    suspend fun tags(query: String): List<NamedCount> {
        requireFullSearch()
        return get<Paginated<NamedCount>>("/api/v1/tags?page_size=25&query=${enc(query)}").data
    }

    suspend fun makes(query: String): List<NamedCount> {
        requireFullSearch()
        return get<Paginated<NamedCount>>("/api/v1/makes?page_size=25&query=${enc(query)}").data
    }

    private fun requireFullSearch() {
        if (!T3kConfig.FULL_CATALOG_SEARCH) throw T3kException("Full catalog search is turned off in this build.")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /**
     * The playable models of a tone. TONE3000 serves the newer A2 captures by default (better
     * sound, lighter on the CPU). Older tones may only have A1 or custom-trained files, so fall
     * back to those when a tone has no A2 models.
     */
    suspend fun models(tone: Tone): List<ToneModel> {
        val base = "/api/v1/models?tone_id=${tone.id}&page_size=300"
        if (tone.format != Tone.FORMAT_NAM) return get<Paginated<ToneModel>>(base).data
        for (architecture in MODEL_ARCHITECTURES) {
            val list = get<Paginated<ToneModel>>("$base&architecture=$architecture").data
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    /** Downloads a model file (needs the access token). */
    suspend fun download(model: ToneModel, dest: File) = withContext(Dispatchers.IO) {
        val conn = open(model.modelUrl, authorized = true)
        try {
            checkStatus(conn)
            dest.parentFile?.mkdirs()
            val tmp = File(dest.path + ".part")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (!tmp.renameTo(dest)) throw T3kException("Could not save the downloaded file.")
        } finally {
            conn.disconnect()
        }
    }

    // ---- Plumbing

    private suspend inline fun <reified T> get(path: String): T = withContext(Dispatchers.IO) {
        var conn = open(T3kConfig.BASE_URL + path, authorized = true)
        try {
            if (conn.responseCode == 401) {
                // Token may have been revoked early: refresh once and retry.
                conn.disconnect()
                refresh(force = true)
                conn = open(T3kConfig.BASE_URL + path, authorized = true)
            }
            checkStatus(conn)
            decode<T>(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    /** POST a JSON body and parse the JSON answer (refreshes the token once on 401). */
    private suspend inline fun <reified T> postJson(path: String, body: String): T = withContext(Dispatchers.IO) {
        suspend fun attempt(): HttpURLConnection = open(T3kConfig.BASE_URL + path, authorized = true).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            outputStream.use { it.write(body.toByteArray()) }
        }
        var conn = attempt()
        try {
            if (conn.responseCode == 401) {
                conn.disconnect()
                refresh(force = true)
                conn = attempt()
            }
            checkStatus(conn)
            decode<T>(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    /** A request whose response body we don't need (e.g. PUT/DELETE). */
    private suspend fun send(method: String, path: String) = withContext(Dispatchers.IO) {
        var conn = open(T3kConfig.BASE_URL + path, authorized = true).apply { requestMethod = method }
        try {
            if (conn.responseCode == 401) {
                conn.disconnect()
                refresh(force = true)
                conn = open(T3kConfig.BASE_URL + path, authorized = true).apply { requestMethod = method }
            }
            checkStatus(conn)
        } finally {
            conn.disconnect()
        }
    }

    /** Parses a response; turns format surprises into a readable message (details go to Logcat). */
    private inline fun <reified T> decode(body: String): T = try {
        json.decodeFromString<T>(body)
    } catch (e: SerializationException) {
        Log.e("T3kClient", "Unexpected TONE3000 response", e)
        throw T3kException("TONE3000 sent data this app didn't understand. Please update the app or try again later.")
    }

    private suspend inline fun <reified T> postForm(path: String, form: Map<String, String>): T =
        withContext(Dispatchers.IO) {
            val conn = (URL(T3kConfig.BASE_URL + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val body = form.entries.joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                }
                conn.outputStream.use { it.write(body.toByteArray()) }
                checkStatus(conn)
                decode<T>(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }

    private suspend fun open(url: String, authorized: Boolean): HttpURLConnection {
        val token = if (authorized) validAccessToken() else null
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
    }

    private suspend fun validAccessToken(): String {
        val token = tokens.accessToken
        if (token != null && System.currentTimeMillis() < tokens.expiresAtMillis) return token
        refresh(force = false)
        return tokens.accessToken ?: throw SignedOutException()
    }

    private suspend fun refresh(force: Boolean) = refreshLock.withLock {
        // Another request may have refreshed while we waited for the lock.
        if (!force && tokens.accessToken != null && System.currentTimeMillis() < tokens.expiresAtMillis) {
            return@withLock
        }
        val refreshToken = tokens.refreshToken ?: throw SignedOutException()
        try {
            val session: Session = postForm(
                "/api/v1/oauth/token",
                mapOf(
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken,
                    "client_id" to T3kConfig.CLIENT_ID,
                ),
            )
            tokens.save(session)
        } catch (e: T3kException) {
            if (e.status == 400 || e.status == 401) {
                tokens.clearTokens() // refresh token expired: sign in again
                throw SignedOutException()
            }
            throw e
        }
    }

    private fun checkStatus(conn: HttpURLConnection) {
        val code = conn.responseCode
        if (code in 200..299) return
        val message = when (code) {
            401 -> "TONE3000 sign-in expired."
            403 -> "TONE3000 didn't allow this request."
            404 -> "That tone isn't available (it may be private or deleted)."
            429 -> "Too many requests to TONE3000. Wait a minute and try again."
            in 500..599 -> "TONE3000 is having trouble right now. Try again later."
            else -> "TONE3000 request failed (HTTP $code)."
        }
        throw T3kException(message, code)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000
        /** Most preferred first: A2, then A1, then custom architectures. */
        val MODEL_ARCHITECTURES = listOf("2", "1", "custom")
    }
}
