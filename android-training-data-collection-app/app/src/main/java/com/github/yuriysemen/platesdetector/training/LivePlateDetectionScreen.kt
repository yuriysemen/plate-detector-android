package com.github.yuriysemen.platesdetector.training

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
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.max
import java.util.concurrent.atomic.AtomicBoolean
import androidx.core.content.edit
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.runtime.rememberCoroutineScope
import android.widget.Toast
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

// ------------------------
// Model listing & prefs
// ------------------------

private object ModelPrefs {
    private const val PREFS = "model_prefs"
    private const val KEY_MODEL_ID = "selected_model_id"
    private const val KEY_EXTERNAL_URIS = "external_model_uris"
    private const val KEY_SHOW_LABELS = "show_class_labels"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getSelectedId(context: Context): String? =
        prefs(context).getString(KEY_MODEL_ID, null)

    fun setSelectedId(context: Context, id: String) {
        prefs(context).edit { putString(KEY_MODEL_ID, id) }
    }

    fun clearSelected(context: Context) {
        prefs(context).edit { remove(KEY_MODEL_ID) }
    }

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

    // Plate-aware auto exposure (REQ-044, same as the end-user app); on by default.
    private const val KEY_PLATE_AUTO_EXPOSURE = "plate_auto_exposure"

    fun getPlateAutoExposure(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLATE_AUTO_EXPOSURE, true)

    fun setPlateAutoExposure(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_PLATE_AUTO_EXPOSURE, enabled) }
    }

    private const val KEY_COLLECT_TRAINING = "collect_training_data"

    fun getCollectTrainingData(context: Context): Boolean =
        prefs(context).getBoolean(KEY_COLLECT_TRAINING, false)

    fun setCollectTrainingData(context: Context, enable: Boolean) {
        prefs(context).edit { putBoolean(KEY_COLLECT_TRAINING, enable) }
    }

    private const val KEY_COLLECT_FIRST_TIME_SHOWN = "collect_first_time_shown"

    fun getCollectFirstTimeShown(context: Context): Boolean =
        prefs(context).getBoolean(KEY_COLLECT_FIRST_TIME_SHOWN, false)

    fun setCollectFirstTimeShown(context: Context, shown: Boolean) {
        prefs(context).edit { putBoolean(KEY_COLLECT_FIRST_TIME_SHOWN, shown) }
    }

    private const val KEY_CAPTURE_GUIDELINES_SHOWN = "capture_guidelines_shown"

    fun getCaptureGuidelinesShown(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CAPTURE_GUIDELINES_SHOWN, false)

    fun setCaptureGuidelinesShown(context: Context, shown: Boolean) {
        prefs(context).edit { putBoolean(KEY_CAPTURE_GUIDELINES_SHOWN, shown) }
    }

    private const val KEY_STORAGE_QUOTA_MB = "training_data_quota_mb"
    const val DEFAULT_QUOTA_MB = 500

    fun getStorageQuotaMb(context: Context): Int =
        prefs(context).getInt(KEY_STORAGE_QUOTA_MB, DEFAULT_QUOTA_MB).coerceAtLeast(100)

    fun setStorageQuotaMb(context: Context, mb: Int) {
        prefs(context).edit { putInt(KEY_STORAGE_QUOTA_MB, mb.coerceAtLeast(100)) }
    }
}

// ------------------------
// Upload prefs
// ------------------------

internal object UploadPrefs {
    private const val PREFS = "model_prefs"
    private const val KEY_UPLOAD_URL    = "upload_service_url"
    private const val KEY_MOBILE_DATA   = "upload_on_mobile_data"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getUploadUrl(context: Context): String =
        prefs(context).getString(KEY_UPLOAD_URL, "") ?: ""

    fun setUploadUrl(context: Context, url: String) {
        prefs(context).edit { putString(KEY_UPLOAD_URL, url) }
    }

    fun getUploadOnMobileData(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MOBILE_DATA, false)

    fun setUploadOnMobileData(context: Context, v: Boolean) {
        prefs(context).edit { putBoolean(KEY_MOBILE_DATA, v) }
    }

    private const val KEY_AUTO_UPLOAD_TIME       = "auto_upload_time"
    private const val KEY_AUTO_UPLOAD_LAST_DATE  = "auto_upload_last_date"
    const val DEFAULT_AUTO_UPLOAD_TIME = "02:00"

    fun getAutoUploadTime(context: Context): String =
        prefs(context).getString(KEY_AUTO_UPLOAD_TIME, DEFAULT_AUTO_UPLOAD_TIME)
            ?: DEFAULT_AUTO_UPLOAD_TIME

    fun setAutoUploadTime(context: Context, time: String) {
        prefs(context).edit { putString(KEY_AUTO_UPLOAD_TIME, time) }
    }

    fun getAutoUploadLastDate(context: Context): String? =
        prefs(context).getString(KEY_AUTO_UPLOAD_LAST_DATE, null)

    fun setAutoUploadLastDate(context: Context, date: String) {
        prefs(context).edit { putString(KEY_AUTO_UPLOAD_LAST_DATE, date) }
    }

    private const val KEY_USER_POOL_ID     = "cognito_user_pool_id"
    private const val KEY_APP_CLIENT_ID    = "cognito_app_client_id"
    private const val KEY_IDENTITY_POOL_ID = "cognito_identity_pool_id"
    private const val KEY_COGNITO_USER_ID  = "cognito_user_id"
    private const val KEY_COGNITO_USER_EMAIL = "cognito_user_email"
    private const val KEY_SESSION_EXPIRED  = "cognito_session_expired"

    fun getUserPoolId(context: Context): String =
        prefs(context).getString(KEY_USER_POOL_ID, "") ?: ""
    fun setUserPoolId(context: Context, v: String) =
        prefs(context).edit { putString(KEY_USER_POOL_ID, v) }

    fun getAppClientId(context: Context): String =
        prefs(context).getString(KEY_APP_CLIENT_ID, "") ?: ""
    fun setAppClientId(context: Context, v: String) =
        prefs(context).edit { putString(KEY_APP_CLIENT_ID, v) }

    fun getIdentityPoolId(context: Context): String =
        prefs(context).getString(KEY_IDENTITY_POOL_ID, "") ?: ""
    fun setIdentityPoolId(context: Context, v: String) =
        prefs(context).edit { putString(KEY_IDENTITY_POOL_ID, v) }

    // ── Manual (in-app) backend configuration (REQ-032) ───────────────────
    // A field set via BackendConfigScreen is "pinned": AppConfig.seedPrefsIfNeeded() skips it
    // forever afterward, even across rebuilds with different local.properties values. Per-field,
    // not all-or-nothing, so overriding just the upload URL doesn't also freeze the Cognito trio.
    private const val KEY_USER_POOL_ID_PINNED     = "cognito_user_pool_id_pinned"
    private const val KEY_APP_CLIENT_ID_PINNED    = "cognito_app_client_id_pinned"
    private const val KEY_IDENTITY_POOL_ID_PINNED = "cognito_identity_pool_id_pinned"
    private const val KEY_UPLOAD_URL_PINNED       = "upload_service_url_pinned"

    fun isUserPoolIdPinned(context: Context): Boolean =
        prefs(context).getBoolean(KEY_USER_POOL_ID_PINNED, false)
    fun isAppClientIdPinned(context: Context): Boolean =
        prefs(context).getBoolean(KEY_APP_CLIENT_ID_PINNED, false)
    fun isIdentityPoolIdPinned(context: Context): Boolean =
        prefs(context).getBoolean(KEY_IDENTITY_POOL_ID_PINNED, false)
    fun isUploadUrlPinned(context: Context): Boolean =
        prefs(context).getBoolean(KEY_UPLOAD_URL_PINNED, false)

    fun setUserPoolIdManual(context: Context, v: String) =
        prefs(context).edit { putString(KEY_USER_POOL_ID, v); putBoolean(KEY_USER_POOL_ID_PINNED, true) }
    fun setAppClientIdManual(context: Context, v: String) =
        prefs(context).edit { putString(KEY_APP_CLIENT_ID, v); putBoolean(KEY_APP_CLIENT_ID_PINNED, true) }
    fun setIdentityPoolIdManual(context: Context, v: String) =
        prefs(context).edit { putString(KEY_IDENTITY_POOL_ID, v); putBoolean(KEY_IDENTITY_POOL_ID_PINNED, true) }
    fun setUploadUrlManual(context: Context, v: String) =
        prefs(context).edit { putString(KEY_UPLOAD_URL, v); putBoolean(KEY_UPLOAD_URL_PINNED, true) }

    fun getCognitoUserId(context: Context): String =
        prefs(context).getString(KEY_COGNITO_USER_ID, "") ?: ""
    fun setCognitoUserId(context: Context, v: String) =
        prefs(context).edit { putString(KEY_COGNITO_USER_ID, v) }
    fun clearCognitoUserId(context: Context) =
        prefs(context).edit { remove(KEY_COGNITO_USER_ID) }

    fun getCognitoUserEmail(context: Context): String =
        prefs(context).getString(KEY_COGNITO_USER_EMAIL, "") ?: ""
    fun setCognitoUserEmail(context: Context, v: String) =
        prefs(context).edit { putString(KEY_COGNITO_USER_EMAIL, v) }
    fun clearCognitoUserEmail(context: Context) =
        prefs(context).edit { remove(KEY_COGNITO_USER_EMAIL) }

    fun getSessionExpired(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SESSION_EXPIRED, false)
    fun setSessionExpired(context: Context, v: Boolean) =
        prefs(context).edit { putBoolean(KEY_SESSION_EXPIRED, v) }
}

private fun availableModels(context: Context): List<ModelSpec> {
    val downloaded = listDownloadedModels(context)
    val defaults   = listAssetModels(context)
    return (downloaded + defaults).filter { PlateDetector.isValidModel(context, it.source) }
}

private fun listDownloadedModels(context: Context): List<ModelSpec> {
    val version = DownloadedModelPrefs.getVersion(context)
    if (version.isEmpty()) return emptyList()
    val dir = File(context.filesDir, "models/downloaded")
    return dir.listFiles { f -> f.extension.equals("tflite", ignoreCase = true) }
        ?.sortedBy { it.name.lowercase() }
        ?.map { file ->
            val base = file.nameWithoutExtension
            val id = "downloaded:$base"
            ModelSpec(
                id = id,
                title = base,
                source = ModelSource.FilePath(file),
                coordFormat = CoordFormat.XYXY_SCORE_CLASS,
                conf = ModelPrefs.getConf(context, id),
                description = readDescription(File(dir, "$base.txt")),
                origin = ModelOrigin.DOWNLOADED,
                version = version
            )
        }
        .orEmpty()
}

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


private fun readDescription(file: File): String? {
    if (!file.exists()) return null
    return runCatching { file.readText().trim() }
        .getOrNull()
        ?.takeIf { it.isNotEmpty() }
}

private fun readAssetDescription(context: Context, path: String): String? {
    return runCatching {
        context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8).trim() }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}

private fun deleteModel(context: Context, model: ModelSpec): Boolean {
    return when (val source = model.source) {
        is ModelSource.FilePath -> {
            val file = source.file
            val description = File(file.parentFile, "${file.nameWithoutExtension}.txt")
            val deleted = runCatching { file.delete() }.getOrDefault(false)
            runCatching { if (description.exists()) description.delete() }
            if (model.origin == ModelOrigin.DOWNLOADED) DownloadedModelPrefs.clearActive(context)
            deleted
        }
        is ModelSource.ContentUri -> false
        is ModelSource.Asset -> false
    }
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

/** Box colour when the plate's number was read and matches a known plate format (REQ-045). */
internal val PLATE_MATCHED_COLOR = Color(0xFF00E676)

/** Box colour when the number wasn't read or doesn't match any known plate format. */
internal val PLATE_UNMATCHED_COLOR = Color(0xFFFF1744)

/**
 * Green if this detection's OCR text resolved against a plate pattern, red otherwise. `ocrText` is
 * set only for a resolved number (unresolved OCR text never reaches the detection). Same as the
 * end-user app.
 */
internal fun plateBoxColor(det: Detection): Color =
    if (!det.ocrText.isNullOrEmpty()) PLATE_MATCHED_COLOR else PLATE_UNMATCHED_COLOR


// ------------------------
// Model update types + logic
// ------------------------

data class PendingModelUpdate(
    val version: String,
    val downloadUrl: String,
    val description: String,
    val s3Key: String
)

private suspend fun applyModelUpdate(
    context: Context,
    update: PendingModelUpdate,
    onComplete: (modelId: String) -> Unit
) = withContext(Dispatchers.IO) {
    val filename = update.s3Key.substringAfterLast("/")
    val dir = File(context.filesDir, "models/downloaded").apply { mkdirs() }
    val dest = File(dir, filename)
    val tmp  = File(dir, "$filename.download")

    ModelUpdateLog.log("Downloading model v${update.version}…")
    try {
        val conn = java.net.URL(update.downloadUrl).openConnection() as java.net.HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout    = 120_000
            if (conn.responseCode !in 200..299) {
                throw Exception("HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } }
        } finally {
            conn.disconnect()
        }

        // Remove old downloaded models
        dir.listFiles()?.forEach { f ->
            if (f != tmp) runCatching { f.delete() }
        }
        if (!tmp.renameTo(dest)) throw Exception("rename failed")

        val base = filename.substringBeforeLast(".")
        if (update.description.isNotEmpty()) {
            runCatching { File(dir, "$base.txt").writeText(update.description) }
        }

        DownloadedModelPrefs.setActive(
            context, update.version, update.s3Key,
            ownerSub = UploadPrefs.getCognitoUserId(context)
        )
        DownloadedModelPrefs.clearPending(context)
        ModelUpdateLog.log("Model v${update.version} installed", ModelUpdateLog.Level.SUCCESS)

        withContext(Dispatchers.Main) { onComplete("downloaded:$base") }
    } catch (e: Exception) {
        runCatching { tmp.delete() }
        ModelUpdateLog.log("Model download failed: ${e.message}", ModelUpdateLog.Level.ERROR)
        withContext(Dispatchers.Main) {
            android.widget.Toast.makeText(context, "Model download failed", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

private fun enqueueDatasetUpload(
    context: Context,
    zipFile: java.io.File,
    frameCount: Int,
    uploadServiceUrl: String,
    uploadOnMobileData: Boolean,
    deviceId: String
) {
    val networkType = if (uploadOnMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
    val constraints = Constraints.Builder().setRequiredNetworkType(networkType).build()
    val request = OneTimeWorkRequestBuilder<UploadDatasetWorker>()
        .setInputData(workDataOf(
            UploadDatasetWorker.KEY_ZIP_PATH        to zipFile.absolutePath,
            UploadDatasetWorker.KEY_DEVICE_ID       to deviceId,
            UploadDatasetWorker.KEY_UPLOAD_URL      to uploadServiceUrl,
            UploadDatasetWorker.KEY_USER_ID         to UploadPrefs.getCognitoUserId(context),
            UploadDatasetWorker.KEY_USER_POOL_ID    to UploadPrefs.getUserPoolId(context),
            UploadDatasetWorker.KEY_IDENTITY_POOL_ID to UploadPrefs.getIdentityPoolId(context),
            UploadDatasetWorker.KEY_FRAME_COUNT     to frameCount
        ))
        .addTag(zipFile.absolutePath)
        .addTag(UploadDatasetWorker.TAG_DATASET_UPLOAD)
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        zipFile.absolutePath, ExistingWorkPolicy.KEEP, request
    )
}

// ------------------------
// Public entry composable
// ------------------------

@Composable
fun LivePlateDetectionScreen(openContribute: Boolean = false) {
    val context = LocalContext.current

    // allow "retry" to refresh downloaded/custom models
    var reloadKey by rememberSaveable { mutableIntStateOf(0) }

    val models = remember(reloadKey) { availableModels(context) }

    var selectedId by rememberSaveable {
        mutableStateOf(ModelPrefs.getSelectedId(context))
    }
    var showClassNames by rememberSaveable {
        mutableStateOf(ModelPrefs.getShowLabels(context))
    }
    var scanIntervalMs by rememberSaveable {
        mutableIntStateOf(ModelPrefs.getScanIntervalMs(context))
    }

    // Exposure / torch live in Settings, not on the camera screen (same as the end-user app).
    // Zoom is the camera's own zoom, driven by pinch on the preview (no Settings control).
    // Session-scoped (survive rotation and the Settings round-trip), not persisted to prefs.
    var zoomRatio by rememberSaveable { mutableFloatStateOf(1f) }
    var exposureIndex by rememberSaveable { mutableIntStateOf(0) }
    var torchEnabled by rememberSaveable { mutableStateOf(false) }
    // Persisted: plate auto exposure owns exposure while on; the manual EV applies only when off.
    var plateAutoExposure by rememberSaveable {
        mutableStateOf(ModelPrefs.getPlateAutoExposure(context))
    }

    var collectTrainingData by rememberSaveable {
        mutableStateOf(ModelPrefs.getCollectTrainingData(context))
    }
    var collectFirstTimeShown by rememberSaveable {
        mutableStateOf(ModelPrefs.getCollectFirstTimeShown(context))
    }
    var storageQuotaMb by rememberSaveable {
        mutableIntStateOf(ModelPrefs.getStorageQuotaMb(context))
    }
    var uploadServiceUrl by rememberSaveable {
        mutableStateOf(UploadPrefs.getUploadUrl(context))
    }
    var uploadOnMobileData by rememberSaveable {
        mutableStateOf(UploadPrefs.getUploadOnMobileData(context))
    }
    var autoUploadTime by rememberSaveable {
        mutableStateOf(UploadPrefs.getAutoUploadTime(context))
    }
    val autoUploadLastDate = remember {
        UploadPrefs.getAutoUploadLastDate(context)
    }
    val authManager = remember { CognitoAuthManager(context) }
    var isSignedIn by rememberSaveable { mutableStateOf(authManager.isSignedIn()) }
    var signedInEmail by rememberSaveable { mutableStateOf(authManager.currentUserEmail()) }
    var sessionExpired by rememberSaveable { mutableStateOf(authManager.isSessionExpired()) }
    var pendingUpdate by remember { mutableStateOf<PendingModelUpdate?>(null) }
    val latestModelVersion    = remember(reloadKey) { DownloadedModelPrefs.getLatestVersion(context) }
    val compatibleModelVersion = remember(reloadKey) {
        DownloadedModelPrefs.getPendingVersion(context).takeIf { it.isNotEmpty() }
            ?: DownloadedModelPrefs.getVersion(context)
    }
    val lastModelCheckTime = remember(reloadKey) { DownloadedModelPrefs.getLastCheckTime(context) }
    var showAuth by rememberSaveable { mutableStateOf(false) }
    var showBackendConfig by rememberSaveable { mutableStateOf(false) }
    val deviceId = remember {
        DatasetExporter.computeDeviceId(
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        )
    }
    val exporter = remember { DatasetExporter(context) }

    // If first launch and nothing selected, open settings.
    var showSettings by rememberSaveable { mutableStateOf(selectedId == null) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var isModelEnabled by rememberSaveable { mutableStateOf(selectedId != null) }
    var stopDetectionRequested by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Re-seeds Cognito/API config if the app was rebuilt for a different backend; returns
        // true when the identity config changed, in which case the cached session is worthless.
        if (AppConfig.seedPrefsIfNeeded(context)) {
            isSignedIn = false
            signedInEmail = ""
            sessionExpired = false
            reloadKey++
        }
        if (uploadServiceUrl.isBlank()) uploadServiceUrl = UploadPrefs.getUploadUrl(context)
        if (openContribute) showExport = true
        AutoUploadWorker.schedule(context)
        // The heavier catch-up check (can trigger an immediate exportSync() + upload) is
        // deliberately NOT run here at raw process start — it's deferred until the camera
        // pipeline (LiveDetectionUi) has actually composed, so it doesn't compete with the
        // camera's own startup allocation burst for memory. See REQ-015 "Startup memory
        // robustness" and LiveDetectionUi's own LaunchedEffect(Unit).
    }

    LaunchedEffect(models) {
        if (models.isEmpty()) {
            if (selectedId != null) {
                selectedId = null
                ModelPrefs.clearSelected(context)
            }
            return@LaunchedEffect
        }
        val current = selectedId
        val valid = models.firstOrNull { it.id == current }?.id ?: models.first().id
        if (valid != current) {
            selectedId = valid
            ModelPrefs.setSelectedId(context, valid)
        }
    }

    // Background workers (UploadDatasetWorker, ModelCheckWorker) can discover that the
    // session expired while this screen isn't observing them. Re-sync from the cached
    // prefs whenever the Contribute screen is opened, so a stale "Signed in" state left
    // over from before the app was backgrounded doesn't linger.
    LaunchedEffect(showExport) {
        if (showExport) {
            isSignedIn = authManager.isSignedIn()
            signedInEmail = authManager.currentUserEmail()
            sessionExpired = authManager.isSessionExpired()
        }
    }

    LaunchedEffect(isSignedIn, reloadKey) {
        if (!isSignedIn) return@LaunchedEffect
        val version = DownloadedModelPrefs.getPendingVersion(context)
        if (version.isNotEmpty()) {
            pendingUpdate = PendingModelUpdate(
                version     = version,
                downloadUrl = DownloadedModelPrefs.getPendingDownloadUrl(context),
                description = DownloadedModelPrefs.getPendingDescription(context),
                s3Key       = DownloadedModelPrefs.getPendingS3Key(context)
            )
        }
    }

    val scope = rememberCoroutineScope()

    // Shared by every entry point that can start/end a session (AuthScreen, ContributeScreen,
    // NoModelsScreen) so the state transition is identical wherever it's triggered from.
    val handleSignedIn: (String) -> Unit = { _ ->
        isSignedIn = true
        signedInEmail = authManager.currentUserEmail()
        sessionExpired = false
        showAuth = false
        ModelUpdateLog.log("Signed in — checking for model updates")
        ModelCheckWorker.schedule(context)
        ModelCheckWorker.runOnce(context)
        // Restore the daily schedule in case a prior sign-out / config change cancelled it.
        AutoUploadWorker.schedule(context)
    }
    val handleSignOut: () -> Unit = {
        authManager.signOut()
        isSignedIn = false
        signedInEmail = ""
        sessionExpired = false
        AutoUploadWorker.cancel(context)
        ModelCheckWorker.cancel(context)
        ModelUpdateLog.log("Signed out — model updates paused (current model kept)")
        reloadKey++
    }
    // A backend reconfigure (REQ-032) invalidates any cached session/model the same way a
    // rebuilt-for-a-different-backend seed does — see AppConfig.seedPrefsIfNeeded().
    val handleBackendIdentityChanged: () -> Unit = {
        authManager.signOutAndWipeModel()
        isSignedIn = false
        signedInEmail = ""
        sessionExpired = false
        AutoUploadWorker.cancel(context)
        ModelCheckWorker.cancel(context)
        reloadKey++
    }
    // Routes to backend configuration first when it isn't set up yet, instead of opening
    // AuthScreen against an empty/invalid Cognito pool.
    val requestSignIn: () -> Unit = {
        if (AppConfig.isBackendConfigured(context)) showAuth = true else showBackendConfig = true
    }

    // A background worker (ModelCheckWorker, UploadDatasetWorker) can mark the session expired
    // while this screen is backgrounded. Re-read the cached auth state every time the app comes
    // back to the foreground so a stale "Signed in" never lingers on the camera screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                isSignedIn = authManager.isSignedIn()
                signedInEmail = authManager.currentUserEmail()
                sessionExpired = authManager.isSessionExpired()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ON_START only fires on resume; also poll so a session a worker expires while the app stays
    // foregrounded on one screen (camera, Contribute) is picked up within ~30 s. Three cheap
    // SharedPreferences reads.
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            authManager.isSessionExpired().let { if (it != sessionExpired) sessionExpired = it }
            authManager.isSignedIn().let { if (it != isSignedIn) isSignedIn = it }
            authManager.currentUserEmail().let { if (it != signedInEmail) signedInEmail = it }
        }
    }

    pendingUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = {
                pendingUpdate = null
                DownloadedModelPrefs.clearPending(context)
            },
            title = { Text("Detection model update") },
            text  = { Text("Model v${update.version} is available. Download and apply now?") },
            confirmButton = {
                TextButton(onClick = {
                    val captured = pendingUpdate
                    pendingUpdate = null
                    if (captured != null) {
                        scope.launch {
                            applyModelUpdate(context, captured) { modelId ->
                                ModelPrefs.setSelectedId(context, modelId)
                                selectedId = modelId
                                isModelEnabled = true
                                reloadKey++
                            }
                        }
                    }
                }) { Text("Update") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingUpdate = null
                    DownloadedModelPrefs.clearPending(context)
                }) { Text("Later") }
            }
        )
    }

    // If no models: show error and DO NOT init any detector. Sign-in must still be reachable
    // here — a fresh install with no bundled model, a different-user sign-in, or a backend
    // reconfigure can all land here, and the only escape is to (re-)authenticate and download.
    if (models.isEmpty()) {
        if (showBackendConfig) {
            BackendConfigScreen(
                onBack = { showBackendConfig = false },
                onSaved = { showBackendConfig = false; showAuth = true },
                onIdentityChanged = handleBackendIdentityChanged
            )
        } else if (showAuth) {
            AuthScreen(
                authManager = authManager,
                onSignedIn = handleSignedIn,
                onCancel = { showAuth = false }
            )
        } else {
            NoModelsScreen(
                onRetry = { reloadKey++ },
                isSignedIn = isSignedIn,
                sessionExpired = sessionExpired,
                signedInEmail = signedInEmail,
                onSignIn = requestSignIn,
                onSignOut = handleSignOut,
                onOpenBackendConfig = { showBackendConfig = true }
            )
        }
        return
    }

    val selected = models.firstOrNull { it.id == selectedId }

    if (showSettings || selected == null || !isModelEnabled || showAuth || showBackendConfig) {
        when {
            showBackendConfig -> BackendConfigScreen(
                onBack = { showBackendConfig = false },
                onSaved = { showBackendConfig = false },
                onIdentityChanged = handleBackendIdentityChanged
            )
            showAuth -> AuthScreen(
                authManager = authManager,
                onSignedIn = handleSignedIn,
                onCancel = { showAuth = false }
            )
            showExport -> ContributeScreen(
                onBack = { showExport = false },
                collectTrainingData = collectTrainingData,
                storageQuotaMb = storageQuotaMb,
                onStorageQuotaMbChange = { mb ->
                    ModelPrefs.setStorageQuotaMb(context, mb)
                    storageQuotaMb = mb
                },
                uploadServiceUrl = uploadServiceUrl,
                onUploadServiceUrlChange = { url ->
                    UploadPrefs.setUploadUrl(context, url)
                    uploadServiceUrl = url
                    AutoUploadWorker.schedule(context)
                },
                uploadOnMobileData = uploadOnMobileData,
                onUploadOnMobileDataChange = { v ->
                    UploadPrefs.setUploadOnMobileData(context, v)
                    uploadOnMobileData = v
                    AutoUploadWorker.schedule(context)
                },
                autoUploadTime = autoUploadTime,
                onAutoUploadTimeChange = { t ->
                    UploadPrefs.setAutoUploadTime(context, t)
                    autoUploadTime = t
                    AutoUploadWorker.schedule(context)
                },
                autoUploadLastDate = autoUploadLastDate,
                deviceId = deviceId,
                isSignedIn = isSignedIn,
                signedInEmail = signedInEmail,
                sessionExpired = sessionExpired,
                onSignIn = requestSignIn,
                onSignOut = handleSignOut
            )
            else -> SettingsScreen(
                models = models,
                selectedModelId = selectedId ?: models.first().id,
                onPick = { spec ->
                    val isNewModel = selectedId != spec.id
                    ModelPrefs.setSelectedId(context, spec.id)
                    selectedId = spec.id
                    if (isNewModel) {
                        ModelPrefs.setShowLabels(context, false)
                        showClassNames = false
                    }
                    isModelEnabled = true
                    showSettings = false
                    showExport = false
                    stopDetectionRequested = false
                },
                onDelete = { spec ->
                    if (!spec.isDeletable) return@SettingsScreen
                    deleteModel(context, spec)
                    ModelPrefs.clearConf(context, spec.id)
                    reloadKey++
                },
                confidenceForModel = { modelId ->
                    ModelPrefs.getConf(context, modelId)
                },
                onConfidenceChange = { modelId, conf ->
                    ModelPrefs.setConf(context, modelId, conf)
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
                },
                collectTrainingData = collectTrainingData,
                isSignedIn = isSignedIn,
                onCollectTrainingDataChange = { enable ->
                    ModelPrefs.setCollectTrainingData(context, enable)
                    collectTrainingData = enable
                    if (enable) {
                        // Capture only runs while signed in — send the user to sign in now so
                        // enabling the toggle actually starts saving frames.
                        if (!isSignedIn) requestSignIn()
                    } else {
                        AutoUploadWorker.cancel(context)
                    }
                },
                collectFirstTimeShown = collectFirstTimeShown,
                onCollectFirstTimeShownAck = {
                    ModelPrefs.setCollectFirstTimeShown(context, true)
                    collectFirstTimeShown = true
                },
                onNavigateToContribute = { showExport = true },
                onSignIn = requestSignIn,
                onOpenBackendConfig = { showBackendConfig = true },
                backendConfigured = AppConfig.isBackendConfigured(context),
                sessionExpired = sessionExpired,
                latestModelVersion = latestModelVersion,
                compatibleModelVersion = compatibleModelVersion,
                lastModelCheckTime = lastModelCheckTime,
                onCheckNow = if (isSignedIn) ({
                    // finally: performCheck may throw (session expired / not authorized) — the
                    // UI state must still be re-synced so the "expired" card and hidden button
                    // appear without needing a manual navigation away and back.
                    try {
                        ModelCheckWorker.performCheck(context)
                    } finally {
                        isSignedIn = authManager.isSignedIn()
                        sessionExpired = authManager.isSessionExpired()
                        signedInEmail = authManager.currentUserEmail()
                        reloadKey++
                    }
                }) else null
            )
        }
    } else {
        // Important: spec.conf may change in prefs in picker, so load fresh conf for runtime.
        val runtimeSpec = selected.copy(conf = ModelPrefs.getConf(context, selected.id))

        LiveDetectionUi(
            spec = runtimeSpec,
            stopDetectionRequested = stopDetectionRequested,
            showClassNames = showClassNames,
            onShowClassNamesChange = { show ->
                ModelPrefs.setShowLabels(context, show)
                showClassNames = show
            },
            collectTrainingData = collectTrainingData,
            storageQuotaMb = storageQuotaMb,
            scanIntervalMs = scanIntervalMs,
            zoomRatio = zoomRatio,
            onZoomRatioChange = { zoomRatio = it },
            exposureIndex = exposureIndex,
            plateAutoExposure = plateAutoExposure,
            torchEnabled = torchEnabled,
            isSignedIn = isSignedIn,
            onUploadNow = if (isSignedIn && uploadServiceUrl.isNotBlank()) {
                {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { exporter.exportSync(DatasetExporter.SplitConfig()) }
                        }
                        result.fold(
                            onSuccess = { zipFile ->
                                val frameCount = exporter.readStats().totalFrames
                                enqueueDatasetUpload(
                                    context, zipFile, frameCount,
                                    uploadServiceUrl, uploadOnMobileData, deviceId
                                )
                                Toast.makeText(context, "Upload queued", Toast.LENGTH_SHORT).show()
                            },
                            onFailure = {
                                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            } else null,
            onOpenContribute = {
                isModelEnabled = false
                showSettings = true
                showExport = true
                stopDetectionRequested = false
            },
            onRequestOpenSettings = { stopDetectionRequested = true },
            onDetectionStopped = {
                isModelEnabled = false
                showSettings = true
                showExport = false
                stopDetectionRequested = false
            }
        )
    }
}

// ------------------------
// UI screens
// ------------------------

@Composable
private fun NoModelsScreen(
    onRetry: () -> Unit,
    isSignedIn: Boolean,
    sessionExpired: Boolean,
    signedInEmail: String,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onOpenBackendConfig: () -> Unit
) {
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
                when {
                    sessionExpired ->
                        "Your sign-in has expired, so no model could be downloaded. " +
                        "Sign in again to restore the detection model."
                    isSignedIn ->
                        "No model is available yet. Tap Retry to check again, " +
                        "or rebuild the app with a valid MODEL_DOWNLOAD_TOKEN."
                    else ->
                        "No model was bundled with this build.\n\n" +
                        "Sign in to download a model automatically, " +
                        "or rebuild the app with a valid MODEL_DOWNLOAD_TOKEN."
                },
                style = MaterialTheme.typography.bodyMedium
            )

            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRetry) {
                    Text("Retry")
                }
                if (isSignedIn && !sessionExpired) {
                    OutlinedButton(onClick = onSignOut) {
                        Text("Sign out")
                    }
                } else {
                    Button(onClick = onSignIn) {
                        Text(if (sessionExpired) "Sign in again" else "Sign in")
                    }
                }
            }

            if (isSignedIn && signedInEmail.isNotBlank()) {
                Text(
                    "Signed in as $signedInEmail",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.6f)
                )
            }

            // Always reachable, independent of whatever the app currently believes about its own
            // configuration — the one place you can get to BackendConfigScreen no matter what.
            TextButton(onClick = onOpenBackendConfig) {
                Text("Configure backend…")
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
    collectTrainingData: Boolean,
    storageQuotaMb: Int,
    scanIntervalMs: Int,
    zoomRatio: Float,
    onZoomRatioChange: (Float) -> Unit,
    exposureIndex: Int,
    plateAutoExposure: Boolean,
    torchEnabled: Boolean,
    isSignedIn: Boolean,
    onUploadNow: (() -> Unit)?,
    onOpenContribute: () -> Unit,
    onRequestOpenSettings: () -> Unit,
    onDetectionStopped: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Shown once, before the camera is ever enabled (i.e. before the permission request below
    // runs) — not tied to collectTrainingData/signed-in state, since it applies to anyone about
    // to point the camera at cars, not just contributors uploading data.
    var guidelinesAcknowledged by rememberSaveable {
        mutableStateOf(ModelPrefs.getCaptureGuidelinesShown(context))
    }
    if (!guidelinesAcknowledged) {
        CaptureGuidelinesScreen(
            onAcknowledge = {
                ModelPrefs.setCaptureGuidelinesShown(context, true)
                guidelinesAcknowledged = true
            }
        )
        return
    }

    val trainingSaver = remember { TrainingDataSaver(context) }
    val exporter = remember { DatasetExporter(context) }

    // Frames are captured only while the user is signed in AND image saving is on.
    // `collectTrainingData` alone keeps driving the UI (banners, hidden buttons).
    val captureActive = collectTrainingData && isSignedIn
    @Suppress("DEPRECATION")
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "" }.getOrDefault("")
    }

    val scope = rememberCoroutineScope()
    var latestFrame by remember { mutableStateOf<Bitmap?>(null) }
    var captureOnCooldown by remember { mutableStateOf(false) }

    // Deferred here (rather than LivePlateDetectionScreen's app-start effect) so a same-launch
    // auto-export/upload doesn't compete with this screen's own camera-bind allocation burst —
    // see REQ-015 "Startup memory robustness". runCatchUpIfNeeded() is a cheap no-op once
    // today's auto-upload has already run, so re-firing on every return to this screen is safe.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            AutoUploadWorker.runCatchUpIfNeeded(context)
        }
    }

    var burstActive by remember { mutableStateOf(false) }
    var burstTarget by remember { mutableIntStateOf(100) }
    var burstCollected by remember { mutableIntStateOf(0) }
    var burstTargetText by remember { mutableStateOf("100") }
    var showBurstSetupDialog by remember { mutableStateOf(false) }
    var showBurstCompleteDialog by remember { mutableStateOf(false) }

    var storageUsageBytes by remember { mutableLongStateOf(0L) }
    val quotaBytes = storageQuotaMb.toLong() * 1024L * 1024L
    val usagePct = if (quotaBytes > 0) (storageUsageBytes * 100L / quotaBytes).toInt().coerceIn(0, 100) else 0
    val quotaReached = storageUsageBytes >= quotaBytes

    LaunchedEffect(captureActive, storageQuotaMb) {
        while (true) {
            storageUsageBytes = withContext(Dispatchers.IO) { exporter.trainingUsageBytes() }
            if (!captureActive) break
            delay(5_000)
        }
    }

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

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* granted or denied — notifications will silently no-op if denied */ }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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

    // Camera (sensor-crop / lens) zoom, re-applied when the camera rebinds.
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

    if (showBurstSetupDialog) {
        AlertDialog(
            onDismissRequest = { showBurstSetupDialog = false },
            title = { Text("Burst collection") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Number of photos to collect before pausing:")
                    OutlinedTextField(
                        value = burstTargetText,
                        onValueChange = { burstTargetText = it.filter { c -> c.isDigit() }.take(4) },
                        label = { Text("Count") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val count = burstTargetText.toIntOrNull()?.coerceAtLeast(1) ?: 100
                    burstTarget = count
                    burstTargetText = count.toString()
                    burstCollected = 0
                    burstActive = true
                    showBurstSetupDialog = false
                }) { Text("Start") }
            },
            dismissButton = {
                TextButton(onClick = { showBurstSetupDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showBurstCompleteDialog) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Collection complete") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("$burstTarget photos collected and saved.")
                    if (!isSignedIn || onUploadNow == null) {
                        Text(
                            "Sign in and configure the upload URL to send data to the server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onUploadNow != null) {
                        onUploadNow()
                        burstCollected = 0
                        burstActive = true
                        showBurstCompleteDialog = false
                    } else {
                        showBurstCompleteDialog = false
                        burstActive = false
                        onOpenContribute()
                    }
                }) {
                    Text(if (onUploadNow != null) "Send to server" else "Go to upload screen")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    burstActive = false
                    showBurstCompleteDialog = false
                }) { Text("Stop collecting") }
            }
        )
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
                // bar); the top bar is drawn over it. Same look as the end-user app.
                // Key by model id to rebind if it changes
                key(spec.id) {
                    CameraPreviewWithAnalysis(
                        detector = detector,
                        plateOCR = plateOCR,
                        collectTrainingData = captureActive && !quotaReached && !burstActive,
                        burstModeActive = burstActive,
                        onBurstFrameSaved = {
                            if (burstActive) {
                                burstCollected++
                                if (burstCollected >= burstTarget) {
                                    burstActive = false
                                    showBurstCompleteDialog = true
                                }
                            }
                        },
                        trainingSaver = trainingSaver,
                        appVersion = appVersion,
                        modelId = spec.id,
                        scoreThreshold = spec.conf,
                        scanIntervalMs = scanIntervalMs,
                        isDetectionEnabled = detectionEnabled,
                        onProcessingChanged = { isProcessing = it },
                        onCameraReady = { cam, factory ->
                            camera = cam
                            meteringPointFactory = factory
                        },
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
                            lastDetections = dets
                            lastFrameW = w
                            lastFrameH = h
                            analysisTick++
                        },
                        onLatestFrame = if (captureActive) { bmp ->
                            val old = latestFrame
                            latestFrame = bmp
                            old?.recycle()
                        } else null
                    )
                }

                // Overlay + gestures
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { overlaySize = it }
                        .pointerInput(camera) {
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

                    for (det in lastDetections) {
                        val boxColor = plateBoxColor(det)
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

            Column(modifier = Modifier.fillMaxWidth()) {
                // Top bar drawn over the picture, same layout as the end-user app: settings (left),
                // status (centre), the "detecting" dot (right). The collection-only capture and
                // burst buttons sit just before the dot. Zoom, exposure and torch are in Settings.
                // A soft dark gradient keeps the white icons and text readable over bright scenes.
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
                    IconButton(onClick = onRequestOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Open settings",
                            tint = Color.White
                        )
                    }

                    // Status between the menu button and the right-hand buttons, only while
                    // detection is running. Burst progress shows under it.
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (hasPermission && detectionEnabled && camera != null) {
                            Text(
                                text = detectionStatusText(lastDetections.size),
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        if (burstActive) {
                            Text(
                                text = "Burst: $burstCollected / $burstTarget",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Yellow.copy(alpha = 0.9f)
                            )
                        }
                    }

                    if (captureActive) {
                        val captureEnabled = !captureOnCooldown && latestFrame != null && !burstActive
                        IconButton(
                            onClick = {
                                if (captureOnCooldown || burstActive) return@IconButton
                                val frame = latestFrame ?: return@IconButton
                                if (quotaReached) {
                                    Toast.makeText(context, "Storage quota full", Toast.LENGTH_SHORT).show()
                                    return@IconButton
                                }
                                captureOnCooldown = true
                                scope.launch(Dispatchers.IO) {
                                    trainingSaver.saveFrameManual(frame, appVersion, spec.id)
                                }
                                Toast.makeText(context, "Frame saved", Toast.LENGTH_SHORT).show()
                                scope.launch {
                                    delay(1_000)
                                    captureOnCooldown = false
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Capture frame manually",
                                tint = if (captureEnabled) Color.White else Color.White.copy(alpha = 0.35f)
                            )
                        }

                        IconButton(
                            onClick = {
                                if (burstActive) {
                                    burstActive = false
                                } else {
                                    burstTargetText = burstTarget.toString()
                                    showBurstSetupDialog = true
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.BurstMode,
                                contentDescription = if (burstActive) "Stop burst collection" else "Start burst collection",
                                tint = if (burstActive) Color.Yellow else Color.White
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

                // Storage banners (below top bar, only while capture is active)
                if (captureActive && quotaReached) {
                    StorageBanner(
                        text = "Storage limit reached ($storageQuotaMb MB). Upload your buffered frames to keep collecting.",
                        isError = true,
                        actionLabel = "Upload",
                        onAction = onOpenContribute
                    )
                } else if (captureActive && usagePct >= 80) {
                    StorageBanner(
                        text = "Training storage at $usagePct% — upload your buffered frames soon.",
                        isError = false,
                        actionLabel = null,
                        onAction = null
                    )
                }
            }
        }
    }
}

/**
 * Top-bar status: "DETECTING..." while scanning with nothing found in the latest analysed frame,
 * "DETECTED" when that frame has detections. Same wording as the end-user app.
 */
// ------------------------
// Plate-aware auto exposure (REQ-044, ported from the end-user app)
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

/**
 * Fixed analysis (and saved training frame) size — not a setting, same as the end-user app. HD
 * 1280×720 is 16:9 like the end-user app's preview, so the full-screen picture is cropped the
 * same way, and it is one of the dataset's permitted frame sizes (REQ-042).
 */
private val ANALYSIS_RESOLUTION = AnalysisResolution.HD

/** Height of the camera screen's top bar: the 48dp settings button + 2×8dp vertical padding. */
private val TOP_BAR_HEIGHT = 64.dp

// ------------------------
// CameraX preview + analysis
// ------------------------

@Composable
private fun CameraPreviewWithAnalysis(
    detector: PlateDetector,
    plateOCR: PlateOCR,
    collectTrainingData: Boolean,
    burstModeActive: Boolean = false,
    onBurstFrameSaved: (() -> Unit)? = null,
    trainingSaver: TrainingDataSaver,
    appVersion: String,
    modelId: String,
    scoreThreshold: Float,
    scanIntervalMs: Int,
    isDetectionEnabled: Boolean,
    onProcessingChanged: (Boolean) -> Unit,
    onCameraReady: (Camera, MeteringPointFactory) -> Unit,
    onResult: (List<Detection>, Int, Int, Long) -> Unit,
    onLatestFrame: ((Bitmap) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val detectorState by rememberUpdatedState(detector)
    val plateOCRState by rememberUpdatedState(plateOCR)
    val collectTrainingDataState by rememberUpdatedState(collectTrainingData)
    val burstModeActiveState by rememberUpdatedState(burstModeActive)
    val onBurstFrameSavedState by rememberUpdatedState(onBurstFrameSaved)
    val appVersionState by rememberUpdatedState(appVersion)
    val modelIdState by rememberUpdatedState(modelId)
    val thresholdState by rememberUpdatedState(scoreThreshold)
    val detectionEnabledState by rememberUpdatedState(isDetectionEnabled)
    val onResultState by rememberUpdatedState(onResult)
    val onProcessingChangedState by rememberUpdatedState(onProcessingChanged)
    val scanIntervalMsState by rememberUpdatedState(scanIntervalMs)

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    // Results are posted from the analysis thread to the main thread; one can still be queued
    // when this composable leaves (Settings opened, app closed). Drop such late callbacks —
    // otherwise they reach already-released resources (e.g. the beep's ToneGenerator).
    val alive = remember { AtomicBoolean(true) }

    DisposableEffect(Unit) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        // This screen's own use cases. The camera provider is process-wide, so on dispose only
        // these are unbound: unbindAll() there also killed the camera of a newer activity that
        // had already bound (e.g. Samsung relaunching the app after an update, then a second
        // launch) and left the picture black with no analysis.
        var boundUseCases: Array<androidx.camera.core.UseCase> = emptyArray()

        val listener = Runnable {
            if (!alive.get()) return@Runnable // left before the provider was ready: don't bind
            val cameraProvider = cameraProviderFuture.get()

            // Pin aspect ratio as well as size: with only a bound size CameraX prefers 4:3, so "HD"
            // would come back as 1280×960. Preview shares the ratio because the detection overlay
            // is mapped onto it assuming the same aspect as the analysis frame.
            val aspectRatio = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY

            val preview = Preview.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setAspectRatioStrategy(aspectRatio).build()
                )
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val imageAnalysisBuilder = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(aspectRatio)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                android.util.Size(ANALYSIS_RESOLUTION.width, ANALYSIS_RESOLUTION.height),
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

                    when {
                        burstModeActiveState -> {
                            if (dets.isNotEmpty()) {
                                trainingSaver.saveFrame(rotated, dets, appVersionState, modelIdState)
                            } else {
                                trainingSaver.saveFrameManual(rotated, appVersionState, modelIdState)
                            }
                            mainExecutor.execute { if (alive.get()) onBurstFrameSavedState?.invoke() }
                        }
                        collectTrainingDataState && dets.isNotEmpty() -> {
                            trainingSaver.saveFrame(rotated, dets, appVersionState, modelIdState)
                        }
                    }

                    val ms = (System.nanoTime() - t0) / 1_000_000

                    val onLatestFrameState = onLatestFrame
                    val frameCopy = if (onLatestFrameState != null)
                        rotated?.copy(rotated.config ?: Bitmap.Config.ARGB_8888, false)
                    else null

                    val frameW = rotated.width
                    val frameH = rotated.height
                    mainExecutor.execute {
                        if (!alive.get()) {
                            frameCopy?.recycle()
                            return@execute
                        }
                        if (frameCopy != null) onLatestFrameState?.invoke(frameCopy)
                        onResultState(dets, frameW, frameH, ms)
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
            boundUseCases = arrayOf(preview, imageAnalysis)
            mainExecutor.execute {
                if (alive.get()) onCameraReady(boundCamera, previewView.meteringPointFactory)
            }
        }

        cameraProviderFuture.addListener(listener, mainExecutor)

        onDispose {
            alive.set(false)
            val useCases = boundUseCases
            if (useCases.isNotEmpty()) {
                runCatching { cameraProviderFuture.get().unbind(*useCases) }
            }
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

fun sourceLabel(model: ModelSpec): String {
    return when (model.origin) {
        ModelOrigin.DEFAULT -> "Built into app"
        ModelOrigin.DOWNLOADED -> "Downloaded from server"
        ModelOrigin.CUSTOM -> "custom model"
        ModelOrigin.LEGACY_EXTERNAL -> "external file"
    }
}

@Composable
fun StorageBanner(
    text: String,
    isError: Boolean,
    actionLabel: String?,
    onAction: (() -> Unit)?
) {
    val bg = if (isError) Color(0xFFB71C1C) else Color(0xFFF57F17)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
