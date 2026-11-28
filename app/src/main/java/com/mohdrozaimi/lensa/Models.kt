package com.mohdrozaimi.lensa

import android.content.Context
import android.graphics.ColorMatrix
import android.hardware.camera2.CaptureRequest
import androidx.camera.video.Quality
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class CamMode(val label: String, val isVideo: Boolean) {
    NIGHT("MALAM", false),
    PORTRAIT("POTRET", false),
    PHOTO("FOTO", false),
    VIDEO("VIDEO", true),
    PRO("PRO", false),
    FOOD("MAKANAN", false),
    PRO_VIDEO("PRO VIDEO", true),
    MONO("HITAM PUTIH", false);

    val isPro get() = this == PRO || this == PRO_VIDEO
}

val MAIN_TABS = listOf(CamMode.NIGHT, CamMode.PORTRAIT, CamMode.PHOTO, CamMode.VIDEO, CamMode.PRO)
val MORE_MODES = listOf(CamMode.FOOD, CamMode.PRO_VIDEO, CamMode.MONO)

enum class FlashSetting { OFF, AUTO, ON }

enum class TimerSetting(val seconds: Int) { OFF(0), S3(3), S10(10) }

/** long:short ratio. FULL uses the size of the screen. */
enum class RatioSetting(val label: String, val long: Float, val short: Float) {
    R4_3("3:4", 4f, 3f),
    R16_9("9:16", 16f, 9f),
    R1_1("1:1", 1f, 1f),
    FULL("Penuh", 0f, 0f)
}

enum class VideoQ(val label: String, val quality: Quality) {
    HD("HD", Quality.HD),
    FHD("FHD", Quality.FHD),
    UHD("UHD 4K", Quality.UHD)
}

enum class WbOption(val label: String, val mode: Int?) {
    AUTO("Auto", null),
    DAYLIGHT("Siang", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("Mendung", CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    SHADE("Teduh", CaptureRequest.CONTROL_AWB_MODE_SHADE),
    TUNGSTEN("Tungsten", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT),
    FLUO("Pendarfluor", CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT)
}

enum class FilterType(val label: String, val swatch: Long) {
    NONE("Asal", 0xFF9E9E9E),
    WARM("Hangat", 0xFFFFA65C),
    COOL("Sejuk", 0xFF5CB8FF),
    VIVID("Vivid", 0xFFFF4F8B),
    MONO("Mono", 0xFFE0E0E0),
    VINTAGE("Vintaj", 0xFFC9A26B),
    DRAMA("Drama", 0xFF4A4A6A),
    FOOD("Makanan", 0xFFFF7A3D);

    fun matrix(): ColorMatrix? = when (this) {
        NONE -> null
        WARM -> ColorMatrix(
            floatArrayOf(
                1.10f, 0f, 0f, 0f, 10f,
                0f, 1.02f, 0f, 0f, 4f,
                0f, 0f, 0.88f, 0f, -6f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        COOL -> ColorMatrix(
            floatArrayOf(
                0.90f, 0f, 0f, 0f, -4f,
                0f, 1.00f, 0f, 0f, 2f,
                0f, 0f, 1.12f, 0f, 10f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        VIVID -> ColorMatrix().apply { setSaturation(1.45f) }
        MONO -> ColorMatrix().apply { setSaturation(0f) }
        VINTAGE -> ColorMatrix().apply {
            setSaturation(0.55f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, 18f,
                        0f, 0.95f, 0f, 0f, 8f,
                        0f, 0f, 0.80f, 0f, -4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        DRAMA -> ColorMatrix().apply {
            setSaturation(0.85f)
            postConcat(contrast(1.3f))
        }
        FOOD -> ColorMatrix().apply {
            setSaturation(1.3f)
            postConcat(WARM.matrix()!!)
        }
    }

    companion object {
        fun contrast(c: Float): ColorMatrix {
            val t = (1f - c) * 128f
            return ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }

        /** Brighten for the software night mode. */
        fun night(): ColorMatrix = ColorMatrix(
            floatArrayOf(
                1.35f, 0f, 0f, 0f, 12f,
                0f, 1.35f, 0f, 0f, 12f,
                0f, 0f, 1.35f, 0f, 12f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }
}

/** Saved user settings (SharedPreferences backed, observable by Compose). */
class AppSettings(context: Context) {
    private val sp = context.getSharedPreferences("lensa", Context.MODE_PRIVATE)

    var grid by mutableStateOf(sp.getBoolean("grid", false)); private set
    var shutterSound by mutableStateOf(sp.getBoolean("sound", true)); private set
    var volumeShutter by mutableStateOf(sp.getBoolean("volume", true)); private set
    var mirrorFront by mutableStateOf(sp.getBoolean("mirror", true)); private set
    var highQuality by mutableStateOf(sp.getBoolean("hq", true)); private set
    var videoQuality by mutableStateOf(
        runCatching { VideoQ.valueOf(sp.getString("vq", "FHD")!!) }.getOrDefault(VideoQ.FHD)
    ); private set

    fun updateGrid(v: Boolean) { grid = v; sp.edit().putBoolean("grid", v).apply() }
    fun updateShutterSound(v: Boolean) { shutterSound = v; sp.edit().putBoolean("sound", v).apply() }
    fun updateVolumeShutter(v: Boolean) { volumeShutter = v; sp.edit().putBoolean("volume", v).apply() }
    fun updateMirrorFront(v: Boolean) { mirrorFront = v; sp.edit().putBoolean("mirror", v).apply() }
    fun updateHighQuality(v: Boolean) { highQuality = v; sp.edit().putBoolean("hq", v).apply() }
    fun updateVideoQuality(v: VideoQ) { videoQuality = v; sp.edit().putString("vq", v.name).apply() }
}

val ISO_STOPS = listOf(50, 100, 200, 400, 800, 1600, 3200, 6400)

/** Shutter speeds in nanoseconds. */
val SHUTTER_STOPS: List<Long> = listOf(
    4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2
).map { 1_000_000_000L / it } + listOf(1_000_000_000L)

fun shutterLabel(ns: Long): String =
    if (ns >= 1_000_000_000L) "${ns / 1_000_000_000L}s"
    else "1/${Math.round(1_000_000_000.0 / ns)}"
