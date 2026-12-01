package ai.sima.companion

import android.content.Context
import android.media.*
import android.os.Handler
import android.os.HandlerThread
import androidx.compose.runtime.*
import org.json.JSONObject

/** Local media playback, never a speech/model inference dependency. */
class MusicController(context: Context) {
    private val app = context.applicationContext
    private val thread = HandlerThread("NeatRide-music").apply { start() }
    private val handler = Handler(thread.looper)
    private val manager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var remote = false
    private var dispatch: ((JSONObject) -> Unit)? = null

    fun configureRemote(enabled: Boolean, send: (JSONObject) -> Unit) {
        handler.post {
            if (remote != enabled) {
                pauseOnThread()
                player?.release()
                player = null
                loading = false
            }
            remote = enabled
            dispatch = send
        }
    }

    fun remoteState(state: JSONObject) {
        handler.post {
            if (remote) {
                index = state.optInt("index").coerceIn(0, titles.lastIndex)
                playing = state.optBoolean("playing")
                position = state.optDouble("position", 0.0).toFloat()
                duration = state.optDouble("duration", 30.0).toFloat().coerceAtLeast(1f)
                volume = state.optDouble("volume", .35).toFloat()
                error = state.optString("error")
            }
        }
    }

    fun remoteError(message: String) {
        error = message
    }

    private fun remoteAction(action: String, key: String? = null, value: Any? = null) {
        dispatch?.invoke(
            JSONObject().put("action", action).apply { if (key != null) put(key, value) }
        )
    }

    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var suppressed = false
    private var focused = true
    private var loading = false
    var index by mutableIntStateOf(0)
        private set

    var playing by mutableStateOf(false)
        private set

    var position by mutableFloatStateOf(0f)
        private set

    var duration by mutableFloatStateOf(30f)
        private set

    var volume by mutableFloatStateOf(.35f)
        private set

    var error by mutableStateOf("")
        private set

    val titles = listOf("Airport Lounge", "Night Life", "Happiness")
    val genres = listOf("Smooth jazz", "Synthwave", "Pop")
    val artists = listOf("Kevin MacLeod", "Holizna", "Scott Buckley")
    val title
        get() = titles[index]

    private val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    private val progress =
        object : Runnable {
            override fun run() {
                runCatching {
                    player?.let { if (it.isPlaying) position = it.currentPosition / 1000f }
                }
                handler.postDelayed(this, 500)
            }
        }

    init {
        handler.post(progress)
    }

    fun toggle() {
        handler.post {
            if (remote) {
                remoteAction(if (playing) "pause" else "play")
                return@post
            }
            if (loading) return@post
            if (playing) pauseOnThread()
            else if (player == null) load(index, true) else startOnThread()
        }
    }

    private fun startOnThread() {
        focus =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(
                    { change ->
                        focused = change == AudioManager.AUDIOFOCUS_GAIN
                        when (change) {
                            AudioManager.AUDIOFOCUS_LOSS -> pauseOnThread()
                            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pauseOnThread()
                            else -> applyVolume()
                        }
                    },
                    handler,
                )
                .build()
        focused = manager.requestAudioFocus(focus!!) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (focused) {
            player?.start()
            playing = true
            applyVolume()
        } else error = "Audio output is in use. Try playback again."
    }

    private fun pauseOnThread() {
        runCatching { player?.pause() }
        playing = false
        focus?.let(manager::abandonAudioFocusRequest)
        focus = null
    }

    fun pause() {
        handler.post { if (remote) remoteAction("pause") else pauseOnThread() }
    }

    fun skip(delta: Int) {
        handler.post {
            if (remote) {
                remoteAction("skip", "delta", delta)
                return@post
            }
            load((index + delta + titles.size) % titles.size, playing)
        }
    }

    fun select(next: Int) {
        handler.post {
            if (remote) {
                remoteAction("select", "index", next)
                return@post
            }
            load(next.coerceIn(0, titles.lastIndex), true)
        }
    }

    private fun load(next: Int, autoplay: Boolean) {
        pauseOnThread()
        player?.release()
        player = null
        index = next
        position = 0f
        error = ""
        loading = true
        try {
            val id = listOf(R.raw.airport_lounge, R.raw.night_life, R.raw.happiness)[next]
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(attributes)
            app.resources.openRawResourceFd(id).use {
                media.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            media.setOnPreparedListener {
                duration = it.duration / 1000f
                loading = false
                if (autoplay) startOnThread()
            }
            media.setOnCompletionListener { load((index + 1) % titles.size, true) }
            media.setOnErrorListener { _, _, _ ->
                loading = false
                playing = false
                error = "Could not play this track."
                true
            }
            media.prepareAsync()
        } catch (e: Exception) {
            loading = false
            playing = false
            error = "Audio unavailable: ${e.message}"
        }
    }

    fun seek(seconds: Float) {
        handler.post {
            if (remote) {
                remoteAction("seek", "seconds", seconds)
                return@post
            }
            player?.seekTo((seconds.coerceIn(0f, duration) * 1000).toInt())
            position = seconds.coerceIn(0f, duration)
        }
    }

    fun changeVolume(value: Float) {
        handler.post {
            if (remote) {
                remoteAction("volume", "volume", value.coerceIn(0f, 1f))
                return@post
            }
            volume = value.coerceIn(0f, 1f)
            applyVolume()
        }
    }

    fun suppress(value: Boolean) {
        handler.post {
            suppressed = value
            applyVolume()
        }
    }

    private fun applyVolume() {
        val v = volume * if (suppressed) 0f else if (!focused) .15f else 1f
        player?.setVolume(v, v)
    }

    fun release() {
        handler.post {
            handler.removeCallbacksAndMessages(null)
            pauseOnThread()
            player?.release()
            player = null
            thread.quitSafely()
        }
    }
}
