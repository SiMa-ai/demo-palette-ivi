package ai.sima.companion

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class ExpiredSessionException : IOException("Server session expired. Reconnect to Modalix.")

class RequestTiming(val initiated: Long = System.nanoTime()) {
    @Volatile var dispatched: Long = 0
    @Volatile var bodyStart: Long = 0
    @Volatile var sent: Long = 0
    @Volatile var headers: Long = 0
    @Volatile var firstDelta: Long = 0
    @Volatile var uiHandoff: Long = 0

    fun elapsed(at: Long): Long = if (at == 0L) 0 else (at - initiated) / 1_000_000
}

/** One pooled client per application, never recreated on screen changes. */
class Backend(private val preferences: SharedPreferences? = null) {
    private val connectionLock = Mutex()
    @Volatile private var cameraCall: Call? = null
    @Volatile private var turnCall: Call? = null
    @Volatile private var asrCall: Call? = null

    fun cancelCamera() {
        cameraCall?.cancel()
        cameraCall = null
    }

    fun cancelTurn() {
        turnCall?.cancel()
        turnCall = null
    }

    fun cancelAsr() {
        asrCall?.cancel()
        asrCall = null
    }

    private val http =
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .eventListenerFactory { call ->
                val timing = call.request().tag(RequestTiming::class.java)
                object : EventListener() {
                    override fun callStart(call: Call) {
                        timing?.dispatched = System.nanoTime()
                    }

                    override fun requestBodyStart(call: Call) {
                        timing?.bodyStart = System.nanoTime()
                    }

                    override fun requestBodyEnd(call: Call, byteCount: Long) {
                        timing?.sent = System.nanoTime()
                    }

                    override fun responseHeadersEnd(call: Call, response: Response) {
                        timing?.headers = System.nanoTime()
                    }
                }
            }
            .build()
    @Volatile var base = ""
    @Volatile var session = ""

    private fun request(path: String) =
        Request.Builder().url(base + path).apply {
            if (session.isNotBlank()) header("X-NeatRide-Session", session)
        }

    private suspend fun execute(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            if (request.url.encodedPath == "/api/camera/stream") cameraCall = call
            if (request.url.encodedPath == "/api/turns") turnCall = call
            if (request.url.encodedPath == "/v1/audio/transcriptions") asrCall = call
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (continuation.isActive) continuation.resume(response)
                        else response.close()
                    }
                }
            )
        }

    private fun checked(response: Response): Response {
        if (!response.isSuccessful) {
            val body = response.body?.string().orEmpty()
            response.close()
            if (
                runCatching { JSONObject(body).optString("code") }.getOrNull() ==
                    "audio_interrupted"
            )
                throw CancellationException("Speech interrupted")
            if (response.code == 404 && body.contains("Unknown session"))
                throw ExpiredSessionException()
            throw IOException(
                runCatching { JSONObject(body).optString("error") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: "Server returned ${response.code}"
            )
        }
        return response
    }

    suspend fun json(
        path: String,
        method: String = "GET",
        body: JSONObject = JSONObject(),
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = request(path)
            if (method != "GET")
                builder.method(
                    method,
                    if (method == "DELETE") null
                    else body.toString().toRequestBody("application/json".toMediaType()),
                )
            checked(execute(builder.build())).use { JSONObject(it.body!!.string()) }
        }

    suspend fun connect(endpoint: String): JSONObject = connectionLock.withLock {
        val normalized = normalizeEndpoint(endpoint)
        if (base != normalized || session.isBlank()) {
            session =
                if (preferences?.getString("backend-session-endpoint", null) == normalized)
                    preferences.getString("backend-session-id", "").orEmpty()
                else ""
        }
        base = normalized
        if (session.isNotBlank()) {
            try {
                return@withLock json("/api/state")
            } catch (_: ExpiredSessionException) {
                // Only an explicit unknown-session response permits replacing the session.
                session = ""
            }
        }
        val new = json("/api/sessions", "POST")
        session = new.getString("session_id")
        preferences
            ?.edit()
            ?.putString("backend-session-endpoint", base)
            ?.putString("backend-session-id", session)
            ?.apply()
        json("/api/state")
    }

    suspend fun turn(
        text: String,
        timing: RequestTiming = RequestTiming(),
        carState: JSONObject? = null,
        commandFeedback: String? = null,
        event: suspend (JSONObject) -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("text", text).put("stream", true)
            if (carState != null) body.put("car_state", carState)
            if (commandFeedback != null) body.put("command_feedback", commandFeedback.take(200))
            val req =
                request("/api/turns")
                    .tag(RequestTiming::class.java, timing)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
            checked(execute(req)).use { response ->
                val source = response.body!!.source()
                val data = StringBuilder()
                var terminal = false
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.isEmpty() && data.isNotEmpty()) {
                        val item = JSONObject(data.toString())
                        if (timing.firstDelta == 0L && item.optString("type") == "response_delta")
                            timing.firstDelta = System.nanoTime()
                        terminal =
                            item.optString("type") in
                                setOf("turn_completed", "turn_cancelled", "turn_failed")
                        event(item)
                        data.clear()
                        if (terminal) break
                    } else if (line.startsWith("data:")) {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trimStart())
                    }
                }
                if (data.isNotEmpty()) {
                    val item = JSONObject(data.toString())
                    terminal =
                        item.optString("type") in
                            setOf("turn_completed", "turn_cancelled", "turn_failed")
                    event(item)
                }
                if (!terminal) throw IOException("Response stream ended before completion")
            }
        }

    suspend fun image(path: String): Bitmap =
        withContext(Dispatchers.IO) {
            checked(execute(request(path).build())).use { r ->
                BitmapFactory.decodeStream(r.body!!.byteStream())
                    ?: throw IOException("Camera returned an invalid image")
            }
        }

    /** Reads the existing MJPEG stream; holds at most one decoded frame for the UI. */
    suspend fun camera(frame: suspend (Bitmap) -> Unit) =
        withContext(Dispatchers.IO) {
            checked(execute(request("/api/camera/stream").build())).use { r ->
                val input = r.body!!.source()
                while (!input.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = input.readUtf8Line() ?: break
                    if (!line.startsWith("--frame")) continue
                    var length = 0
                    while (true) {
                        val header =
                            input.readUtf8Line() ?: throw IOException("Camera stream ended")
                        if (header.isBlank()) break
                        if (header.startsWith("Content-Length:", true))
                            length = header.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                    require(length in 1..4_000_000) { "Invalid camera frame size" }
                    val bytes = input.readByteArray(length.toLong())
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bitmap != null) frame(bitmap)
                }
            }
        }

    suspend fun transcribe(wav: ByteArray): String =
        withContext(Dispatchers.IO) {
            val multipart =
                MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        "file",
                        "utterance.wav",
                        wav.toRequestBody("audio/wav".toMediaType()),
                    )
                    .addFormDataPart("language", "en")
                    .build()
            checked(execute(request("/v1/audio/transcriptions").post(multipart).build())).use {
                JSONObject(it.body!!.string()).getString("text")
            }
        }

    suspend fun speech(
        text: String,
        voice: String = "default",
        speed: Float = 1f,
        style: String = "Natural",
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val body =
                JSONObject()
                    .put("input", text)
                    .put("model", "auto")
                    .put("response_format", "wav")
                    .put("voice", voice)
                    .put("speed", speed.toDouble())
                    .put("style", style)
            checked(
                    execute(
                        request("/v1/audio/speech")
                            .post(body.toString().toRequestBody("application/json".toMediaType()))
                            .build()
                    )
                )
                .use { it.body!!.bytes() }
        }
}
