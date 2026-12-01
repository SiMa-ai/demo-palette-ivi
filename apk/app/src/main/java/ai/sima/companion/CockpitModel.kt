package ai.sima.companion

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class CockpitModel
@JvmOverloads
constructor(
    app: Application,
    private val audio: SpeechAudio = LocalAudio(app),
    val maps: MapServices = MapServices(app),
) : AndroidViewModel(app) {
    private data class StreamUi(val text: String, val stats: String, val timing: RequestTiming)

    private val streamUi = MutableStateFlow<StreamUi?>(null)
    private var activeTiming: RequestTiming? = null
    private var modelActionTimings: (() -> String)? = null
    internal var lastVehicleAction: JSONObject? = null
        private set

    private val prefs = app.getSharedPreferences("codriver", 0)
    val backend = Backend()
    val music = MusicController(app)
    var drive by mutableStateOf(DriveState())
        private set

    var startLatitude by mutableStateOf(prefs.getString("start-latitude", "37.7668")!!.toDouble())
        private set

    var startLongitude by
        mutableStateOf(prefs.getString("start-longitude", "-122.41735")!!.toDouble())
        private set

    fun saveStartingPosition(latitude: Double, longitude: Double) {
        require(
            latitude.isFinite() &&
                latitude in -85.0..85.0 &&
                longitude.isFinite() &&
                longitude in -180.0..180.0
        ) {
            "Enter latitude between −85 and 85, and longitude between −180 and 180."
        }
        startLatitude = latitude
        startLongitude = longitude
        prefs
            .edit()
            .putString("start-latitude", latitude.toString())
            .putString("start-longitude", longitude.toString())
            .apply()
        resetStartingPosition()
    }

    fun resetStartingPosition() {
        cancelNavigation()
        val point = Geo.point(startLongitude, startLatitude)
        drive =
            DriveState(
                destination = Destination("Starting position", "Saved location", point),
                route = listOf(point, point),
            )
        mapNotice = "Car placed at the saved starting location."
    }

    var mapSearch by mutableStateOf("")
    var placePickerOpen by mutableStateOf(false)
    var addingTripStop by mutableStateOf(false)
    var remainingStops by mutableStateOf<List<Destination>>(emptyList())
        private set

    var mapResults by mutableStateOf<List<Destination>>(emptyList())
        private set

    var nearestPlaces by mutableStateOf(true)
    val displayedPlaces: List<Destination>
        get() =
            if (nearestPlaces) mapResults.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
            else mapResults

    var mapBusy by mutableStateOf(false)
        private set

    var mapNotice by mutableStateOf("Search for a destination to load a real road route.")
        private set

    var roadRoute by mutableStateOf<RouteResult?>(null)
        private set

    var routeVersion by mutableIntStateOf(0)
        private set

    private var mapJob: Job? = null

    fun closePlaceSearch() {
        mapJob?.cancel()
        mapBusy = false
        operationBusy = false
        placePickerOpen = false
        mapResults = emptyList()
        mapSearch = ""
        addingTripStop = false
    }

    fun openPlaceSearch(addStop: Boolean = false) {
        mapJob?.cancel()
        mapBusy = false
        mapResults = emptyList()
        mapSearch = ""
        addingTripStop = addStop
        placePickerOpen = true
        mapNotice =
            if (addStop) "Search for a stop. Your current destination will be kept."
            else "Search for a place or address."
    }

    fun searchPlaces(query: String = mapSearch) {
        mapJob?.cancel()
        mapSearch = query
        mapResults = emptyList()
        mapNotice = "Searching…"
        mapJob = viewModelScope.launch {
            mapBusy = true
            try {
                mapResults = maps.search(query, DemoRoads.sample(drive.route, drive.distance))
                mapNotice =
                    if (mapResults.isEmpty()) "No places found. Try a more specific address."
                    else "Choose a destination"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mapNotice = "Search unavailable: ${e.message}"
            } finally {
                mapBusy = false
            }
        }
    }

    private fun speakLocalResult(text: String, modelTimings: (() -> String)? = null) {
        val actionStarted = SystemClock.elapsedRealtime()
        metrics = modelTimings?.invoke() ?: "Model TTFT: N/A · Local action"
        reply = text
        voiceOverlay = showBubbles
        val messageIndex = messages.size
        messages.add(ChatMessage(false, text, metrics))
        speechJob = viewModelScope.launch {
            operationBusy = true
            try {
                if (spoken && tts) {
                    speakingText = text
                    voicePhase = "Preparing speech"
                    speaking = true
                    val synthMs = playReply(text)
                    metrics += " · ${if(modelTimings!=null)"Result TTS" else "TTS"} $synthMs ms"
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e is CancellationException) throw e
                notice = "Speech unavailable: ${e.message}"
            } finally {
                speaking = false
                operationBusy = false
                metrics +=
                    " · ${if(modelTimings!=null)"Result handling" else "Total"} ${SystemClock.elapsedRealtime()-actionStarted} ms"
            }
            if (messageIndex < messages.size)
                messages[messageIndex] = ChatMessage(false, text, metrics)
            finishVoiceResponse()
        }
    }

    private fun discoverPlaces(category: String) {
        val modelTimings = modelActionTimings
        mapJob?.cancel()
        mapResults = emptyList()
        mapSearch = if (category == "cafe") "Coffee & cafés" else category.replace('_', ' ')
        navigate(Page.DRIVE)
        placePickerOpen = true
        mapNotice = "Searching near the car…"
        mapJob = viewModelScope.launch {
            mapBusy = true
            operationBusy = true
            var response = ""
            try {
                mapResults = maps.nearby(category, DemoRoads.sample(drive.route, drive.distance))
                mapNotice =
                    if (mapResults.isEmpty()) "No matching places found within 3 miles."
                    else "Nearby options · straight-line distance"
                response =
                    if (mapResults.isEmpty())
                        "I couldn't find any nearby options. Try another search."
                    else "I found ${mapResults.size} nearby options. Which one would you like?"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mapNotice = "Search unavailable: ${e.message}"
                response = "Place search is unavailable. Please check the map connection."
            } finally {
                mapBusy = false
                operationBusy = false
            }
            speakLocalResult(response, modelTimings)
        }
    }

    data class NavigationChange(
        val kind: String,
        val query: String? = null,
        val destination: Destination? = null,
    )

    var pendingNavigation by mutableStateOf<NavigationChange?>(null)
        private set

    val navigationQuestion: String
        get() =
            pendingNavigation
                ?.let {
                    if (it.kind == "cancel") "Cancel the current trip to ${drive.destination.name}?"
                    else
                        "Replace the current trip to ${drive.destination.name} with ${it.destination?.name ?: it.query}?"
                }
                .orEmpty()

    fun requestCancelNavigation(): String {
        if (roadRoute == null && !mapBusy) return "There is no active navigation to cancel."
        pendingNavigation = NavigationChange("cancel")
        return navigationQuestion
    }

    fun resolveNavigation(choice: String): String {
        val pending =
            pendingNavigation ?: return "There is no navigation change awaiting confirmation."
        pendingNavigation = null
        if (choice == "reject") return "Keeping your current trip."
        if (pending.kind == "cancel") {
            if (choice != "confirm") return "Keeping your current trip."
            cancelNavigation()
            return "Navigation cancelled."
        }
        if (choice == "stop") addingTripStop = true
        pending.destination?.let { routeTo(it, confirmed = true) }
            ?: navigateByVoice(pending.query.orEmpty(), confirmed = true, asStop = choice == "stop")
        return "Finding a route. Your current trip stays active until the new route is ready."
    }

    fun routeTo(
        destination: Destination,
        start: Boolean = true,
        continueTrip: Boolean = false,
        confirmed: Boolean = false,
    ) {
        if (roadRoute != null && !drive.arrived && !addingTripStop && !continueTrip && !confirmed) {
            pendingNavigation = NavigationChange("replace", destination = destination)
            return
        }

        val retainDestination = addingTripStop
        placePickerOpen = false
        mapResults = emptyList()
        mapSearch = ""
        mapJob?.cancel()
        mapJob = viewModelScope.launch {
            mapBusy = true
            mapNotice = "Finding a road route…"
            try {
                val route =
                    maps.route(DemoRoads.sample(drive.route, drive.distance), destination.point)
                remainingStops =
                    if (continueTrip) remainingStops.drop(1)
                    else if (retainDestination && roadRoute != null)
                        TripPlan.afterAddingStop(drive.destination, remainingStops, drive.arrived)
                    else emptyList()
                addingTripStop = false
                roadRoute = route
                drive =
                    drive.copy(
                        destination = destination,
                        route = route.points,
                        distance = 0f,
                        gear = if (start) Gear.D else Gear.P,
                        running = start,
                    )
                enforceDrivingAccess()
                routeVersion++
                mapResults = emptyList()
                mapSearch = ""
                mapNotice = "Route ready · simulated position"
                navigate(Page.DRIVE)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mapNotice = "Routing unavailable: ${e.message}"
            } finally {
                mapBusy = false
            }
        }
    }

    fun continueTrip() {
        val next = remainingStops.firstOrNull() ?: return
        routeTo(next, continueTrip = true)
    }

    private fun findTripStop(query: String) {
        addingTripStop = roadRoute != null
        navigate(Page.DRIVE)
        placePickerOpen = true
        val category = PlaceIntent.category("find $query")
        if (category != null) discoverPlaces(category)
        else {
            searchPlaces(query)
            speakLocalResult(
                "Choose a stop from the results. Your original destination will stay in the trip.",
                modelActionTimings,
            )
        }
    }

    private fun navigateByVoice(
        place: String,
        confirmed: Boolean = false,
        asStop: Boolean = false,
    ) {
        if (roadRoute != null && !drive.arrived && !confirmed) {
            pendingNavigation = NavigationChange("replace", query = place)
            return
        }
        val modelTimings = modelActionTimings
        mapJob?.cancel()
        placePickerOpen = false
        mapResults = emptyList()
        mapSearch = ""
        navigate(Page.DRIVE)
        mapJob = viewModelScope.launch {
            mapBusy = true
            operationBusy = true
            mapNotice = "Finding $place…"
            try {
                val results = maps.search(place, DemoRoads.sample(drive.route, drive.distance))
                check(results.isNotEmpty()) { "No matching destination" }
                val destination = results.first()
                val route =
                    maps.route(DemoRoads.sample(drive.route, drive.distance), destination.point)
                remainingStops =
                    if (asStop && roadRoute != null)
                        TripPlan.afterAddingStop(drive.destination, remainingStops, drive.arrived)
                    else emptyList()
                addingTripStop = false
                roadRoute = route
                drive =
                    drive.copy(
                        destination = destination,
                        route = route.points,
                        distance = 0f,
                        gear = Gear.D,
                        running = true,
                    )
                enforceDrivingAccess()
                routeVersion++
                mapResults = emptyList()
                mapNotice = "Navigating to ${destination.name} · simulated driving"
                android.util.Log.i(
                    "NeatRideMap",
                    "Destination=${destination.name}, latitude=${Geo.latitude(destination.point)}, longitude=${Geo.longitude(destination.point)}",
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mapNotice = "Navigation unavailable: ${e.message}"
                showNotice(mapNotice)
            } finally {
                mapBusy = false
                operationBusy = false
            }
            if (roadRoute != null && !mapNotice.startsWith("Navigation unavailable"))
                speakLocalResult("Navigating to ${drive.destination.name}.", modelTimings)
        }
    }

    fun cancelNavigation() {
        pendingNavigation = null
        remainingStops = emptyList()
        addingTripStop = false
        mapJob?.cancel()
        mapJob = null
        mapBusy = false
        drive = drive.copy(running = false, gear = Gear.P)
        roadRoute = null
        routeVersion++
        mapNotice = "Navigation cancelled."
    }

    fun updateDrive(change: (DriveState) -> DriveState) {
        touch()
        drive = change(drive)
        enforceDrivingAccess()
    }

    private fun enforceDrivingAccess() {
        val reason = vehicle.drivingBlockReason ?: return
        if (drive.running || drive.gear in listOf(Gear.D, Gear.R)) {
            drive = drive.copy(running = false, gear = Gear.P)
            showNotice(reason)
        }
    }

    fun toggleChargePort() {
        if (vehicle.chargePortOpen && vehicle.charging) {
            showNotice("Disconnect the charging cable before closing the charge port.")
            return
        }
        update { it.copy(chargePortOpen = !it.chargePortOpen) }
    }

    fun toggleCharging() {
        if (!vehicle.charging && !vehicle.chargePortOpen) {
            showNotice("Open the charge port before connecting.")
            return
        }
        update { it.copy(charging = !it.charging) }
    }

    fun advanceDrive(seconds: Float) {
        enforceDrivingAccess()
        drive = drive.tick(seconds)
    }

    var page by mutableStateOf(Page.CLIMATE)
        private set

    private val backStack = mutableListOf<Page>()
    val canGoBack: Boolean
        get() = backStack.isNotEmpty()

    var vehicle by mutableStateOf(VehicleState())
        private set

    var vehicleSection by mutableStateOf("Status")
    var function by mutableStateOf(Function.ASSISTANT)
        private set

    var demo by mutableStateOf(true)
        private set

    var endpoint by mutableStateOf(prefs.getString("endpoint", "")!!)
    var connected by mutableStateOf(false)
        private set

    var connecting by mutableStateOf(false)
        private set

    private var operationBusy by mutableStateOf(false)
    private var stopping by mutableStateOf(false)
    val busy: Boolean
        get() = operationBusy || stopping

    var recording by mutableStateOf(false)
        private set

    var speaking by mutableStateOf(false)
        private set

    var notice by mutableStateOf("")
        private set

    var reply by mutableStateOf("")
        private set

    var question by mutableStateOf("")
    var messages = mutableStateListOf<ChatMessage>()
        private set

    var asr by mutableStateOf(false)
        private set

    var tts by mutableStateOf(false)
        private set

    var listeningSounds by mutableStateOf(prefs.getBoolean("listening-sounds", true))
    var spoken by mutableStateOf(prefs.getBoolean("spoken", true))
    var volume by mutableFloatStateOf(prefs.getFloat("volume", .65f))
    var cameraVisible by mutableStateOf(false)
        private set

    var parkingAvailable by mutableStateOf(false)
        private set

    var parkingAdapterName by mutableStateOf("")
        private set

    var adapterStatus by mutableStateOf("Adapter not confirmed")
        private set

    private fun readAdapterState(state: JSONObject) {
        val lora = state.optJSONObject("lora")
        adapterStatus =
            when {
                lora?.optBoolean("known") != true -> "Adapter not confirmed"
                !lora.optBoolean("enabled") -> "Base model · adapter off"
                else -> "Active: ${lora.optString("name", "unknown")}"
            }
    }

    var parkingSamples by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    var selectedSample by mutableStateOf<String?>(null)
        private set

    var samplePicker by mutableStateOf(false)
    var captured by mutableStateOf(false)
        private set

    var cameraImage by mutableStateOf<Bitmap?>(null)
        private set

    var cameraError by mutableStateOf("")
        private set

    var metrics by mutableStateOf("")
        private set

    private var lastInteraction = SystemClock.elapsedRealtime()
    private var cameraJob: Job? = null
    private var turnJob: Job? = null
    var voiceId by mutableStateOf(prefs.getString("voice-id", "cori") ?: "cori")
    var voiceStyle by mutableStateOf(prefs.getString("voice-style", "Natural") ?: "Natural")
    var voiceSpeed by mutableStateOf(prefs.getFloat("voice-speed", 1f))
    var voices by mutableStateOf(listOf("default" to "Default server voice"))
        private set

    var liveCaptions by mutableStateOf(prefs.getBoolean("live-captions", true))
    var largeCaptions by mutableStateOf(prefs.getBoolean("large-captions", false))
    var reduceMotion by mutableStateOf(prefs.getBoolean("reduce-motion", false))
    var keepCaptions by mutableStateOf(prefs.getBoolean("keep-captions", true))
    var showBubbles by mutableStateOf(prefs.getBoolean("show-bubbles", true))
    var idleMinutes by mutableStateOf(prefs.getInt("idle-minutes", 10))
    var voiceOverlay by mutableStateOf(false)
    var transcript by mutableStateOf("")
        private set

    var voicePhase by mutableStateOf("")
        private set

    var microphoneLevel by mutableStateOf(0f)
        private set

    var speakingText by mutableStateOf("")
        private set

    fun saveVoiceSettings() {
        prefs
            .edit()
            .putString("voice-id", voiceId)
            .putString("voice-style", voiceStyle)
            .putFloat("voice-speed", voiceSpeed)
            .putBoolean("live-captions", liveCaptions)
            .putBoolean("large-captions", largeCaptions)
            .putBoolean("reduce-motion", reduceMotion)
            .putBoolean("keep-captions", keepCaptions)
            .putBoolean("show-bubbles", showBubbles)
            .putInt("idle-minutes", idleMinutes)
            .apply()
    }

    fun clearConversation() {
        if (busy || recording || speaking) return
        viewModelScope.launch {
            try {
                if (connected && !demo) backend.json("/clear-history", "POST")
                messages.clear()
                reply = ""
                transcript = ""
                speakingText = ""
                voiceOverlay = false
                captured = false
                cameraImage = null
                touch()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e is CancellationException) throw e
                notice = "Could not clear server conversation: ${e.message}"
            }
        }
    }

    fun previewVoice() {
        if (!connected || !tts || busy || recording || speaking) return
        voiceOverlay = showBubbles
        voicePhase = "Preparing voice"
        speakingText = "Hello. I’m NeatRide, your companion for the road."
        reply = speakingText
        transcript = ""
        val pendingWake = pauseWake()
        speechJob = viewModelScope.launch {
            speaking = true
            pendingWake?.join()
            try {
                playReply(speakingText)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                notice = "Voice preview: ${e.message}"
            } finally {
                speaking = false
                voicePhase = "Ready"
            }
        }
    }

    private var speechJob: Job? = null
    private var captureJob: Job? = null
    private var connectionJob: Job? = null
    private var microphoneJob: Job? = null
    private var modeJob: Job? = null
    private var foreground = true
    var microphoneSensitivity by mutableStateOf(prefs.getString("mic-sensitivity", "Default")!!)
        private set

    var energyTesting by mutableStateOf(false)
        private set

    var energyReading by mutableStateOf<EnergyReading?>(null)
        private set

    var energySpeaker by mutableStateOf("")
    val energyResults = mutableStateListOf<String>()
    private var energyJob: Job? = null
    private val energyHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun sensitivityScale() =
        when (microphoneSensitivity) {
            "Sensitive" -> .6
            "Noisy room" -> 1.4
            else -> 1.0
        }

    fun configureMicrophoneSensitivity(value: String) {
        if (energyTesting || recording || wakeListening) return
        microphoneSensitivity = value
        prefs.edit().putString("mic-sensitivity", value).apply()
        audio.energyMonitor(sensitivityScale(), null)
    }

    init {
        audio.energyMonitor(sensitivityScale(), null)
    }

    fun testMicrophoneEnergy() {
        if (energyTesting) {
            energyJob?.cancel()
            audio.stopRecording()
            return
        }
        if (busy || recording || speaking) return
        energyTesting = true
        energyReading = null
        val label = energySpeaker.trim().ifBlank { "Speaker ${energyResults.size+1}" }
        val pending = pauseWake()
        energyJob = viewModelScope.launch {
            try {
                pending?.join()
                audio.energyMonitor(sensitivityScale()) { reading ->
                    energyHandler.post { if (energyTesting) energyReading = reading }
                }
                audio.listeningCues(false, volume)
                val clip = audio.record() // Diagnostic only: never sent to STT or the assistant.
                yield()
                val r = energyReading
                energyResults.add(
                    0,
                    "$label · $microphoneSensitivity · ${if(clip.isNotEmpty())"Speech detected" else "No speech detected"} · peak RMS ${r?.peak?.toInt() ?: 0} · threshold ${r?.threshold?.toInt() ?: 0}",
                )
                while (energyResults.size > 8) energyResults.removeAt(energyResults.lastIndex)
            } catch (e: Exception) {
                if (e !is CancellationException) showNotice(e.message ?: "Microphone test failed")
            } finally {
                audio.energyMonitor(sensitivityScale(), null)
                energyTesting = false
                wakeAfter = SystemClock.elapsedRealtime() + 900
            }
        }
    }

    var deviceAudio by mutableStateOf(false)
        private set

    private var deviceAudioPollFailures = 0
    private var deviceAudioAck = 0L
    private var deviceAudioGeneration = 0L
    private var deviceCaptureId = -1L
    private val speakerMutex = Mutex()

    private suspend fun playReply(text: String, onStart: () -> Unit = {}): Long {
        val start = SystemClock.elapsedRealtime()
        if (deviceAudio) {
            voicePhase = "Speaking"
            return speakerMutex.withLock {
                backend
                    .json(
                        "/api/device-audio/speech",
                        "POST",
                        JSONObject()
                            .put("input", text)
                            .put("voice", voiceId)
                            .put("speed", voiceSpeed.toDouble())
                            .put("style", voiceStyle),
                    )
                    .optDouble("synthesis_ms")
                    .toLong()
            }
        }
        val wav = backend.speech(text, voiceId, voiceSpeed, voiceStyle)
        val synthesis = SystemClock.elapsedRealtime() - start
        voicePhase = "Speaking"
        audio.play(wav, volume, onStart)
        return synthesis
    }

    private suspend fun pollDeviceAudio() {
        val generation = deviceAudioGeneration
        val state =
            backend.json(
                "/api/device-audio",
                "POST",
                JSONObject()
                    .put("enabled", handsFree && foreground)
                    .put("available", foreground && !busy && !speaking && !stopping && !mapBusy)
                    .put(
                        "responding",
                        foreground && voiceConversation && (busy || speaking) && !stopping,
                    )
                    .put("barge_in", m6BargeIn)
                    .put("ack", deviceAudioAck)
                    .put("sounds", listeningSounds)
                    .put("volume", volume.toDouble()),
            )
        if (generation != deviceAudioGeneration)
            return // Discard responses from before stop/new capture/reconnect.
        m6BargeAvailable = state.optBoolean("barge_available", false)
        state.optJSONObject("music")?.let { music.remoteState(it) }
        val event = state.optJSONObject("event")
        if (event != null && event.optLong("id") != deviceAudioAck) {
            deviceAudioAck = event.getLong("id")
            recording = false
            awaitingFollowUp = false
            when (event.optString("type")) {
                "barge_in" -> {
                    interruptForWake()
                    voiceOverlay = showBubbles
                    voicePhase = "Interrupting"
                    transcript = ""
                    reply = ""
                    speakingText = ""
                    val cancellation = interruptJob
                    viewModelScope.launch {
                        try {
                            cancellation?.await()
                            recording = false
                            microphone(followUp = true)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            runCatching { backend.json("/api/device-audio/stop", "POST") }
                            notice = "Interruption failed. Tap the microphone to retry."
                            voiceOverlay = false
                        }
                    }
                }
                "command" -> {
                    android.util.Log.i(
                        "NeatRideTiming",
                        "capture=${event.optJSONObject("capture_metrics")} stt_ms=${event.optLong("stt_ms")}",
                    )
                    voiceConversation = true
                    val text = event.optString("text")
                    if (text.isBlank()) microphone(followUp = true)
                    else send(text, event.optLong("stt_ms"))
                }
                else -> {
                    voiceConversation = false
                    voiceOverlay = false
                    voicePhase = "Ready"
                    if (event.optString("type") == "error") notice = event.optString("message")
                }
            }
        } else if (!busy && !speaking) {
            val phase = state.optString("phase")
            wakeListening = phase == "armed"
            if (phase == "listening" || phase == "transcribing") {
                val captureId = state.optLong("capture_id", -1)
                if (captureId != deviceCaptureId) {
                    deviceCaptureId = captureId
                    transcript = ""
                    reply = ""
                    speakingText = ""
                }
                recording = true
                voiceOverlay = showBubbles
                voicePhase = if (phase == "listening") "Listening" else "Transcribing"
            } else if (
                phase == "armed" || phase == "off" || phase == "error" || phase == "checking_wake"
            ) {
                recording = false
                voiceOverlay = showBubbles && voiceConversation
                if (awaitingFollowUp) voicePhase = "Your turn"
            }
            wakeDiagnostic = state.optString("error").ifBlank { "M6 microphone · Modalix Whisper" }
        }
    }

    var handsFree by mutableStateOf(prefs.getBoolean("hands-free", false))
        private set

    var localWake by mutableStateOf(prefs.getBoolean("local-wake", false))
        private set

    var m6BargeAvailable by mutableStateOf(false)
        private set

    var m6BargeIn by mutableStateOf(prefs.getBoolean("m6-barge-in", false))
        private set

    fun configureM6BargeIn(enabled: Boolean) {
        m6BargeIn = enabled
        prefs.edit().putBoolean("m6-barge-in", enabled).apply()
    }

    var bargeIn by mutableStateOf(prefs.getBoolean("wake-barge-in", false))
        private set

    private var wakeHandling = false
    private var interruptJob: Deferred<Unit>? = null

    fun configureBargeIn(enabled: Boolean) {
        configureHandsFree(false)
        bargeIn = enabled
        prefs.edit().putBoolean("wake-barge-in", enabled).apply()
        audio.configureVad(localWake, localWake && bargeIn)
    }

    init {
        audio.configureVad(localWake, localWake && bargeIn)
    }

    var wakeDiagnostic by mutableStateOf("")
        private set

    fun configureLocalWake(enabled: Boolean) {
        configureHandsFree(false)
        localWake = enabled
        audio.configureVad(localWake, localWake && bargeIn)
        prefs.edit().putBoolean("local-wake", enabled).apply()
        wakeDiagnostic = ""
    }

    var wakeListening by mutableStateOf(false)
        private set

    private var wakeJob: Job? = null
    private var wakeAfter = 0L

    fun configureHandsFree(enabled: Boolean) {
        handsFree = enabled
        prefs.edit().putBoolean("hands-free", enabled).apply()
        if (!enabled) pauseWake()
    }

    private fun pauseWake(): Job? {
        val pending = wakeJob
        if (pending?.isActive == true) {
            pending.cancel()
            audio.stopRecording()
            backend.cancelAsr()
        }
        wakeAfter = SystemClock.elapsedRealtime() + 900
        return pending
    }

    private fun wakeEligible() =
        !deviceAudio &&
            !energyTesting &&
            handsFree &&
            foreground &&
            connected &&
            asr &&
            !demo &&
            (wakeHandling ||
                (!recording &&
                    !stopping &&
                    microphoneJob?.isActive != true &&
                    ((localWake && bargeIn && (turnJob?.isActive == true || speaking)) ||
                        (!busy && !speaking && !voiceConversation && !awaitingFollowUp)))) &&
            SystemClock.elapsedRealtime() >= wakeAfter

    private fun interruptForWake() {
        val oldTurn = turnJob
        val oldSpeech = speechJob
        followUpJob?.cancel()
        voiceConversation = false
        awaitingFollowUp = false
        oldSpeech?.cancel()
        audio.stopPlayback()
        backend.cancelTurn()
        oldTurn?.cancel()
        interruptJob = viewModelScope.async {
            stopping = true
            try {
                oldTurn?.join()
                oldSpeech?.join()
                check(withTimeoutOrNull(5000) { backend.json("/api/stop", "POST") } != null) {
                    "Server interruption timed out; new command was not submitted"
                }
                if (deviceAudio)
                    check(
                        withTimeoutOrNull(4000) {
                            while (
                                backend.json("/api/state").optJSONObject("active_request") != null
                            ) delay(40)
                            true
                        } == true
                    ) {
                        "Server is still finishing the interrupted turn"
                    }
                speaking = false
                operationBusy = false
                voicePhase = "Listening"
            } finally {
                stopping = false
            }
        }
    }

    private fun listenForWake() {
        wakeJob = viewModelScope.launch {
            var activation: String? = null
            var sttMs = 0L
            try {
                wakeListening = true
                audio.listeningCues(false, volume)
                val wav =
                    if (localWake)
                        audio.recordForWake { computeMs ->
                            withContext(Dispatchers.Main) {
                                wakeHandling = true
                                voiceOverlay = showBubbles
                                voicePhase = "Listening"
                                transcript = ""
                                reply = ""
                                wakeDiagnostic =
                                    "Hey SiMa + Silero detected · ${computeMs} ms detection-frame processing"
                                if (bargeIn && (busy || speaking)) interruptForWake()
                            }
                        }
                    else audio.record()
                ensureActive()
                interruptJob?.await()
                interruptJob = null
                if (wav.isNotEmpty()) {
                    val start = SystemClock.elapsedRealtime()
                    val text = backend.transcribe(wav)
                    ensureActive()
                    sttMs = SystemClock.elapsedRealtime() - start
                    if (wakeEligible())
                        activation =
                            WakePhrase.command(text) ?: if (localWake) text.trim() else null
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                configureHandsFree(false)
                notice =
                    "Hands-free listening paused: ${e.message}. Reconnect or check microphone permission, then enable it again."
            } finally {
                wakeListening = false
                wakeHandling = false
                if (activation == null) voiceOverlay = false
            }
            wakeJob = null
            activation?.let { command ->
                voiceConversation = true
                if (command.isBlank()) microphone(followUp = true) else send(command, sttMs)
            }
        }
    }

    private var voiceConversation = false
    private var followUpJob: Job? = null
    var awaitingFollowUp by mutableStateOf(false)
        private set

    fun closeVoiceConversation() {
        stop()
        voiceOverlay = false
    }

    private fun finishVoiceResponse() {
        followUpJob?.cancel()
        if (!voiceConversation) return
        awaitingFollowUp = !deviceAudio
        if (deviceAudio) voicePhase = "Preparing microphone"
        followUpJob = viewModelScope.launch {
            // Route/search results may enqueue speech after the model turn finishes.
            // Wait for the whole response, rather than dropping the conversation.
            val ready =
                withTimeoutOrNull(30000) {
                    while (voiceConversation && foreground && connected && asr) {
                        while (
                            busy ||
                                speaking ||
                                mapBusy ||
                                turnJob?.isActive == true ||
                                speechJob?.isActive == true
                        ) delay(50)
                        delay(if (deviceAudio) 100 else 600)
                        if (
                            !busy &&
                                !speaking &&
                                !mapBusy &&
                                turnJob?.isActive != true &&
                                speechJob?.isActive != true
                        )
                            return@withTimeoutOrNull true
                    }
                    false
                } == true
            if (
                ready &&
                    voiceConversation &&
                    foreground &&
                    connected &&
                    asr &&
                    (!recording || deviceAudio)
            ) {
                microphone(followUp = true)
            } else {
                awaitingFollowUp = false
                voiceConversation = false
                voiceOverlay = false
            }
        }
    }

    init {
        resetStartingPosition()
        viewModelScope.launch {
            while (isActive) {
                delay(if (deviceAudio) 100 else 200)
                if (deviceAudio && connected && !demo) {
                    try {
                        pollDeviceAudio()
                        deviceAudioPollFailures = 0
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (e is CancellationException) throw e
                        deviceAudioPollFailures++
                        android.util.Log.w(
                            "NeatRideAudio",
                            "Audio heartbeat failed ($deviceAudioPollFailures)",
                            e,
                        )
                        if (deviceAudioPollFailures >= 3 || e is ExpiredSessionException) {
                            recording = false
                            wakeListening = false
                            voiceOverlay = false
                            voiceConversation = false
                            wakeDiagnostic = "M6 audio unavailable: ${e.message}"
                            delay(1000)
                        } else delay(100)
                    }
                } else if (wakeEligible()) {
                    if (wakeJob?.isActive != true) listenForWake()
                } else if (wakeJob?.isActive == true) pauseWake()
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(250)
                if (foreground && drive.running) advanceDrive(.25f)
            }
        }
        viewModelScope.launch {
            snapshotFlow { recording || speaking }.collect { music.suppress(it) }
        }
        viewModelScope.launch {
            streamUi.collect { update ->
                if (update != null && update.timing === activeTiming) {
                    if (update.timing.uiHandoff == 0L && update.text.isNotBlank())
                        update.timing.uiHandoff = System.nanoTime()
                    reply = update.text
                    val uiMs =
                        if (update.timing.firstDelta > 0 && update.timing.uiHandoff > 0)
                            (update.timing.uiHandoff - update.timing.firstDelta) / 1_000_000
                        else 0
                    metrics = update.stats + " · UI handoff $uiMs ms"
                }
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(10_000)
                if (
                    !busy &&
                        !recording &&
                        SystemClock.elapsedRealtime() - lastInteraction > idleMinutes * 60_000L
                ) {
                    messages.clear()
                    reply = ""
                    transcript = ""
                    speakingText = ""
                    voiceOverlay = false
                    cameraImage = null
                    captured = false
                    selectedSample = null
                    if (connected && !demo) runCatching { backend.json("/clear-history", "POST") }
                    lastInteraction = SystemClock.elapsedRealtime()
                    updateCamera()
                }
                if (
                    connected &&
                        !demo &&
                        !busy &&
                        !recording &&
                        !speaking &&
                        !connecting &&
                        foreground
                ) {
                    runCatching { backend.json("/api/state") }
                        .onSuccess { state ->
                            readAdapterState(state)
                            if (captured && state.isNull("selected_frame")) {
                                captured = false
                                selectedSample = null
                                cameraImage = null
                                startCamera()
                            }
                        }
                        .onFailure { error ->
                            if (error is ExpiredSessionException) {
                                stopCamera()
                                captured = false
                                cameraImage = null
                                connected = false
                                asr = false
                                tts = false
                                connect()
                            }
                        }
                }
            }
        }
    }

    init {
        if (!prefs.getBoolean("cori-default-v1", false)) {
            voiceId = "cori"
            prefs.edit().putString("voice-id", "cori").putBoolean("cori-default-v1", true).apply()
        }
    }

    fun touch() {
        lastInteraction = SystemClock.elapsedRealtime()
    }

    fun dismissNotice() {
        notice = ""
    }

    fun showNotice(text: String) {
        notice = text
    }

    fun navigate(next: Page) {
        touch()
        if (page == next) return
        backStack.add(page)
        page = next
        updateCamera()
    }

    fun back(): Boolean {
        if (backStack.isEmpty()) return false
        page = backStack.removeAt(backStack.lastIndex)
        updateCamera()
        return true
    }

    fun update(showRejection: Boolean = true, change: (VehicleState) -> VehicleState): String? {
        touch()
        val next = change(vehicle)
        val rejection =
            vehicle.rejectTransition(next, parked = !drive.running && drive.gear == Gear.P)
        if (rejection != null) {
            if (showRejection) showNotice(rejection)
            return rejection
        }
        vehicle = next
        enforceDrivingAccess()
        return null
    }

    fun temperature(driver: Boolean, delta: Int) = update { it.temperature(driver, delta) }

    fun saveAudio() {
        prefs
            .edit()
            .putBoolean("spoken", spoken)
            .putBoolean("listening-sounds", listeningSounds)
            .putFloat("volume", volume)
            .apply()
    }

    fun connect() {
        if (connecting || busy) return
        deviceAudioGeneration++
        deviceCaptureId = -1
        connectionJob = viewModelScope.launch {
            connecting = true
            notice = ""
            try {
                val state = backend.connect(endpoint)
                endpoint = backend.base
                prefs.edit().putString("endpoint", endpoint).apply()
                val capabilities = state.optJSONObject("capabilities")
                parkingAvailable = capabilities?.optBoolean("parking_adapter") == true
                parkingAdapterName = capabilities?.optString("parking_adapter_name").orEmpty()
                readAdapterState(state)
                parkingSamples = emptyList()
                selectedSample = null
                if (capabilities?.optBoolean("parking_samples") == true) {
                    val catalog = backend.json("/api/parking/samples").getJSONArray("samples")
                    parkingSamples =
                        (0 until catalog.length()).map {
                            catalog.getJSONObject(it).let { v ->
                                v.getString("id") to v.getString("label")
                            }
                        }
                }
                asr = capabilities?.optBoolean("asr_enabled") == true
                deviceAudio = capabilities?.optBoolean("device_audio") == true
                deviceAudioAck = 0
                music.configureRemote(capabilities?.optBoolean("device_music") == true) { command ->
                    viewModelScope.launch {
                        try {
                            music.remoteState(
                                backend.json("/api/device-audio/music", "POST", command)
                            )
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            music.remoteError("M6 music: ${e.message}")
                        }
                    }
                }
                if (deviceAudio) {
                    pauseWake()
                    audio.stopRecording()
                    audio.configureVad(false, false)
                }
                tts = capabilities?.optBoolean("tts_enabled") == true
                runCatching { backend.json("/v1/audio/voices").getJSONArray("voices") }
                    .onSuccess { list ->
                        voices =
                            (0 until list.length()).map {
                                list.getJSONObject(it).let { v ->
                                    v.getString("id") to v.getString("name")
                                }
                            }
                        if (voices.none { it.first == voiceId }) voiceId = "default"
                    }
                connected = true
                demo = false
                function = Function.ASSISTANT
                messages.clear()
                reply = "Connected to Modalix."
                captured = false
                cameraImage = null
                cameraVisible = false
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.e("NeatRideNetwork", "Server connection failed", e)
                connected = false
                asr = false
                tts = false
                notice = "Could not connect: ${e.message}"
            } finally {
                connecting = false
            }
        }
    }

    fun useDemo() {
        if (busy || recording || connecting) return
        voiceConversation = false
        awaitingFollowUp = false
        followUpJob?.cancel()
        connectionJob?.cancel()
        stopCamera()
        speechJob?.cancel()
        audio.close()
        demo = true
        connected = false
        asr = false
        tts = false
        activeTiming = null
        function = Function.ASSISTANT
        captured = false
        cameraImage = null
        cameraVisible = false
        reply = ""
        messages.clear()
        notice = "Demo mode — vehicle controls are simulated."
    }

    fun chooseFunction(next: Function) {
        if (busy || recording) return
        touch()
        if (!demo && !connected) {
            notice = "Connect to Modalix in Settings first."
            return
        }
        if (next == Function.PARKING && !demo && !parkingAvailable) {
            notice =
                "Parking Assist needs a compatible model and parking adapter. This server does not advertise it yet."
            return
        }
        modeJob = viewModelScope.launch {
            operationBusy = true
            try {
                if (!demo) {
                    adapterStatus = "Checking adapter…"
                    readAdapterState(
                        backend.json("/api/mode", "POST", JSONObject().put("mode", next.wire))
                    )
                }
                if (function != next) {
                    cameraImage = null
                    captured = false
                    selectedSample = null
                }
                function = next
                cameraVisible = next != Function.ASSISTANT
                if (page != Page.DRIVE) navigate(Page.DRIVE)
                reply =
                    if (next == Function.PARKING && demo)
                        "Parking Assist preview. No parking model is connected."
                    else "${next.label} is ready."
                updateCamera()
            } catch (e: Exception) {
                notice = e.message ?: "Could not change function"
            } finally {
                operationBusy = false
                // Voice mode changes do not create a model turn. Complete their
                // conversation lifecycle too, otherwise wakeEligible stays false.
                finishVoiceResponse()
            }
        }
    }

    suspend fun sampleImage(id: String) = backend.image("/api/parking/samples/$id/image")

    fun selectSample(id: String, adapter: Boolean = parkingAvailable) {
        if (busy || recording) return
        touch()
        modeJob = viewModelScope.launch {
            operationBusy = true
            try {
                adapterStatus = "Checking adapter…"
                val selected =
                    backend.json(
                        "/api/parking/sample",
                        "POST",
                        JSONObject().put("id", id).put("adapter", adapter),
                    )
                readAdapterState(selected.getJSONObject("state"))
                stopCamera()
                captured = true
                selectedSample = id
                cameraVisible = true
                cameraError = ""
                function = if (adapter) Function.PARKING else Function.LOOK
                cameraImage = backend.image("/api/camera/frame")
                samplePicker = false
                messages.clear()
                reply = ""
                metrics = ""
                question =
                    "Summarize parking-space occupancy. Report occupied and empty spaces briefly."
                if (page != Page.DRIVE) navigate(Page.DRIVE)
            } catch (e: Exception) {
                notice = e.message ?: "Could not load sample"
            } finally {
                operationBusy = false
            }
        }
    }

    fun closeCamera() {
        cameraVisible = false
        stopCamera()
    }

    fun showCamera() {
        cameraVisible = true
        updateCamera()
    }

    fun retake() {
        if (busy || captureJob?.isActive == true) return
        touch()
        captureJob = viewModelScope.launch {
            try {
                if (!demo) backend.json("/api/camera/frame", "DELETE")
                captured = false
                selectedSample = null
                cameraImage = null
                startCamera()
            } catch (e: Exception) {
                notice = e.message ?: "Could not clear capture"
            }
        }
    }

    fun capture(fresh: Boolean = false) {
        if (busy || (captured && !fresh) || captureJob?.isActive == true) return
        touch()
        if (demo) {
            notice = "Connect to Modalix for a real camera capture."
            return
        }
        captureJob = viewModelScope.launch {
            operationBusy = true
            try {
                if (function == Function.ASSISTANT) {
                    backend.json("/api/mode", "POST", JSONObject().put("mode", "vision"))
                    function = Function.LOOK
                }
                cameraVisible = true
                if (page != Page.DRIVE) navigate(Page.DRIVE)
                backend.json("/api/camera/snapshot", "POST")
                selectedSample = null
                stopCamera()
                cameraImage = backend.image("/api/camera/frame")
                captured = true
                cameraError = ""
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                cameraError = e.message ?: "Capture failed"
            } finally {
                operationBusy = false
                finishVoiceResponse()
            }
        }
    }

    private fun stopCamera() {
        backend.cancelCamera()
        cameraJob?.cancel()
        cameraJob = null
    }

    private fun updateCamera() {
        if (foreground && page == Page.DRIVE && cameraVisible && !captured) startCamera()
        else stopCamera()
    }

    private fun startCamera() {
        if (
            demo ||
                !connected ||
                captured ||
                !cameraVisible ||
                !foreground ||
                page != Page.DRIVE ||
                cameraJob?.isActive == true
        )
            return
        cameraJob = viewModelScope.launch {
            cameraError = ""
            try {
                backend.camera { bitmap -> withContext(Dispatchers.Main) { cameraImage = bitmap } }
            } catch (e: Exception) {
                if (e !is CancellationException) cameraError = e.message ?: "Camera unavailable"
            }
        }
    }

    fun foreground(active: Boolean) {
        foreground = active
        if (!active) {
            pauseWake()
            energyJob?.cancel()
            audio.stopRecording()
        }
        if (!active) {
            mapJob?.cancel()
            mapBusy = false
            music.pause()
            drive = drive.copy(running = false)
        }
        if (!active && (recording || busy || speaking || awaitingFollowUp)) stop()
        updateCamera()
    }

    fun send(text: String = question, sttMs: Long? = null) {
        pauseWake()
        val value = text.trim()
        if (value.isEmpty() || busy || recording) return
        localFunction(value)?.let {
            chooseFunction(it)
            question = ""
            return
        }
        if (
            value.lowercase().trimEnd('.', '!') in
                setOf("take a picture", "capture", "take a new picture", "capture again")
        ) {
            capture(fresh = true)
            question = ""
            return
        }
        if (demo) {
            messages.add(ChatMessage(true, value))
            reply = "Connect to Modalix in Settings so Gemma4 can interpret your request."
            messages.add(ChatMessage(false, reply))
            question = ""
            return
        }
        if (!connected) {
            notice = "Connect to Modalix in Settings first."
            return
        }
        followUpJob?.cancel()
        awaitingFollowUp = false
        val snapshot = carSnapshot()
        val timing = RequestTiming()
        activeTiming = timing
        touch()
        question = ""
        reply = ""
        metrics = ""
        operationBusy = true
        transcript = value
        voiceOverlay = showBubbles
        voicePhase = "Thinking"
        messages.add(ChatMessage(true, value))
        turnJob = viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            val raw = StringBuilder()
            var answer = ""
            var stats = ""
            var firstText: Long = 0
            var playbackStarted = false
            var synthesisMs = 0L
            var synthesisCalls = 0
            var actionMs: Long? = null
            var repairMs: Long? = null
            var llmTtftMs: Long? = null
            var formatValid = true
            val expectedActionFeedback =
                if (function == Function.ASSISTANT) VehicleVoice.missingActionFeedback(value)
                else null
            var answerIndex = -1
            fun stages(): String =
                "STT ${sttMs?.let { "$it ms" } ?: "N/A (typed)"} · LLM TTFT ${llmTtftMs?.let { "$it ms" } ?: "—"} · Action ${actionMs?.let { "$it ms" } ?: "N/A"} · TTS ${if(synthesisCalls > 0) "$synthesisMs ms" else "N/A"}" +
                    (repairMs?.let { " · Repair $it ms" } ?: "")
            val spokenSentences = kotlinx.coroutines.channels.Channel<String>(8)
            val turnSpeechJob =
                launch(Dispatchers.IO) {
                    if (deviceAudio) {
                        try {
                            // Prepare one sentence ahead while the M6 plays the current one.
                            // Audio remains on Modalix; only small tickets cross the network.
                            spokenSentences
                                .receiveAsFlow()
                                .filter { spoken && tts }
                                .map { sentence ->
                                    if (!speaking) voicePhase = "Preparing speech"
                                    speaking = true
                                    val ticket =
                                        backend.json(
                                            "/api/device-audio/speech/prepare",
                                            "POST",
                                            JSONObject()
                                                .put("input", sentence)
                                                .put("voice", voiceId)
                                                .put("speed", voiceSpeed.toDouble())
                                                .put("style", voiceStyle),
                                        )
                                    synthesisMs += ticket.optDouble("synthesis_ms").toLong()
                                    synthesisCalls++
                                    sentence to ticket
                                }
                                .buffer(1)
                                .collect { (sentence, ticket) ->
                                    speakingText = sentence
                                    voicePhase = "Speaking"
                                    val playRequestMs = timing.elapsed(System.nanoTime())
                                    val playReport = speakerMutex.withLock {
                                        backend.json(
                                            "/api/device-audio/speech/play",
                                            "POST",
                                            JSONObject().put("token", ticket.getString("token")),
                                        )
                                    }
                                    android.util.Log.i(
                                        "NeatRideTiming",
                                        "tts_play_request_from_turn_ms=$playRequestMs playback=$playReport",
                                    )
                                }
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (e is CancellationException) throw e
                            notice = "Speech: ${e.message}"
                        } finally {
                            speaking = false
                            voicePhase = if (busy) "Thinking" else "Ready"
                        }
                        return@launch
                    }
                    for (sentence in spokenSentences) {
                        if (!spoken || !tts) continue
                        try {
                            speakingText = sentence
                            voicePhase = "Preparing speech"
                            speaking = true
                            synthesisMs +=
                                playReply(sentence) {
                                    if (!playbackStarted) {
                                        playbackStarted = true
                                        metrics +=
                                            " · Playback start ${timing.elapsed(System.nanoTime())} ms"
                                    }
                                }
                            synthesisCalls++
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            notice = "Speech: ${e.message}"
                        } finally {
                            speaking = false
                            voicePhase = if (busy) "Thinking" else "Ready"
                        }
                    }
                }
            speechJob = turnSpeechJob
            // A failed consumer must unblock producers rather than leave send suspended.
            turnSpeechJob.invokeOnCompletion { spokenSentences.cancel() }
            var completed = false
            var spokenUntil = 0
            try {
                backend.turn(value, timing, snapshot) { event ->
                    when (event.optString("type")) {
                        "response_delta" -> {
                            raw.append(event.optString("text"))
                            val deltaMetrics = event.optJSONObject("metrics")
                            if (
                                deltaMetrics?.has("assistant_format_valid") == true &&
                                    !deltaMetrics.optBoolean("assistant_format_valid")
                            )
                                formatValid = false
                            if (!formatValid || expectedActionFeedback != null)
                                return@turn // Keep a recoverable protocol error out of TTS.
                            val current = renderReply(raw.toString(), false)
                            if (current.isNotBlank()) answer = current
                            if (firstText == 0L && answer.isNotBlank()) {
                                firstText = System.nanoTime()
                                stats = stages()
                            }
                            streamUi.value = StreamUi(answer, stats, timing)
                            // Only plain spoken content; never speak raw JSON or a command.
                            val sentenceEnd = answer.indexOfLast { it in ".!?" }
                            if (
                                sentenceEnd >= spokenUntil && current.isNotBlank() && spoken && tts
                            ) {
                                val sentence = answer.substring(spokenUntil, sentenceEnd + 1)
                                spokenUntil = sentenceEnd + 1
                                for (chunk in speechChunks(sentence)) spokenSentences.send(
                                    chunk.take(2000)
                                )
                            }
                        }
                        "mode_changed" -> {
                            val mode = event.optJSONObject("state")?.optString("mode")
                            viewModelScope.launch {
                                if (mode == "vision") {
                                    function = Function.LOOK
                                    cameraVisible = true
                                } else if (mode == "learning") {
                                    function = Function.PARKING
                                    cameraVisible = true
                                } else if (mode == "assistant") {
                                    selectedSample = null
                                    function = Function.ASSISTANT
                                    closeCamera()
                                    captured = false
                                    cameraImage = null
                                }
                            }
                        }
                        "frame_selected" -> {
                            // Image transfer/decoding must never delay reading the model's text
                            // stream.
                            viewModelScope.launch {
                                stopCamera()
                                captured = true
                                cameraVisible = true
                                runCatching { backend.image("/api/camera/frame") }
                                    .onSuccess { cameraImage = it }
                                    .onFailure { cameraError = it.message ?: "Capture unavailable" }
                            }
                        }
                        "metrics_update" -> {
                            val measured =
                                event.optJSONObject("metrics")?.optDouble("ttft", Double.NaN)
                            if (measured != null && measured.isFinite() && measured >= 0)
                                llmTtftMs = (measured * 1000).toLong()
                        }
                        "turn_completed" -> {
                            val completedMetrics = event.optJSONObject("metrics")
                            if (completedMetrics?.has("assistant_format_valid") == true)
                                formatValid = completedMetrics.optBoolean("assistant_format_valid")
                            val measured =
                                event.optJSONObject("metrics")?.optDouble("ttft", Double.NaN)
                            if (measured != null && measured.isFinite() && measured >= 0)
                                llmTtftMs = (measured * 1000).toLong()
                            answer = if (formatValid) renderReply(raw.toString(), true) else ""
                            stats = stages()
                            streamUi.value = StreamUi(answer, stats, timing)
                        }
                        "turn_failed" -> throw IllegalStateException(event.optString("error"))
                        "turn_cancelled" -> throw CancellationException("Turn stopped")
                    }
                }
                val command = runCatching {
                    JSONObject(raw.toString()).optString("command").takeIf { it.isNotBlank() }
                }
                    .getOrNull()
                if (
                    (command != null || !formatValid || expectedActionFeedback != null) &&
                        function == Function.ASSISTANT
                ) {
                    val actionStart = SystemClock.elapsedRealtime()
                    fun contradiction(candidate: String): String? =
                        VehicleVoice.commandContradiction(value, candidate, vehicle)
                            ?: if (
                                candidate.startsWith("play music ", true) &&
                                    music.titles.none {
                                        it.equals(candidate.substring(11).trim(), true)
                                    }
                            )
                                "The music title is not in media.catalog; select an exact catalog title or ask for clarification."
                            else null
                    val validationError =
                        if (!formatValid)
                            "The response was not a complete valid command/reply JSON object."
                        else if (command == null) expectedActionFeedback else contradiction(command)
                    var result =
                        if (validationError != null) null
                        else executeModelCommand(command!!, snapshot, ::stages)
                    actionMs = SystemClock.elapsedRealtime() - actionStart
                    // Only an unsupported command gets one model repair. No user-intent shortcut.
                    if (result == null) {
                        val repairStart = SystemClock.elapsedRealtime()
                        val repaired = StringBuilder()
                        backend.turn(
                            value,
                            carState = carSnapshot(),
                            commandFeedback =
                                if (validationError == null) command
                                else
                                    "${command ?: if(formatValid)"reply without an action" else "malformed response"}. Validation: $validationError",
                        ) { event ->
                            when (event.optString("type")) {
                                "response_delta" -> repaired.append(event.optString("text"))
                                "turn_failed" ->
                                    throw IllegalStateException(event.optString("error"))
                                "turn_cancelled" -> throw CancellationException("Turn stopped")
                            }
                        }
                        repairMs = SystemClock.elapsedRealtime() - repairStart
                        val body = runCatching { JSONObject(repaired.toString()) }.getOrNull()
                        val replacement = body?.optString("command").orEmpty()
                        if (replacement.isNotBlank()) {
                            val retryActionStart = SystemClock.elapsedRealtime()
                            result =
                                if (contradiction(replacement) != null)
                                    "The model's command still doesn't match your request. No controls were changed. Please rephrase."
                                else executeModelCommand(replacement, snapshot, ::stages)
                            actionMs =
                                (actionMs ?: 0) + (SystemClock.elapsedRealtime() - retryActionStart)
                        } else result = body?.optString("reply")?.takeIf { it.isNotBlank() }
                    }
                    answer =
                        result
                            ?: "I couldn't interpret that command reliably. No controls were changed. Please rephrase."
                    reply = answer
                    spokenUntil = 0
                }
                if (answer.length > spokenUntil && spoken && tts)
                    for (chunk in speechChunks(answer.substring(spokenUntil))) spokenSentences.send(
                        chunk.take(2000)
                    )
                stats = stages()
                streamUi.value = StreamUi(answer, stats, timing)
                answerIndex = messages.size
                messages.add(ChatMessage(false, answer.ifBlank { "No response received." }, stats))
                completed = true
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e !is CancellationException) notice = e.message ?: "Request failed"
            } finally {
                spokenSentences.close()
                // Keep turn ownership until queued TTS playback has actually finished.
                if (completed) {
                    turnSpeechJob.join()
                    if (speechJob !== turnSpeechJob) speechJob?.join()
                    stats = stages()
                    streamUi.value = StreamUi(answer, stats, timing)
                    metrics = stats
                    android.util.Log.i(
                        "NeatRideTiming",
                        "$stats total_with_playback_ms=${timing.elapsed(System.nanoTime())} dispatch_ms=${timing.elapsed(timing.dispatched)} sent_ms=${timing.elapsed(timing.sent)} headers_ms=${timing.elapsed(timing.headers)} first_delta_ms=${timing.elapsed(timing.firstDelta)} ui_ms=${timing.elapsed(timing.uiHandoff)}",
                    )
                    if (answerIndex in messages.indices)
                        messages[answerIndex] = ChatMessage(false, answer, stats)
                }
                operationBusy = false
                touch()
                updateCamera()
                if (completed && !turnSpeechJob.isCancelled) finishVoiceResponse()
                else {
                    voiceConversation = false
                    awaitingFollowUp = false
                    voiceOverlay = false
                }
            }
        }
    }

    fun stop() {
        deviceAudioGeneration++
        if (deviceAudio && connected)
            viewModelScope.launch { runCatching { backend.json("/api/device-audio/stop", "POST") } }
        interruptJob?.cancel()
        interruptJob = null
        pauseWake()
        voiceConversation = false
        awaitingFollowUp = false
        followUpJob?.cancel()
        if (placePickerOpen) {
            mapJob?.cancel()
            mapBusy = false
        }
        voiceOverlay = false
        microphoneJob?.cancel()
        modeJob?.cancel()
        captureJob?.cancel()
        audio.stopRecording()
        speechJob?.cancel()
        audio.stopPlayback()
        backend.cancelAsr()
        backend.cancelTurn()
        turnJob?.cancel()
        recording = false
        speaking = false
        operationBusy = false
        voicePhase = "Stopped"
        if (connected && !demo) {
            stopping = true
            viewModelScope.launch {
                try {
                    withTimeout(5000) { backend.json("/api/stop", "POST") }
                } catch (e: Exception) {
                    if (e !is CancellationException)
                        notice = "Stop acknowledgement unavailable; server may still be busy."
                } finally {
                    stopping = false
                }
            }
        }
    }

    fun microphone(followUp: Boolean = false) {
        if (deviceAudio && connected && !demo) {
            if (busy || speaking || (recording && !followUp)) {
                stop()
                return
            }
            val generation = ++deviceAudioGeneration
            voiceConversation = true
            awaitingFollowUp = false
            voiceOverlay = showBubbles
            voicePhase = "Preparing microphone"
            transcript = ""
            if (!followUp) reply = ""
            viewModelScope.launch {
                try {
                    backend.json(
                        "/api/device-audio/listen",
                        "POST",
                        JSONObject()
                            .put(
                                "no_speech_ms",
                                if (
                                    followUp &&
                                        (pendingNavigation != null ||
                                            placePickerOpen ||
                                            messages.lastOrNull { !it.user }?.text?.contains('?') ==
                                                true)
                                )
                                    6000
                                else 3000,
                            ),
                    )
                    if (generation == deviceAudioGeneration) {
                        recording = !followUp
                        awaitingFollowUp = followUp
                        voicePhase = if (followUp) "Your turn" else "Listening"
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    recording = false
                    voiceConversation = false
                    awaitingFollowUp = false
                    voiceOverlay = false
                    notice = "M6: ${e.message}"
                }
            }
            return
        }
        if (recording) {
            audio.stopRecording()
            return
        }
        if (busy || speaking) {
            stop()
            return
        }
        if (demo || !connected || !asr) {
            notice = "Whisper is not enabled on the connected Modalix server. Use text for now."
            return
        }
        if (!followUp) followUpJob?.cancel()
        val pendingWake = pauseWake()
        voiceConversation = true
        awaitingFollowUp = followUp
        microphoneJob = viewModelScope.launch {
            var handedOff = false
            recording = true
            touch()
            if (!followUp) metrics = ""
            transcript = ""
            if (!followUp) reply = ""
            speakingText = ""
            voicePhase = "Listening"
            voiceOverlay = showBubbles
            var previewJob: Job? = null
            val captureScope = this
            try {
                pendingWake?.join()
                ensureActive()
                audio.listeningCues(listeningSounds, volume)
                val wav = audio.recordWithUpdates { preview, level ->
                    microphoneLevel = level
                    if (liveCaptions && preview != null && previewJob?.isActive != true) {
                        previewJob = captureScope.launch {
                            try {
                                val partial = backend.transcribe(preview)
                                if (recording) transcript = partial
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                            }
                        }
                    }
                }
                ensureActive()
                if (wav.isEmpty()) {
                    voiceConversation = false
                    awaitingFollowUp = false
                    voiceOverlay = false
                    if (!followUp) notice = "No speech detected. Tap the microphone to try again."
                    return@launch
                }
                awaitingFollowUp = false
                voicePhase = "Transcribing"
                microphoneLevel = 0f
                recording = false
                operationBusy = true
                previewJob?.join()
                val sttStart = SystemClock.elapsedRealtime()
                val text = backend.transcribe(wav)
                ensureActive()
                transcript = text
                val finalSttMs = SystemClock.elapsedRealtime() - sttStart
                android.util.Log.i(
                    "NeatRideAudio",
                    "Final transcription: characters=${text.trim().length}, foreground=$foreground",
                )
                if (text.isBlank()) {
                    voiceConversation = false
                    voiceOverlay = false
                    if (!followUp) notice = "No words recognized. Please try again."
                    return@launch
                }
                if (foreground) {
                    operationBusy = false
                    send(text, sttMs = finalSttMs)
                    handedOff = true
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is ExpiredSessionException) {
                    connected = false
                    asr = false
                    tts = false
                    notice = "Server restarted. Reconnect in Settings, then repeat your command."
                } else notice = e.message ?: "Could not record speech"
            } finally {
                previewJob?.cancel()
                recording = false
                microphoneLevel = 0f
                if (!handedOff) {
                    operationBusy = false
                    voicePhase = "Ready"
                    voiceConversation = false
                    awaitingFollowUp = false
                    voiceOverlay = false
                }
            }
        }
    }

    private fun executeModelCommand(
        command: String,
        snapshot: JSONObject?,
        timings: () -> String,
    ): String? {
        modelActionTimings = timings
        return try {
            executeCarCommand(command, snapshot)
        } finally {
            modelActionTimings = null
        }
    }

    /** Allowlisted commands control only this simulated vehicle, never real hardware. */
    internal fun executeCarCommand(command: String, expectedState: JSONObject? = null): String? {
        if (
            command.trim().startsWith("select place ", ignoreCase = true) &&
                expectedState != null &&
                expectedState
                    .getJSONObject("navigation")
                    .optJSONArray("place_results")
                    .toString() !=
                    carSnapshot()
                        .getJSONObject("navigation")
                        .optJSONArray("place_results")
                        .toString()
        )
            return "The search results changed. Please choose from the current list."
        val result = applyCarCommand(command)
        lastVehicleAction =
            JSONObject()
                .put("command", command.take(200))
                .put("result", result ?: "Unsupported command; no controls changed.")
        return result
    }

    private fun applyCarCommand(command: String): String? {
        VehicleVoice.apply(command, vehicle)?.let { action ->
            return update(showRejection = false) { action.state } ?: action.reply
        }
        val c = command.trim().lowercase().trimEnd('.', '!')
        if (
            c.length > 200 ||
                c.contains(";") ||
                c.contains(" and ") ||
                c.startsWith("don't ") ||
                c.startsWith("do not ")
        )
            return null
        val screen =
            mapOf(
                "home" to Page.HOME,
                "drive" to Page.DRIVE,
                "map" to Page.DRIVE,
                "navigation" to Page.DRIVE,
                "vehicle" to Page.VEHICLE,
                "vehicle status" to Page.VEHICLE,
                "vehicle access" to Page.VEHICLE,
                "vehicle energy" to Page.VEHICLE,
                "status" to Page.VEHICLE,
                "access" to Page.VEHICLE,
                "energy" to Page.VEHICLE,
                "lights" to Page.VEHICLE,
                "lights & visibility" to Page.VEHICLE,
                "climate" to Page.CLIMATE,
                "music" to Page.MUSIC,
                "settings" to Page.SETTINGS,
            )
        Regex("^open (.+) (?:screen|menu|page)$").matchEntire(c)?.let {
            val name = it.groupValues[1]
            val destination = screen[name] ?: return@let
            when (name) {
                "lights",
                "lights & visibility" -> vehicleSection = "Lights & visibility"
                "vehicle",
                "access",
                "vehicle access" -> vehicleSection = "Access"
                "status",
                "vehicle status" -> vehicleSection = "Status"
                "energy",
                "vehicle energy" -> vehicleSection = "Energy"
            }
            // Page navigation never starts, cancels, or rebuilds a road trip.
            navigate(destination)
            return "Opening the $name screen."
        }
        if (c == "confirm navigation change") return resolveNavigation("confirm")
        if (c == "reject navigation change") return resolveNavigation("reject")
        if (c == "add pending destination as stop") return resolveNavigation("stop")
        if (c.startsWith("play music ")) {
            val title = c.removePrefix("play music ")
            val index = music.titles.indexOfFirst { it.equals(title, ignoreCase = true) }
            if (index < 0)
                return "That track is not in the music library. Please choose an available track."
            music.select(index)
            navigate(Page.MUSIC)
            return "Starting ${music.titles[index]}."
        }
        Regex("^select place ([0-9]{1,2})$").matchEntire(c)?.let {
            val number = it.groupValues[1].toInt()
            if (!placePickerOpen || mapBusy)
                return "Open a completed place search before selecting an option."
            val selected =
                displayedPlaces.getOrNull(number - 1)
                    ?: return "That option isn't in the list. Please choose one of the displayed places."
            routeTo(selected)
            return if (pendingNavigation != null) navigationQuestion
            else "Finding a route to ${selected.name}."
        }
        if (c == "continue trip") {
            // Gemma can express "keep my current trip" using this existing action.
            if (pendingNavigation != null) return resolveNavigation("reject")
            vehicle.drivingBlockReason?.let {
                return it
            }
            if (mapBusy) return "Please wait for the current route request to finish."
            if (remainingStops.isNotEmpty()) {
                val next = remainingStops.first()
                continueTrip()
                return "Finding the onward route to ${next.name}."
            }
            if (roadRoute != null && !drive.arrived) {
                updateDrive { it.copy(gear = Gear.D, running = true) }
                return "Continuing to ${drive.destination.name}."
            }
            return "There isn't an active trip or another destination queued."
        }
        if (c.startsWith("stop at ")) {
            findTripStop(command.trim().substring(8))
            return "Finding a stop along your trip."
        }
        if (c.startsWith("find places ")) {
            val query = command.trim().substring(12)
            addingTripStop = roadRoute != null
            val category = PlaceIntent.category(query)
            if (category != null) discoverPlaces(category) else searchPlaces(query)
            return "Finding matching places."
        }
        if (c == "find a cafe nearby") {
            addingTripStop = roadRoute != null
            discoverPlaces("cafe")
            return "Finding nearby cafes."
        }
        val destination =
            Regex(
                    "^(?:navigate(?: me)? to|start navigation to|plan (?:a )?trip to|route to|take me to|drive to) (.+)$"
                )
                .matchEntire(c)
                ?.groupValues
                ?.get(1)
        if (destination != null) {
            navigateByVoice(destination)
            return if (pendingNavigation != null) navigationQuestion
            else "Finding a road route to $destination."
        }
        if (c in setOf("stop navigation", "turn off navigation", "cancel navigation")) {
            // A repeated model-selected cancellation confirms the displayed question.
            if (pendingNavigation?.kind == "cancel") return resolveNavigation("confirm")
            return requestCancelNavigation()
        }
        if (c in setOf("play music", "resume music")) {
            if (!music.playing) music.toggle()
            navigate(Page.MUSIC)
            return "Starting music."
        }
        if (c in setOf("pause music", "stop music")) {
            music.pause()
            return "Music paused."
        }
        if (c in setOf("next track", "next song")) {
            music.skip(1)
            return "Next track."
        }
        if (c in setOf("previous track", "previous song")) {
            music.skip(-1)
            return "Previous track."
        }
        Regex(
                "^(?:set (?:the )?)?(driver|passenger|cabin) temperature to ([0-9]{1,3})(?: degrees)?(?: (fahrenheit|celsius))?$"
            )
            .matchEntire(c)
            ?.let {
                val raw = it.groupValues[2].toInt()
                val n = if (it.groupValues[3] == "celsius") (raw * 9f / 5 + 32).toInt() else raw
                if (n !in 60..86)
                    return "Choose a temperature between 60 and 86 degrees Fahrenheit."
                val zone = it.groupValues[1]
                update { v ->
                    if (zone == "cabin" || v.sync) v.copy(driverTemp = n, passengerTemp = n)
                    else if (zone == "driver") v.copy(driverTemp = n) else v.copy(passengerTemp = n)
                }
                navigate(Page.CLIMATE)
                return "$zone temperature set to $n degrees Fahrenheit in the simulation."
            }
        Regex("^(?:set (?:the )?)?fan(?: speed)? to ([0-7])$").matchEntire(c)?.let {
            val n = it.groupValues[1].toInt()
            update { v -> v.copy(fan = n, auto = false) }
            navigate(Page.CLIMATE)
            return "Fan speed set to $n."
        }
        when (c) {
            "increase fan speed",
            "turn up the fan",
            "turn up fan" -> {
                update { it.copy(fan = (it.fan + 1).coerceAtMost(7), auto = false) }
                navigate(Page.CLIMATE)
                return "Fan speed ${vehicle.fan} of 7."
            }
            "decrease fan speed",
            "turn down the fan",
            "turn down fan" -> {
                update { it.copy(fan = (it.fan - 1).coerceAtLeast(0), auto = false) }
                navigate(Page.CLIMATE)
                return "Fan speed ${vehicle.fan} of 7."
            }
            "open all windows",
            "open the windows" -> {
                update { it.copy(windows = 100, windowOpenings = listOf(100, 100, 100, 100)) }
                vehicleSection = "Access"
                navigate(Page.VEHICLE)
                return "All simulated windows opened."
            }
            "close all windows",
            "close the windows" -> {
                update { it.copy(windows = 0, windowOpenings = listOf(0, 0, 0, 0)) }
                vehicleSection = "Access"
                navigate(Page.VEHICLE)
                return "All simulated windows closed."
            }
            "lock doors",
            "lock the doors" -> {
                update { it.copy(locked = true) }
                return "Simulated doors locked."
            }
            "unlock doors",
            "unlock the doors" -> {
                update { it.copy(locked = false) }
                return "Simulated doors unlocked."
            }
            "open the trunk",
            "open rear trunk" -> {
                update { it.copy(rearTrunk = true) }
                vehicleSection = "Access"
                navigate(Page.VEHICLE)
                return "Simulated trunk opened."
            }
            "close the trunk",
            "close rear trunk" -> {
                update { it.copy(rearTrunk = false) }
                return "Simulated trunk closed."
            }
            "turn on headlights" -> {
                update { it.copy(headlights = "On") }
                return "Simulated headlights on."
            }
            "turn off headlights" -> {
                update { it.copy(headlights = "Off") }
                return "Simulated headlights off."
            }
        }
        return null
    }

    override fun onCleared() {
        energyJob?.cancel()
        wakeJob?.cancel()
        mapJob?.cancel()
        maps.close()
        music.release()
        audio.release()
        backend.cancelCamera()
        backend.cancelTurn()
        backend.cancelAsr()
    }
}

/** Commands remain visibly pending; this prototype does not dispatch vehicle actions. */
fun renderReply(raw: String, completed: Boolean): String {
    if (!raw.trimStart().startsWith('{')) return raw
    return runCatching {
        val obj = JSONObject(raw)
        obj.optString("reply").takeIf { it.isNotBlank() }
            ?: obj.optString("command")
                .takeIf { it.isNotBlank() }
                ?.let { if (completed) "Checking car command…" else "" }
                .orEmpty()
    }
        .getOrElse {
            if (completed) "The model returned an unreadable response. Please try again."
            else partialReply(raw)
        }
}

private fun partialReply(raw: String): String {
    val start = Regex("\\\"reply\\\"\\s*:\\s*\\\"").find(raw)?.range?.last?.plus(1) ?: return ""
    val out = StringBuilder()
    var i = start
    while (i < raw.length) {
        val c = raw[i++]
        if (c == '"') break
        if (c != '\\') {
            out.append(c)
            continue
        }
        if (i >= raw.length) break
        when (val escape = raw[i++]) {
            'n' -> out.append('\n')
            't' -> out.append('\t')
            'r' -> out.append('\r')
            '"',
            '\\',
            '/' -> out.append(escape)
            'u' -> {
                if (i + 4 > raw.length) break
                raw.substring(i, i + 4).toIntOrNull(16)?.let { out.append(it.toChar()) }
                i += 4
            }
            else -> return ""
        }
    }
    return out.toString()
}
