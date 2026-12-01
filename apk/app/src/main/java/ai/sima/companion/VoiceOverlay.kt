package ai.sima.companion

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun VoiceOverlay(m: CockpitModel, modifier: Modifier = Modifier, reducedMotion: Boolean = false) {
    val active = m.recording || m.busy || m.speaking || m.awaitingFollowUp
    LaunchedEffect(active) {
        if (!active) {
            delay(1800)
            m.voiceOverlay = false
        }
    }
    val phase =
        when {
            m.voicePhase == "Preparing microphone" -> "Preparing microphone"
            m.recording && m.voicePhase == "Transcribing" -> "Transcribing"
            m.recording -> "Listening"
            m.speaking -> m.voicePhase
            m.busy -> if (m.voicePhase == "Transcribing") "Transcribing" else "Thinking"
            m.awaitingFollowUp -> "Your turn"
            else -> "Ready"
        }
    val pulse =
        if (active && !reducedMotion) {
            val transition = rememberInfiniteTransition(label = "Assistant activity")
            transition
                .animateFloat(
                    .35f,
                    1f,
                    infiniteRepeatable(tween(900), RepeatMode.Reverse),
                    label = "Activity opacity",
                )
                .value
        } else 1f
    Surface(
        modifier.drawWithContent {
            drawContent()
            if (m.recording) {
                val inset = 5.dp.toPx()
                val outline =
                    Path().apply {
                        addRoundRect(
                            RoundRect(
                                inset,
                                inset,
                                size.width - inset,
                                size.height - inset,
                                CornerRadius(22.dp.toPx()),
                            )
                        )
                    }
                drawPath(outline, Amber.copy(alpha = .08f * pulse), style = Stroke(12.dp.toPx()))
                drawPath(outline, Amber.copy(alpha = .20f * pulse), style = Stroke(6.dp.toPx()))
                drawPath(
                    outline,
                    Amber.copy(alpha = .55f + .4f * pulse),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        },
        shape = RoundedCornerShape(24.dp),
        color = Panel,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(32.dp)) {
                    if (m.recording) {
                        for (i in 0..4) {
                            val height =
                                size.height *
                                    (.15f + m.microphoneLevel * (if (i % 2 == 0) .65f else .9f))
                            val x = size.width * (i + 1) / 6
                            drawLine(
                                Amber,
                                Offset(x, (size.height - height) / 2),
                                Offset(x, (size.height + height) / 2),
                                3.dp.toPx(),
                                StrokeCap.Round,
                            )
                        }
                    } else drawCircle(Amber.copy(alpha = pulse), radius = 6.dp.toPx())
                }
                Text(
                    phase,
                    Modifier.weight(1f).padding(start = 12.dp).semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                if (active) TextButton({ m.stop() }) { Text("Stop") }
                IconButton({ m.closeVoiceConversation() }) {
                    Icon(Icons.Outlined.Close, "End voice conversation")
                }
            }
            Column(
                Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (m.transcript.isNotBlank())
                    Surface(
                        Modifier.align(Alignment.End).fillMaxWidth(.88f),
                        color = Ground,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(
                                if (m.recording) "You · provisional" else "You",
                                color = Muted,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                m.transcript,
                                style =
                                    if (m.largeCaptions) MaterialTheme.typography.headlineSmall
                                    else MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                if (m.recording && m.transcript.isBlank())
                    Text(
                        if (m.awaitingFollowUp) "Anything else? I’m listening."
                        else if (m.deviceAudio)
                            "Listening on M6. Your message sends after a short pause."
                        else if (m.liveCaptions) "Speak naturally. Captions update as you talk."
                        else "Listening. Your message sends after a short pause.",
                        color = Muted,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                val answer =
                    if (m.speaking && m.speakingText.isNotBlank()) m.speakingText else m.reply
                if (answer.isNotBlank())
                    Column(Modifier.fillMaxWidth(.95f).padding(4.dp)) {
                        Text(
                            if (m.speaking) "NeatRide · speaking" else "NeatRide",
                            color = Amber,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            answer,
                            style =
                                if (m.largeCaptions) MaterialTheme.typography.headlineSmall
                                else MaterialTheme.typography.bodyLarge,
                        )
                    }
            }
            if (m.metrics.isNotBlank())
                Text(
                    m.metrics,
                    Modifier.padding(top = 12.dp),
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall,
                )
            if (m.recording)
                Text(
                    "Sends automatically after a pause · Tap again to send now · 20-second limit",
                    Modifier.padding(top = 12.dp),
                    color = Muted,
                    style = MaterialTheme.typography.labelMedium,
                )
        }
    }
}
