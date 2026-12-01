package ai.sima.companion

import android.Manifest
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val model: CockpitModel by viewModels()
    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) model.microphone()
            else model.showNotice("Allow microphone access to use push-to-talk.")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        org.maplibre.android.MapLibre.getInstance(this)
        enableEdgeToEdge()
        immerse()
        intent.getStringExtra("screen")?.let { name ->
            Page.entries.find { it.name.equals(name, true) }?.let(model::navigate)
        }
        setContent {
            NeatRideTheme { Cockpit(model) { permission.launch(Manifest.permission.RECORD_AUDIO) } }
        }
    }

    private fun immerse() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immerse()
    }

    override fun onResume() {
        super.onResume()
        immerse()
    }
}

fun Page.icon(): ImageVector =
    when (this) {
        Page.HOME -> CoIcons.Home
        Page.DRIVE -> CoIcons.Navigation
        Page.CLIMATE -> CoIcons.Fan
        Page.VEHICLE -> CoIcons.Car
        Page.SETTINGS -> CoIcons.Settings
        Page.MUSIC -> CoIcons.Music
    }

@Composable
private fun Cockpit(m: CockpitModel, microphone: () -> Unit) {
    if (m.pendingNavigation != null)
        AlertDialog(
            onDismissRequest = { m.resolveNavigation("reject") },
            title = { Text("Change navigation?") },
            text = { Text(m.navigationQuestion) },
            confirmButton = {
                TextButton({ m.resolveNavigation("confirm") }) {
                    Text(
                        if (m.pendingNavigation?.kind == "cancel") "Cancel trip" else "Replace trip"
                    )
                }
            },
            dismissButton = {
                Row {
                    if (m.pendingNavigation?.kind == "replace")
                        TextButton({ m.resolveNavigation("stop") }) { Text("Add stop") }
                    TextButton({ m.resolveNavigation("reject") }) { Text("Keep trip") }
                }
            },
        )
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val reducedMotion =
        m.reduceMotion ||
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
    var conversation by rememberSaveable { mutableStateOf(false) }
    var utility by rememberSaveable { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) m.foreground(true)
            if (e == Lifecycle.Event.ON_STOP) m.foreground(false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = conversation || m.canGoBack) {
        if (conversation) conversation = false else m.back()
    }
    LaunchedEffect(m.page) { utility = null }
    LaunchedEffect(m.notice) {
        if (m.notice.isNotBlank()) {
            snackbar.showSnackbar(m.notice, duration = SnackbarDuration.Long)
            m.dismissNotice()
        }
    }
    Surface(Modifier.fillMaxSize(), color = Ground) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val compact =
                maxWidth < 840.dp ||
                    androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.55f
            Column(Modifier.fillMaxSize()) {
                Header(m, compact)
                AnimatedContent(
                    m.page,
                    Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        if (reducedMotion) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        else
                            (fadeIn(
                                    tween(180, delayMillis = 60, easing = FastOutSlowInEasing)
                                ) togetherWith fadeOut(tween(90, easing = LinearEasing)))
                                .using(null)
                    },
                    label = "Page transition",
                ) { page ->
                    // Each destination owns its entire layout, including its console.
                    // Climate no longer resizes both transitioning pages mid-animation.
                    Column(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = if (compact) 16.dp else 32.dp)
                        ) {
                            if (page != Page.DRIVE && page != Page.CLIMATE) PageHeading(page, m)
                            when (page) {
                                Page.HOME -> HomePage(m, compact)
                                Page.CLIMATE -> ClimatePage(m, compact)
                                Page.VEHICLE -> VehiclePage(m, compact)
                                Page.SETTINGS -> SettingsPage(m, compact)
                                Page.DRIVE -> DrivePage(m, compact) { conversation = true }
                                Page.MUSIC -> MusicPage(m, compact)
                            }
                        }
                        if (page != Page.CLIMATE)
                            AssistantBar(
                                m,
                                compact,
                                microphone,
                                { name -> utility = if (utility == name) null else name },
                            ) {
                                conversation = true
                            }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 132.dp))
            if (utility != null) {
                Box(
                    Modifier.fillMaxSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        utility = null
                    }
                )
                ConsoleUtility(
                    m,
                    utility!!,
                    { utility = null },
                    Modifier.align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 108.dp)
                        .widthIn(max = 360.dp),
                )
            }
            if (m.voiceOverlay && !conversation) {
                val besideSearch = m.page == Page.DRIVE && m.placePickerOpen
                VoiceOverlay(
                    m,
                    Modifier.align(
                            if (besideSearch) Alignment.BottomStart else Alignment.BottomCenter
                        )
                        .padding(start = 20.dp, end = 20.dp, bottom = 116.dp)
                        .width(
                            if (besideSearch) (maxWidth * .32f).coerceAtMost(420.dp)
                            else maxWidth.coerceAtMost(640.dp) - 40.dp
                        ),
                    reducedMotion,
                )
            }
            if (conversation) Conversation(m, onClose = { conversation = false })
        }
    }
}

@Composable
private fun Header(m: CockpitModel, compact: Boolean) {
    var time by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            time = LocalTime.now()
            delay(30_000)
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min = if (compact) 68.dp else 64.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = if (compact) 20.dp else 32.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier =
                    Modifier.clearAndSetSemantics { contentDescription = "NeatRide by SiMa.ai" },
            ) {
                NeatRideArtwork(82.dp, 38.dp)
                NeatRideWordmark()
            }
            Spacer(Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    time.format(DateTimeFormatter.ofPattern("HH:mm")),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                )
                Row(
                    Modifier.heightIn(min = 32.dp).clickable(
                        role = Role.Button,
                        onClickLabel = "Open vehicle energy",
                    ) {
                        m.vehicleSection = "Energy"
                        m.navigate(Page.VEHICLE)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(CoIcons.Battery, null, Modifier.size(18.dp), tint = Green)
                    Text(
                        "${m.vehicle.batteryPercent}% · ${m.vehicle.rangeMiles} mi",
                        style =
                            MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = Muted,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text("Powered by Modalix", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (m.demo) "Demo"
                    else if (m.connected) "Modalix connected" else "Not connected",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (m.connected) Green else Muted,
                )
            }
        }
        Canvas(Modifier.matchParentSize()) {
            val p =
                Path().apply {
                    moveTo(0f, size.height * .89f)
                    cubicTo(
                        size.width * .24f,
                        size.height * 1.2f,
                        size.width * .35f,
                        size.height * .77f,
                        size.width * .53f,
                        size.height * .9f,
                    )
                    cubicTo(
                        size.width * .75f,
                        size.height * 1.11f,
                        size.width * .86f,
                        size.height * 1.02f,
                        size.width,
                        size.height * .87f,
                    )
                }
            drawPath(p, Amber.copy(alpha = .65f), style = Stroke(.7.dp.toPx()))
        }
    }
}

@Composable
private fun PageHeading(page: Page, m: CockpitModel) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(page.icon(), null, Modifier.size(30.dp), tint = Amber)
        Spacer(Modifier.width(12.dp))
        PagePicker(m, page)
        Spacer(Modifier.weight(1f))
        if (page in listOf(Page.CLIMATE, Page.VEHICLE))
            Text("Simulated controls", style = MaterialTheme.typography.bodySmall, color = Muted)
    }
}

@Composable
private fun HomePage(m: CockpitModel, compact: Boolean) {
    val items =
        listOf(
            Page.DRIVE to "Map and navigation",
            Page.CLIMATE to "Air, seats and visibility",
            Page.VEHICLE to "Access, status and energy",
            Page.MUSIC to "Your listening room",
            Page.SETTINGS to "Your preferences",
        )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        if (compact) items.forEach { Destination(it.first, it.second, m, Modifier.fillMaxWidth()) }
        else {
            items.chunked(2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 60.dp),
                    horizontalArrangement = Arrangement.spacedBy(64.dp),
                ) {
                    pair.forEach { Destination(it.first, it.second, m, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Image(
                painterResource(R.drawable.vehicle_side),
                "Silver vehicle profile",
                Modifier.fillMaxWidth(.62f)
                    .height(104.dp)
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 12.dp),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun Destination(page: Page, subtitle: String, m: CockpitModel, modifier: Modifier) {
    Column(
        modifier
            .clickable(role = Role.Button, onClickLabel = "Open ${page.label}") { m.navigate(page) }
            .testTag("open-${page.name}")
            .padding(vertical = 18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(page.icon(), null, Modifier.size(44.dp), tint = Amber)
            Column(Modifier.padding(start = 24.dp)) {
                Text(page.label, style = MaterialTheme.typography.headlineMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = Muted)
            }
        }
        HorizontalDivider(Modifier.padding(top = 24.dp), thickness = .5.dp, color = Hairline)
    }
}

@Composable
private fun ClimatePage(m: CockpitModel, compact: Boolean) {
    val v = m.vehicle
    val flowPhase = rememberFlowPhase(v.ac && v.fan > 0, m.reduceMotion)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(
            if (compact) Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            else Modifier.fillMaxSize()
        ) {
            BoxWithConstraints(
                Modifier.fillMaxWidth()
                    .height(if (compact) 340.dp else (room - 192.dp).coerceAtLeast(180.dp))
            ) {
                val cabinWidth = minOf(maxWidth * .52f, maxHeight * 1.5582f)
                val cabinHeight = cabinWidth / 1.5582f
                Row(
                    Modifier.align(Alignment.TopStart).padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(CoIcons.Fan, null, Modifier.size(30.dp), tint = Amber)
                    PagePicker(m, Page.CLIMATE)
                }
                Canvas(Modifier.fillMaxSize()) {
                    fun edge(x: Float, sign: Float) {
                        val path =
                            Path().apply {
                                moveTo(x, 0f)
                                cubicTo(
                                    x + sign * size.width * .12f,
                                    size.height * .28f,
                                    x + sign * size.width * .12f,
                                    size.height * .72f,
                                    x,
                                    size.height,
                                )
                            }
                        drawPath(path, Amber.copy(alpha = .6f), style = Stroke(.7.dp.toPx()))
                    }
                    edge(size.width * .19f, 1f)
                    edge(size.width * .81f, -1f)
                }
                Image(
                    painterResource(R.drawable.cabin),
                    "Cabin and seats",
                    Modifier.size(cabinWidth, cabinHeight).align(Alignment.Center),
                    contentScale = ContentScale.Fit,
                )
                Canvas(Modifier.size(cabinWidth, cabinHeight).align(Alignment.Center)) {
                    listOf(.312f to v.driverHeat, .681f to v.passengerHeat).forEach { (cx, level) ->
                        repeat(level) { index ->
                            val x = size.width * cx + (index - (level - 1) / 2f) * 7.dp.toPx()
                            val y = size.height * .425f - 9.dp.toPx()
                            val heat =
                                Path().apply {
                                    moveTo(x, y + 18.dp.toPx())
                                    cubicTo(
                                        x + 5.dp.toPx(),
                                        y + 10.dp.toPx(),
                                        x - 5.dp.toPx(),
                                        y + 8.dp.toPx(),
                                        x,
                                        y,
                                    )
                                }
                            drawPath(
                                heat,
                                Amber,
                                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    if (v.ac && v.fan > 0)
                        listOf(.34f to v.driverAirflow, .67f to v.passengerAirflow).forEach {
                            (cx, direction) ->
                            repeat(5) { strand ->
                                val x = size.width * (cx + (strand - 2) * .012f)
                                val end = if (direction == "Feet") .58f else .32f
                                val flow =
                                    Path().apply {
                                        moveTo(x, size.height * .16f)
                                        cubicTo(
                                            x,
                                            size.height * .24f,
                                            x - size.width * .025f,
                                            size.height * (end - .04f),
                                            x - size.width * .04f,
                                            size.height * end,
                                        )
                                    }
                                drawPath(
                                    flow,
                                    Brush.verticalGradient(
                                        listOf(
                                            Color(0xFF81BACB).copy(alpha = .08f),
                                            Color(0xFF81BACB).copy(alpha = .48f),
                                            Color.Transparent,
                                        ),
                                        startY = size.height * .16f,
                                        endY = size.height * end,
                                    ),
                                    style =
                                        Stroke((2f + v.fan * .3f).dp.toPx(), cap = StrokeCap.Round),
                                )
                            }
                        }
                }
                BoxWithConstraints(Modifier.size(cabinWidth, cabinHeight).align(Alignment.Center)) {
                    val w = maxWidth
                    val h = maxHeight
                    listOf(true, false).forEach { driver ->
                        val cx = if (driver) .312f else .681f
                        Box(
                            Modifier.offset(x = w * cx - 40.dp, y = h * .425f - 40.dp)
                                .size(80.dp)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel =
                                        if (driver) "Change driver seat heat"
                                        else "Change passenger seat heat",
                                ) {
                                    m.update {
                                        if (driver) it.copy(driverHeat = (it.driverHeat + 1) % 4)
                                        else it.copy(passengerHeat = (it.passengerHeat + 1) % 4)
                                    }
                                }
                                .semantics {
                                    contentDescription =
                                        if (driver) "Driver seat heating"
                                        else "Passenger seat heating"
                                    stateDescription =
                                        "Level ${if(driver)v.driverHeat else v.passengerHeat}"
                                }
                        )
                        TextButton(
                            {
                                m.update {
                                    val next =
                                        if (
                                            (if (driver) it.driverAirflow
                                            else it.passengerAirflow) == "Face"
                                        )
                                            "Feet"
                                        else "Face"
                                    if (it.sync)
                                        it.copy(driverAirflow = next, passengerAirflow = next)
                                    else if (driver) it.copy(driverAirflow = next)
                                    else it.copy(passengerAirflow = next)
                                }
                            },
                            Modifier.offset(x = w * cx - 48.dp, y = h * .18f),
                        ) {
                            Icon(CoIcons.Fan, null, Modifier.size(18.dp))
                            Text(
                                if (driver) v.driverAirflow else v.passengerAirflow,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                Zone(
                    "Driver",
                    v.driverTemp,
                    Modifier.align(Alignment.CenterStart).width(maxWidth * .23f),
                    compact,
                ) {
                    m.temperature(true, it)
                }
                Zone(
                    "Passenger",
                    v.passengerTemp,
                    Modifier.align(Alignment.CenterEnd).width(maxWidth * .23f),
                    compact,
                ) {
                    m.temperature(false, it)
                }
            }
            if (compact) {
                FanSlider(m, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ClimateToggles(m)
                }
            } else
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FanSlider(m, Modifier.weight(1.3f))
                    Row(Modifier.weight(2f), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ClimateToggles(m)
                    }
                }
            HorizontalDivider(color = Hairline.copy(alpha = .5f), thickness = .5.dp)
            val heatItems: List<@Composable () -> Unit> =
                listOf(
                    {
                        Column(
                            Modifier.heightIn(min = 96.dp)
                                .clickable(role = Role.Button) { m.navigate(Page.HOME) }
                                .testTag("home-button")
                                .padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(CoIcons.Home, "Home", Modifier.size(28.dp))
                            Text(
                                "Home",
                                Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    },
                    {
                        ActionToggle(CoIcons.FrontDefrost, "Front defrost", v.defrost) {
                            m.update { it.copy(defrost = !it.defrost) }
                        }
                    },
                    {
                        ActionToggle(CoIcons.RearDefogger, "Rear defogger", v.defogger) {
                            m.update { it.copy(defogger = !it.defogger) }
                        }
                    },
                    {
                        HeatControl("Driver seat", v.driverHeat) {
                            m.update { it.copy(driverHeat = (it.driverHeat + 1) % 4) }
                        }
                    },
                    {
                        HeatControl("Passenger seat", v.passengerHeat) {
                            m.update { it.copy(passengerHeat = (it.passengerHeat + 1) % 4) }
                        }
                    },
                    {
                        ActionToggle(CoIcons.HeatedWheel, "Heated wheel", v.wheelHeat) {
                            m.update { it.copy(wheelHeat = !it.wheelHeat) }
                        }
                    },
                )
            if (compact)
                heatItems.chunked(3).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        group.forEach { it() }
                    }
                }
            else
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    heatItems.forEach { item ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { item() }
                    }
                }
        }
    }
}

@Composable
private fun Zone(
    label: String,
    temperature: Int,
    modifier: Modifier,
    compact: Boolean,
    change: (Int) -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$label · °F", style = MaterialTheme.typography.titleMedium)
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(temperature.toString())
                pushStyle(
                    androidx.compose.ui.text.SpanStyle(
                        fontSize = if (compact) 18.sp else 32.sp,
                        baselineShift = androidx.compose.ui.text.style.BaselineShift(.65f),
                    )
                )
                append("°")
                pop()
            },
            style =
                MaterialTheme.typography.headlineLarge.copy(
                    fontSize = if (compact) 36.sp else 68.sp,
                    lineHeight = if (compact) 46.sp else 84.sp,
                    fontFeatureSettings = "tnum",
                ),
            modifier = Modifier.padding(vertical = 14.dp).testTag("zone-$label"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RoundAction(Icons.Outlined.Remove, "Decrease $label temperature") { change(-1) }
            RoundAction(Icons.Outlined.Add, "Increase $label temperature") { change(1) }
        }
    }
}

@Composable
private fun ClimateToggles(m: CockpitModel) {
    val v = m.vehicle
    SmallToggle(CoIcons.Auto, "Auto", v.auto) { m.update { it.copy(auto = !it.auto) } }
    SmallToggle(CoIcons.Ac, "A/C", v.ac) { m.update { it.copy(ac = !it.ac) } }
    SmallToggle(CoIcons.Sync, "Sync", v.sync) {
        m.update {
            it.copy(
                sync = !it.sync,
                passengerTemp = if (!it.sync) it.driverTemp else it.passengerTemp,
                passengerAirflow = if (!it.sync) it.driverAirflow else it.passengerAirflow,
            )
        }
    }
    SmallToggle(CoIcons.Recirculate, "Recirculate", v.recirculate) {
        m.update { it.copy(recirculate = !it.recirculate) }
    }
}

@Composable
private fun FanSlider(m: CockpitModel, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 12.dp)) {
        Text(
            "Fan speed · ${if(m.vehicle.fan == 0) "Off" else "${m.vehicle.fan} of 7"}",
            style = MaterialTheme.typography.labelMedium,
            color = Muted,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                m.update { it.copy(fan = (it.fan - 1).coerceAtLeast(0), auto = false) }
            }) {
                Icon(Icons.Outlined.Remove, "Decrease fan speed")
            }
            SlimSlider(
                m.vehicle.fan.toFloat(),
                { n -> m.update { it.copy(fan = n.roundToInt(), auto = false) } },
                Modifier.weight(1f).semantics { contentDescription = "Fan speed" },
                valueRange = 0f..7f,
                steps = 6,
            )
            IconButton({ m.update { it.copy(fan = (it.fan + 1).coerceAtMost(7), auto = false) } }) {
                Icon(Icons.Outlined.Add, "Increase fan speed")
            }
        }
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, action: () -> Unit) {
    FilledTonalIconButton(
        action,
        Modifier.size(48.dp),
        colors =
            IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Panel,
                contentColor = Ink,
            ),
    ) {
        Icon(icon, label)
    }
}

@Composable
private fun SmallToggle(icon: ImageVector, label: String, selected: Boolean, action: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Switch) { action() }
            .semantics { stateDescription = if (selected) "On" else "Off" }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) Amber else Muted)
        Text(
            label,
            Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) Ink else Muted,
        )
    }
}

@Composable
private fun ActionToggle(icon: ImageVector, label: String, selected: Boolean, action: () -> Unit) {
    Column(
        Modifier.widthIn(min = 100.dp)
            .heightIn(min = 96.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Switch) { action() }
            .semantics { stateDescription = if (selected) "On" else "Off" }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = if (selected) Amber else Ink)
        Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
        Text(
            if (selected) "On" else "Off",
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Amber else Muted,
        )
    }
}

@Composable
private fun HeatControl(label: String, level: Int, action: () -> Unit) {
    Column(
        Modifier.widthIn(min = 144.dp)
            .heightIn(min = 96.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = "Change $label heat") { action() }
            .semantics { stateDescription = "Heat level $level of 3" }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.height(32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                CoIcons.SeatHeat,
                null,
                Modifier.size(28.dp),
                tint = if (level > 0) Amber else Muted,
            )
            LevelMarks(level, Modifier.padding(start = 8.dp).size(40.dp, 20.dp))
        }
        Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge)
        Text(
            listOf("Off", "Low", "Medium", "High")[level],
            style = MaterialTheme.typography.labelMedium,
            color = if (level > 0) Amber else Muted,
        )
    }
}

@Composable
private fun AssistantBar(
    m: CockpitModel,
    compact: Boolean,
    microphone: () -> Unit,
    utility: (String) -> Unit,
    conversation: () -> Unit,
) {
    val context = LocalContext.current
    val reduced =
        m.reduceMotion ||
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
    val orbit =
        if (m.recording && !reduced) {
            val transition = rememberInfiniteTransition(label = "Microphone listening")
            transition
                .animateFloat(
                    0f,
                    360f,
                    infiniteRepeatable(tween(1800, easing = LinearEasing)),
                    label = "Listening ring",
                )
                .value
        } else 0f
    var barOrigin by remember { mutableStateOf(Offset.Zero) }
    var micBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    Box(
        Modifier.fillMaxWidth().height(104.dp).onGloballyPositioned {
            barOrigin = it.positionInRoot()
        }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val bounds = micBounds
            val c = bounds?.center?.x?.minus(barOrigin.x) ?: (size.width / 2)
            val cy = bounds?.center?.y?.minus(barOrigin.y) ?: 48.dp.toPx()
            val radius = (bounds?.width?.div(2) ?: 40.dp.toPx()) + 4.dp.toPx()
            val top = cy - 24.dp.toPx()
            val bottom = size.height - 4.dp.toPx()
            val edge =
                Path().apply {
                    moveTo(0f, top + 8.dp.toPx())
                    cubicTo(
                        size.width * .14f,
                        top - 10.dp.toPx(),
                        size.width * .25f,
                        top + 16.dp.toPx(),
                        c - radius * 2.2f,
                        top + 2.dp.toPx(),
                    )
                    cubicTo(
                        c - radius * 1.15f,
                        top - 2.dp.toPx(),
                        c - radius,
                        cy - radius,
                        c,
                        cy - radius,
                    )
                    cubicTo(
                        c + radius,
                        cy - radius,
                        c + radius * 1.15f,
                        top - 2.dp.toPx(),
                        c + radius * 2.2f,
                        top + 2.dp.toPx(),
                    )
                    cubicTo(
                        size.width * .76f,
                        top + 18.dp.toPx(),
                        size.width * .88f,
                        top - 8.dp.toPx(),
                        size.width,
                        top + 5.dp.toPx(),
                    )
                }
            val fill =
                Path().apply {
                    addPath(edge)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
            drawPath(fill, Panel.copy(alpha = .45f))
            drawPath(edge, Amber.copy(alpha = .65f), style = Stroke(.7.dp.toPx()))
        }
        Row(
            Modifier.align(Alignment.CenterStart)
                .offset(y = 8.dp)
                .padding(start = if (compact) 12.dp else 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ m.navigate(Page.HOME) }, Modifier.size(48.dp).testTag("home-button")) {
                Icon(CoIcons.Home, "Home", Modifier.size(28.dp))
            }
            if (!compact) {
                TempQuick(m, true, utility)
                IconButton({ m.navigate(Page.CLIMATE) }) {
                    Icon(CoIcons.Fan, "Fan speed ${m.vehicle.fan}")
                }
                LevelMarks((m.vehicle.fan + 1) / 2, Modifier.size(40.dp, 20.dp), total = 4)
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.Center).width(if (compact) 200.dp else 250.dp),
        ) {
            FilledIconButton(
                { if (m.recording || m.busy || m.speaking) m.microphone() else microphone() },
                Modifier.size(80.dp)
                    .drawWithContent {
                        drawContent()
                        if (m.recording) {
                            val inset = 3.dp.toPx()
                            drawArc(
                                Amber,
                                orbit - 90f,
                                if (reduced) 360f else 100f,
                                false,
                                topLeft = Offset(-inset, -inset),
                                size =
                                    androidx.compose.ui.geometry.Size(
                                        size.width + 2 * inset,
                                        size.height + 2 * inset,
                                    ),
                                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    .onGloballyPositioned { micBounds = it.boundsInRoot() }
                    .testTag("microphone"),
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = Amber,
                        contentColor = Ground,
                    ),
            ) {
                Icon(
                    if (m.recording || m.busy || m.speaking) CoIcons.Stop else CoIcons.Mic,
                    if (m.recording) "Finish recording"
                    else if (m.busy || m.speaking) "Stop response" else "Speak",
                    Modifier.size(32.dp),
                )
            }
        }
        Row(
            Modifier.align(Alignment.CenterEnd)
                .offset(y = 8.dp)
                .padding(end = if (compact) 12.dp else 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ utility("Audio") }, Modifier.size(48.dp)) {
                Icon(if (m.volume == 0f) CoIcons.VolumeOff else CoIcons.Volume, "Volume controls")
            }
            if (!compact) {
                SmallToggle(CoIcons.Sync, "Sync", m.vehicle.sync) {
                    m.update {
                        it.copy(
                            sync = !it.sync,
                            passengerTemp = if (!it.sync) it.driverTemp else it.passengerTemp,
                            passengerAirflow =
                                if (!it.sync) it.driverAirflow else it.passengerAirflow,
                        )
                    }
                }
                TempQuick(m, false, utility)
            }
            IconButton(conversation, Modifier.size(48.dp).testTag("conversation-button")) {
                Icon(Icons.Outlined.Keyboard, "Type to NeatRide")
            }
        }
    }
}

@Composable
fun LevelMarks(level: Int, modifier: Modifier, total: Int = 3) {
    Canvas(modifier) {
        repeat(total) { i ->
            val x = size.width * i / total
            drawRoundRect(
                if (i < level) Amber else Hairline,
                topLeft = Offset(x, size.height * .22f),
                size =
                    androidx.compose.ui.geometry.Size(
                        size.width / total * .65f,
                        size.height * .56f,
                    ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlimSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
) {
    Slider(
        value,
        onValueChange,
        modifier.heightIn(min = 48.dp),
        valueRange = valueRange,
        steps = steps,
        thumb = { Box(Modifier.size(14.dp).background(Ink, CircleShape)) },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                drawLine(
                    Hairline,
                    Offset(0f, size.height / 2),
                    Offset(size.width, size.height / 2),
                    strokeWidth = size.height,
                    cap = StrokeCap.Round,
                )
                val fraction =
                    ((state.value - valueRange.start) /
                            (valueRange.endInclusive - valueRange.start))
                        .coerceIn(0f, 1f)
                drawLine(
                    Amber,
                    Offset(0f, size.height / 2),
                    Offset(size.width * fraction, size.height / 2),
                    strokeWidth = size.height,
                    cap = StrokeCap.Round,
                )
            }
        },
    )
}

@Composable
private fun TempQuick(m: CockpitModel, driver: Boolean, utility: (String) -> Unit) {
    TextButton(
        { utility(if (driver) "Driver temperature" else "Passenger temperature") },
        Modifier.heightIn(min = 48.dp),
    ) {
        Text(
            "${if(driver)m.vehicle.driverTemp else m.vehicle.passengerTemp}°",
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 28.sp, lineHeight = 35.sp),
        )
    }
}

@Composable
internal fun PagePicker(m: CockpitModel, page: Page) {
    var open by remember { mutableStateOf(false) }
    BackHandler(enabled = open) { open = false }
    Box {
        TextButton({ open = true }, Modifier.testTag("page-menu")) {
            Text(page.label, style = MaterialTheme.typography.headlineLarge, color = Ink)
            Icon(Icons.Outlined.ExpandMore, "Choose page", tint = Muted)
        }
        DropdownMenu(
            open,
            { open = false },
            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
        ) {
            Page.entries.forEach { destination ->
                DropdownMenuItem(
                    { Text(destination.label) },
                    {
                        open = false
                        m.navigate(destination)
                    },
                    modifier = Modifier.testTag("menu-${destination.name}"),
                    leadingIcon = { Icon(destination.icon(), null) },
                )
            }
        }
    }
}

/** Draw-only motion; no response/audio processing waits on animation frames. */
@Composable
internal fun rememberFlowPhase(active: Boolean, appReduced: Boolean = false): State<Float> {
    val context = LocalContext.current
    val reduced =
        appReduced ||
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
    if (!active || reduced) return remember { mutableFloatStateOf(0f) }
    val transition = rememberInfiniteTransition(label = "Cabin airflow")
    return transition.animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(1800, easing = LinearEasing)),
        label = "Flow direction",
    )
}
