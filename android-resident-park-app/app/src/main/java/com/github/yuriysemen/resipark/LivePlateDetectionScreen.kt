package com.github.yuriysemen.resipark

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import androidx.core.content.edit
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import kotlin.time.Duration.Companion.milliseconds
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.yuriysemen.resipark.gate.GatePanel
import com.github.yuriysemen.resipark.gate.RecentPlatesBox
import com.github.yuriysemen.resipark.gate.allows
import com.github.yuriysemen.resipark.gate.GateViewModel

// ------------------------
// Model listing & prefs
// ------------------------

private object ModelPrefs {
    private const val PREFS = "model_prefs"
    private const val KEY_EXTERNAL_URIS = "external_model_uris"
    private const val KEY_SHOW_LABELS = "show_class_labels"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun externalId(uriString: String) = "external:$uriString"

    fun externalIdForUri(uriString: String) = externalId(uriString)

    fun getExternalUris(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_EXTERNAL_URIS, emptySet())?.toSet().orEmpty()

    fun removeExternalUri(context: Context, uriString: String) {
        val updated = getExternalUris(context).toMutableSet()
        updated.remove(uriString)
        prefs(context).edit { putStringSet(KEY_EXTERNAL_URIS, updated) }
    }

    // conf per model, default 0.5
    private fun confKey(id: String) = "conf_$id"

    fun getConf(context: Context, id: String): Float =
        prefs(context).getFloat(confKey(id), 0.5f)

    fun setConf(context: Context, id: String, conf: Float) {
        prefs(context).edit { putFloat(confKey(id), conf) }
    }

    fun clearConf(context: Context, id: String) {
        prefs(context).edit { remove(confKey(id)) }
    }

    fun getShowLabels(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_LABELS, false)

    fun setShowLabels(context: Context, show: Boolean) {
        prefs(context).edit { putBoolean(KEY_SHOW_LABELS, show) }
    }

    private const val KEY_SCAN_INTERVAL_MS = "scan_interval_ms"
    const val DEFAULT_SCAN_INTERVAL_MS = 1000

    fun getScanIntervalMs(context: Context): Int =
        prefs(context).getInt(KEY_SCAN_INTERVAL_MS, DEFAULT_SCAN_INTERVAL_MS)

    fun setScanIntervalMs(context: Context, ms: Int) {
        prefs(context).edit { putInt(KEY_SCAN_INTERVAL_MS, ms) }
    }

    private const val KEY_PLATE_AUTO_EXPOSURE = "plate_auto_exposure"

    fun getPlateAutoExposure(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLATE_AUTO_EXPOSURE, true)

    fun setPlateAutoExposure(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_PLATE_AUTO_EXPOSURE, enabled) }
    }
}

private fun availableModels(context: Context): List<ModelSpec> =
    listAssetModels(context).filter { PlateDetector.isValidModel(context, it.source) }

private fun listAssetModels(context: Context): List<ModelSpec> {
    fun listTflite(dir: String?): List<Pair<String, String>> {
        // returns list of (fileName, assetPath)
        return try {
            val files = context.assets.list(dir ?: "").orEmpty()
            files
                .filter { it.endsWith(".tflite", ignoreCase = true) }
                .sorted()
                .map { file ->
                    val path = if (dir.isNullOrEmpty()) file else "$dir/$file"
                    file to path
                }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // Only assets/models/ is a candidate source — scanning the whole assets root risks picking
    // up an unrelated .tflite bundled by a dependency (e.g. ML Kit's internal OCR models) when
    // no real model has been bundled (see PlateDetector.isValidModel, the second safety net).
    val all = listTflite("models")
        .distinctBy { it.second }

    return all.map { (fileName, assetPath) ->
        val base = fileName.substringBeforeLast(".")
        val descPath = assetPath.substringBeforeLast(".") + ".txt"
        val id = "asset:$base"
        ModelSpec(
            id = id,
            title = base,
            source = ModelSource.Asset(assetPath),
            coordFormat = CoordFormat.XYXY_SCORE_CLASS,
            conf = ModelPrefs.getConf(context, id),
            description = readAssetDescription(context, descPath),
            origin = ModelOrigin.DEFAULT
        )
    }
}

private fun readAssetDescription(context: Context, path: String): String? {
    return runCatching {
        context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8).trim() }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}

private val cocoClassNames = listOf(
    "person",
    "bicycle",
    "car",
    "motorcycle",
    "airplane",
    "bus",
    "train",
    "truck",
    "boat",
    "traffic light",
    "fire hydrant",
    "stop sign",
    "parking meter",
    "bench",
    "bird",
    "cat",
    "dog",
    "horse",
    "sheep",
    "cow",
    "elephant",
    "bear",
    "zebra",
    "giraffe",
    "backpack",
    "umbrella",
    "handbag",
    "tie",
    "suitcase",
    "frisbee",
    "skis",
    "snowboard",
    "sports ball",
    "kite",
    "baseball bat",
    "baseball glove",
    "skateboard",
    "surfboard",
    "tennis racket",
    "bottle",
    "wine glass",
    "cup",
    "fork",
    "knife",
    "spoon",
    "bowl",
    "banana",
    "apple",
    "sandwich",
    "orange",
    "broccoli",
    "carrot",
    "hot dog",
    "pizza",
    "donut",
    "cake",
    "chair",
    "couch",
    "potted plant",
    "bed",
    "dining table",
    "toilet",
    "tv",
    "laptop",
    "mouse",
    "remote",
    "keyboard",
    "cell phone",
    "microwave",
    "oven",
    "toaster",
    "sink",
    "refrigerator",
    "book",
    "clock",
    "vase",
    "scissors",
    "teddy bear",
    "hair drier",
    "toothbrush"
)

private fun classNameFor(classId: Int): String =
    cocoClassNames.getOrNull(classId) ?: "class $classId"

/** Box colour: the plate number was read and that car may open the gate. */
internal val PLATE_ALLOWED_COLOR = Color(0xFF00E676)

/** Box colour: the plate number was read, but it's not on the access list (or its access expired). */
internal val PLATE_DENIED_COLOR = Color(0xFFFF1744)

/** Box colour: a plate was found but its number wasn't read (or doesn't match a known format). */
internal val PLATE_UNREAD_COLOR = Color(0xFFFFEA00)

/**
 * Yellow while the number isn't read, then green if [isAllowed] says that plate opens the gate,
 * red if it doesn't. `ocrText` is set only for a number resolved against a plate format (REQ-045).
 */
internal fun plateBoxColor(det: Detection, isAllowed: (String) -> Boolean): Color {
    val plate = det.ocrText
    return when {
        plate.isNullOrEmpty() -> PLATE_UNREAD_COLOR
        isAllowed(plate) -> PLATE_ALLOWED_COLOR
        else -> PLATE_DENIED_COLOR
    }
}

// ------------------------
// Public entry composable
// ------------------------

@Composable
fun LivePlateDetectionScreen() {
    val context = LocalContext.current

    // allow "retry" to refresh the model list
    var reloadKey by rememberSaveable { mutableIntStateOf(0) }

    val models = remember(reloadKey) { availableModels(context) }

    // Demo gate (no hardware): activity-scoped, so it keeps running across Settings and rotation.
    val gateVm: GateViewModel = viewModel()

    var showClassNames by rememberSaveable {
        mutableStateOf(ModelPrefs.getShowLabels(context))
    }
    var scanIntervalMs by rememberSaveable {
        mutableIntStateOf(ModelPrefs.getScanIntervalMs(context))
    }

    // Exposure / torch live in Settings, not on the camera screen. Zoom is the camera's own
    // zoom, driven by pinch on the preview (no Settings control).
    // Session-scoped (survive rotation and the Settings round-trip), not persisted to prefs.
    var zoomRatio by rememberSaveable { mutableFloatStateOf(1f) }
    var exposureIndex by rememberSaveable { mutableIntStateOf(0) }
    var torchEnabled by rememberSaveable { mutableStateOf(false) }
    var plateAutoExposure by rememberSaveable {
        mutableStateOf(ModelPrefs.getPlateAutoExposure(context))
    }

    // The camera opens straight away; Settings is only shown when the user taps the gear.
    // Plain `remember` (not saveable) on purpose: if Android kills the process while Settings
    // is open, the restored app must come back on the camera, never on Settings by itself.
    var showSettings by remember { mutableStateOf(false) }
    var stopDetectionRequested by remember { mutableStateOf(false) }

    // If no models: show error and DO NOT init any detector.
    if (models.isEmpty()) {
        NoModelsScreen(onRetry = { reloadKey++ })
        return
    }

    // The model ships inside the APK and there's no way to add another, so there's nothing to
    // pick: always use the bundled one (first by file name, should a build ever contain several).
    val model = models.first()

    // Camera screen: no status bar; Settings: status bar back (see MainActivity.applySystemBars).
    val activity = context as? MainActivity
    LaunchedEffect(showSettings) { activity?.setCameraScreen(!showSettings) }

    if (showSettings) {
        SettingsScreen(
            onClose = {
                showSettings = false
                stopDetectionRequested = false
            },
            confidence = ModelPrefs.getConf(context, model.id),
            onConfidenceChange = { conf ->
                ModelPrefs.setConf(context, model.id, conf)
            },
            scanIntervalMs = scanIntervalMs,
            onScanIntervalMsChange = { ms ->
                ModelPrefs.setScanIntervalMs(context, ms)
                scanIntervalMs = ms
            },
            exposureIndex = exposureIndex,
            onExposureIndexChange = { exposureIndex = it },
            torchEnabled = torchEnabled,
            onTorchEnabledChange = { torchEnabled = it },
            plateAutoExposure = plateAutoExposure,
            onPlateAutoExposureChange = { enabled ->
                ModelPrefs.setPlateAutoExposure(context, enabled)
                plateAutoExposure = enabled
            }
        )
    } else {
        // Confidence may have changed in Settings, so load it fresh for the runtime spec.
        val runtimeSpec = model.copy(conf = ModelPrefs.getConf(context, model.id))

        LiveDetectionUi(
            spec = runtimeSpec,
            stopDetectionRequested = stopDetectionRequested,
            showClassNames = showClassNames,
            onShowClassNamesChange = { show ->
                ModelPrefs.setShowLabels(context, show)
                showClassNames = show
            },
            scanIntervalMs = scanIntervalMs,
            zoomRatio = zoomRatio,
            onZoomRatioChange = { zoomRatio = it },
            exposureIndex = exposureIndex,
            torchEnabled = torchEnabled,
            plateAutoExposure = plateAutoExposure,
            gateVm = gateVm,
            onRequestOpenSettings = { stopDetectionRequested = true },
            onDetectionStopped = {
                showSettings = true
                stopDetectionRequested = false
            }
        )
    }
}

// ------------------------
// UI screens
// ------------------------

@Composable
private fun NoModelsScreen(onRetry: () -> Unit) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = Color.Black,
        contentColor = Color.White
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("No detection model found", style = MaterialTheme.typography.titleLarge)
            Text(
                "No model was bundled with this build.\n\n" +
                    "Rebuild the app with a valid MODEL_DOWNLOAD_TOKEN, or place a compatible " +
                    ".tflite file in app/src/main/assets/models/ and rebuild.",
                style = MaterialTheme.typography.bodyMedium
            )

            Spacer(Modifier.height(8.dp))

            OutlinedButton(onClick = onRetry) {
                Text("Retry")
            }
        }
    }
}

@Composable
private fun LiveDetectionUi(
    spec: ModelSpec,
    stopDetectionRequested: Boolean,
    showClassNames: Boolean,
    onShowClassNamesChange: (Boolean) -> Unit,
    scanIntervalMs: Int,
    zoomRatio: Float,
    onZoomRatioChange: (Float) -> Unit,
    exposureIndex: Int,
    torchEnabled: Boolean,
    plateAutoExposure: Boolean,
    gateVm: GateViewModel,
    onRequestOpenSettings: () -> Unit,
    onDetectionStopped: () -> Unit
) {
    val gateState by gateVm.state.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isInForeground by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isInForeground = true
                Lifecycle.Event.ON_STOP -> isInForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val detectionEnabled = !stopDetectionRequested && isInForeground
    DisposableEffect(detectionEnabled) {
        view.keepScreenOn = detectionEnabled
        onDispose { view.keepScreenOn = false }
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Create detector only here (never when models are absent)
    val detector = remember(spec.id) {
        PlateDetector(
            context = context,
            modelSource = spec.source,
            coordFormat = spec.coordFormat,
            debugLogs = true
        )
    }
    DisposableEffect(spec.id) {
        onDispose { detector.close() }
    }

    // Create OCR instance
    val plateOCR = remember {
        PlateOCR(debugLogs = true)
    }
    DisposableEffect(Unit) {
        onDispose { plateOCR.close() }
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var meteringPointFactory by remember { mutableStateOf<MeteringPointFactory?>(null) }
    var focusTapOffset by remember { mutableStateOf(Offset.Zero) }
    var focusTapKey by remember { mutableIntStateOf(0) }
    var lastManualTapAt by remember { mutableLongStateOf(0L) }
    var lastPlateMeterAt by remember { mutableLongStateOf(0L) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }
    val focusRingAlpha = remember { Animatable(0f) }
    // Apply the Settings-chosen camera controls whenever the camera (re)binds or a value changes.
    // The torch follows detection: it's lit only while detection runs (off in background), but
    // the user's Settings choice itself is kept.
    LaunchedEffect(camera, torchEnabled, detectionEnabled) {
        val cam = camera ?: return@LaunchedEffect
        if (cam.cameraInfo.hasFlashUnit()) {
            cam.cameraControl.enableTorch(torchEnabled && detectionEnabled)
        }
    }

    // Camera (sensor-crop / lens) zoom: the analysed frame is the zoomed view, so the detector
    // gets real extra detail and only sees what's on screen. Re-applied when the camera rebinds.
    LaunchedEffect(camera, zoomRatio) {
        val cam = camera ?: return@LaunchedEffect
        val zoomState = cam.cameraInfo.zoomState.value
        val target = if (zoomState != null) {
            zoomRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        } else {
            zoomRatio
        }
        cam.cameraControl.setZoomRatio(target)
    }

    LaunchedEffect(camera, exposureIndex, plateAutoExposure) {
        val cam = camera ?: return@LaunchedEffect
        val state = cam.cameraInfo.exposureState
        if (!state.isExposureCompensationSupported) return@LaunchedEffect
        val range = state.exposureCompensationRange
        // Plate auto exposure owns exposure; the manual EV only applies when it's off.
        val target = if (plateAutoExposure) 0 else exposureIndex
        cam.cameraControl.setExposureCompensationIndex(target.coerceIn(range.lower, range.upper))
    }

    LaunchedEffect(focusTapKey) {
        if (focusTapKey == 0) return@LaunchedEffect
        focusRingAlpha.snapTo(1f)
        delay(800.milliseconds)
        focusRingAlpha.animateTo(0f, animationSpec = tween(400))
    }

    var lastDetections by remember { mutableStateOf<List<Detection>>(emptyList()) }
    var lastFrameW by remember { mutableIntStateOf(0) }
    var lastFrameH by remember { mutableIntStateOf(0) }
    var hadDetections by remember { mutableStateOf(false) }
    var lastBeepAt by remember { mutableLongStateOf(0L) }
    var isProcessing by remember { mutableStateOf(false) }
    // Bumped once per frame that actually finished analysis; drives the detecting indicator.
    var analysisTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(stopDetectionRequested, isProcessing) {
        if (stopDetectionRequested && !isProcessing) {
            onDetectionStopped()
        }
    }

    val toneGenerator = remember { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }
    DisposableEffect(Unit) {
        onDispose { toneGenerator.release() }
    }
    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            isAntiAlias = true
            style = Paint.Style.FILL
        }
    }
    val labelBackgroundPaint = remember {
        Paint().apply {
            color = android.graphics.Color.argb(160, 0, 0, 0)
            style = Paint.Style.FILL
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        containerColor = Color.Black,
        contentColor = Color.White
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.Black)
        ) {
            if (!hasPermission) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(WindowInsets.safeDrawing.asPaddingValues())
                        .padding(top = TOP_BAR_HEIGHT)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Camera permission required.")
                    OutlinedButton(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Request permission")
                    }
                }
            } else {
                // The picture fills the whole screen edge to edge (centre-cropped, under the status
                // bar); the top bar is drawn over it. Preview, box overlay and gestures share this
                // box, so their fill-centre mappings agree.
                Box(modifier = Modifier.fillMaxSize()) {
                    // Key by model id to rebind if it ever changes
                    key(spec.id) {
                        CameraPreviewWithAnalysis(
                            detector = detector,
                            plateOCR = plateOCR,
                            scoreThreshold = spec.conf,
                            scanIntervalMs = scanIntervalMs,
                            isDetectionEnabled = detectionEnabled,
                            onProcessingChanged = { isProcessing = it },
                            onCameraReady = { cam, factory ->
                                camera = cam
                                meteringPointFactory = factory
                            },
                            onFrameAnalyzed = { frame, dets -> gateVm.monitor.offerFrame(frame, dets) },
                            onResult = { dets, w, h, _ ->
                                val now = SystemClock.elapsedRealtime()
                                val shouldBeep = dets.isNotEmpty() &&
                                    (!hadDetections || now - lastBeepAt >= 1_000L)
                                if (shouldBeep) {
                                    runCatching { toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
                                    lastBeepAt = now
                                }
                                if (!showClassNames && dets.any { it.classId > 0 }) {
                                    onShowClassNamesChange(true)
                                }
                                hadDetections = dets.isNotEmpty()
                                if (plateAutoExposure && dets.isNotEmpty() &&
                                    now - lastManualTapAt >= MANUAL_TAP_GRACE_MS &&
                                    now - lastPlateMeterAt >= PLATE_METER_INTERVAL_MS
                                ) {
                                    val cam = camera
                                    val factory = meteringPointFactory
                                    val target = plateMeteringTarget(
                                        dets, w, h,
                                        overlaySize.width.toFloat(), overlaySize.height.toFloat()
                                    )
                                    if (cam != null && factory != null && target != null) {
                                        meterExposureOn(cam, factory.createPoint(target.x, target.y))
                                        lastPlateMeterAt = now
                                    }
                                }
                                gateVm.onPlatesRecognized(
                                    dets.mapNotNull { it.ocrText },
                                    unread = dets.count { it.ocrText == null }
                                )
                                lastDetections = dets
                                lastFrameW = w
                                lastFrameH = h
                                analysisTick++
                            }
                        )
                    }

                    // Overlay + gestures
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { overlaySize = it }
                            .pointerInput(camera) {
                                // Pinch = camera zoom (centred; no pan — move the phone instead).
                                detectTransformGestures { _, _, zoomChange, _ ->
                                    val cam = camera ?: return@detectTransformGestures
                                    val zoomState = cam.cameraInfo.zoomState.value
                                        ?: return@detectTransformGestures
                                    val newRatio = (zoomState.zoomRatio * zoomChange)
                                        .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                                    cam.cameraControl.setZoomRatio(newRatio)
                                    onZoomRatioChange(newRatio)
                                }
                            }
                            .pointerInput(camera) {
                                detectTapGestures(
                                    onDoubleTap = { onZoomRatioChange(1f) }
                                ) { offset ->
                                    // The preview fills the view, so every tap is on the picture;
                                    // the check stays as a guard (CameraX drops points outside).
                                    if (!isInsideDisplayedFrame(
                                            offset, lastFrameW, lastFrameH,
                                            size.width.toFloat(), size.height.toFloat()
                                        )
                                    ) return@detectTapGestures
                                    val cam = camera ?: return@detectTapGestures
                                    val factory = meteringPointFactory ?: return@detectTapGestures
                                    val point = factory.createPoint(offset.x, offset.y)
                                    val action = FocusMeteringAction.Builder(point)
                                        .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                        .build()
                                    cam.cameraControl.startFocusAndMetering(action)
                                    lastManualTapAt = SystemClock.elapsedRealtime()
                                    focusTapOffset = offset
                                    focusTapKey++
                                }
                            }
                    ) {
                        if (lastFrameW <= 0 || lastFrameH <= 0) return@Canvas

                        val viewW = size.width
                        val viewH = size.height

                        // Fill-center mapping (matches PreviewView.ScaleType.FILL_CENTER); boxes
                        // in the cropped-off margins land off screen.
                        val scale = max(viewW / lastFrameW, viewH / lastFrameH)
                        val dispW = lastFrameW * scale
                        val dispH = lastFrameH * scale
                        val offX = (viewW - dispW) / 2f
                        val offY = (viewH - dispH) / 2f

                        val stroke = Stroke(width = 3.dp.toPx())
                        val labelPadding = 4.dp.toPx()
                        val labelTextSize = 14.dp.toPx()

                        val nowWall = System.currentTimeMillis()
                        val accessList = gateState.accessList
                        val everyCar = gateState.everyCarAllowed
                        for (det in lastDetections) {
                            val boxColor = plateBoxColor(det) { everyCar || accessList.allows(it, nowWall) }
                            val left = offX + det.leftPx * scale
                            val top = offY + det.topPx * scale
                            val right = offX + det.rightPx * scale
                            val bottom = offY + det.bottomPx * scale

                            drawRect(
                                color = boxColor,
                                topLeft = Offset(left, top),
                                size = Size(right - left, bottom - top),
                                style = stroke
                            )

                            val confidenceLabel = "${(det.score * 100).toInt()}%"
                            val classLabel = if (showClassNames) {
                                "${classNameFor(det.classId)} $confidenceLabel"
                            } else {
                                confidenceLabel
                            }

                            // Build label with OCR text if available
                            val label = if (det.ocrText != null && det.ocrText.isNotEmpty()) {
                                "$classLabel | ${det.ocrText}"
                            } else {
                                classLabel
                            }

                            drawIntoCanvas { canvas ->
                                labelPaint.textSize = labelTextSize
                                val textWidth = labelPaint.measureText(label)
                                val fontMetrics = labelPaint.fontMetrics
                                val textHeight = fontMetrics.descent - fontMetrics.ascent
                                val textLeft = left.coerceAtLeast(0f)
                                val textBoxTop = (top - textHeight - labelPadding * 2)
                                    .coerceAtLeast(0f)
                                val textBoxBottom = (textBoxTop + textHeight + labelPadding * 2)
                                    .coerceAtMost(viewH)
                                val textBoxRight = (textLeft + textWidth + labelPadding * 2)
                                    .coerceAtMost(viewW)
                                val textBaseline = (textBoxTop + labelPadding - fontMetrics.ascent)
                                    .coerceAtMost(viewH)

                                canvas.nativeCanvas.drawRect(
                                    textLeft,
                                    textBoxTop,
                                    textBoxRight,
                                    textBoxBottom,
                                    labelBackgroundPaint
                                )
                                canvas.nativeCanvas.drawText(
                                    label,
                                    textLeft + labelPadding,
                                    textBaseline,
                                    labelPaint
                                )
                            }
                        }

                        // Focus ring — shown after tap-to-focus, fades out
                        val ringAlpha = focusRingAlpha.value
                        if (ringAlpha > 0f) {
                            val ringRadius = 44.dp.toPx()
                            val ringStroke = Stroke(width = 2.dp.toPx())
                            val ringColor = Color.White.copy(alpha = ringAlpha)
                            drawCircle(
                                color = ringColor,
                                radius = ringRadius,
                                center = focusTapOffset,
                                style = ringStroke
                            )
                            // Corner brackets (Samsung-style)
                            val bracket = 12.dp.toPx()
                            val bStroke = Stroke(width = 2.5f.dp.toPx())
                            val cx = focusTapOffset.x
                            val cy = focusTapOffset.y
                            val r = ringRadius
                            listOf(
                                Offset(cx - r, cy - r) to Pair(Offset(cx - r + bracket, cy - r), Offset(cx - r, cy - r + bracket)),
                                Offset(cx + r, cy - r) to Pair(Offset(cx + r - bracket, cy - r), Offset(cx + r, cy - r + bracket)),
                                Offset(cx - r, cy + r) to Pair(Offset(cx - r + bracket, cy + r), Offset(cx - r, cy + r - bracket)),
                                Offset(cx + r, cy + r) to Pair(Offset(cx + r - bracket, cy + r), Offset(cx + r, cy + r - bracket))
                            ).forEach { (corner, lines) ->
                                drawLine(ringColor, corner, lines.first, strokeWidth = bStroke.width)
                                drawLine(ringColor, corner, lines.second, strokeWidth = bStroke.width)
                            }
                        }
                    }
                }
            }

            // Top bar: settings (left) and the "detecting" indicator (right), drawn over the
            // picture. Zoom, exposure and torch are in Settings; there's deliberately no
            // stats/model text over the preview. A soft dark gradient keeps the white icon and
            // text readable over bright scenes.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
                        )
                    )
                    .padding(WindowInsets.safeDrawing.asPaddingValues())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // The app's only menu: access list, every car, gate controller, monitoring, settings.
                com.github.yuriysemen.resipark.gate.MainMenuButton(
                    state = gateState,
                    vm = gateVm,
                    onOpenSettings = onRequestOpenSettings
                )

                // Status between the menu button and the dot, only while detection is running.
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (hasPermission && detectionEnabled && camera != null) {
                        Text(
                            text = detectionStatusText(lastDetections.size),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                // Same 48dp footprint as the IconButton so the dot sits level with the menu icon.
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (hasPermission && detectionEnabled && analysisTick > 0) {
                        DetectingIndicator(analysisTick = analysisTick)
                    }
                }
            }

            // Gate control panel under the top bar, then the latest recognised plates on the right.
            // Both sit at the top, so the lower part of the picture, where the plate of a car at
            // the gate usually is, stays clear.
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal).asPaddingValues())
                    .padding(top = TOP_BAR_HEIGHT, start = 8.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.End
            ) {
                GatePanel(state = gateState, vm = gateVm)
                RecentPlatesBox(recent = gateState.gate.recentPlates)
            }
        }
    }
}

// ------------------------
// Plate-aware auto exposure (REQ-044)
// ------------------------

/** Re-meter on the plate at most this often while plates stay in view. */
private const val PLATE_METER_INTERVAL_MS = 1_500L

/** Camera returns to normal whole-scene metering this long after the last plate metering. */
private const val PLATE_METER_AUTO_CANCEL_S = 2L

/** Plate metering stays off this long after a manual tap-to-focus, so it doesn't override it. */
private const val MANUAL_TAP_GRACE_MS = 3_000L

/**
 * Where to meter: the centre of the largest detection, in preview-view coordinates (fill-center
 * mapping, same as the overlay). Null if there's nothing usable yet.
 */
internal fun plateMeteringTarget(
    detections: List<Detection>,
    frameW: Int,
    frameH: Int,
    viewW: Float,
    viewH: Float
): Offset? {
    if (detections.isEmpty() || frameW <= 0 || frameH <= 0 || viewW <= 0f || viewH <= 0f) return null
    val largest = detections.maxBy { (it.rightPx - it.leftPx) * (it.bottomPx - it.topPx) }
    val scale = max(viewW / frameW, viewH / frameH)
    val offX = (viewW - frameW * scale) / 2f
    val offY = (viewH - frameH * scale) / 2f
    val cx = (largest.leftPx + largest.rightPx) / 2f
    val cy = (largest.topPx + largest.bottomPx) / 2f
    return Offset(offX + cx * scale, offY + cy * scale)
}

/**
 * Whether [point] (view px) lies on the camera picture, using the same fill-centre mapping as the
 * preview and the box overlay. With fill-centre the picture covers the whole view, so this is true
 * for any point inside the view. Before the first analysed
 * frame the picture size is unknown, so every point counts as inside.
 */
internal fun isInsideDisplayedFrame(
    point: Offset,
    frameW: Int,
    frameH: Int,
    viewW: Float,
    viewH: Float
): Boolean {
    if (frameW <= 0 || frameH <= 0 || viewW <= 0f || viewH <= 0f) return true
    val scale = max(viewW / frameW, viewH / frameH)
    val offX = (viewW - frameW * scale) / 2f
    val offY = (viewH - frameH * scale) / 2f
    return point.x in offX..(offX + frameW * scale) && point.y in offY..(offY + frameH * scale)
}

/**
 * Asks the camera to set exposure (AE only — no refocus, which would make the image hunt) on
 * [point]. Auto-cancels so the camera falls back to whole-scene metering once plates are gone.
 * Silently skipped on cameras without AE metering regions.
 */
private fun meterExposureOn(camera: Camera, point: androidx.camera.core.MeteringPoint) {
    val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE)
        .setAutoCancelDuration(PLATE_METER_AUTO_CANCEL_S, TimeUnit.SECONDS)
        .build()
    if (!camera.cameraInfo.isFocusMeteringSupported(action)) return
    camera.cameraControl.startFocusAndMetering(action)
}

/**
 * Top-bar status: "DETECTING..." while scanning with nothing found in the latest analysed frame,
 * "DETECTED" when that frame has detections. No count: a number invites "what are those?" when
 * the boxes on screen don't obviously add up to it.
 */
internal fun detectionStatusText(detectionCount: Int): String =
    if (detectionCount <= 0) "DETECTING..." else "DETECTED"

/**
 * Red dot tied to real frame analysis: each time a frame finishes analysis ([analysisTick]
 * changes) it flashes light red and fades back to dark red. If analysis stalls, it stays dark.
 */
@Composable
private fun DetectingIndicator(analysisTick: Int) {
    val flash = remember { Animatable(0f) }
    LaunchedEffect(analysisTick) {
        flash.snapTo(1f)
        flash.animateTo(0f, animationSpec = tween(durationMillis = 600))
    }
    Box(
        modifier = Modifier
            .size(14.dp)
            .clip(CircleShape)
            .background(lerp(Color(0xFF8B0000), Color(0xFFFF5252), flash.value))
            .semantics { contentDescription = "Detecting" }
    )
}

// ------------------------
// CameraX preview + analysis
// ------------------------

/** Height of the camera screen's top bar: the 48dp settings button + 2×8dp vertical padding. */
private val TOP_BAR_HEIGHT = 64.dp

/**
 * Fixed analysis frame size, 16:9 to match the preview (see [SIXTEEN_NINE]). Not a setting.
 * 640×360 keeps the detector input small; the camera may pick the closest larger 16:9 size.
 */
private val ANALYSIS_SIZE = android.util.Size(640, 360)

/**
 * Preview and analysis both use 16:9 so the picture fills most of a tall phone screen (4:3 left
 * big black bars) while the analysed frame still covers exactly what's on screen.
 */
private val SIXTEEN_NINE = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY

@Composable
private fun CameraPreviewWithAnalysis(
    detector: PlateDetector,
    plateOCR: PlateOCR,
    scoreThreshold: Float,
    scanIntervalMs: Int,
    isDetectionEnabled: Boolean,
    onProcessingChanged: (Boolean) -> Unit,
    onCameraReady: (Camera, MeteringPointFactory) -> Unit,
    /** On the analysis thread, with the frame the detector used; must return at once (REQ-048). */
    onFrameAnalyzed: (Bitmap, List<Detection>) -> Unit = { _, _ -> },
    onResult: (List<Detection>, Int, Int, Long) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val detectorState by rememberUpdatedState(detector)
    val plateOCRState by rememberUpdatedState(plateOCR)
    val thresholdState by rememberUpdatedState(scoreThreshold)
    val detectionEnabledState by rememberUpdatedState(isDetectionEnabled)
    val onResultState by rememberUpdatedState(onResult)
    val onProcessingChangedState by rememberUpdatedState(onProcessingChanged)
    val scanIntervalMsState by rememberUpdatedState(scanIntervalMs)
    val onFrameAnalyzedState by rememberUpdatedState(onFrameAnalyzed)

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    // Results are posted from the analysis thread to the main thread; one can still be queued
    // when this composable leaves (Settings opened, app closed). Drop such late callbacks —
    // otherwise they reach already-released resources (e.g. the beep's ToneGenerator → crash).
    val alive = remember { AtomicBoolean(true) }

    DisposableEffect(Unit) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)

        val listener = Runnable {
            if (!alive.get()) return@Runnable // left before the provider was ready: don't bind
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setAspectRatioStrategy(SIXTEEN_NINE).build()
                )
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val imageAnalysisBuilder = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

            // Analysis always runs at 640×360 (16:9, same framing as the preview). Not configurable.
            imageAnalysisBuilder.setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(SIXTEEN_NINE)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            ANALYSIS_SIZE,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )

            val imageAnalysis = imageAnalysisBuilder.build()

            var lastRun = 0L
            var busy = false

            imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                val now = SystemClock.elapsedRealtime()
                val throttleMs = scanIntervalMsState.toLong()
                var bmp: Bitmap? = null
                var rotated: Bitmap? = null

                try {
                    if (!detectionEnabledState) return@setAnalyzer

                    val shouldProcess = !busy && (now - lastRun >= throttleMs)
                    if (!shouldProcess) return@setAnalyzer

                    busy = true
                    lastRun = now
                    mainExecutor.execute { if (alive.get()) onProcessingChangedState(true) }

                    val t0 = System.nanoTime()

                    bmp = imageProxy.toBitmapSafe()
                    rotated = bmp.rotate(imageProxy.imageInfo.rotationDegrees)

                    var dets = detectorState.detectAll(
                        rotated,
                        scoreThreshold = thresholdState
                    )

                    // Perform OCR on detected plates (skipped once the screen has left: the
                    // recognizer is closed then and the result would be dropped anyway).
                    if (dets.isNotEmpty() && alive.get()) {
                        dets = dets.map { detection ->
                            try {
                                val croppedPlate = plateOCRState.cropToBounds(
                                    rotated,
                                    detection.leftPx,
                                    detection.topPx,
                                    detection.rightPx,
                                    detection.bottomPx
                                )
                                val ocrResult = plateOCRState.recognizePlate(croppedPlate)
                                if (croppedPlate !== rotated) {
                                    runCatching { croppedPlate.recycle() }
                                }
                                // Only a number resolved against a known plate format is
                                // shown; unresolved OCR text stays in the debug log (REQ-045).
                                val plate = ocrResult?.plate
                                if (plate != null) {
                                    detection.copy(
                                        ocrText = plate.formatted,
                                        ocrConfidence = plate.confidence
                                    )
                                } else {
                                    detection
                                }
                            } catch (e: Exception) {
                                Log.e("CameraAnalysis", "OCR failed for detection", e)
                                detection
                            }
                        }
                    }

                    val ms = (System.nanoTime() - t0) / 1_000_000

                    // Gate Monitor: hands the frame over (copied, encoded elsewhere) or skips it.
                    runCatching { onFrameAnalyzedState(rotated, dets) }

                    val frameW = rotated.width
                    val frameH = rotated.height
                    mainExecutor.execute {
                        if (alive.get()) onResultState(dets, frameW, frameH, ms)
                    }
                } catch (t: Throwable) {
                    Log.e("CameraAnalysis", "Analyzer failed", t)
                } finally {
                    busy = false
                    mainExecutor.execute { if (alive.get()) onProcessingChangedState(false) }
                    imageProxy.close()

                    // reduce memory pressure, avoid double recycle
                    runCatching {
                        if (rotated != null && rotated !== bmp) rotated.recycle()
                    }
                    runCatching { bmp?.recycle() }
                }
            }

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            cameraProvider.unbindAll()
            val boundCamera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                imageAnalysis
            )
            mainExecutor.execute {
                if (alive.get()) onCameraReady(boundCamera, previewView.meteringPointFactory)
            }
        }

        cameraProviderFuture.addListener(listener, mainExecutor)

        onDispose {
            alive.set(false)
            runCatching { cameraProviderFuture.get().unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize()
    )
}

// ------------------------
// Image utilities
// ------------------------

private fun Bitmap.rotate(degrees: Int): Bitmap {
    if (degrees == 0) return this
    val m = Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(this, 0, 0, width, height, m, true)
}

/**
 * CameraX ImageProxy -> Bitmap conversion (YUV_420_888).
 * Works without extra dependencies. Good for demo/testing.
 */
private fun ImageProxy.toBitmapSafe(jpegQuality: Int = 90): Bitmap {
    val nv21 = yuv420888ToNv21(this)
    val yuvImage = YuvImage(nv21, ImageFormat.NV21, width, height, null)
    val out = ByteArrayOutputStream()
    yuvImage.compressToJpeg(Rect(0, 0, width, height), jpegQuality, out)
    val imageBytes = out.toByteArray()
    return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
}

private fun yuv420888ToNv21(image: ImageProxy): ByteArray {
    val width = image.width
    val height = image.height

    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]

    val yBuffer = yPlane.buffer
    val uBuffer = uPlane.buffer
    val vBuffer = vPlane.buffer

    val yRowStride = yPlane.rowStride
    val yPixelStride = yPlane.pixelStride

    val uRowStride = uPlane.rowStride
    val uPixelStride = uPlane.pixelStride

    val vRowStride = vPlane.rowStride
    val vPixelStride = vPlane.pixelStride

    val nv21 = ByteArray(width * height + (width * height / 2))
    var pos = 0

    // Copy Y
    for (row in 0 until height) {
        val yRowStart = row * yRowStride
        for (col in 0 until width) {
            nv21[pos++] = yBuffer.get(yRowStart + col * yPixelStride)
        }
    }

    // Copy VU (NV21) from chroma planes (subsampled 2x2)
    val chromaHeight = height / 2
    val chromaWidth = width / 2
    for (row in 0 until chromaHeight) {
        val uRowStart = row * uRowStride
        val vRowStart = row * vRowStride
        for (col in 0 until chromaWidth) {
            val uIndex = uRowStart + col * uPixelStride
            val vIndex = vRowStart + col * vPixelStride
            nv21[pos++] = vBuffer.get(vIndex) // V
            nv21[pos++] = uBuffer.get(uIndex) // U
        }
    }

    return nv21
}
