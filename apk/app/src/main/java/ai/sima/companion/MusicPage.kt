package ai.sima.companion

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.*

@Composable
fun MusicPage(m: CockpitModel, compact: Boolean) {
    val player = m.music
    var showCredits by remember { mutableStateOf(false) }
    @Composable
    fun Player(modifier: Modifier) {
        Column(
            modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(player.title, style = MaterialTheme.typography.headlineLarge)
            Text(
                player.artists[player.index],
                Modifier.padding(top = 8.dp),
                color = Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${time(player.position)} / ${time(player.duration)}",
                Modifier.padding(top = 24.dp),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = Muted,
            )
            SlimSlider(
                player.position,
                { player.seek(it) },
                Modifier.fillMaxWidth().semantics { contentDescription = "Track position" },
                valueRange = 0f..player.duration.coerceAtLeast(1f),
            )
            Row(
                Modifier.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                IconButton({ player.skip(-1) }) {
                    Icon(Icons.Outlined.SkipPrevious, "Previous track", Modifier.size(30.dp))
                }
                FilledIconButton({ player.toggle() }, Modifier.size(72.dp)) {
                    Icon(
                        if (player.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        if (player.playing) "Pause music" else "Play music",
                        Modifier.size(36.dp),
                    )
                }
                IconButton({ player.skip(1) }) {
                    Icon(Icons.Outlined.SkipNext, "Next track", Modifier.size(30.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(CoIcons.Volume, null)
                SlimSlider(
                    player.volume,
                    { player.changeVolume(it) },
                    Modifier.widthIn(max = 280.dp).semantics {
                        contentDescription = "Music volume"
                    },
                )
            }
            if (player.error.isNotBlank()) Text(player.error, color = Amber)
            Text(
                "Music mutes while you speak or Palette IVI replies.",
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
        }
    }
    @Composable
    fun Library(modifier: Modifier) {
        Column(modifier.padding(24.dp)) {
            Text("Your listening room", style = MaterialTheme.typography.titleLarge)
            player.titles.forEachIndexed { i, title ->
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = 76.dp)
                        .clickable { player.select(i) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (player.index == i && player.playing) Icons.Outlined.GraphicEq
                        else CoIcons.Music,
                        null,
                        tint = if (player.index == i) Amber else Muted,
                    )
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${player.genres[i]} · ${player.artists[i]}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                        )
                    }
                    if (player.index == i)
                        Text(
                            if (player.playing) "Playing" else "Selected",
                            style = MaterialTheme.typography.labelMedium,
                            color = Amber,
                        )
                }
                HorizontalDivider(color = Hairline.copy(alpha = .5f), thickness = .5.dp)
            }
            Text(
                "Local playback · no streaming account required",
                Modifier.padding(top = 24.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            TextButton(onClick = { showCredits = true }) { Text("Music credits") }
        }
    }
    if (showCredits)
        AlertDialog(
            onDismissRequest = { showCredits = false },
            title = { Text("Music credits") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Airport Lounge\nKevin MacLeod (incompetech.com)\nLicensed under Creative Commons Attribution 4.0\nhttps://creativecommons.org/licenses/by/4.0/\n\nHappiness\nScott Buckley — www.scottbuckley.com.au\nReleased under CC BY 4.0\nhttps://creativecommons.org/licenses/by/4.0/\n\nNight Life\nHolizna — Retro Wave collection\nPublic domain (CC0)\nhttps://opengameart.org/content/retro-wave-collection\n\nFull, unmodified recordings.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showCredits = false }) { Text("Done") } },
        )
    if (compact)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Player(Modifier.fillMaxWidth())
            Library(Modifier.fillMaxWidth())
        }
    else
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(.32f).fillMaxHeight().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    val radius = size.minDimension * .44f
                    drawCircle(Panel, radius)
                    repeat(7) {
                        drawCircle(
                            Hairline.copy(alpha = .35f),
                            radius * (.35f + it * .09f),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                    drawCircle(if (player.playing) Amber else Lavender, radius * .28f)
                    drawCircle(Ground, radius * .05f)
                    drawLine(
                        Ink.copy(alpha = .3f),
                        Offset(center.x - radius * .75f, center.y - radius * .5f),
                        Offset(center.x + radius * .75f, center.y + radius * .5f),
                        1.dp.toPx(),
                    )
                }
            }
            Player(Modifier.weight(.38f))
            Library(Modifier.weight(.30f))
        }
}

private fun time(s: Float) = "${s.toInt()/60}:${(s.toInt()%60).toString().padStart(2,'0')}"

@Composable
internal fun ConsoleUtility(m: CockpitModel, kind: String, close: () -> Unit, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = Panel, tonalElevation = 2.dp) {
        Column(Modifier.width(328.dp).padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    kind,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(close) { Icon(Icons.Outlined.Close, "Close $kind controls") }
            }
            if (kind == "Driver temperature" || kind == "Passenger temperature") {
                val driver = kind == "Driver temperature"
                val temperature = if (driver) m.vehicle.driverTemp else m.vehicle.passengerTemp
                Text("$temperature°F", style = MaterialTheme.typography.headlineLarge)
                SlimSlider(
                    temperature.toFloat(),
                    { n -> m.temperature(driver, n.roundToInt() - temperature) },
                    Modifier.fillMaxWidth().semantics { contentDescription = kind },
                    valueRange = 60f..86f,
                    steps = 25,
                )
                TextButton({
                    m.navigate(Page.CLIMATE)
                    close()
                }) {
                    Icon(CoIcons.Fan, null)
                    Text("Open climate", Modifier.padding(start = 8.dp))
                }
            } else if (kind == "Music") {
                Text(m.music.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    m.music.artists[m.music.index],
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    IconButton({ m.music.skip(-1) }) {
                        Icon(Icons.Outlined.SkipPrevious, "Previous track")
                    }
                    FilledIconButton({ m.music.toggle() }) {
                        Icon(
                            if (m.music.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            if (m.music.playing) "Pause music" else "Play music",
                        )
                    }
                    IconButton({ m.music.skip(1) }) { Icon(Icons.Outlined.SkipNext, "Next track") }
                }
                TextButton(
                    {
                        m.navigate(Page.MUSIC)
                        close()
                    },
                    Modifier.align(Alignment.End),
                ) {
                    Text("Open music library")
                    Icon(Icons.Outlined.ChevronRight, null)
                }
            } else {
                Text("Assistant volume", style = MaterialTheme.typography.labelLarge)
                SlimSlider(
                    m.volume,
                    {
                        m.volume = it
                        m.saveAudio()
                    },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Assistant volume" },
                )
                Text("Music volume", style = MaterialTheme.typography.labelLarge)
                SlimSlider(
                    m.music.volume,
                    { m.music.changeVolume(it) },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Music volume" },
                )
                TextButton({
                    m.volume = if (m.volume == 0f) .65f else 0f
                    m.saveAudio()
                }) {
                    Icon(if (m.volume == 0f) CoIcons.Volume else CoIcons.VolumeOff, null)
                    Text(
                        if (m.volume == 0f) "Unmute assistant" else "Mute assistant",
                        Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun MiniPlayer(m: CockpitModel) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clickable { m.navigate(Page.MUSIC) }.padding(start = 12.dp)) {
            Text(
                m.music.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                m.music.artists[m.music.index],
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
        }
        IconButton({ m.music.skip(-1) }) { Icon(Icons.Outlined.SkipPrevious, "Previous track") }
        IconButton({ m.music.toggle() }) {
            Icon(
                if (m.music.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                if (m.music.playing) "Pause music" else "Play music",
                tint = Amber,
            )
        }
        IconButton({ m.music.skip(1) }) { Icon(Icons.Outlined.SkipNext, "Next track") }
    }
}
