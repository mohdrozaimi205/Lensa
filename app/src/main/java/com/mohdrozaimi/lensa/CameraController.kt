package com.mohdrozaimi.lensa

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Range
import android.view.Surface
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.QualitySelector
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

class CameraController(private val context: Context, private val settings: AppSettings) {

    val previewView: PreviewView = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }

    var mode by mutableStateOf(CamMode.PHOTO); private set
    var lensFacing by mutableIntStateOf(CameraSelector.LENS_FACING_BACK); private set
    var flash by mutableStateOf(FlashSetting.OFF); private set
    var timer by mutableStateOf(TimerSetting.OFF); private set
    var ratio by mutableStateOf(RatioSetting.R4_3); private set
    var filter by mutableStateOf(FilterType.NONE); private set
    var zoom by mutableFloatStateOf(1f); private set
    var minZoom by mutableFloatStateOf(1f); private set
    var maxZoom by mutableFloatStateOf(1f); private set
    var blurStrength by mutableFloatStateOf(6f)
    var isRecording by mutableStateOf(false); private set
    var isPaused by mutableStateOf(false); private set
    var recordSeconds by mutableLongStateOf(0L); private set
    var countdown by mutableIntStateOf(0); private set
    var busy by mutableStateOf(false); private set
    var screenFlash by mutableStateOf(false); private set
    var hasFlash by mutableStateOf(false); private set
    var nightUsesExtension by mutableStateOf(false); private set
    var canSnapshot by mutableStateOf(false); private set
    var thumbnail by mutableStateOf<Bitmap?>(null); private set
    var hasBackAndFront by mutableStateOf(true); private set

    /** height / width of the visible preview box, used for the "Penuh" ratio. */
    var viewRatio = 2f

    // ---- Pro state ----
    var proIso by mutableStateOf<Int?>(null); private set
    var proShutter by mutableStateOf<Long?>(null); private set
    var proEv by mutableIntStateOf(0); private set
    var proWb by mutableStateOf(WbOption.AUTO); private set
    var proFocus by mutableStateOf<Float?>(null); private set
    var isoRange by mutableStateOf<Range<Int>?>(null); private set
    var expRange by mutableStateOf<Range<Long>?>(null); private set
    var minFocusDist by mutableFloatStateOf(0f); private set
    var manualSensor by mutableStateOf(false); private set
    var evMin by mutableIntStateOf(0); private set
    var evMax by mutableIntStateOf(0); private set
    var evStep by mutableFloatStateOf(0f); private set

    private var lastUri: Uri? = null
    private var lastIsVideo = false
    private var provider: ProcessCameraProvider? = null
    private var extensions: ExtensionsManager? = null
    private var owner: LifecycleOwner? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var targetRotation = Surface.ROTATION_0
    private val sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }
    private val mainExecutor = ContextCompat.getMainExecutor(context)

    val cropFactor: Float get() = if (zoom > maxZoom && maxZoom > 0f) zoom / maxZoom else 1f
    val maxTotalZoom: Float
        get() = min(30f, max(maxZoom, 1f) * if (lensFacing == CameraSelector.LENS_FACING_BACK) 4f else 2f)

    val zoomPresets: List<Float>
        get() = buildList {
            if (minZoom < 0.95f) add(minZoom)
            add(1f); add(2f); add(5f); add(10f)
        }.filter { it <= maxTotalZoom + 0.01f }

    fun effectiveFilter(): FilterType = when (mode) {
        CamMode.MONO -> FilterType.MONO
        CamMode.FOOD -> if (filter == FilterType.NONE) FilterType.FOOD else filter
        CamMode.VIDEO, CamMode.PRO_VIDEO -> FilterType.NONE
        else -> filter
    }

    private fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------ setup

    suspend fun start(lifecycleOwner: LifecycleOwner) {
        owner = lifecycleOwner
        val p = ProcessCameraProvider.getInstance(context).awaitResult(context)
        provider = p
        extensions = runCatching { ExtensionsManager.getInstanceAsync(context, p).awaitResult(context) }.getOrNull()
        hasBackAndFront = runCatching {
            p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) && p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        }.getOrDefault(false)
        bind()
        loadLatest()
    }

    private suspend fun loadLatest() {
        val found = withContext(Dispatchers.IO) { ImageTools.latestMedia(context) } ?: return
        onSaved(found.first, found.second)
    }

    private fun flashModeForCapture(): Int = when (flash) {
        FlashSetting.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
    }

    fun bind() {
        val p = provider ?: return
        val lo = owner ?: return
        p.unbindAll()
        camera = null

        var base = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        if (!runCatching { p.hasCamera(base) }.getOrDefault(false)) {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
            base = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        }
        var selector = base
        nightUsesExtension = false
        val ext = extensions
        if (mode == CamMode.NIGHT && ext != null &&
            runCatching { ext.isExtensionAvailable(base, ExtensionMode.NIGHT) }.getOrDefault(false)
        ) {
            selector = ext.getExtensionEnabledCameraSelector(base, ExtensionMode.NIGHT)
            nightUsesExtension = true
        }

        val wide = mode.isVideo || ratio == RatioSetting.R16_9 || ratio == RatioSetting.FULL
        val resSel = ResolutionSelector.Builder()
            .setAspectRatioStrategy(
                if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            ).build()

        val preview = Preview.Builder().setResolutionSelector(resSel).build()
        preview.setSurfaceProvider(previewView.surfaceProvider)

        val ic = ImageCapture.Builder()
            .setResolutionSelector(resSel)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setFlashMode(flashModeForCapture())
            .setTargetRotation(targetRotation)
            .build()

        try {
            if (mode.isVideo) {
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            settings.videoQuality.quality,
                            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                        )
                    ).build()
                val vc = VideoCapture.withOutput(recorder)
                vc.targetRotation = targetRotation
                videoCapture = vc
                camera = try {
                    p.bindToLifecycle(lo, selector, preview, vc, ic).also {
                        imageCapture = ic; canSnapshot = true
                    }
                } catch (e: Exception) {
                    p.unbindAll()
                    imageCapture = null; canSnapshot = false
                    p.bindToLifecycle(lo, selector, preview, vc)
                }
            } else {
                videoCapture = null
                canSnapshot = false
                imageCapture = ic
                camera = p.bindToLifecycle(lo, selector, preview, ic)
            }
        } catch (e: Exception) {
            toast("Gagal buka kamera: ${e.message}")
            return
        }

        val cam = camera ?: return
        hasFlash = cam.cameraInfo.hasFlashUnit()
        cam.cameraInfo.zoomState.value?.let {
            minZoom = it.minZoomRatio
            maxZoom = it.maxZoomRatio
        } ?: run { minZoom = 1f; maxZoom = 1f }
        setZoom(zoom)
        readCapabilities(cam)
        applyPro()
        if (mode.isVideo) cam.cameraControl.enableTorch(flash == FlashSetting.ON && hasFlash)
        updatePreviewEffect()
    }

    // ------------------------------------------------------------------ controls

    fun selectMode(m: CamMode) {
        if (isRecording || m == mode) return
        mode = m
        if (m.isVideo && flash == FlashSetting.AUTO) flash = FlashSetting.OFF
        bind()
    }

    fun switchCamera() {
        if (isRecording || busy) return
        if (!hasBackAndFront) { toast("Peranti ini hanya ada satu kamera"); return }
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
            CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        zoom = 1f
        bind()
    }

    fun cycleFlash() {
        val front = lensFacing == CameraSelector.LENS_FACING_FRONT
        if (!hasFlash && !front) { toast("Kamera ini tiada lampu flash"); return }
        flash = if (mode.isVideo || front) {
            if (flash == FlashSetting.ON) FlashSetting.OFF else FlashSetting.ON
        } else when (flash) {
            FlashSetting.OFF -> FlashSetting.AUTO
            FlashSetting.AUTO -> FlashSetting.ON
            FlashSetting.ON -> FlashSetting.OFF
        }
        imageCapture?.flashMode = flashModeForCapture()
        if (mode.isVideo && hasFlash) camera?.cameraControl?.enableTorch(flash == FlashSetting.ON)
        if (front && flash == FlashSetting.ON) toast("Flash skrin dihidupkan")
    }

    fun cycleTimer() {
        timer = when (timer) {
            TimerSetting.OFF -> TimerSetting.S3
            TimerSetting.S3 -> TimerSetting.S10
            TimerSetting.S10 -> TimerSetting.OFF
        }
    }

    fun cycleRatio() {
        val wasWide = ratio == RatioSetting.R16_9 || ratio == RatioSetting.FULL
        ratio = RatioSetting.entries[(ratio.ordinal + 1) % RatioSetting.entries.size]
        val isWide = ratio == RatioSetting.R16_9 || ratio == RatioSetting.FULL
        if (wasWide != isWide) bind()
    }

    fun selectFilter(f: FilterType) {
        filter = f
        updatePreviewEffect()
    }

    fun cycleVideoQuality() {
        if (isRecording) return
        val next = VideoQ.entries[(settings.videoQuality.ordinal + 1) % VideoQ.entries.size]
        settings.updateVideoQuality(next)
        bind()
    }

    fun refreshVideoQuality() { if (mode.isVideo && !isRecording) bind() }

    fun setZoom(z: Float) {
        zoom = z.coerceIn(minZoom, maxTotalZoom)
        camera?.cameraControl?.setZoomRatio(min(zoom, maxZoom))
    }

    fun pinch(factor: Float) = setZoom(zoom * factor)

    fun focusAt(x: Float, y: Float) {
        if (mode.isPro && proFocus != null) return
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(4, TimeUnit.SECONDS).build()
        runCatching { cam.cameraControl.startFocusAndMetering(action) }
    }

    fun updateRotation(rotation: Int) {
        if (rotation == targetRotation) return
        targetRotation = rotation
        deviceRotationListener?.invoke(rotation)
        imageCapture?.targetRotation = rotation
        if (!isRecording) videoCapture?.targetRotation = rotation
    }

    var deviceRotationListener: ((Int) -> Unit)? = null

    private fun updatePreviewEffect() {
        if (Build.VERSION.SDK_INT < 31) return
        val m = effectiveFilter().matrix()
            ?: if (mode == CamMode.NIGHT && !nightUsesExtension) FilterType.night() else null
        previewView.setRenderEffect(m?.let { RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(it)) })
    }

    // ------------------------------------------------------------------ pro

    @OptIn(ExperimentalCamera2Interop::class)
    private fun readCapabilities(cam: Camera) {
        runCatching {
            val info = Camera2CameraInfo.from(cam.cameraInfo)
            isoRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            expRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            minFocusDist = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val caps = info.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
            manualSensor = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) &&
                isoRange != null && expRange != null
        }
        val es = cam.cameraInfo.exposureState
        if (es.isExposureCompensationSupported) {
            evMin = es.exposureCompensationRange.lower
            evMax = es.exposureCompensationRange.upper
            evStep = es.exposureCompensationStep.toFloat()
        } else {
            evMin = 0; evMax = 0; evStep = 0f
        }
        proEv = proEv.coerceIn(evMin, evMax)
    }

    val isoChoices: List<Int>
        get() = isoRange?.let { r -> ISO_STOPS.filter { it in r.lower..r.upper } } ?: emptyList()

    val shutterChoices: List<Long>
        get() = expRange?.let { r -> SHUTTER_STOPS.filter { it in r.lower..r.upper } } ?: emptyList()

    fun setIso(v: Int?) { proIso = v; applyPro() }
    fun setShutter(v: Long?) { proShutter = v; applyPro() }
    fun setEv(v: Int) { proEv = v.coerceIn(evMin, evMax); applyPro() }
    fun setWb(v: WbOption) { proWb = v; applyPro() }
    fun setFocus(v: Float?) { proFocus = v; applyPro() }

    fun resetPro() {
        proIso = null; proShutter = null; proEv = 0; proWb = WbOption.AUTO; proFocus = null
        applyPro()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyPro() {
        val cam = camera ?: return
        val c2 = Camera2CameraControl.from(cam.cameraControl)
        val nightBoost = mode == CamMode.NIGHT && !nightUsesExtension
        if (!mode.isPro) {
            runCatching { c2.clearCaptureRequestOptions() }
            if (evMax > evMin) {
                cam.cameraControl.setExposureCompensationIndex(if (nightBoost) evMax * 2 / 3 else 0)
            }
            return
        }
        val b = CaptureRequestOptions.Builder()
        val iso = isoRange
        val exp = expRange
        if (manualSensor && iso != null && exp != null && (proIso != null || proShutter != null)) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.setCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                (proIso ?: 400).coerceIn(iso.lower, iso.upper)
            )
            b.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                (proShutter ?: 16_666_666L).coerceIn(exp.lower, exp.upper)
            )
        }
        proWb.mode?.let { b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, it) }
        val f = proFocus
        if (f != null && minFocusDist > 0f) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, f)
        }
        runCatching { c2.setCaptureRequestOptions(b.build()) }
        if (evMax > evMin) cam.cameraControl.setExposureCompensationIndex(proEv)
    }

    // ------------------------------------------------------------------ capture

    fun shutter(scope: CoroutineScope) {
        if (mode.isVideo) toggleRecording(scope) else capturePhoto(scope, snapshot = false)
    }

    private suspend fun ImageCapture.takeInMemory(): ImageProxy = suspendCancellableCoroutine { c ->
        takePicture(mainExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) = c.resume(image)
            override fun onError(exception: ImageCaptureException) = c.resumeWithException(exception)
        })
    }

    private suspend fun runCountdown() {
        val s = timer.seconds
        if (s <= 0) return
        for (i in s downTo 1) {
            countdown = i
            if (settings.shutterSound) sound.play(MediaActionSound.FOCUS_COMPLETE)
            delay(1000)
        }
        countdown = 0
    }

    fun capturePhoto(scope: CoroutineScope, snapshot: Boolean) {
        if (busy || countdown > 0) return
        val ic = imageCapture ?: run { toast("Kamera belum sedia"); return }
        scope.launch {
            if (!snapshot) runCountdown()
            busy = true
            try {
                val front = lensFacing == CameraSelector.LENS_FACING_FRONT
                if (front && flash == FlashSetting.ON && !snapshot) {
                    screenFlash = true
                    delay(450)
                }
                if (settings.shutterSound) sound.play(MediaActionSound.SHUTTER_CLICK)
                val proxy = ic.takeInMemory()
                screenFlash = false
                val captureMode = mode
                val ratioLS = when {
                    captureMode.isVideo -> 16f / 9f
                    ratio == RatioSetting.FULL -> viewRatio
                    else -> ratio.long / ratio.short
                }
                val crop = cropFactor
                val filterNow = effectiveFilter()
                val nightSoft = captureMode == CamMode.NIGHT && !nightUsesExtension
                val blur = blurStrength
                val quality = if (settings.highQuality) 95 else 85
                val mirror = front && settings.mirrorFront
                val uri = withContext(Dispatchers.Default) {
                    val rot = proxy.imageInfo.rotationDegrees
                    var bmp = try { proxy.toBitmap() } finally { proxy.close() }
                    bmp = ImageTools.rotate(bmp, rot, mirror)
                    bmp = ImageTools.cropToRatio(bmp, ratioLS, crop)
                    if (captureMode == CamMode.PORTRAIT) {
                        bmp = runCatching { ImageTools.portrait(bmp, blur) }.getOrElse { bmp }
                    }
                    if (nightSoft) bmp = ImageTools.applyMatrix(bmp, FilterType.night())
                    filterNow.matrix()?.let { bmp = ImageTools.applyMatrix(bmp, it) }
                    if (captureMode == CamMode.FOOD) bmp = ImageTools.vignette(bmp)
                    ImageTools.saveJpeg(context, bmp, quality)
                }
                onSaved(uri, false)
            } catch (e: Exception) {
                toast("Gagal ambil gambar: ${e.message}")
            } finally {
                screenFlash = false
                busy = false
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun toggleRecording(scope: CoroutineScope) {
        val active = recording
        if (active != null) { active.stop(); return }
        if (countdown > 0) return
        val vc = videoCapture ?: run { toast("Kamera video belum sedia"); return }
        scope.launch {
            runCountdown()
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, ImageTools.fileName("LENSA_") + ".mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Lensa")
            }
            val opts = MediaStoreOutputOptions.Builder(
                context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            ).setContentValues(values).build()
            var pending = vc.output.prepareRecording(context, opts)
            val audioOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (audioOk) pending = pending.withAudioEnabled()
            if (settings.shutterSound) sound.play(MediaActionSound.START_VIDEO_RECORDING)
            recording = pending.start(mainExecutor) { ev ->
                when (ev) {
                    is VideoRecordEvent.Start -> { isRecording = true; isPaused = false; recordSeconds = 0 }
                    is VideoRecordEvent.Status ->
                        recordSeconds = ev.recordingStats.recordedDurationNanos / 1_000_000_000L
                    is VideoRecordEvent.Pause -> isPaused = true
                    is VideoRecordEvent.Resume -> isPaused = false
                    is VideoRecordEvent.Finalize -> {
                        isRecording = false; isPaused = false; recordSeconds = 0; recording = null
                        if (settings.shutterSound) sound.play(MediaActionSound.STOP_VIDEO_RECORDING)
                        val uri = ev.outputResults.outputUri
                        if (uri != Uri.EMPTY) {
                            onSaved(uri, true)
                            toast("Video disimpan")
                        } else toast("Rakaman gagal (kod ${ev.error})")
                    }
                }
            }
        }
    }

    fun togglePause() {
        val r = recording ?: return
        if (isPaused) r.resume() else r.pause()
    }

    private fun onSaved(uri: Uri, isVideo: Boolean) {
        lastUri = uri
        lastIsVideo = isVideo
        thumbnail = ImageTools.thumbnail(context, uri, isVideo)
    }

    fun openGallery() {
        val uri = lastUri ?: run { toast("Belum ada gambar atau video"); return }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, if (lastIsVideo) "video/*" else "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure { toast("Tiada app galeri untuk buka fail") }
    }

    fun release() {
        recording?.stop()
        recording = null
        runCatching { provider?.unbindAll() }
        sound.release()
    }
}
