package ai.sima.companion

import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.*
import org.maplibre.android.camera.*
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*

@Composable
fun DrivePage(m: CockpitModel, compact: Boolean, openConversation: () -> Unit) {
    val d = m.drive

    var modesOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val reduced =
        m.reduceMotion ||
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 54.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(CoIcons.Navigation, null, tint = Amber)
            PagePicker(m, Page.DRIVE)
            Text(
                "Simulated driving",
                Modifier.padding(start = 20.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Muted,
            )
            Spacer(Modifier.weight(1f))
            if (m.reply.isNotBlank())
                Box(
                    Modifier.padding(end = 16.dp).size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    OutlinedIconButton(openConversation, Modifier.size(38.4.dp)) {
                        Icon(
                            Icons.Outlined.ChatBubbleOutline,
                            "Assistant response",
                            Modifier.size(19.2.dp),
                        )
                    }
                }
            Box {
                TextButton({ modesOpen = true }, enabled = !m.busy && !m.recording) {
                    Text(m.function.label, color = Lavender)
                    Icon(Icons.Outlined.ExpandMore, null)
                }
                androidx.activity.compose.BackHandler(enabled = modesOpen) { modesOpen = false }
                DropdownMenu(
                    modesOpen,
                    { modesOpen = false },
                    properties = androidx.compose.ui.window.PopupProperties(focusable = false),
                ) {
                    Function.entries.forEach { f ->
                        DropdownMenuItem(
                            { Text(f.label) },
                            {
                                modesOpen = false
                                m.chooseFunction(f)
                            },
                        )
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (compact)
                Column(Modifier.fillMaxSize()) {
                    NavigationMap(m, Modifier.weight(1f).fillMaxWidth(), reduced) {
                        m.openPlaceSearch()
                    }
                    MiniPlayer(m)
                }
            else
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        LaneView(m, reduced, Modifier.weight(1f).fillMaxWidth())
                        MiniPlayer(m)
                    }
                    NavigationMap(m, Modifier.weight(2f).fillMaxHeight(), reduced) {
                        m.openPlaceSearch()
                    }
                }
            if (m.cameraVisible) CameraPanel(m, compact)
            if (m.placePickerOpen)
                PlaceSearchPanel(
                    m,
                    Modifier.align(Alignment.TopEnd)
                        .padding(12.dp)
                        .width(420.dp)
                        .heightIn(max = 520.dp),
                )
        }
    }
}

@Composable
private fun PlaceSearchPanel(m: CockpitModel, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = Panel) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (m.addingTripStop) "Add a stop" else "Find a place",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton({ m.closePlaceSearch() }) {
                    Icon(Icons.Outlined.Close, "Close place search")
                }
            }
            Column(Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState())) {
                if (m.roadRoute != null)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Keep current destination", Modifier.weight(1f))
                        Switch(m.addingTripStop, { m.addingTripStop = it })
                    }
                OutlinedTextField(
                    m.mapSearch,
                    { m.mapSearch = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Place or address") },
                    singleLine = true,
                )
                Button(
                    { m.searchPlaces() },
                    enabled = !m.mapBusy && m.mapSearch.trim().length >= 2,
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    Icon(Icons.Outlined.Search, null)
                    Text("Search places", Modifier.padding(start = 8.dp))
                }
                Text(
                    m.mapNotice,
                    Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                )
                if (m.mapBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (m.mapResults.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(m.nearestPlaces, { m.nearestPlaces = true }, { Text("Nearest") })
                        FilterChip(
                            !m.nearestPlaces,
                            { m.nearestPlaces = false },
                            { Text("Best match") },
                        )
                    }
                    Text(
                        "Straight-line distance from the car",
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                m.displayedPlaces.forEachIndexed { index, destination ->
                    TextButton(
                        {
                            m.routeTo(destination)
                            m.placePickerOpen = false
                        },
                        Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                "${index+1}. ${destination.name}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                destination.area,
                                style = MaterialTheme.typography.bodySmall,
                                color = Muted,
                            )
                            destination.distanceMeters?.let {
                                Text(
                                    String.format(
                                        java.util.Locale.US,
                                        "%.1f mi away",
                                        it / 1609.344,
                                    ),
                                    color = Amber,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
                if (m.mapSearch.isBlank() && m.mapResults.isEmpty() && !m.mapBusy) {
                    Text(
                        "Try a San Francisco destination",
                        style = MaterialTheme.typography.labelMedium,
                        color = Muted,
                    )
                    listOf(
                            Destination(
                                "Ferry Building",
                                "Embarcadero",
                                Geo.point(-122.3937, 37.7955),
                            ),
                            Destination(
                                "Golden Gate Park",
                                "San Francisco",
                                Geo.point(-122.4662, 37.7694),
                            ),
                            Destination(
                                "Palace of Fine Arts",
                                "Marina District",
                                Geo.point(-122.4484, 37.8024),
                            ),
                        )
                        .forEach { place ->
                            TextButton({
                                m.routeTo(place)
                                m.placePickerOpen = false
                            }) {
                                Icon(Icons.Outlined.Place, null)
                                Text(place.name, Modifier.padding(start = 8.dp))
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun LaneView(m: CockpitModel, reduced: Boolean, modifier: Modifier) {
    val d = m.drive
    val motion =
        animateFloatAsState(
            d.distance,
            if (reduced) snap() else tween(260, easing = LinearEasing),
            label = "Lane progress",
        )
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Panel.copy(alpha = .45f))) {
        Canvas(Modifier.fillMaxSize()) {
            val nearTurn = if (d.speed in 1..12 && d.gear == Gear.D) .6f else 0f
            val bend = nearTurn * size.width * .15f
            val center = size.width * .5f
            fun at(t: Float, lane: Float): Offset {
                val depth = t * t
                return Offset(
                    center +
                        bend * (1 - t).pow(2) +
                        lane * (size.width * .045f + size.width * .38f * depth),
                    size.height * (.27f + .73f * depth),
                )
            }
            val road =
                Path().apply {
                    val a = at(0f, -1f)
                    moveTo(a.x, a.y)
                    for (i in 1..30) {
                        val q = at(i / 30f, -1f)
                        lineTo(q.x, q.y)
                    }
                    for (i in 30 downTo 0) {
                        val q = at(i / 30f, 1f)
                        lineTo(q.x, q.y)
                    }
                    close()
                }
            drawPath(road, Color(0xFF343332))
            for (lane in listOf(-1f, 1f)) {
                val p = Path()
                for (i in 0..30) {
                    val q = at(i / 30f, lane)
                    if (i == 0) p.moveTo(q.x, q.y) else p.lineTo(q.x, q.y)
                }
                drawPath(
                    p,
                    if (d.running) Green.copy(alpha = .75f) else Hairline,
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "${d.speed}",
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
            )
            Text("mph", style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
        Image(
            painterResource(R.drawable.vehicle_rear),
            "Rear view of simulated ego vehicle",
            Modifier.align(Alignment.BottomCenter)
                .fillMaxHeight(.42f)
                .fillMaxWidth(.52f)
                .padding(bottom = 72.dp),
            contentScale = ContentScale.Fit,
        )
        Column(
            Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Gear.entries.forEach { gear ->
                TextButton(
                    {
                        m.updateDrive {
                            it.shift(gear)
                                .copy(
                                    running =
                                        m.roadRoute != null &&
                                            !it.arrived &&
                                            gear in listOf(Gear.D, Gear.R)
                                )
                        }
                    },
                    Modifier.size(48.dp).semantics {
                        contentDescription = "Select gear ${gear.name}"
                        selected = d.gear == gear
                    },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = if (d.gear == gear) Amber else Muted
                        ),
                ) {
                    Text(gear.name, style = MaterialTheme.typography.titleMedium)
                }
            }
            HorizontalDivider(Modifier.width(24.dp).padding(vertical = 8.dp), color = Hairline)
            IconButton({
                m.update {
                    it.copy(
                        headlights =
                            when (it.headlights) {
                                "Off" -> "Auto"
                                "Auto" -> "On"
                                else -> "Off"
                            }
                    )
                }
            }) {
                Icon(
                    CoIcons.Headlights,
                    "Headlights ${m.vehicle.headlights}. Tap to change",
                    tint = if (m.vehicle.headlights == "Off") Muted else Green,
                )
            }
            Text(m.vehicle.headlights, style = MaterialTheme.typography.labelSmall, color = Muted)
            IconButton({
                m.update {
                    it.copy(
                        wipers =
                            when (it.wipers) {
                                "Off" -> "Auto"
                                "Auto" -> "Low"
                                "Low" -> "High"
                                else -> "Off"
                            }
                    )
                }
            }) {
                Icon(
                    CoIcons.Wipers,
                    "Wipers ${m.vehicle.wipers}. Tap to change",
                    tint = if (m.vehicle.wipers == "Off") Muted else Ink,
                )
            }
            Text(m.vehicle.wipers, style = MaterialTheme.typography.labelSmall, color = Muted)
        }
        Text(
            m.vehicle.drivingBlockReason
                ?: if (d.running) "Simulated lane following"
                else if (m.roadRoute != null && d.arrived) "Destination reached"
                else "Choose a destination to drive",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
    }
}

@Composable
private fun NavigationMap(
    m: CockpitModel,
    modifier: Modifier,
    reduced: Boolean,
    search: () -> Unit,
) {
    val d = m.drive
    var recenter by remember { mutableIntStateOf(0) }
    Box(modifier.clip(RoundedCornerShape(20.dp))) {
        NativeRoadMap(m, Modifier.fillMaxSize(), recenter, reduced)
        Column(
            Modifier.align(Alignment.TopStart).padding(14.dp).widthIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(onClick = search, color = Panel, shape = RoundedCornerShape(12.dp)) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Search, null, tint = Amber)
                    Text(
                        "Where to?",
                        Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            Surface(color = Panel.copy(alpha = .96f), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    if (m.mapBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        if (m.roadRoute == null) "Choose a destination" else d.destination.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meters = (d.distance * 180).toInt()
                    val next = m.roadRoute?.steps?.firstOrNull { it.atMeters > meters + 5 }
                    Text(
                        if (m.roadRoute != null && d.arrived) "You have arrived"
                        else
                            next?.let {
                                "${it.instruction} in ${distanceLabel((it.atMeters-meters).coerceAtLeast(0))}"
                            }
                                ?: if (m.roadRoute != null) "Follow the route"
                                else "Real map · simulated position",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Ink,
                    )
                    if (m.roadRoute != null)
                        Text(
                            "${(d.remainingMeters/1609.344f).format(1)} mi remaining · ${max(1,((m.roadRoute?.seconds ?: 0)/60f * d.remainingMeters/(m.roadRoute?.meters ?: 1).coerceAtLeast(1)).roundToInt())} min",
                            style = MaterialTheme.typography.labelMedium,
                            color = Amber,
                        )
                    if (m.remainingStops.isNotEmpty()) {
                        Text(
                            "Then: " + m.remainingStops.joinToString(" → ") { it.name },
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                        )
                        TextButton({ m.continueTrip() }, enabled = !m.mapBusy) {
                            Text(if (d.arrived) "Continue trip" else "Skip this stop")
                        }
                    }
                    if (m.roadRoute != null)
                        TextButton({ m.openPlaceSearch(addStop = true) }) { Text("Add a stop") }
                    if (m.roadRoute != null || m.mapBusy)
                        TextButton({ m.requestCancelNavigation() }) {
                            Icon(Icons.Outlined.Close, null)
                            Text("Cancel navigation", Modifier.padding(start = 8.dp))
                        }
                    if (
                        m.mapNotice.startsWith("Routing unavailable") ||
                            m.mapNotice.startsWith("Search unavailable")
                    )
                        Text(m.mapNotice, style = MaterialTheme.typography.bodySmall, color = Amber)
                }
            }
        }
        FilledTonalIconButton(
            { recenter++ },
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 62.dp),
        ) {
            Icon(Icons.Outlined.MyLocation, "Recenter simulated position")
        }
        Text(
            "Routing: OSRM · Search: Photon · © OpenStreetMap",
            Modifier.align(Alignment.BottomStart)
                .background(Ground.copy(alpha = .8f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
        Text(
            "Simulated position · no live GPS",
            Modifier.align(Alignment.TopEnd)
                .padding(14.dp)
                .background(Ground.copy(alpha = .85f), RoundedCornerShape(6.dp))
                .padding(6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Muted,
        )
    }
}

internal fun Float.format(n: Int) = java.lang.String.format(java.util.Locale.US, "%.${n}f", this)

@Composable
private fun NativeRoadMap(m: CockpitModel, modifier: Modifier, recenter: Int, reduced: Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var follow by remember { mutableStateOf(false) }
    // Retain the actual rendered point when a simulation tick interrupts a frame.
    val displayedPosition = remember { arrayOfNulls<RoadPoint>(1) }
    val view = remember {
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply {
            onCreate(null)
            addOnDidFailLoadingMapListener { error = "Map unavailable. Check internet access." }
            getMapAsync { loaded ->
                map = loaded
                loaded.uiSettings.apply {
                    isLogoEnabled = false
                    isAttributionEnabled = true
                    setAttributionMargins(8, 0, 8, 8)
                    attributionGravity = android.view.Gravity.BOTTOM or android.view.Gravity.RIGHT
                }
                loaded.cameraPosition =
                    CameraPosition.Builder()
                        .target(LatLng(m.startLatitude, m.startLongitude))
                        .zoom(12.5)
                        .tilt(0.0)
                        .build()
                loaded.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE)
                        follow = false
                }
                loaded.setStyle("https://tiles.openfreemap.org/styles/dark") { style ->
                    // Preserve provider geometry and zoom hierarchy; tune label/road contrast for
                    // the cockpit.
                    style.layers.filterIsInstance<SymbolLayer>().forEach {
                        it.setProperties(
                            textColor("#C4BAB0"),
                            textHaloColor("#191817"),
                            textHaloWidth(1f),
                        )
                    }
                    style.layers
                        .filterIsInstance<LineLayer>()
                        .filter {
                            it.id in
                                setOf(
                                    "highway_minor",
                                    "highway_major_inner",
                                    "highway_motorway_inner",
                                )
                        }
                        .forEach { it.setProperties(lineColor("#55514B")) }
                    style.addSource(
                        GeoJsonSource(
                            "neatride-route",
                            FeatureCollection.fromFeatures(emptyArray<Feature>()),
                        )
                    )
                    style.addLayer(
                        LineLayer("neatride-route-outline", "neatride-route")
                            .withProperties(
                                lineColor("#1C1918"),
                                lineWidth(11f),
                                lineCap(Property.LINE_CAP_ROUND),
                                lineJoin(Property.LINE_JOIN_ROUND),
                            )
                    )
                    style.addLayer(
                        LineLayer("neatride-road-route", "neatride-route")
                            .withProperties(
                                lineColor("#F3B260"),
                                lineWidth(7f),
                                lineCap(Property.LINE_CAP_ROUND),
                                lineJoin(Property.LINE_JOIN_ROUND),
                            )
                    )
                    style.addSource(
                        GeoJsonSource(
                            "neatride-destination",
                            FeatureCollection.fromFeatures(emptyArray<Feature>()),
                        )
                    )
                    style.addLayer(
                        CircleLayer("neatride-destination-marker", "neatride-destination")
                            .withProperties(
                                circleColor("#F3B260"),
                                circleRadius(10f),
                                circleStrokeColor("#1C1918"),
                                circleStrokeWidth(3f),
                            )
                    )
                    style.addSource(
                        GeoJsonSource(
                            "neatride-position",
                            FeatureCollection.fromFeatures(emptyArray<Feature>()),
                        )
                    )
                    style.addLayer(
                        CircleLayer("neatride-car-position", "neatride-position")
                            .withProperties(
                                circleColor("#F5F0E7"),
                                circleRadius(7f),
                                circleStrokeColor("#F3B260"),
                                circleStrokeWidth(3f),
                            )
                    )
                    ready = true
                    error = ""
                }
            }
        }
    }
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            view.onPause()
            view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(ready, m.routeVersion) {
        if (ready) {
            val points =
                if (m.roadRoute == null) emptyList()
                else m.drive.route.map { Point.fromLngLat(Geo.longitude(it), Geo.latitude(it)) }
            map?.style
                ?.getSourceAs<GeoJsonSource>("neatride-route")
                ?.setGeoJson(
                    FeatureCollection.fromFeatures(
                        if (points.size >= 2)
                            arrayOf(Feature.fromGeometry(LineString.fromLngLats(points)))
                        else emptyArray<Feature>()
                    )
                )
            displayedPosition[0] = null
            follow = m.roadRoute != null
            map?.style
                ?.getSourceAs<GeoJsonSource>("neatride-destination")
                ?.setGeoJson(
                    FeatureCollection.fromFeatures(
                        if (points.isNotEmpty()) arrayOf(Feature.fromGeometry(points.last()))
                        else emptyArray<Feature>()
                    )
                )
            if (points.size >= 2) {
                val p = DemoRoads.sample(m.drive.route, m.drive.distance)
                map?.moveCamera(
                    CameraUpdateFactory.newLatLngZoom(
                        LatLng(Geo.latitude(p), Geo.longitude(p)),
                        15.0,
                    )
                )
            }
        }
    }
    DisposableEffect(ready, m.routeVersion, m.drive.distance, reduced) {
        val target = DemoRoads.sample(m.drive.route, m.drive.distance)
        val previous = displayedPosition[0] ?: target
        val animator =
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (reduced) 0 else 240
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { a ->
                    if (ready) {
                        val f = a.animatedValue as Float
                        val p =
                            RoadPoint(
                                previous.x + (target.x - previous.x) * f,
                                previous.y + (target.y - previous.y) * f,
                            )
                        displayedPosition[0] = p
                        val pos = LatLng(Geo.latitude(p), Geo.longitude(p))
                        map?.style
                            ?.getSourceAs<GeoJsonSource>("neatride-position")
                            ?.setGeoJson(
                                Feature.fromGeometry(Point.fromLngLat(pos.longitude, pos.latitude))
                            )
                        // One frame clock drives both layers; no competing camera animation.
                        if (follow) map?.moveCamera(CameraUpdateFactory.newLatLng(pos))
                    }
                }
                if (ready) start()
            }
        onDispose { animator.cancel() }
    }
    LaunchedEffect(ready, m.routeVersion) {
        if (ready && m.roadRoute == null) {
            val p = DemoRoads.sample(m.drive.route, m.drive.distance)
            map?.moveCamera(
                CameraUpdateFactory.newLatLng(LatLng(Geo.latitude(p), Geo.longitude(p)))
            )
        }
    }
    LaunchedEffect(recenter) {
        if (recenter > 0 && ready) {
            val p = displayedPosition[0] ?: DemoRoads.sample(m.drive.route, m.drive.distance)
            map?.cancelTransitions()
            map?.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(Geo.latitude(p), Geo.longitude(p)))
                        .zoom(15.0)
                        .bearing(0.0)
                        .tilt(0.0)
                        .padding(0.0, 0.0, 0.0, 0.0)
                        .build()
                )
            )
            follow = true
        }
    }
    Box(modifier) {
        AndroidView({ view }, Modifier.fillMaxSize())
        if (!ready || error.isNotBlank())
            Text(
                error.ifBlank { "Loading map…" },
                Modifier.align(Alignment.Center).background(Panel).padding(16.dp),
                color = Muted,
            )
    }
}

internal fun distanceLabel(meters: Int): String =
    if (meters < 250) "${((meters*3.28084f/10).roundToInt()*10).coerceAtLeast(10)} ft"
    else "${(meters/1609.344f).format(1)} mi"
