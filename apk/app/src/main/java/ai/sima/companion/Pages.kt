package ai.sima.companion

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

@Composable
fun VehiclePage(m: CockpitModel, compact: Boolean) {
    val section = m.vehicleSection
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            listOf("Status", "Access", "Lights & visibility", "Energy").forEach { name ->
                TextButton(
                    { m.vehicleSection = name },
                    Modifier.heightIn(min = 48.dp).testTag("vehicle-$name"),
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = if (section == name) Amber else Muted
                        ),
                ) {
                    Text(name)
                }
            }
        }
        if (section == "Access") AccessDiagram(m, Modifier.weight(1f).fillMaxWidth())
        else if (compact)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                VehiclePicture(m, section, Modifier.fillMaxWidth().height(300.dp))
                VehicleDetails(m, section, Modifier.fillMaxWidth())
            }
        else
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(40.dp),
            ) {
                VehiclePicture(m, section, Modifier.weight(1f).fillMaxHeight())
                VehicleDetails(
                    m,
                    section,
                    Modifier.weight(1f)
                        .fillMaxHeight()
                        .cockpitContour(true)
                        .padding(start = 32.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
    }
}

/** Callouts and artwork share one fitted coordinate space, so leaders cannot drift. */
@Composable
private fun AccessDiagram(m: CockpitModel, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val h = maxHeight
        val w = minOf(maxWidth, h * 1.8f)
        Box(Modifier.width(w).height(h)) {
            Image(
                painterResource(R.drawable.vehicle),
                "Vehicle access, front at top",
                Modifier.fillMaxHeight().width(w * .32f).align(Alignment.Center),
                contentScale = ContentScale.Fit,
            )
            Canvas(Modifier.fillMaxSize()) {
                listOf(.34f, .57f).forEach { y ->
                    listOf(false, true).forEach { right ->
                        val x = if (right) .60f else .40f
                        val end = if (right) .75f else .25f
                        drawLine(
                            Hairline,
                            Offset(size.width * x, size.height * y),
                            Offset(size.width * end, size.height * y),
                            1.dp.toPx(),
                        )
                        drawCircle(Ink, 2.dp.toPx(), Offset(size.width * x, size.height * y))
                    }
                }
                drawLine(
                    Hairline,
                    Offset(size.width * .60f, size.height * .79f),
                    Offset(size.width * .75f, size.height * .79f),
                    1.dp.toPx(),
                )
                drawCircle(
                    if (m.vehicle.chargePortOpen) Amber else Ink,
                    2.dp.toPx(),
                    Offset(size.width * .60f, size.height * .79f),
                )
            }
            listOf("Driver front", "Passenger front", "Driver rear", "Passenger rear")
                .forEachIndexed { index, label ->
                    val right = index % 2 == 1
                    val y = if (index < 2) .34f else .57f
                    val opening = m.vehicle.windowOpenings[index]
                    Column(
                        Modifier.width(w * .24f)
                            .offset(x = if (right) w * .76f else 0.dp, y = h * y - 28.dp)
                            .heightIn(min = 56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        Text(
                            "$opening% open",
                            color = if (opening > 0) Amber else Muted,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            Column(
                Modifier.align(Alignment.Center)
                    .offset(y = (-12).dp)
                    .background(Panel.copy(alpha = .85f), RoundedCornerShape(12.dp))
            ) {
                AccessHotspot("Doors", !m.vehicle.locked) {
                    m.update { it.copy(locked = !it.locked) }
                }
            }
            Column(Modifier.align(Alignment.TopCenter)) {
                AccessHotspot("Front trunk", m.vehicle.frontTrunk) {
                    m.update { it.copy(frontTrunk = !it.frontTrunk) }
                }
            }
            Column(Modifier.align(Alignment.BottomCenter)) {
                AccessHotspot("Rear trunk", m.vehicle.rearTrunk) {
                    m.update { it.copy(rearTrunk = !it.rearTrunk) }
                }
            }
            Column(
                Modifier.width(w * .24f).offset(x = w * .76f, y = h * .79f - 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AccessHotspot("Charge port", m.vehicle.chargePortOpen) { m.toggleChargePort() }
            }
        }
    }
}

@Composable
private fun VehiclePicture(m: CockpitModel, section: String, modifier: Modifier) {
    Box(modifier) {
        Image(
            painterResource(
                if (section == "Lights & visibility") R.drawable.vehicle_side
                else R.drawable.vehicle
            ),
            "Simulated vehicle",
            Modifier.fillMaxHeight()
                .fillMaxWidth(if (section == "Lights & visibility") .90f else .48f)
                .align(Alignment.Center),
            contentScale = ContentScale.Fit,
        )
        if (section == "Status") {
            Canvas(Modifier.fillMaxSize()) {
                listOf(.35f, .71f).forEach { y ->
                    drawLine(
                        Hairline,
                        Offset(size.width * .19f, size.height * y),
                        Offset(size.width * .36f, size.height * y),
                        1.dp.toPx(),
                    )
                    drawLine(
                        Hairline,
                        Offset(size.width * .64f, size.height * y),
                        Offset(size.width * .81f, size.height * y),
                        1.dp.toPx(),
                    )
                }
            }
            Text(
                "Tire pressure",
                Modifier.align(Alignment.TopStart),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "${m.vehicle.tirePressuresPsi[0]} psi",
                Modifier.align(Alignment.TopStart)
                    .fillMaxHeight(.35f)
                    .wrapContentHeight(Alignment.Bottom),
            )
            Text(
                "${m.vehicle.tirePressuresPsi[2]} psi",
                Modifier.align(Alignment.TopStart)
                    .fillMaxHeight(.71f)
                    .wrapContentHeight(Alignment.Bottom),
            )
            Text(
                "${m.vehicle.tirePressuresPsi[1]} psi",
                Modifier.align(Alignment.TopEnd)
                    .fillMaxHeight(.35f)
                    .wrapContentHeight(Alignment.Bottom),
            )
            Text(
                "${m.vehicle.tirePressuresPsi[3]} psi",
                Modifier.align(Alignment.TopEnd)
                    .fillMaxHeight(.71f)
                    .wrapContentHeight(Alignment.Bottom),
            )
            Text(
                "Tire condition: ${m.vehicle.tireCondition}",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
        }
        if (section == "Energy") {
            Canvas(Modifier.fillMaxSize()) {
                val point = Offset(size.width * .62f, size.height * .74f)
                drawLine(Hairline, point, Offset(size.width * .82f, point.y), 1.dp.toPx())
                drawCircle(if (m.vehicle.chargePortOpen) Amber else Ink, 3.dp.toPx(), point)
            }
            Column(Modifier.align(Alignment.BottomEnd).padding(bottom = 100.dp)) {
                AccessHotspot("Charge port", m.vehicle.chargePortOpen) { m.toggleChargePort() }
            }
        }
        if (section == "Lights & visibility" && m.vehicle.headlights != "Off")
            Canvas(Modifier.fillMaxSize()) {
                val beam =
                    Path().apply {
                        moveTo(size.width * .15f, size.height * .50f)
                        lineTo(size.width * .01f, size.height * .44f)
                        lineTo(size.width * .01f, size.height * .56f)
                        close()
                    }
                drawPath(
                    beam,
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Amber.copy(alpha = .26f)),
                        endX = size.width * .15f,
                    ),
                )
            }
    }
}

@Composable
private fun AccessHotspot(label: String, open: Boolean, action: () -> Unit) {
    TextButton(
        action,
        Modifier.heightIn(min = 56.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = if (open) Amber else Ink),
    ) {
        if (label == "Charge port") Icon(CoIcons.Charge, null, Modifier.padding(end = 8.dp))
        if (label == "Doors")
            Icon(if (open) CoIcons.LockOpen else CoIcons.Lock, null, Modifier.padding(end = 8.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                if (label == "Doors") if (open) "Unlocked" else "Locked"
                else if (open) "Open · tap to close" else "Closed · tap to open",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
        }
    }
}

@Composable
private fun VehicleDetails(m: CockpitModel, section: String, modifier: Modifier) {
    val v = m.vehicle
    Column(modifier.padding(vertical = 8.dp)) {
        when (section) {
            "Status" -> {
                Text(
                    if (v.attentionItems.isEmpty()) "Vehicle status" else "Needs your attention",
                    style = MaterialTheme.typography.titleLarge,
                    color = Amber,
                )
                Text(
                    v.attentionItems.joinToString(" ").ifBlank { "No attention items reported." },
                    Modifier.padding(top = 8.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                )
                StatusRow("Washer fluid", v.washerFluidStatus, Amber, Icons.Outlined.WaterDrop)
                StatusRow("Headlights", v.headlights, Ink, CoIcons.Headlights)
                StatusRow("Wipers", v.wipers, Ink, CoIcons.Wipers)
                StatusRow(
                    "Battery",
                    "${v.batteryPercent}% · ${v.rangeMiles} mi",
                    Green,
                    CoIcons.Battery,
                )
                TextButton(
                    {
                        m.showNotice(
                            "Demo: service due in ${v.serviceDueMiles} miles or ${v.serviceDueMonths} months."
                        )
                    },
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Text("Next service")
                    Spacer(Modifier.weight(1f))
                    Text("View schedule")
                    Icon(Icons.Outlined.ChevronRight, null)
                }
            }
            "Lights & visibility" -> {
                Text("Headlights", style = MaterialTheme.typography.titleMedium)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf("Off", "Auto", "On").forEach { name ->
                        FilterChip(
                            v.headlights == name,
                            { m.update { it.copy(headlights = name) } },
                            { Text(name) },
                        )
                    }
                }
                SettingSwitch("High beams", v.highBeams) {
                    m.update { it.copy(highBeams = !it.highBeams) }
                }
                SettingSwitch("Fog lights", v.fogLights) {
                    m.update { it.copy(fogLights = !it.fogLights) }
                }
                Text(
                    "Wipers",
                    Modifier.padding(top = 18.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf("Off", "Auto", "Low", "High").forEach { name ->
                        FilterChip(
                            v.wipers == name,
                            { m.update { it.copy(wipers = name) } },
                            { Text(name) },
                        )
                    }
                }
            }
            "Energy" -> EnergyControls(m)
        }
    }
}

@Composable
private fun AccessAction(label: String, open: Boolean, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(
                if (open) "Open" else "Closed",
                style = MaterialTheme.typography.bodySmall,
                color = if (open) Amber else Muted,
            )
        }
        OutlinedButton(action) { Text(if (open) "Close" else "Open") }
    }
    HorizontalDivider(thickness = .5.dp, color = Hairline)
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    color: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = Ink)
        Text(
            label,
            Modifier.padding(start = 16.dp).weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(value, style = MaterialTheme.typography.bodyLarge, color = color)
    }
    HorizontalDivider(thickness = .5.dp, color = Hairline)
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, { action() }, Modifier.semantics { contentDescription = label })
    }
    HorizontalDivider(thickness = .5.dp, color = Hairline)
}

@Composable
fun SettingsPage(m: CockpitModel, compact: Boolean) {
    var section by rememberSaveable { mutableStateOf("Connections") }
    val categories =
        listOf("Sound & voice", "Accessibility", "Conversation", "Connections", "Maps", "System")
    @Composable
    fun Categories(modifier: Modifier) {
        Column(modifier) {
            categories.forEach { name ->
                TextButton(
                    { section = name },
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("settings-$name"),
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = if (section == name) Amber else Ink
                        ),
                ) {
                    Text(
                        name,
                        Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
    if (compact)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                categories.forEach {
                    TextButton({ section = it }) {
                        Text(it, color = if (section == it) Amber else Muted)
                    }
                }
            }
            SettingsDetails(m, section)
        }
    else
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Categories(Modifier.width(230.dp).fillMaxHeight().cockpitContour().padding(end = 24.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                SettingsDetails(m, section)
            }
        }
}

private fun Modifier.cockpitContour(left: Boolean = false): Modifier = drawBehind {
    val x = if (left) size.width * .015f else size.width * .95f
    val bend = if (left) -size.width * .08f else size.width * .12f
    val p =
        Path().apply {
            moveTo(x, 0f)
            cubicTo(x + bend, size.height * .24f, x + bend, size.height * .76f, x, size.height)
        }
    drawPath(p, Amber.copy(alpha = .6f), style = Stroke(.7.dp.toPx()))
}

@Composable
private fun SettingsDetails(m: CockpitModel, section: String) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp)) {
        Text(
            section,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(bottom = 18.dp),
        )
        when (section) {
            "Connections" -> {
                Text("Modalix server", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    m.endpoint,
                    { m.endpoint = it },
                    Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("endpoint"),
                    singleLine = true,
                    label = { Text("Server URL") },
                    placeholder = { Text("http://modalix.local:5001") },
                    enabled = !m.busy && !m.connecting,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        { m.connect() },
                        enabled = !m.connecting && !m.busy,
                        modifier = Modifier.testTag("connect"),
                    ) {
                        Text(if (m.connecting) "Connecting…" else "Connect")
                    }
                    OutlinedButton(
                        { m.useDemo() },
                        enabled = !m.busy && !m.connecting && !m.recording,
                    ) {
                        Text("Use demo")
                    }
                    Text(
                        if (m.demo) "Demo mode"
                        else if (m.connected) "Connected" else "Disconnected",
                        color = if (m.connected) Green else Muted,
                    )
                }
                Text(
                    "The tablet sends audio and text over your local network. Models run on Modalix.",
                    Modifier.padding(top = 20.dp),
                    color = Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            "Maps" -> {
                var searchUrl by remember { mutableStateOf(m.maps.searchBase) }
                var routeUrl by remember { mutableStateOf(m.maps.routeBase) }
                var latitude by remember { mutableStateOf(m.startLatitude.toString()) }
                var longitude by remember { mutableStateOf(m.startLongitude.toString()) }
                var locationError by remember { mutableStateOf<String?>(null) }
                Text("Default starting position", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Saved on this tablet. Saving moves the simulated car here and cancels the current route. The next launch starts here too.",
                    Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        latitude,
                        {
                            latitude = it
                            locationError = null
                        },
                        Modifier.weight(1f).testTag("start-latitude"),
                        label = { Text("Latitude") },
                        singleLine = true,
                        isError = locationError != null,
                    )
                    OutlinedTextField(
                        longitude,
                        {
                            longitude = it
                            locationError = null
                        },
                        Modifier.weight(1f).testTag("start-longitude"),
                        label = { Text("Longitude") },
                        singleLine = true,
                        isError = locationError != null,
                    )
                }
                if (locationError != null)
                    Text(locationError!!, color = Amber, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        {
                            runCatching {
                                m.saveStartingPosition(
                                    latitude.trim().toDouble(),
                                    longitude.trim().toDouble(),
                                )
                            }
                                .onSuccess { m.showNotice("Starting position saved.") }
                                .onFailure {
                                    locationError =
                                        "Enter a valid latitude (−85 to 85) and longitude (−180 to 180)."
                                }
                        },
                        Modifier.testTag("save-start"),
                    ) {
                        Text("Save starting position")
                    }
                    TextButton({
                        val point = DemoRoads.sample(m.drive.route, m.drive.distance)
                        latitude = Geo.latitude(point).toString()
                        longitude = Geo.longitude(point).toString()
                        locationError = null
                    }) {
                        Text("Use car position")
                    }
                }
                TextButton({
                    m.resetStartingPosition()
                    m.navigate(Page.DRIVE)
                }) {
                    Text("Return car to saved start")
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Hairline)
                Text("Native maps · OpenFreeMap", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Maps, place search and routing use internet services. Speech and model inference stay on Modalix. Location begins at your saved starting position; this is not live GPS navigation.",
                    Modifier.padding(vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                )
                OutlinedTextField(
                    searchUrl,
                    { searchUrl = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Photon-compatible search URL") },
                    singleLine = true,
                )
                OutlinedTextField(
                    routeUrl,
                    { routeUrl = it },
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    label = { Text("OSRM-compatible route URL") },
                    singleLine = true,
                )
                Button(
                    {
                        runCatching {
                            m.maps.searchBase = searchUrl
                            m.maps.routeBase = routeUrl
                        }
                            .onSuccess { m.showNotice("Map services updated.") }
                            .onFailure { m.showNotice("Enter valid HTTPS service URLs.") }
                    },
                    Modifier.padding(top = 12.dp),
                ) {
                    Text("Save map services")
                }
                Text(
                    "Public demo endpoints are for light testing and have no availability guarantee. A hosted or private provider should be configured before fleet use.",
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                )
            }
            "Sound & voice" -> {
                val wakePermission =
                    androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts
                            .RequestPermission()
                    ) { granted ->
                        m.configureHandsFree(granted)
                        if (!granted) m.showNotice("Allow microphone access to enable Hey SiMa.")
                    }
                if (!m.deviceAudio) {
                    SettingSwitch("Local wake detector · experimental", m.localWake) {
                        m.configureLocalWake(!m.localWake)
                    }
                    Text(
                        if (m.localWake)
                            "Hey SiMa is detected on the tablet. Whisper and Gemma4 stay on Modalix. Enable hands-free below. Silero detects speech; echo cancellation is requested on the microphone."
                        else "Whisper-based activation on Modalix.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else
                    Text(
                        "AIMIC-M6 · microphone and speaker on Modalix. Tablet microphone is off.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                if (m.wakeDiagnostic.isNotBlank())
                    Text(
                        m.wakeDiagnostic,
                        color = Amber,
                        style = MaterialTheme.typography.bodySmall,
                    )
                if (m.deviceAudio && m.m6BargeAvailable) {
                    SettingSwitch("Interrupt replies · just speak", m.m6BargeIn) {
                        m.configureM6BargeIn(!m.m6BargeIn)
                    }
                    Text(
                        "Experimental. Speak naturally to interrupt during a conversation. Hey SiMa is only needed to start from idle. Speech detection runs on Modalix.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!m.deviceAudio && m.localWake)
                    SettingSwitch("Wake-word barge-in · experimental", m.bargeIn) {
                        m.configureBargeIn(!m.bargeIn)
                    }
                SettingSwitch("Hands-free · Hey SiMa", m.handsFree) {
                    if (m.handsFree) m.configureHandsFree(false)
                    else if (m.deviceAudio) m.configureHandsFree(true)
                    else wakePermission.launch(android.Manifest.permission.RECORD_AUDIO)
                }
                Text(
                    if (m.handsFree)
                        "${if(m.wakeListening) "Listening for Hey SiMa" else "Hey SiMa enabled"} · only while this app is open."
                    else if (m.localWake)
                        "Say Hey SiMa followed by your request. Audio stays local until the keyword is detected."
                    else
                        "Say Hey SiMa followed by your request. Speech is sent to Whisper on Modalix to detect the phrase; silence is not sent.",
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                )

                if (!m.deviceAudio) {
                    val energyPermission =
                        androidx.activity.compose.rememberLauncherForActivityResult(
                            androidx.activity.result.contract.ActivityResultContracts
                                .RequestPermission()
                        ) { granted ->
                            if (granted) m.testMicrophoneEnergy()
                            else m.showNotice("Allow microphone access to test speech detection.")
                        }
                    Text(
                        "Microphone check",
                        Modifier.padding(top = 24.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        "Stay quiet briefly, then say Hey SiMa at your normal distance. This test measures audio only; it does not send a command or save a recording.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        m.energySpeaker,
                        { m.energySpeaker = it.take(30) },
                        label = { Text("Speaker label (optional)") },
                        singleLine = true,
                        enabled = !m.energyTesting,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf("Sensitive", "Default", "Noisy room").forEach { value ->
                            FilterChip(
                                m.microphoneSensitivity == value,
                                { m.configureMicrophoneSensitivity(value) },
                                { Text(value) },
                                enabled = !m.energyTesting && !m.recording && !m.wakeListening,
                            )
                        }
                    }
                    Text(
                        if (m.localWake)
                            "These presets measure microphone energy only. They do not change the local wake detector or Silero thresholds."
                        else
                            "Sensitive lowers the detection threshold. Default restores the original setting. Applies to hands-free and mic-button capture.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            {
                                if (m.energyTesting) m.testMicrophoneEnergy()
                                else
                                    energyPermission.launch(
                                        android.Manifest.permission.RECORD_AUDIO
                                    )
                            },
                            enabled = m.energyTesting || (!m.busy && !m.recording && !m.speaking),
                        ) {
                            Text(if (m.energyTesting) "Stop test" else "Test microphone")
                        }
                        TextButton(
                            { m.energyResults.clear() },
                            enabled = !m.energyTesting && m.energyResults.isNotEmpty(),
                        ) {
                            Text("Clear results")
                        }
                    }
                    m.energyReading?.let { r ->
                        Text(
                            if (m.energyTesting)
                                if (r.speech) "Speech detected — pause to finish"
                                else "Listening — say Hey SiMa"
                            else "Test finished",
                            color = Amber,
                        )
                        Text(
                            "RMS ${r.rms.toInt()} / threshold ${r.threshold.toInt()} · qualifying audio ${r.qualifyingMs} / 240 ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                        )
                        LinearProgressIndicator(
                            progress = {
                                (r.rms / r.threshold.coerceAtLeast(1.0) / 2)
                                    .toFloat()
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            color = Amber,
                        )
                    }
                    m.energyResults.forEach {
                        Text(
                            it,
                            Modifier.padding(vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text("Assistant voice", style = MaterialTheme.typography.titleLarge)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    m.voices.forEach { (id, name) ->
                        FilterChip(
                            m.voiceId == id,
                            {
                                m.voiceId = id
                                m.saveVoiceSettings()
                            },
                            { Text(name) },
                        )
                    }
                }
                Text(
                    "Delivery",
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf("Natural", "Relaxed", "Brisk").forEach { style ->
                        FilterChip(
                            m.voiceStyle == style,
                            {
                                m.voiceStyle = style
                                m.saveVoiceSettings()
                            },
                            { Text(style) },
                        )
                    }
                }
                Text(
                    "Delivery changes speaking pace; it does not change emotion.",
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Speaking speed · ${"%.2f".format(m.voiceSpeed)}×",
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                SlimSlider(
                    m.voiceSpeed,
                    {
                        m.voiceSpeed = it
                        m.saveVoiceSettings()
                    },
                    Modifier.semantics { contentDescription = "Speaking speed" },
                    valueRange = .75f..1.25f,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        { m.previewVoice() },
                        enabled = m.connected && m.tts && !m.busy && !m.recording && !m.speaking,
                    ) {
                        Text("Preview voice")
                    }
                    TextButton({
                        m.voiceSpeed = 1f
                        m.voiceStyle = "Natural"
                        m.saveVoiceSettings()
                    }) {
                        Text("Reset delivery")
                    }
                }
                Text(
                    "Voice volume",
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                SlimSlider(
                    m.volume,
                    {
                        m.volume = it
                        m.saveAudio()
                    },
                    Modifier.semantics { contentDescription = "Voice volume" },
                )
                SettingSwitch("Listening sounds", m.listeningSounds) {
                    m.listeningSounds = !m.listeningSounds
                    m.saveAudio()
                }
                SettingSwitch("Spoken responses", m.spoken) {
                    m.spoken = !m.spoken
                    m.saveAudio()
                }
                SettingSwitch("Live transcription previews", m.liveCaptions) {
                    m.liveCaptions = !m.liveCaptions
                    m.saveVoiceSettings()
                }
                Text(
                    "English · Whisper and Piper run on Modalix. Preview captions update about every two seconds and may change. Turn previews off to reduce speech requests.",
                    Modifier.padding(top = 12.dp),
                    color = Muted,
                )
                Text(
                    "Tap the microphone and speak. Your message sends automatically after a short pause. Enable hands-free above to start with Hey SiMa.",
                    Modifier.padding(top = 12.dp),
                    color = Muted,
                )
            }
            "Accessibility" -> {
                SettingSwitch("Show conversation bubbles", m.showBubbles) {
                    m.showBubbles = !m.showBubbles
                    if (!m.showBubbles) m.voiceOverlay = false
                    m.saveVoiceSettings()
                }
                SettingSwitch("Larger conversation text", m.largeCaptions) {
                    m.largeCaptions = !m.largeCaptions
                    m.saveVoiceSettings()
                }
                SettingSwitch("Reduce interface motion", m.reduceMotion) {
                    m.reduceMotion = !m.reduceMotion
                    m.saveVoiceSettings()
                }
                Text(
                    "System text size and Android’s Remove animations setting are also respected. Listening and processing always have text labels, not color alone.",
                    Modifier.padding(top = 16.dp),
                    color = Muted,
                )
                OutlinedButton({ m.voiceOverlay = true }, Modifier.padding(top = 16.dp)) {
                    Text("Show conversation captions")
                }
            }
            "Conversation" -> {
                Text("Clear idle conversation after", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(1, 5, 10).forEach { minutes ->
                        FilterChip(
                            m.idleMinutes == minutes,
                            {
                                m.idleMinutes = minutes
                                m.saveVoiceSettings()
                            },
                            { Text("$minutes min") },
                        )
                    }
                }
                Text(
                    "Clears conversation and captured-image context while the app is open and idle. Audio clips are sent to Modalix; the app does not save recordings.",
                    Modifier.padding(vertical = 16.dp),
                    color = Muted,
                )
                OutlinedButton(
                    { m.clearConversation() },
                    enabled = !m.busy && !m.recording && !m.speaking,
                ) {
                    Text("Clear conversation now")
                }
                Text(
                    "Voice interaction",
                    Modifier.padding(top = 24.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "Tap to speak; a short pause sends automatically. Tap again to send immediately. Stop cancels the current response. After a response, listening reopens briefly. Silence closes the bubble; closing it or pressing Stop ends the voice conversation.",
                    Modifier.padding(top = 8.dp),
                    color = Muted,
                )
            }
            "System" -> {
                Column(
                    Modifier.width(240.dp).height(160.dp).clearAndSetSemantics {
                        contentDescription = "NeatRide by SiMa.ai"
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    NeatRideArtwork(240.dp, 94.dp)
                    NeatRideWordmark(240f / 184f)
                }
                Text("NeatRide · 0.2.0 prototype", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Fully native Android · no WebView\nVehicle data and controls are simulated.\nLook Around uses the Modalix camera.\nParking Assist requires a compatible deployed model and adapter.",
                    Modifier.padding(top = 16.dp),
                    color = Muted,
                )
                if (m.metrics.isNotBlank())
                    Text(m.metrics, Modifier.padding(top = 16.dp), color = Green)
            }
        }
    }
}

@Composable
internal fun BoxWithConstraintsScope.CameraPanel(m: CockpitModel, compact: Boolean) {
    if (m.samplePicker) ParkingSamplePicker(m)
    var expanded by rememberSaveable { mutableStateOf(false) }
    var dx by remember { mutableFloatStateOf(0f) }
    var dy by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val w =
        if (expanded) maxWidth else (maxWidth * if (compact) .70f else .38f).coerceAtMost(460.dp)
    val h = if (expanded) maxHeight else (w * .67f + 48.dp).coerceAtMost(maxHeight)
    val availableX = with(density) { (maxWidth - w).toPx() }
    val availableY = with(density) { (maxHeight - h).toPx() }
    // Clamp again during placement so rotation/expansion never strands the viewer off-screen.
    Box(
        Modifier.offset {
                IntOffset(
                    (availableX + dx).coerceIn(0f, availableX.coerceAtLeast(0f)).roundToInt(),
                    dy.coerceIn(0f, availableY.coerceAtLeast(0f)).roundToInt(),
                )
            }
            .width(w)
            .height(h)
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .testTag("camera-panel")
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val bitmap = m.cameraImage
                if (bitmap != null)
                    Image(
                        bitmap.asImageBitmap(),
                        if (m.captured) "Captured scene" else "Live camera",
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                else
                    Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Outlined.CameraAlt, null, Modifier.size(32.dp), tint = Muted)
                        Text(
                            if (m.demo) "Camera preview"
                            else if (m.cameraError.isBlank()) "Connecting camera…"
                            else "Camera unavailable",
                            Modifier.padding(top = 12.dp),
                        )
                        if (m.demo)
                            Text(
                                "Connect to Modalix to view the camera",
                                color = Muted,
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                            )
                        if (m.cameraError.isNotBlank())
                            Text(
                                m.cameraError,
                                style = MaterialTheme.typography.bodySmall,
                                color = Muted,
                            )
                    }
                if (!m.demo)
                    Text(
                        m.adapterStatus,
                        Modifier.align(Alignment.BottomStart)
                            .background(Ground.copy(alpha = .8f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Ink,
                    )
                Row(
                    Modifier.fillMaxWidth().background(Ground.copy(alpha = .6f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (m.selectedSample != null) "Sample ${m.selectedSample!!.toInt() + 1}"
                        else if (m.captured) "Captured" else if (m.demo) "Demo preview" else "Live",
                        Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Box(
                        Modifier.weight(1f)
                            .height(48.dp)
                            .pointerInput(w, h, expanded) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    dx = (dx + drag.x).coerceIn(-availableX.coerceAtLeast(0f), 0f)
                                    dy = (dy + drag.y).coerceIn(0f, availableY.coerceAtLeast(0f))
                                }
                            }
                            .semantics { contentDescription = "Drag camera window" },
                        contentAlignment = Alignment.Center,
                    ) {
                        HorizontalDivider(Modifier.width(32.dp), color = Muted, thickness = 3.dp)
                    }
                    IconButton({ m.closeCamera() }) { Icon(Icons.Outlined.Close, "Close camera") }
                }
            }
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton({ if (m.captured) m.retake() else m.capture() }, enabled = !m.busy) {
                    Text(
                        if (m.selectedSample != null) "Live camera"
                        else if (m.captured) "Retake" else "Capture"
                    )
                }
                if (m.parkingSamples.isNotEmpty())
                    TextButton({ m.samplePicker = true }, enabled = !m.busy) { Text("Samples") }
                if (m.selectedSample != null)
                    TextButton(
                        {
                            m.send(
                                "Summarize parking-space occupancy. Report occupied and empty spaces briefly."
                            )
                        },
                        enabled = !m.busy,
                    ) {
                        Text("Analyze")
                    }
                Spacer(Modifier.weight(1f))
                IconButton({
                    expanded = !expanded
                    dx = 0f
                    dy = 0f
                }) {
                    Icon(
                        if (expanded) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        if (expanded) "Restore camera size" else "Expand camera",
                    )
                }
            }
        }
    }
}

@Composable
fun Conversation(m: CockpitModel, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ImmersiveDialogChrome()
        Surface(
            Modifier.fillMaxWidth(.85f).fillMaxHeight(.86f),
            shape = RoundedCornerShape(16.dp),
            color = Panel,
        ) {
            Column(Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NeatRide", style = MaterialTheme.typography.headlineMedium)
                    Text("  by SiMa.ai", color = Muted, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClose) { Icon(Icons.Outlined.Close, "Close conversation") }
                }
                val list = rememberLazyListState()
                LaunchedEffect(m.messages.size) {
                    if (m.messages.isNotEmpty()) list.animateScrollToItem(m.messages.lastIndex)
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    state = list,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (m.messages.isEmpty())
                        item {
                            Text(
                                "Ask a question, or say “Look around” or “Parking assist”.",
                                color = Muted,
                            )
                        }
                    items(m.messages) { msg ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                if (msg.user) Arrangement.End else Arrangement.Start,
                        ) {
                            Column(
                                Modifier.widthIn(max = 580.dp)
                                    .background(
                                        if (msg.user) Hairline.copy(alpha = .35f) else Ground,
                                        RoundedCornerShape(12.dp),
                                    )
                                    .padding(16.dp)
                            ) {
                                Text(msg.text)
                                if (msg.timings.isNotBlank())
                                    Text(
                                        msg.timings,
                                        Modifier.padding(top = 8.dp),
                                        color = Muted,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                            }
                        }
                    }
                    if (m.busy && m.reply.isNotBlank())
                        item { Text(m.reply, Modifier.padding(16.dp)) }
                }
                if (m.metrics.isNotBlank())
                    Text(
                        m.metrics,
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        m.question,
                        { m.question = it },
                        Modifier.weight(1f).testTag("question"),
                        label = { Text("Ask NeatRide") },
                        maxLines = 3,
                        enabled = !m.busy,
                    )
                    IconButton(
                        { m.send() },
                        enabled = m.question.isNotBlank() && !m.busy,
                        modifier = Modifier.testTag("send"),
                    ) {
                        Icon(Icons.Outlined.Send, "Send question", tint = Amber)
                    }
                    if (m.busy || m.speaking)
                        IconButton({ m.stop() }) { Icon(CoIcons.Stop, "Stop response") }
                }
            }
        }
    }
}

@Composable
private fun ParkingSamplePicker(m: CockpitModel) {
    Dialog(
        onDismissRequest = { if (!m.busy) m.samplePicker = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ImmersiveDialogChrome()
        Surface(
            Modifier.fillMaxWidth(.82f).fillMaxHeight(.85f),
            shape = RoundedCornerShape(16.dp),
            color = Panel,
        ) {
            var adapter by remember {
                mutableStateOf(
                    if (m.selectedSample == null) m.parkingAvailable
                    else m.function == Function.PARKING
                )
            }
            Column(Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Parking samples", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Select a frozen scene, then tap Analyze. Switching clears the previous context.",
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    IconButton({ m.samplePicker = false }, enabled = !m.busy) {
                        Icon(Icons.Outlined.Close, "Close sample picker")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.parkingAdapterName.ifBlank { "Parking adapter" }, Modifier.weight(1f))
                    Text(if (adapter) "On" else "Base model", color = Amber)
                    Switch(
                        adapter,
                        { adapter = it },
                        modifier = Modifier.semantics { contentDescription = "Parking adapter" },
                        enabled = m.parkingAvailable && !m.busy,
                    )
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(m.parkingSamples.chunked(2)) { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            pair.forEach { sample ->
                                var bitmap by
                                    remember(sample.first) {
                                        mutableStateOf<android.graphics.Bitmap?>(null)
                                    }
                                var failed by remember(sample.first) { mutableStateOf(false) }
                                LaunchedEffect(sample.first) {
                                    runCatching { m.sampleImage(sample.first) }
                                        .onSuccess { bitmap = it }
                                        .onFailure { failed = true }
                                }
                                Column(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Ground)
                                        .semantics { selected = m.selectedSample == sample.first }
                                        .clickable(enabled = !m.busy) {
                                            m.selectSample(sample.first, adapter)
                                        }
                                        .padding(12.dp)
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth().aspectRatio(3f),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        bitmap?.let {
                                            Image(
                                                it.asImageBitmap(),
                                                sample.second,
                                                Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Fit,
                                            )
                                        }
                                            ?: Text(
                                                if (failed) "Preview unavailable" else "Loading…",
                                                color = Muted,
                                            )
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().padding(top = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            sample.second,
                                            Modifier.weight(1f),
                                            color =
                                                if (m.selectedSample == sample.first) Amber
                                                else Ink,
                                        )
                                        if (m.selectedSample == sample.first)
                                            Icon(
                                                Icons.Outlined.Check,
                                                "Selected",
                                                Modifier.size(20.dp),
                                                tint = Amber,
                                            )
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (m.busy)
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        color = Amber,
                    )
            }
        }
    }
}
