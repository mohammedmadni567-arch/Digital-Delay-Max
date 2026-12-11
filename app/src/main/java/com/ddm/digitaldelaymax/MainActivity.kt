package com.ddm.digitaldelaymax

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ddm.digitaldelaymax.audio.AudioDeviceHelper
import com.ddm.digitaldelaymax.audio.NativeAudioBridge
import com.ddm.digitaldelaymax.hardware.FootswitchAction
import com.ddm.digitaldelaymax.hardware.FootswitchHandler
import com.ddm.digitaldelaymax.presets.DdmMode
import com.ddm.digitaldelaymax.presets.DdmPreset
import com.ddm.digitaldelaymax.presets.PresetRepository
import com.ddm.digitaldelaymax.presets.TapTempoManager
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// In-memory session holder:
// - Minimizing / leaving app keeps exact live state while app stays in Recents.
// - Swiping app away from Recents terminates process & resets cleanly to fresh BOSS DD-6 defaults.
private object DdmProcessSession {
    var liveState: DdmPreset? = null
}

class MainActivity : ComponentActivity() {
    private var keyEventDispatcher: ((Int, KeyEvent?) -> Boolean)? = null
    private var keepRunningInBackground: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DigitalDelayMaxApp(
                registerKeyDispatcher = { dispatcher ->
                    keyEventDispatcher = dispatcher
                },
                onKeepScreenOnChanged = { enabled ->
                    if (enabled) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                },
                onBackgroundAudioChanged = { enabled ->
                    keepRunningInBackground = enabled
                }
            )
        }
    }

    override fun onStop() {
        super.onStop()
        if (!keepRunningInBackground && NativeAudioBridge.isRunning()) {
            NativeAudioBridge.stopRecording()
            NativeAudioBridge.stopEngine()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyEventDispatcher?.invoke(keyCode, event) == true) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        keyEventDispatcher = null
        if (!isChangingConfigurations) {
            if (NativeAudioBridge.isRecording()) {
                NativeAudioBridge.stopRecording()
            }
            if (NativeAudioBridge.isRunning()) {
                NativeAudioBridge.stopEngine()
            }
        }
    }
}

// ==================== COLORS ====================

private object DdmColors {
    val outerBlack = Color(0xFF0B0D10)
    val pedalCreamTop = Color(0xFFF6F2E6)
    val pedalCreamBottom = Color(0xFFEAE3CE)
    val darkFaceplateTop = Color(0xFF25282E)
    val darkFaceplateBottom = Color(0xFF131519)
    val royalBlue = Color(0xFF2352A8)
    val brightBlue = Color(0xFF3378F6)
    val cyanText = Color(0xFF56C8FF)
    val ledRed = Color(0xFFFF2B2B)
    val ledGreen = Color(0xFF22C55E)
    val amberGold = Color(0xFFF59E0B)
    val darkCard = Color(0xFF1B1E24)
}

// ==================== 4-LANGUAGE LOCALIZATION ====================

private enum class AppLang(val code: String, val nativeLabel: String) {
    HI("hi", "हिन्दी"),
    EN("en", "English"),
    RO("ro", "Roman"),
    UR("ur", "اردو");

    companion object {
        fun fromCode(code: String?): AppLang = entries.firstOrNull { it.code == code } ?: HI
    }
}

private data class UiStrings(
    val inLabel: String,
    val outLabel: String,
    val checkLabel: String,
    val modeHeader: String,
    val echoLevel: String,
    val feedback: String,
    val time: String,
    val recordTitle: String,
    val recordReady: String,
    val recordActive: String,
    val pingPongTitle: String,
    val onState: String,
    val offState: String,
    val bypassTitle: String,
    val bypassOn: String,
    val bypassOff: String,
    val holdTitle: String,
    val holdOn: String,
    val holdOff: String,
    val loopBtn: String,
    val singleBtn: String,
    val dualBtn: String,
    val tapTempo: String,
    val tempoLocked: String,
    val dockMic: String,
    val dockMicOn: String,
    val dockFile: String,
    val dockPreset: String,
    val dockEq: String,
    val dockSettings: String,
    val micPanelTitle: String,
    val startMic: String,
    val stopMic: String,
    val micModeTitle: String,
    val tk600MicBtn: String,
    val mobileMicBtn: String,
    val inputVol: String,
    val outputVol: String,
    val softBoost: String,
    val pingPongSpread: String,
    val bhumPunchTitle: String,
    val killEcho: String,
    val close: String,
    val recordingsTitle: String,
    val noRecordings: String,
    val play: String,
    val pause: String,
    val rename: String,
    val share: String,
    val delete: String,
    val phoneAudioTitle: String,
    val pickFile: String,
    val stop: String,
    val savePresetTitle: String,
    val presetNameHint: String,
    val save: String,
    val importTitle: String,
    val importHint: String,
    val importBtn: String,
    val languageTitle: String,
    val keepScreenTitle: String,
    val backgroundTitle: String,
    val cableSafetyTitle: String,
    val audioDevicesTitle: String,
    val refresh: String,
    val footswitchTitle: String,
    val reset: String,
    val setKey: String,
    val pressPedal: String,
    val echo2Header: String
)

private fun getUiStrings(lang: AppLang): UiStrings = when (lang) {
    AppLang.EN -> UiStrings(
        inLabel = "IN", outLabel = "OUT", checkLabel = "CHECK", modeHeader = "9-MODE",
        echoLevel = "E. LEVEL", feedback = "FEEDBACK", time = "TIME",
        recordTitle = "RECORD", recordReady = "(WAV Studio)", recordActive = "REC",
        pingPongTitle = "PING-PONG", onState = "(L ↔ R ON)", offState = "(OFF)",
        bypassTitle = "BYPASS", bypassOn = "(Echo OFF)", bypassOff = "(Hold=Kill)",
        holdTitle = "HOLD", holdOn = "(Loop ON)", holdOff = "(Echo Loop)",
        loopBtn = "LOOP", singleBtn = "SINGLE", dualBtn = "DUAL",
        tapTempo = "TAP TEMPO", tempoLocked = "TEMPO LOCKED",
        dockMic = "LIVE MIC", dockMicOn = "MIC LIVE", dockFile = "FILES/REC",
        dockPreset = "PRESETS", dockEq = "EQ & REV", dockSettings = "SETTINGS",
        micPanelTitle = "Live Mic & Volume Control",
        startMic = "START LIVE MIC", stopMic = "STOP LIVE MIC",
        micModeTitle = "Recording / Live Mic Mode",
        tk600MicBtn = "JTS TK-600 Mic", mobileMicBtn = "Mobile Mic",
        inputVol = "Mic Input Volume", outputVol = "Master Output Volume",
        softBoost = "Soft-Voice Loud Boost",
        pingPongSpread = "Ping-Pong L ↔ R Separation",
        bhumPunchTitle = "Stage Bass Punch (Bhum-Bhum)",
        killEcho = "Kill Echo", close = "Close",
        recordingsTitle = "My Studio WAV Recordings",
        noRecordings = "No recordings yet. Tap RECORD on pedal.",
        play = "Play", pause = "Pause", rename = "Rename", share = "Share", delete = "Delete",
        phoneAudioTitle = "Phone Audio Player (MP3 / WAV)", pickFile = "Pick File", stop = "Stop",
        savePresetTitle = "Save New Naat Preset", presetNameHint = "Preset name (e.g. My Mehfil)", save = "Save",
        importTitle = "Import Shared Preset Code", importHint = "Paste DDM_PRESET_V2 code here", importBtn = "Import",
        languageTitle = "App Language (4 Languages)", keepScreenTitle = "Keep Screen Always On",
        backgroundTitle = "Background Audio (Read Lyrics)", cableSafetyTitle = "Cable Unplug Auto-Mute Safety",
        audioDevicesTitle = "USB / Wired Audio Devices", refresh = "Refresh",
        footswitchTitle = "Bluetooth / USB Footswitch", reset = "Reset",
        setKey = "Set", pressPedal = "Press pedal...", echo2Header = "ECHO 2 (DUAL 3D LAYER)"
    )

    AppLang.RO -> UiStrings(
        inLabel = "IN", outLabel = "OUT", checkLabel = "CHECK", modeHeader = "9-MODE",
        echoLevel = "ECHO LVL", feedback = "FEEDBACK", time = "TIME",
        recordTitle = "RECORD", recordReady = "(WAV Studio)", recordActive = "REC",
        pingPongTitle = "PING-PONG", onState = "(L ↔ R ON)", offState = "(Band)",
        bypassTitle = "BYPASS", bypassOn = "(Echo Band)", bypassOff = "(Hold=Kill)",
        holdTitle = "HOLD", holdOn = "(Loop Chalu)", holdOff = "(Echo Loop)",
        loopBtn = "LOOP", singleBtn = "SINGLE", dualBtn = "DUAL",
        tapTempo = "TAP TEMPO", tempoLocked = "TEMPO LOCK",
        dockMic = "LIVE MIC", dockMicOn = "MIC CHALU", dockFile = "FILE / REC",
        dockPreset = "PRESET", dockEq = "EQ / REV", dockSettings = "SETTING",
        micPanelTitle = "Live Mic aur Volume Control",
        startMic = "LIVE MIC CHALU KAREIN", stopMic = "LIVE MIC BAND KAREIN",
        micModeTitle = "Recording / Live Mic Chunein",
        tk600MicBtn = "JTS TK-600 Mic", mobileMicBtn = "Mobile Mic",
        inputVol = "Mic Input Volume", outputVol = "Master Output Volume",
        softBoost = "Dhimi Awaaz Loud Boost",
        pingPongSpread = "Ping-Pong L ↔ R Separation",
        bhumPunchTitle = "Stage Bass Punch (Bhum-Bhum)",
        killEcho = "Kill Echo", close = "Band",
        recordingsTitle = "Meri Studio WAV Recordings",
        noRecordings = "Abhi koi recording nahi hai. Pedal par RECORD dabayein.",
        play = "Play", pause = "Rokein", rename = "Naam", share = "Share", delete = "Hatayein",
        phoneAudioTitle = "Phone Audio Player (MP3 / WAV)", pickFile = "File Chunein", stop = "Band",
        savePresetTitle = "Naya Naat Preset Save Karein", presetNameHint = "Naam likhein (jaise: Meri Mehfil)", save = "Save",
        importTitle = "Dost Ka Preset Code Import Karein", importHint = "DDM_PRESET_V2 code yahan paste karein", importBtn = "Import",
        languageTitle = "Bhasha Chunein (Language)", keepScreenTitle = "Screen Hamesha ON Rakhein",
        backgroundTitle = "Background Chalu (Lyrics Padhein)", cableSafetyTitle = "Cable Nikalne Par Auto-Mute",
        audioDevicesTitle = "USB / Wired Audio Devices", refresh = "Refresh",
        footswitchTitle = "Bluetooth / USB Footswitch", reset = "Reset",
        setKey = "Set", pressPedal = "Pedal dabayein...", echo2Header = "ECHO 2 (DUAL 3D LAYER)"
    )

    AppLang.UR -> UiStrings(
        inLabel = "ان", outLabel = "آؤٹ", checkLabel = "چیک", modeHeader = "9-موڈ",
        echoLevel = "ایکو لیول", feedback = "فیڈبیک", time = "ٹائم",
        recordTitle = "ریکارڈ", recordReady = "(اسٹوڈیو WAV)", recordActive = "ریکارڈنگ",
        pingPongTitle = "پنگ پونگ", onState = "(L ↔ R آن)", offState = "(بند)",
        bypassTitle = "بائی پاس", bypassOn = "(ایکو بند)", bypassOff = "(دبائیں=کل)",
        holdTitle = "ہولڈ", holdOn = "(لوپ آن)", holdOff = "(ایکو لوپ)",
        loopBtn = "لوپ", singleBtn = "سنگل", dualBtn = "ڈوئل",
        tapTempo = "ٹیپ ٹیمپو", tempoLocked = "ٹیمپو لاک",
        dockMic = "لائیو مائیک", dockMicOn = "مائیک آن", dockFile = "فائل/ریکارڈ",
        dockPreset = "پری سیٹ", dockEq = "ایکوالائزر", dockSettings = "سیٹنگز",
        micPanelTitle = "لائیو مائیک اور والیوم کنٹرول",
        startMic = "لائیو مائیک آن کریں", stopMic = "لائیو مائیک بند کریں",
        micModeTitle = "ریکارڈنگ / لائیو مائیک منتخب کریں",
        tk600MicBtn = "JTS TK-600 مائیک", mobileMicBtn = "موبائل مائیک",
        inputVol = "مائیک ان پٹ والیوم", outputVol = "ماسٹر آؤٹ پٹ والیوم",
        softBoost = "دھیمی آواز تیز بوسٹ",
        pingPongSpread = "پنگ پونگ L ↔ R الگ پن",
        bhumPunchTitle = "اسٹیج بیس پنچ (بھم-بھم)",
        killEcho = "کل ایکو", close = "بند کریں",
        recordingsTitle = "میری اسٹوڈیو WAV ریکارڈنگز",
        noRecordings = "ابھی کوئی ریکارڈنگ نہیں۔ پیڈل پر ریکارڈ دبائیں۔",
        play = "چلائیں", pause = "روکیں", rename = "نام", share = "شیئر", delete = "حذف",
        phoneAudioTitle = "فون آڈیو پلیئر (MP3 / WAV)", pickFile = "فائل چنیں", stop = "بند",
        savePresetTitle = "نیا نعت پری سیٹ محفوظ کریں", presetNameHint = "نام لکھیں (مثلاً: محفل نعت)", save = "محفوظ",
        importTitle = "پری سیٹ کوڈ امپورٹ کریں", importHint = "DDM_PRESET_V2 کوڈ پیسٹ کریں", importBtn = "امپورٹ",
        languageTitle = "زبان منتخب کریں (Language)", keepScreenTitle = "اسکرین ہمیشہ آن رکھیں",
        backgroundTitle = "بیک گراؤنڈ چالو (کلام پڑھنے کیلئے)", cableSafetyTitle = "کیبل نکلنے پر آٹو میوٹ حفاظت",
        audioDevicesTitle = "آڈیو ڈیوائسز (USB / Wired)", refresh = "ریفریش",
        footswitchTitle = "بلوٹوتھ / USB فٹ سوئچ", reset = "ری سیٹ",
        setKey = "سیٹ", pressPedal = "پیڈل دبائیں...", echo2Header = "ایکو 2 (ڈوئل 3D لیئر)"
    )

    else -> UiStrings(
        inLabel = "इन", outLabel = "आउट", checkLabel = "जाँच", modeHeader = "9-मोड",
        echoLevel = "इको लेवल", feedback = "फ़ीडबैक", time = "टाइम",
        recordTitle = "रिकॉर्ड", recordReady = "(स्टूडियो WAV)", recordActive = "रिकॉर्डिंग",
        pingPongTitle = "पिंग-पोंग", onState = "(L ↔ R चालू)", offState = "(बंद)",
        bypassTitle = "बाईपास", bypassOn = "(इको बंद)", bypassOff = "(होल्ड=किल)",
        holdTitle = "होल्ड", holdOn = "(लूप चालू)", holdOff = "(इको लूप)",
        loopBtn = "लूप", singleBtn = "सिंगल", dualBtn = "ड्यूल",
        tapTempo = "टैप टेम्पो", tempoLocked = "टेम्पो लॉक",
        dockMic = "लाइव माइक", dockMicOn = "माइक चालू", dockFile = "फ़ाइल/रिकॉर्ड",
        dockPreset = "प्रीसेट", dockEq = "इक्वलाइज़र", dockSettings = "सेटिंग",
        micPanelTitle = "लाइव माइक और वॉल्यूम कंट्रोल",
        startMic = "लाइव माइक चालू करें", stopMic = "लाइव माइक बंद करें",
        micModeTitle = "रिकॉर्डिंग / लाइव माइक चुनें",
        tk600MicBtn = "JTS TK-600 माइक", mobileMicBtn = "मोबाइल माइक",
        inputVol = "माइक इनपुट वॉल्यूम", outputVol = "मास्टर आउटपुट वॉल्यूम",
        softBoost = "धीमी आवाज़ लाउड बूस्ट",
        pingPongSpread = "पिंग-पोंग L ↔ R सेपरेशन",
        bhumPunchTitle = "स्टेज बेस पंच (भुम-भुम)",
        killEcho = "किल इको", close = "बंद करें",
        recordingsTitle = "मेरी स्टूडियो WAV रिकॉर्डिंग",
        noRecordings = "अभी कोई रिकॉर्डिंग नहीं है। पेडल पर रिकॉर्ड दबाएं।",
        play = "चलाएं", pause = "रोकें", rename = "नाम", share = "शेयर", delete = "हटाएं",
        phoneAudioTitle = "फ़ोन ऑडियो प्लेयर (MP3 / WAV)", pickFile = "फ़ाइल चुनें", stop = "बंद",
        savePresetTitle = "अपना नया नात प्रीसेट सेव करें", presetNameHint = "नाम लिखें (जैसे: मेरी महफ़िल)", save = "सेव",
        importTitle = "शेयर किया प्रीसेट कोड इम्पोर्ट करें", importHint = "DDM_PRESET_V2 कोड यहाँ पेस्ट करें", importBtn = "इम्पोर्ट",
        languageTitle = "भाषा चुनें (Language)", keepScreenTitle = "स्क्रीन हमेशा ऑन रखें",
        backgroundTitle = "बैकग्राउंड चालू (लिरिक्स पढ़ते वक्त)", cableSafetyTitle = "केबल निकलने पर ऑटो-म्यूट सेफ्टी",
        audioDevicesTitle = "ऑडियो डिवाइस (USB / Wired)", refresh = "रिफ्रेश",
        footswitchTitle = "ब्लूटूथ / USB फुटस्विच पेडल", reset = "रीसेट",
        setKey = "सेट करें", pressPedal = "पेडल दबाएं...", echo2Header = "इको 2 (ड्यूल 3D लेयर)"
    )
}

private fun modeDisplayName(mode: DdmMode, lang: AppLang): String = when (lang) {
    AppLang.EN -> mode.englishName
    AppLang.RO -> mode.romanName
    AppLang.UR -> mode.urduName
    AppLang.HI -> mode.hindiName
}

// ==================== SAFE MATH & FILE HELPERS ====================

private fun safeFloat(v: Float, fallback: Float = 0f): Float = if (v.isFinite()) v else fallback

private fun safeRound(v: Float, fallback: Int = 0): Int = if (v.isFinite()) v.roundToInt() else fallback

private fun toScale100(norm: Float): Int {
    val clean = safeFloat(norm, 0f).coerceIn(0f, 1f)
    return (1 + (clean * 99f).roundToInt()).coerceIn(1, 100)
}

private fun modeMinMs(mode: DdmMode): Float = when (mode) {
    DdmMode.MS_50 -> 5f
    DdmMode.MS_200 -> 15f
    else -> 20f
}

private fun normalizedToModeDelayMs(norm: Float, mode: DdmMode): Float {
    val n = safeFloat(norm, 0.5f).coerceIn(0f, 1f)
    val minMs = modeMinMs(mode)
    val maxMs = mode.maxTimeMs
    return (minMs * (maxMs / minMs).toDouble().pow(n.toDouble())).toFloat()
}

private fun modeDelayMsToNormalized(ms: Float, mode: DdmMode): Float {
    val minMs = modeMinMs(mode)
    val maxMs = mode.maxTimeMs
    val clamped = safeFloat(ms, 390f).coerceIn(minMs, maxMs)
    return (ln((clamped / minMs).toDouble()) / ln((maxMs / minMs).toDouble())).toFloat().coerceIn(0f, 1f)
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}

private fun getRecordingsDir(context: Context): File {
    val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
    val dir = File(base, "DigitalDelayMax")
    if (!dir.exists()) dir.mkdirs()
    return dir
}

private fun listRecordedWavFiles(context: Context): List<File> {
    val dir = getRecordingsDir(context)
    return dir.listFiles { file ->
        file.isFile && file.name.endsWith(".wav", ignoreCase = true)
    }?.sortedByDescending { it.lastModified() } ?: emptyList()
}

private fun exportWavToPublicMusicFolder(context: Context, sourceFile: File): Uri? {
    if (!sourceFile.exists() || sourceFile.length() <= 44L) return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, sourceFile.name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/DigitalDelayMax")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { out ->
            FileInputStream(sourceFile).use { input -> input.copyTo(out) }
        }
        val doneValues = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        resolver.update(uri, doneValues, null, null)
        uri
    } catch (_: Exception) {
        null
    }
}

private fun findMediaStoreAudioUri(context: Context, displayName: String): Uri? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return try {
        val projection = arrayOf(MediaStore.Audio.Media._ID)
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.Audio.Media.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0).toString())
            } else null
        }
    } catch (_: Exception) {
        null
    }
}

// ==================== CLEAN STATE CONTROLLER ====================

private class DdmUiController(
    val context: Context,
    private val requestMicPermission: () -> Unit
) {
    val uiPrefs = context.getSharedPreferences("ddm_ui_prefs", Context.MODE_PRIVATE)

    // Restores in-RAM state if app stayed in Recents; starts fresh on BOSS DD-6 Classic after Recents swipe
    private val initialSession: DdmPreset =
        DdmProcessSession.liveState ?: PresetRepository.factoryPresets.first()

    var appLang by mutableStateOf(AppLang.fromCode(uiPrefs.getString("app_lang", "hi")))
    var keepScreenOn by mutableStateOf(uiPrefs.getBoolean("keep_screen_on", false))
    var backgroundAudioEnabled by mutableStateOf(uiPrefs.getBoolean("background_audio", true))
    var cableSafetyMuteEnabled by mutableStateOf(uiPrefs.getBoolean("cable_safety_mute", true))

    // Hardware Mic Mode: true = JTS TK-600 Dynamic Mic (High-Gain Preamp), false = Mobile Mic
    var isTk600MicMode by mutableStateOf(uiPrefs.getBoolean("tk600_mic_mode", true))

    var hasMicPermission by mutableStateOf(
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    )

    // Engine & Recording States
    var isRunning by mutableStateOf(NativeAudioBridge.isRunning())
    var isRecording by mutableStateOf(NativeAudioBridge.isRecording())
    var recordingDurationMs by mutableLongStateOf(0L)
    var activeRecordingFile by mutableStateOf<File?>(null)
    var micStatusNote by mutableStateOf<String?>(null)
    var pendingAutoStart by mutableStateOf(false)
    var pendingStartRecordingAfterMic by mutableStateOf(false)
    var sampleRate by mutableIntStateOf(48000)
    var burstFrames by mutableIntStateOf(192)

    // Master & Clean Vocal States
    var inputGain by mutableFloatStateOf(safeFloat(initialSession.inputGain, 1.20f).coerceIn(0f, 3.0f))
    var outputGain by mutableFloatStateOf(safeFloat(initialSession.outputGain, 1.15f).coerceIn(0f, 2.0f))
    var globalBypass by mutableStateOf(false)
    var controlsLocked by mutableStateOf(false)

    var softVoiceBoost by mutableFloatStateOf(safeFloat(initialSession.softVoiceBoost, 0.45f).coerceIn(0f, 1f))
    // Stage PA Subwoofer "Bhum-Bhum" Punch (only fires on sudden loud jhatka words)
    var stageBhumPunch by mutableFloatStateOf(
        if (DdmProcessSession.liveState != null) {
            safeFloat(initialSession.vocalShine, 0.45f).coerceIn(0f, 1f)
        } else {
            0.45f
        }
    )

    // Live Meters & Tap Flash
    var inputPeak by mutableFloatStateOf(0f)
    var outputPeak by mutableFloatStateOf(0f)
    var compGrDb by mutableFloatStateOf(0f)
    var isClipping by mutableStateOf(false)
    var tapBlinkTrigger by mutableIntStateOf(0)
    var isTapFlashing by mutableStateOf(false)

    // Devices
    var inputDevices by mutableStateOf(AudioDeviceHelper.getInputDevices(context))
    var outputDevices by mutableStateOf(AudioDeviceHelper.getOutputDevices(context))
    var selectedInputDeviceId by mutableIntStateOf(0)
    var selectedOutputDeviceId by mutableIntStateOf(0)

    // Tap Tempo A & B
    val tapManagerA = TapTempoManager(minDelayMs = 20f, maxDelayMs = 3200f, defaultDelayMs = initialSession.delayATimeMs)
    var tapStateA by mutableStateOf(tapManagerA.state)

    val tapManagerB = TapTempoManager(minDelayMs = 20f, maxDelayMs = 3200f, defaultDelayMs = initialSession.delayBTimeMs)
    var tapStateB by mutableStateOf(tapManagerB.state)

    // 3-Band Vocal EQ & Studio Compressor
    var eqEnabled by mutableStateOf(initialSession.eqEnabled)
    var eqLowGainDb by mutableFloatStateOf(initialSession.eqLowGainDb)
    var eqMidFreqHz by mutableFloatStateOf(initialSession.eqMidFreqHz)
    var eqMidGainDb by mutableFloatStateOf(initialSession.eqMidGainDb)
    var eqHighGainDb by mutableFloatStateOf(initialSession.eqHighGainDb)

    var compEnabled by mutableStateOf(initialSession.compEnabled)
    var compThresholdDb by mutableFloatStateOf(initialSession.compThresholdDb)
    var compRatio by mutableFloatStateOf(initialSession.compRatio)
    var compAttackMs by mutableFloatStateOf(initialSession.compAttackMs)
    var compReleaseMs by mutableFloatStateOf(initialSession.compReleaseMs)
    var compMakeupDb by mutableFloatStateOf(initialSession.compMakeupDb)

    // Echo 1 (Delay A)
    var delayAEnabled by mutableStateOf(initialSession.delayAEnabled)
    var delayAMode by mutableIntStateOf(initialSession.delayAMode.coerceIn(0, 8))
    var delayATimeMs by mutableFloatStateOf(initialSession.delayATimeMs)
    var delayAFeedback by mutableFloatStateOf(initialSession.delayAFeedback)
    var delayAMix by mutableFloatStateOf(1.0f)
    var delayATone by mutableFloatStateOf(initialSession.delayATone)
    var delayAPan by mutableFloatStateOf(initialSession.delayAPan)

    // Echo 2 (Delay B)
    var delayBEnabled by mutableStateOf(initialSession.delayBEnabled)
    var delayBMode by mutableIntStateOf(initialSession.delayBMode.coerceIn(0, 8))
    var delayBTimeMs by mutableFloatStateOf(initialSession.delayBTimeMs)
    var delayBFeedback by mutableFloatStateOf(initialSession.delayBFeedback)
    var delayBMix by mutableFloatStateOf(initialSession.delayBMix)
    var delayBTone by mutableFloatStateOf(initialSession.delayBTone)
    var delayBPan by mutableFloatStateOf(initialSession.delayBPan)

    // Global Delay, Ping-Pong & Hold Loop
    var delayBypass by mutableStateOf(initialSession.delayBypass)
    var pingPong by mutableStateOf(initialSession.pingPong)
    var holdLoop by mutableStateOf(false)
    var delayMasterMix by mutableFloatStateOf(safeFloat(initialSession.delayMasterMix, 0.52f).coerceIn(0f, 1f))
    var delayLowCutHz by mutableFloatStateOf(20f)
    var delayHighCutHz by mutableFloatStateOf(19500f)
    var delayStereoWidth by mutableFloatStateOf(initialSession.delayStereoWidth)
    var orbitDepth by mutableFloatStateOf(initialSession.orbitDepth)

    // Reverb
    var reverbEnabled by mutableStateOf(initialSession.reverbEnabled)
    var reverbMode by mutableIntStateOf(initialSession.reverbMode)
    var reverbRoomSize by mutableFloatStateOf(initialSession.reverbRoomSize)
    var reverbDamping by mutableFloatStateOf(initialSession.reverbDamping)
    var reverbPreDelayMs by mutableFloatStateOf(initialSession.reverbPreDelayMs)
    var reverbLowCutHz by mutableFloatStateOf(initialSession.reverbLowCutHz)
    var reverbWidth by mutableFloatStateOf(initialSession.reverbWidth)
    var reverbMix by mutableFloatStateOf(initialSession.reverbMix)

    // Presets, Files & UI Navigation
    var allPresets by mutableStateOf(PresetRepository.getAllPresets(context))
    var activePresetId by mutableStateOf(initialSession.id)
    var newPresetName by mutableStateOf("")
    var importPresetCode by mutableStateOf("")

    var recordedFiles by mutableStateOf(listRecordedWavFiles(context))
    var playingRecordingPath by mutableStateOf<String?>(null)
    var renameTargetFile by mutableStateOf<File?>(null)
    var renameText by mutableStateOf("")

    var selectedFileUri by mutableStateOf<Uri?>(null)
    var selectedFileName by mutableStateOf("—")
    var isFilePlaying by mutableStateOf(false)
    var mediaPlayer: MediaPlayer? = null

    var activeDockTab by mutableIntStateOf(0)
    var showMicControlSheet by mutableStateOf(false)
    var showBrandDialog by mutableStateOf(false)

    // Footswitch
    val footswitchHandler = FootswitchHandler(context)
    var learningAction by mutableStateOf<FootswitchAction?>(null)
    var lastDetectedKey by mutableStateOf("None")
    var footswitchVersion by mutableIntStateOf(0)

    fun setMicMode(useTk600: Boolean) {
        isTk600MicMode = useTk600
        uiPrefs.edit().putBoolean("tk600_mic_mode", useTk600).apply()
        NativeAudioBridge.setNoiseGateEnabled(useTk600)
    }

    fun currentSessionSnapshot(name: String = "Live Session", id: String = activePresetId): DdmPreset = DdmPreset(
        id = id, name = name, isFactory = false,
        inputGain = inputGain, outputGain = outputGain,
        softVoiceBoost = softVoiceBoost, noiseGateEnabled = isTk600MicMode,
        noiseGateThreshDb = -46f, deEsserAmount = 0f,
        antiFeedbackEnabled = false, vocalShine = stageBhumPunch,
        eqEnabled = eqEnabled, eqLowGainDb = eqLowGainDb, eqMidFreqHz = eqMidFreqHz,
        eqMidGainDb = eqMidGainDb, eqHighGainDb = eqHighGainDb,
        compEnabled = compEnabled, compThresholdDb = compThresholdDb, compRatio = compRatio,
        compAttackMs = compAttackMs, compReleaseMs = compReleaseMs, compMakeupDb = compMakeupDb,
        delayAEnabled = delayAEnabled, delayAMode = delayAMode, delayATimeMs = delayATimeMs,
        delayAFeedback = delayAFeedback, delayAMix = 1.0f, delayATone = delayATone, delayAPan = delayAPan,
        delayBEnabled = delayBEnabled, delayBMode = delayBMode, delayBTimeMs = delayBTimeMs,
        delayBFeedback = delayBFeedback, delayBMix = delayBMix, delayBTone = delayBTone, delayBPan = delayBPan,
        delayBypass = delayBypass, pingPong = pingPong, delayMasterMix = delayMasterMix,
        delayLowCutHz = 20f, delayHighCutHz = 19500f, delayStereoWidth = delayStereoWidth,
        orbitDepth = orbitDepth,
        reverbEnabled = reverbEnabled, reverbMode = reverbMode, reverbRoomSize = reverbRoomSize,
        reverbDamping = reverbDamping, reverbPreDelayMs = reverbPreDelayMs,
        reverbLowCutHz = reverbLowCutHz, reverbWidth = reverbWidth, reverbMix = reverbMix
    )

    fun syncAllParametersToNative() {
        NativeAudioBridge.setInputGain(inputGain)
        NativeAudioBridge.setOutputGain(outputGain)
        NativeAudioBridge.setBypass(globalBypass)

        NativeAudioBridge.setSoftVoiceBoost(softVoiceBoost)
        // Native mapping: noiseGateEnabled -> Mic Mode (true=JTS TK-600, false=Mobile Mic)
        NativeAudioBridge.setNoiseGateEnabled(isTk600MicMode)
        NativeAudioBridge.setNoiseGateThreshold(-46f)
        NativeAudioBridge.setDeEsserAmount(0f)
        NativeAudioBridge.setAntiFeedbackEnabled(false)
        // Native mapping: vocalShine -> Stage PA Subwoofer "Bhum-Bhum" Punch
        NativeAudioBridge.setVocalShine(stageBhumPunch)

        NativeAudioBridge.setEqEnabled(eqEnabled)
        NativeAudioBridge.setEqLowGain(eqLowGainDb)
        NativeAudioBridge.setEqMidFreq(eqMidFreqHz)
        NativeAudioBridge.setEqMidGain(eqMidGainDb)
        NativeAudioBridge.setEqHighGain(eqHighGainDb)

        NativeAudioBridge.setCompEnabled(compEnabled)
        NativeAudioBridge.setCompThreshold(compThresholdDb)
        NativeAudioBridge.setCompRatio(compRatio)
        NativeAudioBridge.setCompAttack(compAttackMs)
        NativeAudioBridge.setCompRelease(compReleaseMs)
        NativeAudioBridge.setCompMakeup(compMakeupDb)

        NativeAudioBridge.setDelayAEnabled(delayAEnabled)
        NativeAudioBridge.setDelayAMode(delayAMode)
        NativeAudioBridge.setDelayATimeMs(delayATimeMs)
        NativeAudioBridge.setDelayAFeedback(delayAFeedback)
        NativeAudioBridge.setDelayAMix(1.0f)
        NativeAudioBridge.setDelayATone(delayATone)
        NativeAudioBridge.setDelayAPan(delayAPan)

        NativeAudioBridge.setDelayBEnabled(delayBEnabled)
        NativeAudioBridge.setDelayBMode(delayBMode)
        NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
        NativeAudioBridge.setDelayBFeedback(delayBFeedback)
        NativeAudioBridge.setDelayBMix(delayBMix)
        NativeAudioBridge.setDelayBTone(delayBTone)
        NativeAudioBridge.setDelayBPan(delayBPan)

        NativeAudioBridge.setHoldLoop(holdLoop)
        NativeAudioBridge.setDelayBypass(delayBypass)
        NativeAudioBridge.setPingPong(pingPong)
        NativeAudioBridge.setDelayMasterMix(delayMasterMix)
        NativeAudioBridge.setDelayLowCut(delayLowCutHz)
        NativeAudioBridge.setDelayHighCut(delayHighCutHz)
        NativeAudioBridge.setDelayStereoWidth(delayStereoWidth)
        NativeAudioBridge.setOrbitDepth(orbitDepth)

        NativeAudioBridge.setReverbEnabled(reverbEnabled)
        NativeAudioBridge.setReverbMode(reverbMode)
        NativeAudioBridge.setReverbRoomSize(reverbRoomSize)
        NativeAudioBridge.setReverbDamping(reverbDamping)
        NativeAudioBridge.setReverbPreDelay(reverbPreDelayMs)
        NativeAudioBridge.setReverbLowCut(reverbLowCutHz)
        NativeAudioBridge.setReverbWidth(reverbWidth)
        NativeAudioBridge.setReverbMix(reverbMix)
    }

    fun startWavRecordingInternal() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(getRecordingsDir(context), "DDM_Naat_$stamp.wav")
        if (NativeAudioBridge.startRecording(outFile.absolutePath)) {
            activeRecordingFile = outFile
            isRecording = true
            recordingDurationMs = 0L
            micStatusNote = null
        } else {
            micStatusNote = "Recording start error"
        }
    }

    fun stopWavRecordingInternal() {
        if (!isRecording) return
        NativeAudioBridge.stopRecording()
        isRecording = false
        val finishedFile = activeRecordingFile
        activeRecordingFile = null
        if (finishedFile != null && finishedFile.exists()) {
            exportWavToPublicMusicFolder(context, finishedFile)
            recordedFiles = listRecordedWavFiles(context)
            Toast.makeText(context, "Saved: Music/DigitalDelayMax/${finishedFile.name}", Toast.LENGTH_LONG).show()
        }
    }

    fun onMicPermissionResult(granted: Boolean) {
        hasMicPermission = granted
        if (granted) {
            micStatusNote = null
            pendingAutoStart = true
        } else {
            micStatusNote = "Mic Permission OFF"
            pendingAutoStart = false
            pendingStartRecordingAfterMic = false
        }
    }

    fun startOrRestartAudioEngine() {
        val grantedNow = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        hasMicPermission = grantedNow
        if (!grantedNow) {
            micStatusNote = "Allow Mic Permission..."
            requestMicPermission()
            return
        }
        val started = NativeAudioBridge.startEngine(0, selectedInputDeviceId, selectedOutputDeviceId)
        if (started) {
            isRunning = true
            micStatusNote = null
            sampleRate = NativeAudioBridge.getActualSampleRate()
            burstFrames = NativeAudioBridge.getFramesPerBurst()
            syncAllParametersToNative()
            if (pendingStartRecordingAfterMic) {
                pendingStartRecordingAfterMic = false
                startWavRecordingInternal()
            }
        } else {
            isRunning = false
            pendingStartRecordingAfterMic = false
            micStatusNote = "Mic error — close other audio apps"
        }
    }

    fun stopLiveMicCompletely() {
        if (isRecording) stopWavRecordingInternal()
        NativeAudioBridge.stopEngine()
        isRunning = false
        micStatusNote = null
    }

    fun toggleLiveMic() {
        if (!isRunning) startOrRestartAudioEngine() else stopLiveMicCompletely()
    }

    fun toggleStudioRecording() {
        if (isRecording) {
            stopWavRecordingInternal()
        } else if (!isRunning) {
            pendingStartRecordingAfterMic = true
            startOrRestartAudioEngine()
        } else {
            startWavRecordingInternal()
        }
    }

    fun applyPreset(preset: DdmPreset) {
        activePresetId = preset.id
        holdLoop = false
        inputGain = safeFloat(preset.inputGain, 1.20f).coerceIn(0f, 3.0f)
        outputGain = safeFloat(preset.outputGain, 1.15f).coerceIn(0f, 2.0f)
        softVoiceBoost = preset.softVoiceBoost

        eqEnabled = preset.eqEnabled
        eqLowGainDb = preset.eqLowGainDb
        eqMidFreqHz = preset.eqMidFreqHz
        eqMidGainDb = preset.eqMidGainDb
        eqHighGainDb = preset.eqHighGainDb

        compEnabled = preset.compEnabled
        compThresholdDb = preset.compThresholdDb
        compRatio = preset.compRatio
        compAttackMs = preset.compAttackMs
        compReleaseMs = preset.compReleaseMs
        compMakeupDb = preset.compMakeupDb

        delayAEnabled = preset.delayAEnabled
        delayAMode = preset.delayAMode.coerceIn(0, 8)
        delayATimeMs = preset.delayATimeMs
        delayAFeedback = preset.delayAFeedback
        delayAMix = 1.0f
        delayATone = preset.delayATone
        delayAPan = preset.delayAPan

        delayBEnabled = preset.delayBEnabled
        delayBMode = preset.delayBMode.coerceIn(0, 8)
        delayBTimeMs = preset.delayBTimeMs
        delayBFeedback = preset.delayBFeedback
        delayBMix = preset.delayBMix
        delayBTone = preset.delayBTone
        delayBPan = preset.delayBPan

        delayBypass = preset.delayBypass
        pingPong = preset.pingPong
        delayMasterMix = preset.delayMasterMix
        delayLowCutHz = 20f
        delayHighCutHz = 19500f
        delayStereoWidth = preset.delayStereoWidth
        orbitDepth = preset.orbitDepth

        reverbEnabled = preset.reverbEnabled
        reverbMode = preset.reverbMode
        reverbRoomSize = preset.reverbRoomSize
        reverbDamping = preset.reverbDamping
        reverbPreDelayMs = preset.reverbPreDelayMs
        reverbLowCutHz = preset.reverbLowCutHz
        reverbWidth = preset.reverbWidth
        reverbMix = preset.reverbMix

        tapStateA = tapManagerA.setManualDelayMs(preset.delayATimeMs.coerceIn(20f, 3200f))
        tapStateB = tapManagerB.setManualDelayMs(preset.delayBTimeMs.coerceIn(20f, 3200f))
        syncAllParametersToNative()
    }

    fun triggerTapTempoA() {
        if (controlsLocked) return
        tapBlinkTrigger++
        val tappedMs = tapManagerA.registerTap()
        tapStateA = tapManagerA.state
        if (tappedMs != null) {
            val effectiveMs = tappedMs.coerceIn(20f, 3200f)
            delayATimeMs = effectiveMs
            NativeAudioBridge.setDelayATimeMs(effectiveMs)
        }
    }

    fun triggerTapTempoB() {
        if (controlsLocked) return
        tapBlinkTrigger++
        val tappedMsB = tapManagerB.registerTap()
        tapStateB = tapManagerB.state
        if (tappedMsB != null) {
            delayBTimeMs = tappedMsB.coerceIn(20f, 3200f)
            NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
        }
    }

    fun killAllEcho(toastLabel: String) {
        holdLoop = false
        NativeAudioBridge.setHoldLoop(false)
        NativeAudioBridge.clearDelayBuffers()
        NativeAudioBridge.clearReverbBuffers()
        Toast.makeText(context, toastLabel, Toast.LENGTH_SHORT).show()
    }

    fun stopFilePlayer() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        isFilePlaying = false
        playingRecordingPath = null
    }

    fun onPickedAudioFile(uri: Uri) {
        stopFilePlayer()
        selectedFileUri = uri
        selectedFileName = uri.lastPathSegment?.substringAfterLast("/") ?: "Selected Audio"
    }
}

// ==================== ROOT COMPOSABLE ====================

@Composable
fun DigitalDelayMaxApp(
    registerKeyDispatcher: ((Int, KeyEvent?) -> Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onBackgroundAudioChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var stateRef by remember { mutableStateOf<DdmUiController?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        stateRef?.onMicPermissionResult(granted)
    }

    val state = remember {
        DdmUiController(context) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }.also { stateRef = it }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) state.onPickedAudioFile(uri)
    }

    val s = remember(state.appLang) { getUiStrings(state.appLang) }

    // Keep screen awake automatically whenever Live Mic is running
    LaunchedEffect(state.keepScreenOn, state.isRunning) {
        onKeepScreenOnChanged(state.keepScreenOn || state.isRunning)
        state.uiPrefs.edit().putBoolean("keep_screen_on", state.keepScreenOn).apply()
    }
    LaunchedEffect(state.backgroundAudioEnabled) {
        onBackgroundAudioChanged(state.backgroundAudioEnabled)
        state.uiPrefs.edit().putBoolean("background_audio", state.backgroundAudioEnabled).apply()
    }
    LaunchedEffect(state.cableSafetyMuteEnabled) {
        state.uiPrefs.edit().putBoolean("cable_safety_mute", state.cableSafetyMuteEnabled).apply()
    }
    LaunchedEffect(state.appLang) {
        state.uiPrefs.edit().putString("app_lang", state.appLang.code).apply()
    }
    LaunchedEffect(state.pendingAutoStart) {
        if (state.pendingAutoStart) {
            state.pendingAutoStart = false
            state.startOrRestartAudioEngine()
        }
    }
    LaunchedEffect(state.tapBlinkTrigger) {
        if (state.tapBlinkTrigger > 0) {
            state.isTapFlashing = true
            delay(130)
            state.isTapFlashing = false
        }
    }

    // Keep live state in RAM only (stays exact when leaving app; refreshes fresh when removed from Recents)
    LaunchedEffect(
        state.inputGain, state.outputGain, state.softVoiceBoost, state.isTk600MicMode, state.stageBhumPunch,
        state.eqEnabled, state.eqLowGainDb, state.eqMidFreqHz, state.eqMidGainDb, state.eqHighGainDb,
        state.compEnabled, state.compThresholdDb, state.compRatio, state.compMakeupDb,
        state.delayAMode, state.delayATimeMs, state.delayAFeedback, state.delayATone,
        state.delayBEnabled, state.delayBMode, state.delayBTimeMs, state.delayBFeedback, state.delayBMix,
        state.pingPong, state.delayMasterMix, state.delayStereoWidth, state.orbitDepth,
        state.reverbEnabled, state.reverbMode, state.reverbRoomSize, state.reverbPreDelayMs, state.reverbMix
    ) {
        DdmProcessSession.liveState = state.currentSessionSnapshot()
    }

    // Cable Unplug Auto-Safety Mute
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY &&
                    state.cableSafetyMuteEnabled && state.isRunning
                ) {
                    state.stopLiveMicCompletely()
                    state.micStatusNote = "Cable Unplugged — Safety Mute ON"
                    Toast.makeText(context, "Cable disconnected — Mic muted for safety", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
            state.stopFilePlayer()
        }
    }

    // Footswitch Key Dispatcher
    LaunchedEffect(s) {
        registerKeyDispatcher { keyCode, event ->
            val action = state.footswitchHandler.handleKeyDown(keyCode, event) { _, _ ->
                state.learningAction = null
                state.footswitchVersion++
            }
            state.lastDetectedKey = state.footswitchHandler.lastDetectedKeyName
            if (action != null) {
                when (action) {
                    FootswitchAction.TOGGLE_BYPASS -> {
                        state.globalBypass = !state.globalBypass
                        NativeAudioBridge.setBypass(state.globalBypass)
                    }
                    FootswitchAction.TAP_TEMPO -> state.triggerTapTempoA()
                    FootswitchAction.NEXT_PRESET -> {
                        if (state.allPresets.isNotEmpty()) {
                            val idx = state.allPresets.indexOfFirst { it.id == state.activePresetId }
                            val next = if (idx < 0) 0 else (idx + 1) % state.allPresets.size
                            state.applyPreset(state.allPresets[next])
                        }
                    }
                    FootswitchAction.KILL_TAIL -> state.killAllEcho(s.killEcho)
                }
                true
            } else false
        }
    }

    // Safe Live Meter Polling (100% NaN-proof & exception-safe)
    LaunchedEffect(state.isRunning, state.isRecording) {
        while (state.isRunning) {
            try {
                state.inputPeak = safeFloat(NativeAudioBridge.getInputPeak(), 0f).coerceIn(0f, 1.5f)
                state.outputPeak = safeFloat(NativeAudioBridge.getOutputPeak(), 0f).coerceIn(0f, 1.5f)
                state.compGrDb = safeFloat(NativeAudioBridge.getCompGainReductionDb(), 0f).coerceIn(-40f, 40f)
                state.isClipping = NativeAudioBridge.isClipping()
                if (state.isRecording) {
                    state.recordingDurationMs = NativeAudioBridge.getRecordingDurationMs().coerceAtLeast(0L)
                }
            } catch (_: Throwable) {
            }
            delay(45)
        }
        state.inputPeak = 0f
        state.outputPeak = 0f
        state.compGrDb = 0f
        state.isClipping = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DdmColors.outerBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.activeDockTab == 0) {
                PedalMainScreen(
                    state = state,
                    s = s,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (state.activeDockTab) {
                        1 -> RecordingsAndFileTab(
                            state = state,
                            s = s,
                            onPickFile = { filePickerLauncher.launch(arrayOf("audio/*")) }
                        )
                        2 -> PresetsTab(state = state, s = s)
                        3 -> EqAndReverbTab(state = state, s = s)
                        else -> SettingsTab(state = state, s = s)
                    }
                }
            }

            HardwareBottomDock(state = state, s = s)
        }

        if (state.showMicControlSheet) {
            MicControlPopupSheet(state = state, s = s)
        }
    }

    RenameAndBrandDialogs(state = state, s = s)
}

// ==================== TAB 1: FULL-SCREEN PEDAL SCREEN (100% SAME UI) ====================

@Composable
private fun PedalMainScreen(
    state: DdmUiController,
    s: UiStrings,
    modifier: Modifier = Modifier
) {
    val pedalScroll = rememberScrollState()
    Column(
        modifier = modifier
            .shadow(14.dp, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(DdmColors.pedalCreamTop, DdmColors.pedalCreamBottom)))
            .border(2.dp, Color(0xFFD5CCB6), RoundedCornerShape(22.dp))
            .then(if (state.delayBEnabled) Modifier.verticalScroll(pedalScroll) else Modifier)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(if (state.delayBEnabled) 8.dp else 10.dp)
    ) {
        PedalTopFaceplate(state = state, s = s)
        PedalMidControls(state = state, s = s)
        PedalBrandingRow(state = state)
        PedalTapTempoPad(
            state = state,
            s = s,
            modifier = if (state.delayBEnabled) {
                Modifier.fillMaxWidth().height(132.dp)
            } else {
                Modifier.fillMaxWidth().weight(1f)
            }
        )
    }
}

@Composable
private fun PedalTopFaceplate(state: DdmUiController, s: UiStrings) {
    val currentModeA = DdmMode.fromIndex(state.delayAMode)
    val currentModeB = DdmMode.fromIndex(state.delayBMode)

    val soundCheckText = when {
        !state.isRunning -> null
        state.isClipping || state.inputPeak > 0.85f -> "HIGH"
        state.inputPeak > 0.10f -> "PERFECT"
        state.inputPeak > 0.015f -> "LOW"
        else -> null
    }
    val soundCheckColor = when (soundCheckText) {
        "HIGH" -> DdmColors.ledRed
        "PERFECT" -> DdmColors.ledGreen
        "LOW" -> DdmColors.amberGold
        else -> Color(0xFF9CA3AF)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(DdmColors.darkFaceplateTop, DdmColors.darkFaceplateBottom)))
            .border(1.5.dp, Color(0xFF0A0B0E), RoundedCornerShape(16.dp))
            .padding(horizontal = 9.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Row 1: IN/OUT LED + Sound-Check | CHECK LED | Active 9-Mode Readout
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1.42f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SegmentedLedRow(label = s.inLabel, level = state.inputPeak, isClipping = false)
                    if (soundCheckText != null) {
                        Text(soundCheckText, color = soundCheckColor, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                SegmentedLedRow(label = s.outLabel, level = state.outputPeak, isClipping = state.isClipping)
            }

            Column(modifier = Modifier.weight(0.58f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.checkLabel, color = Color(0xFFE5E7EB), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(3.dp))
                GlowingLed(
                    isOn = (state.isRunning && !state.globalBypass) || state.isTapFlashing,
                    onColor = if (state.isTapFlashing) DdmColors.amberGold else DdmColors.ledRed,
                    size = 18.dp
                )
            }

            Column(modifier = Modifier.weight(1.22f), horizontalAlignment = Alignment.End) {
                Text(s.modeHeader, color = Color(0xFF9CA3AF), fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                Text(currentModeA.code, color = DdmColors.cyanText, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    text = modeDisplayName(currentModeA, state.appLang),
                    color = Color(0xFFD1D5DB),
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Row 2: ECHO 1 — 4 Knobs (Authentic BOSS DD-6 E. LEVEL + Feedback + Time + 9-Mode Dial)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PedalBlueKnob(
                modifier = Modifier.weight(0.86f),
                title = s.echoLevel,
                value = state.delayMasterMix,
                valueLabel = "${toScale100(state.delayMasterMix)}",
                knobSize = 56.dp,
                locked = state.controlsLocked,
                onValueChange = { v ->
                    state.delayMasterMix = v
                    state.delayAMix = 1.0f
                    NativeAudioBridge.setDelayAMix(1.0f)
                    NativeAudioBridge.setDelayMasterMix(v)
                }
            )
            PedalBlueKnob(
                modifier = Modifier.weight(0.86f),
                title = s.feedback,
                value = (state.delayAFeedback / 0.95f).coerceIn(0f, 1f),
                valueLabel = "${toScale100((state.delayAFeedback / 0.95f).coerceIn(0f, 1f))}",
                knobSize = 56.dp,
                locked = state.controlsLocked,
                onValueChange = { v ->
                    state.delayAFeedback = (v * 0.95f).coerceIn(0f, 0.95f)
                    NativeAudioBridge.setDelayAFeedback(state.delayAFeedback)
                }
            )
            PedalBlueKnob(
                modifier = Modifier.weight(0.86f),
                title = s.time,
                value = modeDelayMsToNormalized(state.delayATimeMs, currentModeA),
                valueLabel = "${safeRound(state.delayATimeMs, 390)}ms",
                knobSize = 56.dp,
                locked = state.controlsLocked,
                onValueChange = { v ->
                    val newMs = normalizedToModeDelayMs(v, currentModeA)
                    state.delayATimeMs = newMs
                    state.tapStateA = state.tapManagerA.setManualDelayMs(newMs.coerceIn(20f, 3200f))
                    NativeAudioBridge.setDelayATimeMs(newMs)
                }
            )
            NineModeDialKnob(
                modifier = Modifier.weight(1.42f),
                currentModeIndex = state.delayAMode,
                dialHeight = 104.dp,
                locked = state.controlsLocked,
                onModeChanged = { newIdx ->
                    state.delayAMode = newIdx
                    val modeObj = DdmMode.fromIndex(newIdx)
                    if (state.delayATimeMs > modeObj.maxTimeMs) {
                        state.delayATimeMs = modeObj.maxTimeMs
                        NativeAudioBridge.setDelayATimeMs(state.delayATimeMs)
                    }
                    NativeAudioBridge.setDelayAMode(newIdx)
                }
            )
        }

        // Row 3: DUAL ECHO 2ND ROW (Only visible when DUAL is active)
        if (state.delayBEnabled) {
            SimpleDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${s.echo2Header} • ${currentModeB.code}",
                    color = DdmColors.amberGold,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Brush.horizontalGradient(listOf(DdmColors.brightBlue, DdmColors.royalBlue)))
                        .border(1.dp, DdmColors.cyanText, RoundedCornerShape(10.dp))
                        .clickable { state.triggerTapTempoB() }
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text("TAP 2 • ${state.tapStateB.bpm} BPM", color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PedalBlueKnob(
                    modifier = Modifier.weight(0.86f),
                    title = "${s.echoLevel} 2",
                    value = state.delayBMix,
                    valueLabel = "${toScale100(state.delayBMix)}",
                    knobSize = 50.dp,
                    locked = state.controlsLocked,
                    onValueChange = { v ->
                        state.delayBMix = v
                        NativeAudioBridge.setDelayBMix(v)
                    }
                )
                PedalBlueKnob(
                    modifier = Modifier.weight(0.86f),
                    title = "${s.feedback} 2",
                    value = (state.delayBFeedback / 0.95f).coerceIn(0f, 1f),
                    valueLabel = "${toScale100((state.delayBFeedback / 0.95f).coerceIn(0f, 1f))}",
                    knobSize = 50.dp,
                    locked = state.controlsLocked,
                    onValueChange = { v ->
                        state.delayBFeedback = (v * 0.95f).coerceIn(0f, 0.95f)
                        NativeAudioBridge.setDelayBFeedback(state.delayBFeedback)
                    }
                )
                PedalBlueKnob(
                    modifier = Modifier.weight(0.86f),
                    title = "${s.time} 2",
                    value = modeDelayMsToNormalized(state.delayBTimeMs, currentModeB),
                    valueLabel = "${safeRound(state.delayBTimeMs, 585)}ms",
                    knobSize = 50.dp,
                    locked = state.controlsLocked,
                    onValueChange = { v ->
                        val newMs = normalizedToModeDelayMs(v, currentModeB)
                        state.delayBTimeMs = newMs
                        state.tapStateB = state.tapManagerB.setManualDelayMs(newMs.coerceIn(20f, 3200f))
                        NativeAudioBridge.setDelayBTimeMs(newMs)
                    }
                )
                NineModeDialKnob(
                    modifier = Modifier.weight(1.42f),
                    currentModeIndex = state.delayBMode,
                    dialHeight = 96.dp,
                    locked = state.controlsLocked,
                    onModeChanged = { newIdx ->
                        state.delayBMode = newIdx
                        val modeObj = DdmMode.fromIndex(newIdx)
                        if (state.delayBTimeMs > modeObj.maxTimeMs) {
                            state.delayBTimeMs = modeObj.maxTimeMs
                            NativeAudioBridge.setDelayBTimeMs(state.delayBTimeMs)
                        }
                        NativeAudioBridge.setDelayBMode(newIdx)
                    }
                )
            }
        }

        // Status Line
        val micTag = if (state.isTk600MicMode) "TK-600" else "MOBILE"
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = state.micStatusNote ?: when {
                    state.isRecording -> "● REC ${formatDurationMs(state.recordingDurationMs)} • $micTag • WAV"
                    state.isRunning -> "LIVE • $micTag • ${if (state.pingPong) "PING-PONG" else "STEREO"}"
                    else -> "[$micTag] Tap '${s.dockMic}' below to start Mic"
                },
                color = when {
                    state.micStatusNote != null -> Color(0xFFF87171)
                    state.isRecording -> DdmColors.ledRed
                    state.isRunning -> DdmColors.ledGreen
                    else -> Color(0xFFC7CDD6)
                },
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (state.keepScreenOn || state.isRunning) Color(0xFF92400E) else Color(0xFF262A32))
                    .border(
                        1.dp,
                        if (state.keepScreenOn || state.isRunning) DdmColors.amberGold else Color(0xFF3E4451),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { state.keepScreenOn = !state.keepScreenOn }
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (state.keepScreenOn || state.isRunning) "☀ ON" else "☀ OFF",
                    color = if (state.keepScreenOn || state.isRunning) Color.White else Color(0xFFD1D5DB),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun PedalMidControls(state: DdmUiController, s: UiStrings) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(if (state.delayBEnabled) 8.dp else 11.dp)
    ) {
        // Row 1: RECORD (48kHz Stereo WAV) & PING-PONG (Same Revolving L <-> R)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = s.recordTitle,
                    color = if (state.isRecording) Color(0xFFB91C1C) else DdmColors.royalBlue,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = if (state.isRecording) formatDurationMs(state.recordingDurationMs) else s.recordReady,
                    color = if (state.isRecording) Color(0xFFB91C1C) else DdmColors.royalBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Pedal3DBlueButton(
                modifier = Modifier.width(72.dp).height(40.dp),
                isActive = state.isRecording,
                activeGradient = listOf(Color(0xFFDC2626), Color(0xFF991B1B)),
                onClick = { state.toggleStudioRecording() }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    GlowingLed(isOn = true, onColor = if (state.isRecording) Color(0xFFFCA5A5) else DdmColors.ledRed, size = 11.dp)
                    Text(if (state.isRecording) "STOP" else "REC", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Pedal3DBlueButton(
                modifier = Modifier.width(72.dp).height(40.dp),
                isActive = state.pingPong,
                activeGradient = listOf(Color(0xFF2563EB), Color(0xFF1E40AF)),
                onClick = {
                    state.pingPong = !state.pingPong
                    NativeAudioBridge.setPingPong(state.pingPong)
                }
            ) {
                Text("L ↔ R", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
            }

            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(s.pingPongTitle, color = DdmColors.royalBlue, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    text = if (state.pingPong) s.onState else s.offState,
                    color = if (state.pingPong) Color(0xFF15803D) else DdmColors.royalBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Row 2: BYPASS (Tap = Smooth Tails, Hold = Kill Echo) & HOLD LOOP
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(s.bypassTitle, color = DdmColors.royalBlue, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    text = if (state.globalBypass) s.bypassOn else s.bypassOff,
                    color = if (state.globalBypass) Color(0xFFB91C1C) else Color(0xFF15803D),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val latestKillLabel by rememberUpdatedState(s.killEcho)
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(40.dp)
                    .shadow(if (!state.globalBypass) 6.dp else 3.dp, RoundedCornerShape(10.dp))
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.verticalGradient(
                            if (state.globalBypass) listOf(Color(0xFFDC2626), Color(0xFF991B1B))
                            else listOf(Color(0xFF3378F6), Color(0xFF1E40AF))
                        )
                    )
                    .border(1.dp, if (state.globalBypass) Color(0xFFFCA5A5) else Color(0xFF93C5FD), RoundedCornerShape(10.dp))
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                state.globalBypass = !state.globalBypass
                                NativeAudioBridge.setBypass(state.globalBypass)
                            },
                            onLongPress = { state.killAllEcho(latestKillLabel) }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(s.bypassTitle, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }

            Spacer(modifier = Modifier.width(12.dp))

            Pedal3DBlueButton(
                modifier = Modifier.width(72.dp).height(40.dp),
                isActive = state.holdLoop,
                activeGradient = listOf(Color(0xFF16A34A), Color(0xFF15803D)),
                onClick = {
                    state.holdLoop = !state.holdLoop
                    NativeAudioBridge.setHoldLoop(state.holdLoop)
                }
            ) {
                Text(s.loopBtn, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
            }

            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(s.holdTitle, color = DdmColors.royalBlue, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    text = if (state.holdLoop) s.holdOn else s.holdOff,
                    color = if (state.holdLoop) Color(0xFF15803D) else DdmColors.royalBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // SINGLE / DUAL ECHO Pill Switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(Color(0xFFDCD6C3))
                .border(1.dp, Color(0xFFC5BDA8), RoundedCornerShape(19.dp))
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (!state.delayBEnabled) Brush.horizontalGradient(listOf(DdmColors.brightBlue, DdmColors.royalBlue))
                        else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                    )
                    .clickable {
                        state.delayBEnabled = false
                        NativeAudioBridge.setDelayBEnabled(false)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(s.singleBtn, color = if (!state.delayBEnabled) Color.White else DdmColors.royalBlue, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold)
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (state.delayBEnabled) Brush.horizontalGradient(listOf(DdmColors.brightBlue, DdmColors.royalBlue))
                        else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                    )
                    .clickable {
                        state.delayBEnabled = true
                        NativeAudioBridge.setDelayBEnabled(true)
                        NativeAudioBridge.setDelayBMode(state.delayBMode)
                        NativeAudioBridge.setDelayBTimeMs(state.delayBTimeMs)
                        NativeAudioBridge.setDelayBFeedback(state.delayBFeedback)
                        NativeAudioBridge.setDelayBMix(state.delayBMix)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(s.dualBtn, color = if (state.delayBEnabled) Color.White else DdmColors.royalBlue, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun PedalBrandingRow(state: DdmUiController) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Digital Delay",
            color = DdmColors.royalBlue,
            fontSize = if (state.delayBEnabled) 27.sp else 32.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.5.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "@madni",
                color = DdmColors.royalBlue,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { state.showBrandDialog = true }
            )
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .height(26.dp)
                    .shadow(4.dp, RoundedCornerShape(13.dp))
                    .clip(RoundedCornerShape(13.dp))
                    .background(
                        if (state.controlsLocked) Brush.verticalGradient(listOf(DdmColors.amberGold, Color(0xFFD97706)))
                        else Brush.verticalGradient(listOf(DdmColors.brightBlue, DdmColors.royalBlue))
                    )
                    .clickable {
                        state.controlsLocked = !state.controlsLocked
                        state.tapStateA = state.tapManagerA.toggleLock()
                    },
                contentAlignment = Alignment.Center
            ) {
                LockCanvasIcon(isLocked = state.controlsLocked, color = if (state.controlsLocked) Color.Black else Color.White, size = 14.dp)
            }
            Text(
                text = "MAX",
                color = DdmColors.royalBlue,
                fontSize = if (state.delayBEnabled) 21.sp else 24.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.5.sp
            )
        }
    }
}

@Composable
private fun PedalTapTempoPad(
    state: DdmUiController,
    s: UiStrings,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .shadow(8.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    if (state.isTapFlashing) listOf(Color(0xFF333942), Color(0xFF1F2329))
                    else listOf(Color(0xFF282B30), Color(0xFF15171A))
                )
            )
            .border(2.dp, if (state.isTapFlashing) DdmColors.cyanText else Color(0xFF101215), RoundedCornerShape(14.dp))
            .clickable { state.triggerTapTempoA() },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "DDM",
                color = Color(0xFF3A3F47),
                fontSize = if (state.delayBEnabled) 36.sp else 48.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 3.sp
            )
            Text(
                text = "DIGITAL DELAY MAX",
                color = Color(0xFF454B54),
                fontSize = if (state.delayBEnabled) 15.sp else 18.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.2.sp
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF101215))
                    .border(1.dp, Color(0xFF2E333B), RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlowingLed(
                    isOn = state.isTapFlashing || !state.controlsLocked,
                    onColor = if (state.isTapFlashing) DdmColors.amberGold else DdmColors.ledRed,
                    size = 11.dp
                )
                Text(
                    text = if (state.controlsLocked) "${s.tempoLocked} • ${state.tapStateA.bpm} BPM"
                    else "${s.tapTempo} • ${state.tapStateA.bpm} BPM (${safeRound(state.delayATimeMs, 390)}ms)",
                    color = Color(0xFFE5E7EB),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

// ==================== SHARED MIC MODE SELECTOR (TK-600 vs MOBILE MIC) ====================

@Composable
private fun MicModeSelectorCard(state: DdmUiController, s: UiStrings) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF232830))
            .border(1.dp, Color(0xFF363D49), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(s.micModeTitle, color = DdmColors.cyanText, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (state.isTk600MicMode) Brush.horizontalGradient(listOf(DdmColors.brightBlue, DdmColors.royalBlue))
                        else Brush.horizontalGradient(listOf(Color(0xFF1A1E24), Color(0xFF1A1E24)))
                    )
                    .border(
                        1.2.dp,
                        if (state.isTk600MicMode) DdmColors.cyanText else Color(0xFF3E4552),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { state.setMicMode(true) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = s.tk600MicBtn,
                    color = if (state.isTk600MicMode) Color.White else Color(0xFF9CA3AF),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (!state.isTk600MicMode) Brush.horizontalGradient(listOf(Color(0xFF16A34A), Color(0xFF15803D)))
                        else Brush.horizontalGradient(listOf(Color(0xFF1A1E24), Color(0xFF1A1E24)))
                    )
                    .border(
                        1.2.dp,
                        if (!state.isTk600MicMode) Color(0xFF86EFAC) else Color(0xFF3E4552),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { state.setMicMode(false) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = s.mobileMicBtn,
                    color = if (!state.isTk600MicMode) Color.White else Color(0xFF9CA3AF),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ==================== TAB 2: RECORDINGS, MIC MODE & AUDIO FILE PLAYER ====================

@Composable
private fun RecordingsAndFileTab(
    state: DdmUiController,
    s: UiStrings,
    onPickFile: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DdmColors.darkCard)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1-Tap Recording Mic Selector (JTS TK-600 Dynamic Mic vs Mobile Mic)
        MicModeSelectorCard(state = state, s = s)

        SimpleDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.recordingsTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            OutlinedButton(
                onClick = { state.recordedFiles = listRecordedWavFiles(state.context) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(s.refresh, color = DdmColors.cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (state.recordedFiles.isEmpty()) {
            Text(s.noRecordings, color = Color(0xFF9CA3AF), fontSize = 12.sp)
        } else {
            state.recordedFiles.forEach { wavFile ->
                val isThisPlaying = state.playingRecordingPath == wavFile.absolutePath && state.isFilePlaying
                val kbSize = (wavFile.length() / 1024L).coerceAtLeast(1L)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF262B34))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(wavFile.name, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$kbSize KB • 48kHz Stereo WAV", color = Color(0xFF9CA3AF), fontSize = 10.5.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                if (isThisPlaying) {
                                    try { state.mediaPlayer?.pause() } catch (_: Exception) {}
                                    state.isFilePlaying = false
                                } else {
                                    try {
                                        state.stopFilePlayer()
                                        state.mediaPlayer = MediaPlayer().apply {
                                            setDataSource(wavFile.absolutePath)
                                            prepare()
                                            setOnCompletionListener {
                                                state.isFilePlaying = false
                                                state.playingRecordingPath = null
                                            }
                                            start()
                                        }
                                        state.playingRecordingPath = wavFile.absolutePath
                                        state.isFilePlaying = true
                                    } catch (_: Exception) {
                                        state.isFilePlaying = false
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (isThisPlaying) DdmColors.amberGold else DdmColors.ledGreen)
                        ) {
                            Text(if (isThisPlaying) s.pause else s.play, color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }

                        OutlinedButton(
                            onClick = {
                                state.renameTargetFile = wavFile
                                state.renameText = wavFile.name.removeSuffix(".wav")
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(s.rename, color = Color.White, fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val uri = findMediaStoreAudioUri(state.context, wavFile.name)
                                    ?: exportWavToPublicMusicFolder(state.context, wavFile)
                                if (uri != null) {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "audio/wav"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    state.context.startActivity(Intent.createChooser(shareIntent, s.share))
                                } else {
                                    Toast.makeText(state.context, "Saved at: ${wavFile.absolutePath}", Toast.LENGTH_LONG).show()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(s.share, color = DdmColors.cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = {
                                if (state.playingRecordingPath == wavFile.absolutePath) state.stopFilePlayer()
                                wavFile.delete()
                                state.recordedFiles = listRecordedWavFiles(state.context)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(s.delete, color = Color(0xFFF87171), fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        SimpleDivider()

        Text(s.phoneAudioTitle, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        Text(state.selectedFileName, color = DdmColors.amberGold, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickFile,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DdmColors.brightBlue)
            ) {
                Text(s.pickFile, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = {
                    val uri = state.selectedFileUri ?: return@Button
                    val isPlayingPicked = state.isFilePlaying && state.playingRecordingPath == null
                    if (isPlayingPicked) {
                        try { state.mediaPlayer?.pause() } catch (_: Exception) {}
                        state.isFilePlaying = false
                    } else {
                        try {
                            state.stopFilePlayer()
                            state.mediaPlayer = MediaPlayer().apply {
                                setDataSource(state.context, uri)
                                prepare()
                                setOnCompletionListener { state.isFilePlaying = false }
                                start()
                            }
                            state.isFilePlaying = true
                        } catch (_: Exception) {
                            state.isFilePlaying = false
                        }
                    }
                },
                enabled = state.selectedFileUri != null,
                modifier = Modifier.weight(0.9f),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isFilePlaying && state.playingRecordingPath == null) DdmColors.amberGold else DdmColors.ledGreen
                )
            ) {
                Text(
                    if (state.isFilePlaying && state.playingRecordingPath == null) s.pause else s.play,
                    color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold
                )
            }
            OutlinedButton(onClick = { state.stopFilePlayer() }, shape = RoundedCornerShape(8.dp)) {
                Text(s.stop, color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        SimpleDivider()

        ParameterSlider(
            label = "Echo Tone / Clarity: ${toScale100(state.delayATone)}",
            value = state.delayATone,
            range = 0f..1f,
            accentColor = DdmColors.cyanText,
            onValueChange = {
                state.delayATone = it
                NativeAudioBridge.setDelayATone(it)
            }
        )
        ParameterSlider(
            label = "Stereo Width (Normal Delay): ${safeRound(state.delayStereoWidth * 100f)}%",
            value = state.delayStereoWidth,
            range = 0f..1.2f,
            accentColor = DdmColors.brightBlue,
            onValueChange = {
                state.delayStereoWidth = it
                NativeAudioBridge.setDelayStereoWidth(it)
            }
        )
    }
}

// ==================== TAB 3: PRESETS + BACKUP & SHARE ====================

@Composable
private fun PresetsTab(state: DdmUiController, s: UiStrings) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DdmColors.darkCard)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(s.savePresetTitle, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = state.newPresetName,
                onValueChange = { state.newPresetName = it },
                singleLine = true,
                placeholder = { Text(s.presetNameHint, color = Color(0xFF9CA3AF), fontSize = 12.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = DdmColors.cyanText,
                    unfocusedBorderColor = Color(0xFF4B5563)
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val trimmed = state.newPresetName.trim()
                    if (trimmed.isNotEmpty()) {
                        val custom = state.currentSessionSnapshot(name = trimmed, id = "custom_${System.currentTimeMillis()}")
                        PresetRepository.saveCustomPreset(state.context, custom)
                        state.allPresets = PresetRepository.getAllPresets(state.context)
                        state.activePresetId = custom.id
                        state.newPresetName = ""
                    }
                },
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DdmColors.ledGreen)
            ) {
                Text(s.save, color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
        }

        state.allPresets.forEach { preset ->
            val isSelected = preset.id == state.activePresetId
            val modeTag = DdmMode.fromIndex(preset.delayAMode).code
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) DdmColors.brightBlue else Color(0xFF262B34))
                    .clickable {
                        state.applyPreset(preset)
                        state.activeDockTab = 0
                    }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(preset.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "$modeTag • ${safeRound(preset.delayATimeMs, 390)}ms • FB ${toScale100((preset.delayAFeedback / 0.95f).coerceIn(0f, 1f))}" +
                            if (preset.delayBEnabled) " • DUAL" else "",
                        color = Color(0xFFE2E8F0),
                        fontSize = 10.5.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(
                        onClick = {
                            val code = PresetRepository.exportPresetToShareCode(preset)
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "DDM Naat Preset (${preset.name}):\n$code")
                            }
                            state.context.startActivity(Intent.createChooser(shareIntent, s.share))
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(s.share, color = DdmColors.cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    if (!preset.isFactory) {
                        TextButton(
                            onClick = {
                                PresetRepository.deleteCustomPreset(state.context, preset.id)
                                state.allPresets = PresetRepository.getAllPresets(state.context)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(s.delete, color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        SimpleDivider()

        Text(s.importTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = state.importPresetCode,
                onValueChange = { state.importPresetCode = it },
                singleLine = true,
                placeholder = { Text(s.importHint, color = Color(0xFF9CA3AF), fontSize = 11.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = DdmColors.amberGold,
                    unfocusedBorderColor = Color(0xFF4B5563)
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val imported = PresetRepository.importPresetFromShareCode(state.importPresetCode)
                    if (imported != null) {
                        PresetRepository.saveCustomPreset(state.context, imported)
                        state.allPresets = PresetRepository.getAllPresets(state.context)
                        state.applyPreset(imported)
                        state.importPresetCode = ""
                        Toast.makeText(state.context, "Preset Imported: ${imported.name}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(state.context, "Invalid Preset Code", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DdmColors.amberGold)
            ) {
                Text(s.importBtn, color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

// ==================== TAB 4: CLEAN EQ + STAGE BHUM-BHUM + COMP + REVERB ====================

@Composable
private fun EqAndReverbTab(state: DdmUiController, s: UiStrings) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DdmColors.darkCard)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("3-Band Vocal EQ", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Switch(checked = state.eqEnabled, onCheckedChange = { state.eqEnabled = it; NativeAudioBridge.setEqEnabled(it) })
        }
        ParameterSlider("Low / Bass (180 Hz): ${String.format(Locale.US, "%.1f", state.eqLowGainDb)} dB", state.eqLowGainDb, -12f..12f, DdmColors.ledGreen) {
            state.eqLowGainDb = it; NativeAudioBridge.setEqLowGain(it)
        }
        ParameterSlider("Mid Frequency: ${safeRound(state.eqMidFreqHz, 2500)} Hz", state.eqMidFreqHz, 600f..5000f, DdmColors.ledGreen) {
            state.eqMidFreqHz = it; NativeAudioBridge.setEqMidFreq(it)
        }
        ParameterSlider("Mid Clarity: ${String.format(Locale.US, "%.1f", state.eqMidGainDb)} dB", state.eqMidGainDb, -12f..12f, DdmColors.ledGreen) {
            state.eqMidGainDb = it; NativeAudioBridge.setEqMidGain(it)
        }
        ParameterSlider("High / Air (7.5 kHz): ${String.format(Locale.US, "%.1f", state.eqHighGainDb)} dB", state.eqHighGainDb, -12f..12f, DdmColors.ledGreen) {
            state.eqHighGainDb = it; NativeAudioBridge.setEqHighGain(it)
        }

        SimpleDivider()

        // Stage PA Subwoofer "Bhum-Bhum" Punch (ONLY on sudden loud jhatka words, zero bass on normal voice)
        ParameterSlider(
            label = "${s.bhumPunchTitle}: ${safeRound(state.stageBhumPunch * 100f)}%",
            value = state.stageBhumPunch,
            range = 0f..1f,
            accentColor = DdmColors.amberGold
        ) {
            state.stageBhumPunch = it
            NativeAudioBridge.setVocalShine(it)
        }

        SimpleDivider()

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Studio Vocal Compressor", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("GR: -${safeRound(abs(state.compGrDb))} dB", color = DdmColors.amberGold, fontSize = 11.sp)
            }
            Switch(checked = state.compEnabled, onCheckedChange = { state.compEnabled = it; NativeAudioBridge.setCompEnabled(it) })
        }
        ParameterSlider("Threshold: ${String.format(Locale.US, "%.1f", state.compThresholdDb)} dB", state.compThresholdDb, -40f..0f, DdmColors.amberGold) {
            state.compThresholdDb = it; NativeAudioBridge.setCompThreshold(it)
        }
        ParameterSlider("Ratio: ${String.format(Locale.US, "%.1f", state.compRatio)} : 1", state.compRatio, 1f..10f, DdmColors.amberGold) {
            state.compRatio = it; NativeAudioBridge.setCompRatio(it)
        }
        ParameterSlider("Makeup Gain: +${String.format(Locale.US, "%.1f", state.compMakeupDb)} dB", state.compMakeupDb, 0f..16f, DdmColors.amberGold) {
            state.compMakeupDb = it; NativeAudioBridge.setCompMakeup(it)
        }

        SimpleDivider()

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Stereo Reverb (Hall / Plate / Room)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Switch(checked = state.reverbEnabled, onCheckedChange = { state.reverbEnabled = it; NativeAudioBridge.setReverbEnabled(it) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("HALL", "PLATE", "ROOM").forEachIndexed { idx, label ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (state.reverbMode == idx) DdmColors.brightBlue else Color(0xFF262B34))
                        .clickable { state.reverbMode = idx; NativeAudioBridge.setReverbMode(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        ParameterSlider("Reverb Mix: ${safeRound(state.reverbMix * 100f)}%", state.reverbMix, 0f..1f, DdmColors.cyanText) {
            state.reverbMix = it; NativeAudioBridge.setReverbMix(it)
        }
        ParameterSlider("Hall Decay Size: ${safeRound(state.reverbRoomSize * 100f)}%", state.reverbRoomSize, 0f..1f, DdmColors.cyanText) {
            state.reverbRoomSize = it; NativeAudioBridge.setReverbRoomSize(it)
        }
        ParameterSlider("Pre-Delay: ${safeRound(state.reverbPreDelayMs)} ms", state.reverbPreDelayMs, 0f..100f, DdmColors.cyanText) {
            state.reverbPreDelayMs = it; NativeAudioBridge.setReverbPreDelay(it)
        }
    }
}

// ==================== TAB 5: CLEAN SETTINGS ====================

@Composable
private fun SettingsTab(state: DdmUiController, s: UiStrings) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DdmColors.darkCard)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(s.languageTitle, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppLang.entries.forEach { langOption ->
                val selected = state.appLang == langOption
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) DdmColors.brightBlue else Color(0xFF262B34))
                        .border(1.dp, if (selected) DdmColors.cyanText else Color(0xFF3A414E), RoundedCornerShape(10.dp))
                        .clickable { state.appLang = langOption },
                    contentAlignment = Alignment.Center
                ) {
                    Text(langOption.nativeLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        SimpleDivider()

        SettingsToggleRow(s.keepScreenTitle, state.keepScreenOn, DdmColors.ledGreen) { state.keepScreenOn = it }
        SettingsToggleRow(s.backgroundTitle, state.backgroundAudioEnabled, DdmColors.cyanText) { state.backgroundAudioEnabled = it }
        SettingsToggleRow(s.cableSafetyTitle, state.cableSafetyMuteEnabled, DdmColors.amberGold) { state.cableSafetyMuteEnabled = it }

        SimpleDivider()

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(s.audioDevicesTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            OutlinedButton(
                onClick = {
                    state.inputDevices = AudioDeviceHelper.getInputDevices(state.context)
                    state.outputDevices = AudioDeviceHelper.getOutputDevices(state.context)
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(s.refresh, color = Color.White, fontSize = 11.sp)
            }
        }

        Text("Input Mic:", color = Color(0xFF9CA3AF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        state.inputDevices.forEach { dev ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.selectedInputDeviceId == dev.id) DdmColors.brightBlue else Color(0xFF262B34))
                    .clickable {
                        state.selectedInputDeviceId = dev.id
                        if (state.isRunning) state.startOrRestartAudioEngine()
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(dev.label, color = Color.White, fontSize = 12.sp)
                Text(dev.badge, color = DdmColors.amberGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }

        Text("Output Headphones / Amp:", color = Color(0xFF9CA3AF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        state.outputDevices.forEach { dev ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.selectedOutputDeviceId == dev.id) DdmColors.brightBlue else Color(0xFF262B34))
                    .clickable {
                        state.selectedOutputDeviceId = dev.id
                        if (state.isRunning) state.startOrRestartAudioEngine()
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(dev.label, color = Color.White, fontSize = 12.sp)
                Text(dev.badge, color = DdmColors.amberGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }

        SimpleDivider()

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(s.footswitchTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Last Key: ${state.lastDetectedKey}", color = DdmColors.amberGold, fontSize = 10.sp)
            }
            OutlinedButton(
                onClick = {
                    state.footswitchHandler.resetBindings()
                    state.learningAction = null
                    state.footswitchVersion++
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(s.reset, color = Color.White, fontSize = 11.sp)
            }
        }

        key(state.footswitchVersion, state.learningAction) {
            FootswitchAction.entries.forEach { action ->
                val isLearningThis = state.learningAction == action
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF262B34))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(action.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Key: ${state.footswitchHandler.getBoundKeyLabel(action)}", color = Color(0xFF9CA3AF), fontSize = 10.sp)
                    }
                    Button(
                        onClick = {
                            if (isLearningThis) {
                                state.footswitchHandler.cancelLearning()
                                state.learningAction = null
                            } else {
                                state.footswitchHandler.startLearning(action)
                                state.learningAction = action
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (isLearningThis) DdmColors.amberGold else DdmColors.brightBlue)
                    ) {
                        Text(
                            text = if (isLearningThis) s.pressPedal else s.setKey,
                            color = if (isLearningThis) Color.Black else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

// ==================== BOTTOM DOCK, MIC SHEET & DIALOGS ====================

@Composable
private fun HardwareBottomDock(state: DdmUiController, s: UiStrings) {
    val dockItems = listOf(
        if (state.isRunning) s.dockMicOn else s.dockMic,
        s.dockFile,
        s.dockPreset,
        s.dockEq,
        s.dockSettings
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        dockItems.forEachIndexed { idx, label ->
            val selected = state.activeDockTab == idx
            val isMicLiveButton = (idx == 0 && state.isRunning)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.verticalGradient(
                            when {
                                isMicLiveButton -> listOf(Color(0xFF16A34A), Color(0xFF14532D))
                                selected -> listOf(Color(0xFF2D3C56), Color(0xFF1A2333))
                                else -> listOf(Color(0xFF2B2E34), Color(0xFF1A1C20))
                            }
                        )
                    )
                    .border(
                        width = 1.dp,
                        color = when {
                            isMicLiveButton -> Color(0xFF86EFAC)
                            selected -> DdmColors.cyanText
                            else -> Color(0xFF3A3F47)
                        },
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable {
                        if (idx == 0) {
                            if (state.activeDockTab != 0) {
                                state.activeDockTab = 0
                            } else {
                                state.showMicControlSheet = !state.showMicControlSheet
                            }
                        } else {
                            state.showMicControlSheet = false
                            state.activeDockTab = idx
                        }
                    }
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                DockCanvasIcon(
                    index = idx,
                    color = when {
                        isMicLiveButton -> Color(0xFFDCFCE7)
                        selected -> DdmColors.cyanText
                        else -> Color(0xFFD1D5DB)
                    },
                    size = 18.dp
                )
                Text(
                    text = label,
                    color = if (selected || isMicLiveButton) Color.White else Color(0xFFD1D5DB),
                    fontSize = 9.5.sp,
                    fontWeight = if (selected || isMicLiveButton) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MicControlPopupSheet(state: DdmUiController, s: UiStrings) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable { state.showMicControlSheet = false },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 64.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(DdmColors.darkCard)
                .border(1.5.dp, DdmColors.cyanText, RoundedCornerShape(20.dp))
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(s.micPanelTitle, color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
                TextButton(onClick = { state.showMicControlSheet = false }) {
                    Text(s.close, color = DdmColors.cyanText, fontWeight = FontWeight.Bold)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { state.toggleLiveMic() },
                    modifier = Modifier.weight(1.4f).height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (state.isRunning) Color(0xFFDC2626) else DdmColors.ledGreen)
                ) {
                    Text(
                        text = if (state.isRunning) s.stopMic else s.startMic,
                        color = if (state.isRunning) Color.White else Color.Black,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                OutlinedButton(
                    onClick = { state.killAllEcho(s.killEcho) },
                    modifier = Modifier.weight(0.7f).height(46.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(s.killEcho, color = Color(0xFFF87171), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 1-Tap Mic Mode Switch (JTS TK-600 vs Mobile Mic)
            MicModeSelectorCard(state = state, s = s)

            ParameterSlider("${s.inputVol}: ${safeRound(state.inputGain * 100f)}%", state.inputGain, 0f..3.0f, DdmColors.ledGreen) {
                state.inputGain = it; NativeAudioBridge.setInputGain(it)
            }
            ParameterSlider("${s.outputVol}: ${safeRound(state.outputGain * 100f)}%", state.outputGain, 0f..2.0f, DdmColors.brightBlue) {
                state.outputGain = it; NativeAudioBridge.setOutputGain(it)
            }
            ParameterSlider("${s.softBoost}: ${safeRound(state.softVoiceBoost * 100f)}%", state.softVoiceBoost, 0f..1f, DdmColors.amberGold) {
                state.softVoiceBoost = it; NativeAudioBridge.setSoftVoiceBoost(it)
            }
            ParameterSlider("${s.bhumPunchTitle}: ${safeRound(state.stageBhumPunch * 100f)}%", state.stageBhumPunch, 0f..1f, DdmColors.amberGold) {
                state.stageBhumPunch = it; NativeAudioBridge.setVocalShine(it)
            }
            ParameterSlider("${s.pingPongSpread}: ${safeRound(state.orbitDepth * 100f)}%", state.orbitDepth, 0f..1f, DdmColors.cyanText) {
                state.orbitDepth = it; NativeAudioBridge.setOrbitDepth(it)
            }
        }
    }
}

@Composable
private fun RenameAndBrandDialogs(state: DdmUiController, s: UiStrings) {
    if (state.renameTargetFile != null) {
        AlertDialog(
            onDismissRequest = { state.renameTargetFile = null },
            containerColor = DdmColors.darkCard,
            title = { Text(s.rename, color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = state.renameText,
                    onValueChange = { state.renameText = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = DdmColors.cyanText,
                        unfocusedBorderColor = Color(0xFF4B5563)
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { state.renameTargetFile = null }) {
                    Text(s.close, color = Color(0xFF9CA3AF))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = state.renameTargetFile
                        val clean = state.renameText.trim().replace(Regex("[^a-zA-Z0-9_\\- ]"), "")
                        if (target != null && clean.isNotEmpty()) {
                            val newFile = File(target.parentFile, "$clean.wav")
                            if (target.renameTo(newFile)) {
                                state.recordedFiles = listRecordedWavFiles(state.context)
                            }
                        }
                        state.renameTargetFile = null
                    }
                ) {
                    Text(s.save, color = DdmColors.cyanText, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (state.showBrandDialog) {
        AlertDialog(
            onDismissRequest = { state.showBrandDialog = false },
            containerColor = DdmColors.darkCard,
            title = { Text("Digital Delay MAX (@madni)", color = DdmColors.cyanText, fontWeight = FontWeight.ExtraBold) },
            text = {
                Text(
                    text = "Engine: Ultra-Low Latency C++ Oboe DSP\n" +
                        "Mic Mode: ${if (state.isTk600MicMode) "JTS TK-600 Dynamic" else "Mobile Mic"}\n" +
                        "Modes: 9-Mode BOSS DD-6 + Revolving Ping-Pong\n" +
                        "Stage Punch: Transient Sub-Bass Bhum-Bhum\n" +
                        "Recording: 48kHz Mastered Stereo WAV Studio\n" +
                        "Sample Rate: ${state.sampleRate} Hz | Burst: ${state.burstFrames} frames",
                    color = Color(0xFFE5E7EB),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { state.showBrandDialog = false }) {
                    Text("OK", color = DdmColors.cyanText, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

// ==================== HARDWARE PEDAL UI PRIMITIVES ====================

@Composable
private fun SimpleDivider() {
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2D333E)))
}

@Composable
private fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    accentColor: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF262B34))
            .border(1.dp, if (checked) accentColor.copy(alpha = 0.6f) else Color(0xFF3A414E), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SegmentedLedRow(label: String, level: Float, isClipping: Boolean) {
    val cleanLevel = safeFloat(level, 0f).coerceIn(0f, 1f)
    val activeSegments = (cleanLevel * 10f).roundToInt().coerceIn(0, 10)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
        Text(
            text = label,
            color = Color(0xFF9CA3AF),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(26.dp)
        )
        for (i in 0 until 10) {
            val isLit = i < activeSegments || (isClipping && i == 9)
            val color = when {
                i >= 8 -> if (isLit) Color(0xFFFF2B2B) else Color(0xFF3F1D1D)
                i >= 6 -> if (isLit) Color(0xFFFACC15) else Color(0xFF3B351B)
                else -> if (isLit) Color(0xFF22C55E) else Color(0xFF1F3325)
            }
            Box(modifier = Modifier.width(3.8.dp).height(8.5.dp).clip(RoundedCornerShape(1.5.dp)).background(color))
        }
    }
}

@Composable
private fun GlowingLed(isOn: Boolean, onColor: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val radius = this.size.minDimension / 2f
        if (isOn) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(onColor.copy(alpha = 0.75f), Color.Transparent),
                    center = center,
                    radius = radius * 1.45f
                ),
                radius = radius * 1.45f
            )
        }
        drawCircle(color = Color(0xFF0D0F12), radius = radius)
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (isOn) listOf(Color.White.copy(alpha = 0.85f), onColor, onColor.copy(alpha = 0.8f))
                else listOf(Color(0xFF4B2323), Color(0xFF240F0F)),
                center = Offset(center.x - radius * 0.2f, center.y - radius * 0.2f),
                radius = radius
            ),
            radius = radius * 0.78f
        )
    }
}

@Composable
private fun PedalBlueKnob(
    modifier: Modifier = Modifier,
    title: String,
    value: Float,
    valueLabel: String,
    knobSize: Dp,
    locked: Boolean,
    onValueChange: (Float) -> Unit
) {
    val currentValue by rememberUpdatedState(safeFloat(value, 0f).coerceIn(0f, 1f))
    val currentLocked by rememberUpdatedState(locked)
    val currentOnChange by rememberUpdatedState(onValueChange)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(title, color = Color(0xFFE5E7EB), fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            modifier = Modifier
                .size(knobSize)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        if (!currentLocked) {
                            currentOnChange((currentValue - dragAmount / 240f).coerceIn(0f, 1f))
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(color = Color(0xFF0A0C0F), radius = r)
                drawCircle(color = Color(0xFF2B313A), radius = r * 0.92f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF8BE2FF), Color(0xFF3DB5F5), Color(0xFF1572C4)),
                        center = Offset(center.x - r * 0.22f, center.y - r * 0.22f),
                        radius = r * 1.1f
                    ),
                    radius = r * 0.82f
                )
                drawCircle(color = Color.White.copy(alpha = 0.22f), radius = r * 0.78f, style = Stroke(width = 1.5f))
                val angleDeg = -135f + (currentValue * 270f)
                val rad = (angleDeg - 90f) * (PI / 180.0)
                drawLine(
                    color = Color(0xFF111317),
                    start = Offset(center.x + (r * 0.12f * cos(rad)).toFloat(), center.y + (r * 0.12f * sin(rad)).toFloat()),
                    end = Offset(center.x + (r * 0.72f * cos(rad)).toFloat(), center.y + (r * 0.72f * sin(rad)).toFloat()),
                    strokeWidth = 5.5f,
                    cap = StrokeCap.Round
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(modifier = Modifier.size(3.5.dp).clip(CircleShape).background(Color(0xFF6B7280)))
            Text(valueLabel, color = Color(0xFF56C8FF), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Box(modifier = Modifier.size(3.5.dp).clip(CircleShape).background(Color(0xFF6B7280)))
        }
    }
}

@Composable
private fun NineModeDialKnob(
    modifier: Modifier = Modifier,
    currentModeIndex: Int,
    dialHeight: Dp,
    locked: Boolean,
    onModeChanged: (Int) -> Unit
) {
    val latestMode by rememberUpdatedState(currentModeIndex)
    val latestLocked by rememberUpdatedState(locked)
    val latestOnChanged by rememberUpdatedState(onModeChanged)
    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    val dialLabels = remember { listOf("50", "200", "800", "3.2s", "ANLG", "TAPE", "MOD", "WARM", "DUCK") }
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }

    Box(
        modifier = modifier
            .height(dialHeight)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        if (latestLocked) return@detectTapGestures
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = tapOffset.x - cx
                        val dy = tapOffset.y - cy
                        if (hypot(dx, dy) < minOf(size.width, size.height) * 0.27f) {
                            latestOnChanged((latestMode + 1) % 9)
                        } else {
                            var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0
                            if (deg > 180.0) deg -= 360.0
                            val targetIdx = (((deg.coerceIn(-140.0, 140.0) + 140.0) / 280.0) * 8.0).roundToInt().coerceIn(0, 8)
                            latestOnChanged(targetIdx)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { dragAccumulator = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        if (!latestLocked) {
                            dragAccumulator -= dragAmount
                            if (abs(dragAccumulator) >= 30f) {
                                val next = (latestMode + if (dragAccumulator > 0f) 1 else -1).coerceIn(0, 8)
                                if (next != latestMode) latestOnChanged(next)
                                dragAccumulator = 0f
                            }
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minR = size.minDimension / 2f
            val knobOuterR = minR * 0.52f
            val dotR = minR * 0.62f
            val labelRx = size.width * 0.42f
            val labelRy = size.height * 0.42f

            val activeColor = Color(0xFF56C8FF).toArgb()
            val duckActiveColor = Color(0xFFF59E0B).toArgb()
            val inactiveColor = Color(0xFFD1D5DB).toArgb()

            for (i in 0 until 9) {
                val angleDeg = -140f + (i / 8f) * 280f
                val rad = (angleDeg - 90f) * (PI / 180.0)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val isActive = (i == currentModeIndex)

                drawCircle(
                    color = when {
                        isActive && i == 8 -> Color(0xFFF59E0B)
                        isActive -> Color(0xFF56C8FF)
                        else -> Color(0xFF6B7280)
                    },
                    radius = if (isActive) 3.8f else 2.0f,
                    center = Offset(center.x + dotR * cosA, center.y + dotR * sinA)
                )
                labelPaint.color = when {
                    isActive && i == 8 -> duckActiveColor
                    isActive -> activeColor
                    else -> inactiveColor
                }
                labelPaint.textSize = if (isActive) 8.2.sp.toPx() else 7.1.sp.toPx()
                drawContext.canvas.nativeCanvas.drawText(
                    dialLabels[i],
                    center.x + labelRx * cosA,
                    center.y + labelRy * sinA + (labelPaint.textSize * 0.35f),
                    labelPaint
                )
            }

            drawCircle(color = Color(0xFF0A0C0F), radius = knobOuterR)
            drawCircle(color = Color(0xFF2B313A), radius = knobOuterR * 0.92f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF8BE2FF), Color(0xFF3DB5F5), Color(0xFF1572C4)),
                    center = Offset(center.x - knobOuterR * 0.2f, center.y - knobOuterR * 0.2f),
                    radius = knobOuterR * 1.05f
                ),
                radius = knobOuterR * 0.80f
            )
            drawCircle(color = Color.White.copy(alpha = 0.22f), radius = knobOuterR * 0.76f, style = Stroke(width = 1.4f))

            val ptrRad = (-140f + ((currentModeIndex.coerceIn(0, 8) / 8f) * 280f) - 90f) * (PI / 180.0)
            drawLine(
                color = Color(0xFF111317),
                start = Offset(center.x + (knobOuterR * 0.10f * cos(ptrRad)).toFloat(), center.y + (knobOuterR * 0.10f * sin(ptrRad)).toFloat()),
                end = Offset(center.x + (knobOuterR * 0.72f * cos(ptrRad)).toFloat(), center.y + (knobOuterR * 0.72f * sin(ptrRad)).toFloat()),
                strokeWidth = 5.5f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun Pedal3DBlueButton(
    modifier: Modifier = Modifier,
    isActive: Boolean,
    activeGradient: List<Color>,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .shadow(if (isActive) 6.dp else 3.dp, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.verticalGradient(
                    if (isActive) activeGradient else listOf(Color(0xFF3A67C2), Color(0xFF234791))
                )
            )
            .border(1.dp, if (isActive) Color(0xFF93C5FD) else Color(0xFF1D3B7A), RoundedCornerShape(10.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun LockCanvasIcon(isLocked: Boolean, color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(color = color, topLeft = Offset(w * 0.2f, h * 0.45f), size = Size(w * 0.6f, h * 0.45f), cornerRadius = CornerRadius(3f, 3f))
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = if (isLocked) 180f else 130f,
            useCenter = false,
            topLeft = Offset(w * 0.3f, h * 0.14f),
            size = Size(w * 0.4f, h * 0.42f),
            style = Stroke(width = 2.5f, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun DockCanvasIcon(index: Int, color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = 2.4f, cap = StrokeCap.Round)
        when (index) {
            0 -> {
                drawRoundRect(color, Offset(w * 0.34f, h * 0.1f), Size(w * 0.32f, h * 0.48f), CornerRadius(w * 0.16f, w * 0.16f), style = stroke)
                drawArc(color, 0f, 180f, false, Offset(w * 0.2f, h * 0.3f), Size(w * 0.6f, h * 0.42f), style = stroke)
                drawLine(color, Offset(w * 0.5f, h * 0.72f), Offset(w * 0.5f, h * 0.92f), 2.4f, StrokeCap.Round)
            }
            1 -> {
                drawCircle(color, w * 0.14f, Offset(w * 0.28f, h * 0.74f), style = stroke)
                drawCircle(color, w * 0.14f, Offset(w * 0.74f, h * 0.64f), style = stroke)
                drawLine(color, Offset(w * 0.42f, h * 0.72f), Offset(w * 0.42f, h * 0.2f), 2.4f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.88f, h * 0.62f), Offset(w * 0.88f, h * 0.14f), 2.4f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.42f, h * 0.2f), Offset(w * 0.88f, h * 0.14f), 2.8f, StrokeCap.Round)
            }
            2 -> {
                drawRoundRect(color, Offset(w * 0.24f, h * 0.14f), Size(w * 0.52f, h * 0.72f), CornerRadius(4f, 4f), style = stroke)
                drawLine(color, Offset(w * 0.36f, h * 0.38f), Offset(w * 0.64f, h * 0.38f), 2.2f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.36f, h * 0.56f), Offset(w * 0.64f, h * 0.56f), 2.2f, StrokeCap.Round)
            }
            3 -> {
                drawLine(color, Offset(w * 0.22f, h * 0.14f), Offset(w * 0.22f, h * 0.86f), 2.2f, StrokeCap.Round)
                drawCircle(color, w * 0.10f, Offset(w * 0.22f, h * 0.65f))
                drawLine(color, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.86f), 2.2f, StrokeCap.Round)
                drawCircle(color, w * 0.10f, Offset(w * 0.50f, h * 0.35f))
                drawLine(color, Offset(w * 0.78f, h * 0.14f), Offset(w * 0.78f, h * 0.86f), 2.2f, StrokeCap.Round)
                drawCircle(color, w * 0.10f, Offset(w * 0.78f, h * 0.58f))
            }
            else -> {
                drawCircle(color, w * 0.22f, center, style = stroke)
                for (i in 0 until 8) {
                    val rad = (i * 45.0) * (PI / 180.0)
                    drawLine(
                        color,
                        Offset(center.x + (w * 0.28f * cos(rad)).toFloat(), center.y + (h * 0.28f * sin(rad)).toFloat()),
                        Offset(center.x + (w * 0.42f * cos(rad)).toFloat(), center.y + (h * 0.42f * sin(rad)).toFloat()),
                        2.4f,
                        StrokeCap.Round
                    )
                }
            }
        }
    }
}

@Composable
private fun ParameterSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    val cleanValue = safeFloat(value, range.start).coerceIn(range.start, range.endInclusive)
    Column {
        Text(label, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Slider(
            value = cleanValue,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = Color(0xFF2F343D)
            )
        )
    }
}
