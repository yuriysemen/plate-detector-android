package com.github.yuriysemen.resipark.monitor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.HearingDisabled
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.json.JSONObject

private val GREEN = Color(0xFF00E676)
private val RED = Color(0xFFFF1744)
private val YELLOW = Color(0xFFFFEA00)
private val AMBER = Color(0xFFFFB300)
private val BLUE = Color(0xFF42A5F5)

/**
 * The live view of one gate (REQ-048 §3–§6a): the detection frame fills the whole screen
 * (double-tap: whole frame / fill). The buttons and the gate status are all at the top, on a dark
 * gradient, so the lower part of the picture, where the plate usually is, stays clear.
 */
@Composable
fun LiveScreen(onBack: () -> Unit) {
    val conn by MonitorRuntime.connection.collectAsState()
    val c = conn ?: return
    val link by c.link.collectAsState()
    val status by c.status.collectAsState()
    val frame by c.frame.collectAsState()
    val fps by c.fps.collectAsState()
    val listen by MonitorRuntime.listen.collectAsState()
    val now by MonitorRuntime.now.collectAsState()
    val context = LocalContext.current
    var lastResult by remember { mutableStateOf<String?>(null) }
    var talking by remember { mutableStateOf(false) }
    var fill by remember { mutableStateOf(true) }

    // Frames only while the live view is on screen; audio doesn't depend on it.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(c, lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) c.setVideo(true)
            if (e == Lifecycle.Event.ON_STOP) c.setVideo(false)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) c.setVideo(true)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(c) { c.results.collect { lastResult = it } }
    LaunchedEffect(lastResult) { if (lastResult != null) { delay(5_000); lastResult = null } }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val s = status
    val gateName = s?.optString("gateName")?.takeIf { it.isNotEmpty() } ?: MonitorRuntime.gateName()
    val connected = link.phase == LinkPhase.CONNECTED
    val mayControl = connected && s?.optBoolean("mayControl") == true
    // The gate's "Listen" and "Talk back" settings for this monitor: off hides that button.
    val mayListen = MonitorRuntime.listenAllowed(s)
    val mayTalk = MonitorRuntime.talkAllowed(s)
    // Talk back switched off while Hold to talk is held: the button leaves the screen mid-press,
    // so end the talk here (its gesture is cancelled and won't).
    LaunchedEffect(mayTalk) {
        if (!mayTalk && talking) {
            MonitorRuntime.onTalkReleased()
            talking = false
        }
    }
    val live = connected && s?.optBoolean("video") == true

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { fill = !fill }) }
    ) {
        VideoView(frame, live, fill, Modifier.fillMaxSize())

        // ---- Top: name, link, buttons, answers, then gate status, alerts, recent plates ----
        // Everything sits at the top, so the lower part of the picture, where the plate of a car
        // at the gate usually is, stays clear.
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 4.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(gateName, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        when (link.phase) {
                            LinkPhase.CONNECTED -> "Connected · %.0f fps".format(fps)
                            LinkPhase.CONNECTING -> "Connecting…"
                            LinkPhase.RECONNECTING -> "Reconnecting… " + (link.detail ?: "")
                        },
                        color = if (connected) GREEN else AMBER,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // "alarm" false: the gate has its siren switched off (REQ-049). Missing (older gate) = on.
                if (mayControl && s?.optBoolean("alarm", true) == true && s.optBoolean("siren")) {
                    Button(
                        onClick = { c.sirenOff() },
                        colors = ButtonDefaults.buttonColors(containerColor = RED, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) { Text("Siren off", fontWeight = FontWeight.Bold) }
                }

                // Row 1: Listen | Hold to talk, each only if the gate allows it for this monitor
                if (mayListen || mayTalk) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (mayListen) {
                        val on = listen.listening(now)
                        val left = listen.secondsLeft(now)
                        Button(
                            onClick = { MonitorRuntime.onListenButton() },
                            enabled = connected,
                            colors = if (on) ButtonDefaults.buttonColors(containerColor = GREEN, contentColor = Color.Black)
                            else ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.2f), contentColor = Color.White),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Icon(if (on) Icons.Default.Hearing else Icons.Default.HearingDisabled, null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                when {
                                    left != null -> "Listening · $left s"
                                    on -> "Listening"
                                    else -> "Listen: off"
                                }
                            )
                        }
                        if (left != null) {
                            TextButton(onClick = { MonitorRuntime.stopListening() }) { Text("Stop", color = Color.White) }
                        }
                    }

                    if (mayTalk) {
                        val busy = s?.optBoolean("talkBusy") == true
                        Box(
                            Modifier
                                .weight(1f)
                                .height(48.dp)
                                .background(
                                    when {
                                        talking -> RED
                                        !connected || busy -> Color(0xFF424242).copy(alpha = 0.8f)
                                        else -> BLUE
                                    },
                                    RoundedCornerShape(24.dp)
                                )
                                .pointerInput(connected, busy) {
                                    awaitEachGesture {
                                        awaitFirstDown()
                                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                            PackageManager.PERMISSION_GRANTED
                                        if (!granted) {
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            waitForUpOrCancellation()
                                            return@awaitEachGesture
                                        }
                                        if (!connected || busy) {
                                            waitForUpOrCancellation(); return@awaitEachGesture
                                        }
                                        talking = MonitorRuntime.onTalkPressed()
                                        waitForUpOrCancellation()
                                        MonitorRuntime.onTalkReleased()
                                        talking = false
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Mic, null, tint = Color.White)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        talking -> "Speaking…"
                                        busy -> "Busy"
                                        else -> "Hold to talk"
                                    },
                                    color = Color.White, fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Row 2: Open gate | Close now
                if (mayControl) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { c.open() },
                            colors = ButtonDefaults.buttonColors(containerColor = GREEN, contentColor = Color.Black),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("Open gate", fontWeight = FontWeight.Bold) }
                        Button(
                            onClick = { c.close() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.2f), contentColor = Color.White),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("Close now") }
                    }
                } else if (connected && s != null) {
                    Text("This monitor may only watch and listen.", color = Color.White, style = MaterialTheme.typography.bodySmall)
                }

                lastResult?.let { Text(it, color = AMBER, fontWeight = FontWeight.Bold) }
                if ((mayListen || mayTalk) && s?.optString("audio") == "no_permission") {
                    Text("The gate phone has no microphone permission: no gate audio.", color = AMBER, style = MaterialTheme.typography.bodySmall)
                }
                if (talking) Text("Speaking… release to stop", color = BLUE, style = MaterialTheme.typography.bodySmall)
                if (mayTalk && s?.optBoolean("talkBusy") == true && !talking) {
                    Text("Another monitor is talking", color = Color.White, style = MaterialTheme.typography.bodySmall)
                }

                s?.let { GateStatusOverlay(it) }
            }
        }

        if (!live) {
            Text(
                when {
                    !connected -> ""
                    frame == null -> "No video yet"
                    else -> "No video: the gate app is not in front"
                },
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }

}

/**
 * The detection frame with the plate boxes and numbers drawn on it. [fill]: centre-cropped to fill
 * the screen (boxes follow the same mapping); otherwise the whole frame, letterboxed.
 */
@Composable
private fun VideoView(frame: FrameUi?, live: Boolean, fill: Boolean, modifier: Modifier) {
    if (frame == null) return
    val image = remember(frame.seq) { frame.bitmap.asImageBitmap() }
    Canvas(modifier) {
        val scale = if (fill) maxOf(size.width / frame.width, size.height / frame.height)
        else minOf(size.width / frame.width, size.height / frame.height)
        val w = frame.width * scale
        val h = frame.height * scale
        val ox = (size.width - w) / 2
        val oy = (size.height - h) / 2
        drawImage(
            image,
            dstOffset = IntOffset(ox.toInt(), oy.toInt()),
            dstSize = IntSize(w.toInt(), h.toInt()),
            alpha = if (live) 1f else 0.4f
        )
        val paint = android.graphics.Paint().apply {
            textSize = 16.dp.toPx(); isAntiAlias = true; isFakeBoldText = true
            setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK)
        }
        frame.boxes.forEach { b ->
            val col = when (b.colour) { 'g' -> GREEN; 'r' -> RED; else -> YELLOW }
            val tl = Offset(ox + b.l * scale, oy + b.t * scale)
            drawRect(col, tl, Size((b.r - b.l) * scale, (b.b - b.t) * scale), style = Stroke(3.dp.toPx()))
            if (b.plate.isNotEmpty()) {
                paint.color = android.graphics.Color.argb(255, (col.red * 255).toInt(), (col.green * 255).toInt(), (col.blue * 255).toInt())
                drawContext.canvas.nativeCanvas.drawText(b.plate, tl.x, tl.y - 6.dp.toPx(), paint)
            }
        }
    }
}

/** Gate state, countdown, controller link, siren, alerts and the recent plates (REQ-048 §6). */
@Composable
private fun GateStatusOverlay(s: JSONObject, modifier: Modifier = Modifier) {
    // A dark panel behind the text: the picture under it can be bright.
    Column(
        modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val gate = s.optString("gate", "?")
        Text(
            "GATE $gate",
            fontWeight = FontWeight.Bold,
            color = when (gate) { "CLOSED" -> GREEN; "OPEN", "OPENING", "CLOSING" -> AMBER; else -> RED },
            style = MaterialTheme.typography.titleMedium
        )
        val countdown = s.optInt("autoCloseInS", -1)
        if (countdown >= 0) Text("Closes in $countdown s", color = Color.White, style = MaterialTheme.typography.bodySmall)
        if (!s.optBoolean("controllerOnline", true)) {
            Text("Gate controller offline (${s.optString("link")})", color = RED, style = MaterialTheme.typography.bodySmall)
        }
        if (s.optBoolean("everyCar")) Text("Every car allowed", color = AMBER, style = MaterialTheme.typography.bodySmall)
        if (s.optBoolean("alarm", true) && s.optBoolean("siren")) Text("SIREN ON", color = RED, fontWeight = FontWeight.Bold)
        if (s.optBoolean("talking")) Text("You are speaking at the gate", color = BLUE, style = MaterialTheme.typography.bodySmall)
        val alerts = s.optJSONArray("alerts")
        if (alerts != null) for (i in 0 until alerts.length()) {
            Text("⚠ " + alerts.getString(i), color = RED, style = MaterialTheme.typography.bodyMedium)
        }
        val recent = s.optJSONArray("recent")
        if (recent != null && recent.length() > 0) {
            Spacer(Modifier.size(4.dp))
            Text("Recent plates", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
            for (i in 0 until recent.length()) {
                val r = recent.getJSONObject(i)
                val (label, col) = when (r.optString("decision")) {
                    "AUTO_ACCEPTED" -> "allowed" to GREEN
                    "ACCEPTED_MANUALLY" -> "let in by hand" to GREEN
                    "REJECTED" -> "not allowed" to RED
                    "FOLLOWED_IN" -> "came in behind" to AMBER
                    "LET_IN_BY_REMOTE" -> "let in by remote" to AMBER
                    else -> r.optString("decision") to Color.White
                }
                val time = android.text.format.DateFormat.format("HH:mm", r.optLong("t"))
                val detail = r.optString("detail").takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                Text("$time  ${r.optString("plate")}  $label$detail", color = col, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
