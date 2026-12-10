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
import com.ddm.digitaldelaymax.presets.TempoDivision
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
        if (NativeAudioBridge.isRecording()) {
            NativeAudioBridge.stopRecording()
        }
        if (NativeAudioBridge.isRunning()) {
            NativeAudioBridge.stopEngine()
        }
    }
}

// ==================== 4-LANGUAGE LOCALIZATION (SETTINGS ONLY) ====================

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
    val inputVol: String,
    val outputVol: String,
    val softBoost: String,
    val swirlOrbit: String,
    val antiSeeti: String,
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
        inLabel = "IN",
        outLabel = "OUT",
        checkLabel = "CHECK",
        modeHeader = "9-MODE",
        echoLevel = "E. LEVEL",
        feedback = "FEEDBACK",
        time = "TIME",
        recordTitle = "RECORD",
        recordReady = "(WAV Studio)",
        recordActive = "REC",
        pingPongTitle = "PING-PONG",
        onState = "(Orbit ON)",
        offState = "(OFF)",
        bypassTitle = "BYPASS",
        bypassOn = "(Echo OFF)",
        bypassOff = "(Hold=Kill)",
        holdTitle = "HOLD",
        holdOn = "(Loop ON)",
        holdOff = "(Echo Loop)",
        loopBtn = "LOOP",
        singleBtn = "SINGLE",
        dualBtn = "DUAL",
        tapTempo = "TAP TEMPO",
        tempoLocked = "TEMPO LOCKED",
        dockMic = "LIVE MIC",
        dockMicOn = "MIC LIVE",
        dockFile = "FILES/REC",
        dockPreset = "PRESETS",
        dockEq = "EQ & REV",
        dockSettings = "SETTINGS",
        micPanelTitle = "Live Mic & Volume Control",
        startMic = "START LIVE MIC",
        stopMic = "STOP LIVE MIC",
        inputVol = "Mic Input Volume",
        outputVol = "Master Output Volume",
        softBoost = "Soft-Voice Loud Boost (Auto-Leveler)",
        swirlOrbit = "Owais Swirl Orbit Depth",
        antiSeeti = "Anti-Seeti (Feedback Guard)",
        killEcho = "Kill Echo",
        close = "Close",
        recordingsTitle = "My Studio WAV Recordings",
        noRecordings = "No recordings yet. Tap RECORD on pedal.",
        play = "Play",
        pause = "Pause",
        rename = "Rename",
        share = "Share",
        delete = "Delete",
        phoneAudioTitle = "Phone Audio Player (MP3 / WAV)",
        pickFile = "Pick File",
        stop = "Stop",
        savePresetTitle = "Save New Naat Preset",
        presetNameHint = "Preset name (e.g. My Mehfil)",
        save = "Save",
        importTitle = "Import Shared Preset Code",
        importHint = "Paste DDM_PRESET_V2 code here",
        importBtn = "Import",
        languageTitle = "App Language (4 Languages)",
        keepScreenTitle = "Keep Screen Always On",
        backgroundTitle = "Background Audio (Read Lyrics)",
        cableSafetyTitle = "Cable Unplug Auto-Mute Safety",
        audioDevicesTitle = "USB / Wired Audio Devices",
        refresh = "Refresh",
        footswitchTitle = "Bluetooth / USB Footswitch",
        reset = "Reset",
        setKey = "Set",
        pressPedal = "Press pedal...",
        echo2Header = "ECHO 2 (DUAL 3D LAYER)"
    )

    AppLang.RO -> UiStrings(
        inLabel = "IN",
        outLabel = "OUT",
        checkLabel = "CHECK",
        modeHeader = "9-MODE",
        echoLevel = "ECHO LVL",
        feedback = "FEEDBACK",
        time = "TIME",
        recordTitle = "RECORD",
        recordReady = "(WAV Studio)",
        recordActive = "REC",
        pingPongTitle = "PING-PONG",
        onState = "(Ghumta ON)",
        offState = "(Band)",
        bypassTitle = "BYPASS",
        bypassOn = "(Echo Band)",
        bypassOff = "(Hold=Kill)",
        holdTitle = "HOLD",
        holdOn = "(Loop Chalu)",
        holdOff = "(Echo Loop)",
        loopBtn = "LOOP",
        singleBtn = "SINGLE",
        dualBtn = "DUAL",
        tapTempo = "TAP TEMPO",
        tempoLocked = "TEMPO LOCK",
        dockMic = "LIVE MIC",
        dockMicOn = "MIC CHALU",
        dockFile = "FILE / REC",
        dockPreset = "PRESET",
        dockEq = "EQ / REV",
        dockSettings = "SETTING",
        micPanelTitle = "Live Mic aur Volume Control",
        startMic = "LIVE MIC CHALU KAREIN",
        stopMic = "LIVE MIC BAND KAREIN",
        inputVol = "Mic Input Volume",
        outputVol = "Master Output Volume",
        softBoost = "Dhimi Awaaz Loud Boost",
        swirlOrbit = "Ghumta Echo (Swirl Orbit)",
        antiSeeti = "Anti-Seeti (Speaker Protection)",
        killEcho = "Kill Echo",
        close = "Band",
        recordingsTitle = "Meri Studio WAV Recordings",
        noRecordings = "Abhi koi recording nahi hai. Pedal par RECORD dabayein.",
        play = "Play",
        pause = "Rokein",
        rename = "Naam",
        share = "Share",
        delete = "Hatayein",
        phoneAudioTitle = "Phone Audio Player (MP3 / WAV)",
        pickFile = "File Chunein",
        stop = "Band",
        savePresetTitle = "Naya Naat Preset Save Karein",
        presetNameHint = "Naam likhein (jaise: Meri Mehfil)",
        save = "Save",
        importTitle = "Dost Ka Preset Code Import Karein",
        importHint = "DDM_PRESET_V2 code yahan paste karein",
        importBtn = "Import",
        languageTitle = "Bhasha Chunein (Language)",
        keepScreenTitle = "Screen Hamesha ON Rakhein",
        backgroundTitle = "Background Chalu (Lyrics Padhein)",
        cableSafetyTitle = "Cable Nikalne Par Auto-Mute",
        audioDevicesTitle = "USB / Wired Audio Devices",
        refresh = "Refresh",
        footswitchTitle = "Bluetooth / USB Footswitch",
        reset = "Reset",
        setKey = "Set",
        pressPedal = "Pedal dabayein...",
        echo2Header = "ECHO 2 (DUAL 3D LAYER)"
    )

    AppLang.UR -> UiStrings(
        inLabel = "ان",
        outLabel = "آؤٹ",
        checkLabel = "چیک",
        modeHeader = "9-موڈ",
        echoLevel = "ایکو لیول",
        feedback = "فیڈبیک",
        time = "ٹائم",
        recordTitle = "ریکارڈ",
        recordReady = "(اسٹوڈیو WAV)",
        recordActive = "ریکارڈنگ",
        pingPongTitle = "پنگ پونگ",
        onState = "(گھومتا آن)",
        offState = "(بند)",
        bypassTitle = "بائی پاس",
        bypassOn = "(ایکو بند)",
        bypassOff = "(دبائیں=کل)",
        holdTitle = "ہولڈ",
        holdOn = "(لوپ آن)",
        holdOff = "(ایکو لوپ)",
        loopBtn = "لوپ",
        singleBtn = "سنگل",
        dualBtn = "ڈوئل",
        tapTempo = "ٹیپ ٹیمپو",
        tempoLocked = "ٹیمپو لاک",
        dockMic = "لائیو مائیک",
        dockMicOn = "مائیک آن",
        dockFile = "فائل/ریکارڈ",
        dockPreset = "پری سیٹ",
        dockEq = "ایکوالائزر",
        dockSettings = "سیٹنگز",
        micPanelTitle = "لائیو مائیک اور والیوم کنٹرول",
        startMic = "لائیو مائیک آن کریں",
        stopMic = "لائیو مائیک بند کریں",
        inputVol = "مائیک ان پٹ والیوم",
        outputVol = "ماسٹر آؤٹ پٹ والیوم",
        softBoost = "دھیمی آواز تیز اور صاف بوسٹ",
        swirlOrbit = "گھومتا ایکو (Swirl Orbit)",
        antiSeeti = "اینٹی سیٹی (اسپیکر حفاظت)",
        killEcho = "کل ایکو",
        close = "بند کریں",
        recordingsTitle = "میری اسٹوڈیو WAV ریکارڈنگز",
        noRecordings = "ابھی کوئی ریکارڈنگ نہیں۔ پیڈل پر ریکارڈ دبائیں۔",
        play = "چلائیں",
        pause = "روکیں",
        rename = "نام",
        share = "شیئر",
        delete = "حذف",
        phoneAudioTitle = "فون آڈیو پلیئر (MP3 / WAV)",
        pickFile = "فائل چنیں",
        stop = "بند",
        savePresetTitle = "نیا نعت پری سیٹ محفوظ کریں",
        presetNameHint = "نام لکھیں (مثلاً: محفل نعت)",
        save = "محفوظ",
        importTitle = "پری سیٹ کوڈ امپورٹ کریں",
        importHint = "DDM_PRESET_V2 کوڈ پیسٹ کریں",
        importBtn = "امپورٹ",
        languageTitle = "زبان منتخب کریں (Language)",
        keepScreenTitle = "اسکرین ہمیشہ آن رکھیں",
        backgroundTitle = "بیک گراؤنڈ چالو (کلام پڑھنے کیلئے)",
        cableSafetyTitle = "کیبل نکلنے پر آٹو میوٹ حفاظت",
        audioDevicesTitle = "آڈیو ڈیوائسز (USB / Wired)",
        refresh = "ریفریش",
        footswitchTitle = "بلوٹوتھ / USB فٹ سوئچ",
        reset = "ری سیٹ",
        setKey = "سیٹ",
        pressPedal = "پیڈل دبائیں...",
        echo2Header = "ایکو 2 (ڈوئل 3D لیئر)"
    )

    else -> UiStrings(
        inLabel = "इन",
        outLabel = "आउट",
        checkLabel = "जाँच",
        modeHeader = "9-मोड",
        echoLevel = "इको लेवल",
        feedback = "फ़ीडबैक",
        time = "टाइम",
        recordTitle = "रिकॉर्ड",
        recordReady = "(स्टूडियो WAV)",
        recordActive = "रिकॉर्डिंग",
        pingPongTitle = "पिंग-पोंग",
        onState = "(घूमता चालू)",
        offState = "(बंद)",
        bypassTitle = "बाईपास",
        bypassOn = "(इको बंद)",
        bypassOff = "(होल्ड=किल)",
        holdTitle = "होल्ड",
        holdOn = "(लूप चालू)",
        holdOff = "(इको लूप)",
        loopBtn = "लूप",
        singleBtn = "सिंगल",
        dualBtn = "ड्यूल",
        tapTempo = "टैप टेम्पो",
        tempoLocked = "टेम्पो लॉक",
        dockMic = "लाइव माइक",
        dockMicOn = "माइक चालू",
        dockFile = "फ़ाइल/रिकॉर्ड",
        dockPreset = "प्रीसेट",
        dockEq = "इक्वलाइज़र",
        dockSettings = "सेटिंग",
        micPanelTitle = "लाइव माइक और वॉल्यूम कंट्रोल",
        startMic = "लाइव माइक चालू करें",
        stopMic = "लाइव माइक बंद करें",
        inputVol = "माइक इनपुट वॉल्यूम",
        outputVol = "मास्टर आउटपुट वॉल्यूम",
        softBoost = "धीमी आवाज़ लाउड और साफ़ बूस्ट",
        swirlOrbit = "घूमता इको (Swirl Orbit)",
        antiSeeti = "एंटी-सीटी (स्पीकर प्रोटेक्शन)",
        killEcho = "किल इको",
        close = "बंद करें",
        recordingsTitle = "मेरी स्टूडियो WAV रिकॉर्डिंग",
        noRecordings = "अभी कोई रिकॉर्डिंग नहीं है। पेडल पर रिकॉर्ड दबाएं।",
        play = "चलाएं",
        pause = "रोकें",
        rename = "नाम",
        share = "शेयर",
        delete = "हटाएं",
        phoneAudioTitle = "फ़ोन ऑडियो प्लेयर (MP3 / WAV)",
        pickFile = "फ़ाइल चुनें",
        stop = "बंद",
        savePresetTitle = "अपना नया नात प्रीसेट सेव करें",
        presetNameHint = "नाम लिखें (जैसे: मेरी महफ़िल)",
        save = "सेव",
        importTitle = "शेयर किया प्रीसेट कोड इम्पोर्ट करें",
        importHint = "DDM_PRESET_V2 कोड यहाँ पेस्ट करें",
        importBtn = "इम्पोर्ट",
        languageTitle = "भाषा चुनें (Language)",
        keepScreenTitle = "स्क्रीन हमेशा ऑन रखें",
        backgroundTitle = "बैकग्राउंड चालू (लिरिक्स पढ़ते वक्त)",
        cableSafetyTitle = "केबल निकलने पर ऑटो-म्यूट सेफ्टी",
        audioDevicesTitle = "ऑडियो डिवाइस (USB / Wired)",
        refresh = "रिफ्रेश",
        footswitchTitle = "ब्लूटूथ / USB फुटस्विच पेडल",
        reset = "रीसेट",
        setKey = "सेट करें",
        pressPedal = "पेडल दबाएं...",
        echo2Header = "इको 2 (ड्यूल 3D लेयर)"
    )
}

private fun modeDisplayName(mode: DdmMode, lang: AppLang): String = when (lang) {
    AppLang.EN -> mode.englishName
    AppLang.RO -> mode.romanName
    AppLang.UR -> mode.urduName
    AppLang.HI -> mode.hindiName
}

// ==================== MATH & FILE HELPERS ====================

private fun toScale100(norm: Float): Int {
    return (1 + (norm.coerceIn(0f, 1f) * 99f).roundToInt()).coerceIn(1, 100)
}

private fun modeMinMs(mode: DdmMode): Float = when (mode) {
    DdmMode.MS_50 -> 5f
    DdmMode.MS_200 -> 15f
    else -> 20f
}

private fun normalizedToModeDelayMs(norm: Float, mode: DdmMode): Float {
    val n = norm.coerceIn(0f, 1f)
    val minMs = modeMinMs(mode)
    val maxMs = mode.maxTimeMs
    return (minMs * (maxMs / minMs).toDouble().pow(n.toDouble())).toFloat()
}

private fun modeDelayMsToNormalized(ms: Float, mode: DdmMode): Float {
    val minMs = modeMinMs(mode)
    val maxMs = mode.maxTimeMs
    val clamped = ms.coerceIn(minMs, maxMs)
    return (ln((clamped / minMs).toDouble()) / ln((maxMs / minMs).toDouble())).toFloat().coerceIn(0f, 1f)
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

private fun getRecordingsDir(context: Context): File {
    val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
    val dir = File(base, "DigitalDelayMax")
    if (!dir.exists()) {
        dir.mkdirs()
    }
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
            FileInputStream(sourceFile).use { input ->
                input.copyTo(out)
            }
        }
        val doneValues = ContentValues().apply {
            put(MediaStore.Audio.Media.IS_PENDING, 0)
        }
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
        val selection = "${MediaStore.Audio.Media.DISPLAY_NAME} = ?"
        val args = arrayOf(displayName)
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }
}

// ==================== MAIN APP COMPOSABLE ====================

@Composable
fun DigitalDelayMaxApp(
    registerKeyDispatcher: ((Int, KeyEvent?) -> Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onBackgroundAudioChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val uiPrefs = remember { context.getSharedPreferences("ddm_ui_prefs", Context.MODE_PRIVATE) }

    // Initial state restored from Auto-Save Last Session (or flagship Swirl Orbit preset)
    val initialSession = remember {
        PresetRepository.loadLastSession(context) ?: PresetRepository.factoryPresets.first()
    }

    var appLang by remember {
        mutableStateOf(AppLang.fromCode(uiPrefs.getString("app_lang", "hi")))
    }
    val s = remember(appLang) { getUiStrings(appLang) }

    var keepScreenOn by remember {
        mutableStateOf(uiPrefs.getBoolean("keep_screen_on", false))
    }
    var backgroundAudioEnabled by remember {
        mutableStateOf(uiPrefs.getBoolean("background_audio", true))
    }
    var cableSafetyMuteEnabled by remember {
        mutableStateOf(uiPrefs.getBoolean("cable_safety_mute", true))
    }

    LaunchedEffect(keepScreenOn) {
        onKeepScreenOnChanged(keepScreenOn)
        uiPrefs.edit().putBoolean("keep_screen_on", keepScreenOn).apply()
    }
    LaunchedEffect(backgroundAudioEnabled) {
        onBackgroundAudioChanged(backgroundAudioEnabled)
        uiPrefs.edit().putBoolean("background_audio", backgroundAudioEnabled).apply()
    }
    LaunchedEffect(cableSafetyMuteEnabled) {
        uiPrefs.edit().putBoolean("cable_safety_mute", cableSafetyMuteEnabled).apply()
    }
    LaunchedEffect(appLang) {
        uiPrefs.edit().putString("app_lang", appLang.code).apply()
    }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Engine & Master States
    var isRunning by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingDurationMs by remember { mutableLongStateOf(0L) }
    var activeRecordingFile by remember { mutableStateOf<File?>(null) }
    var micStatusNote by remember { mutableStateOf<String?>(null) }
    var pendingAutoStart by remember { mutableStateOf(false) }
    var pendingStartRecordingAfterMic by remember { mutableStateOf(false) }
    var sampleRate by remember { mutableIntStateOf(48000) }
    var burstFrames by remember { mutableIntStateOf(192) }

    var inputGain by remember { mutableFloatStateOf(initialSession.inputGain) }
    var outputGain by remember { mutableFloatStateOf(initialSession.outputGain) }
    var globalBypass by remember { mutableStateOf(false) }
    var controlsLocked by remember { mutableStateOf(false) }

    // Smart Vocal Polish States
    var softVoiceBoost by remember { mutableFloatStateOf(initialSession.softVoiceBoost) }
    var noiseGateEnabled by remember { mutableStateOf(initialSession.noiseGateEnabled) }
    var noiseGateThreshDb by remember { mutableFloatStateOf(initialSession.noiseGateThreshDb) }
    var deEsserAmount by remember { mutableFloatStateOf(initialSession.deEsserAmount) }
    var antiFeedbackEnabled by remember { mutableStateOf(initialSession.antiFeedbackEnabled) }
    var vocalShine by remember { mutableFloatStateOf(initialSession.vocalShine) }

    // Live Meters & Tap Flash
    var inputPeak by remember { mutableFloatStateOf(0f) }
    var outputPeak by remember { mutableFloatStateOf(0f) }
    var compGrDb by remember { mutableFloatStateOf(0f) }
    var isClipping by remember { mutableStateOf(false) }
    var tapBlinkTrigger by remember { mutableIntStateOf(0) }
    var isTapFlashing by remember { mutableStateOf(false) }

    // Audio Device Routing States
    var inputDevices by remember { mutableStateOf(AudioDeviceHelper.getInputDevices(context)) }
    var outputDevices by remember { mutableStateOf(AudioDeviceHelper.getOutputDevices(context)) }
    var selectedInputDeviceId by remember { mutableIntStateOf(0) }
    var selectedOutputDeviceId by remember { mutableIntStateOf(0) }

    // Dual Independent Tap Tempo Managers (Echo 1 & Echo 2)
    val tapManagerA = remember {
        TapTempoManager(minDelayMs = 20f, maxDelayMs = 3200f, defaultDelayMs = initialSession.delayATimeMs)
    }
    var tapStateA by remember { mutableStateOf(tapManagerA.state) }
    var baseTapMsA by remember { mutableFloatStateOf(initialSession.delayATimeMs) }
    var tempoDivision by remember { mutableIntStateOf(initialSession.tempoDivision) }

    val tapManagerB = remember {
        TapTempoManager(minDelayMs = 20f, maxDelayMs = 3200f, defaultDelayMs = initialSession.delayBTimeMs)
    }
    var tapStateB by remember { mutableStateOf(tapManagerB.state) }

    // 3-Band Vocal EQ States
    var eqEnabled by remember { mutableStateOf(initialSession.eqEnabled) }
    var eqLowGainDb by remember { mutableFloatStateOf(initialSession.eqLowGainDb) }
    var eqMidFreqHz by remember { mutableFloatStateOf(initialSession.eqMidFreqHz) }
    var eqMidGainDb by remember { mutableFloatStateOf(initialSession.eqMidGainDb) }
    var eqHighGainDb by remember { mutableFloatStateOf(initialSession.eqHighGainDb) }

    // Studio Compressor States
    var compEnabled by remember { mutableStateOf(initialSession.compEnabled) }
    var compThresholdDb by remember { mutableFloatStateOf(initialSession.compThresholdDb) }
    var compRatio by remember { mutableFloatStateOf(initialSession.compRatio) }
    var compAttackMs by remember { mutableFloatStateOf(initialSession.compAttackMs) }
    var compReleaseMs by remember { mutableFloatStateOf(initialSession.compReleaseMs) }
    var compMakeupDb by remember { mutableFloatStateOf(initialSession.compMakeupDb) }

    // Echo 1 (Delay A — 9 Modes)
    var delayAEnabled by remember { mutableStateOf(initialSession.delayAEnabled) }
    var delayAMode by remember { mutableIntStateOf(initialSession.delayAMode.coerceIn(0, 8)) }
    var delayATimeMs by remember { mutableFloatStateOf(initialSession.delayATimeMs) }
    var delayAFeedback by remember { mutableFloatStateOf(initialSession.delayAFeedback) }
    var delayAMix by remember { mutableFloatStateOf(initialSession.delayAMix) }
    var delayATone by remember { mutableFloatStateOf(initialSession.delayATone) }
    var delayAPan by remember { mutableFloatStateOf(initialSession.delayAPan) }

    // Echo 2 (Delay B — Dual Echo 2nd Row, Independent 9 Modes)
    var delayBEnabled by remember { mutableStateOf(initialSession.delayBEnabled) }
    var delayBMode by remember { mutableIntStateOf(initialSession.delayBMode.coerceIn(0, 8)) }
    var delayBTimeMs by remember { mutableFloatStateOf(initialSession.delayBTimeMs) }
    var delayBFeedback by remember { mutableFloatStateOf(initialSession.delayBFeedback) }
    var delayBMix by remember { mutableFloatStateOf(initialSession.delayBMix) }
    var delayBTone by remember { mutableFloatStateOf(initialSession.delayBTone) }
    var delayBPan by remember { mutableFloatStateOf(initialSession.delayBPan) }

    // Global Delay, Ping-Pong Circular Orbit & Hold Loop
    var delayBypass by remember { mutableStateOf(initialSession.delayBypass) }
    var pingPong by remember { mutableStateOf(initialSession.pingPong) }
    var holdLoop by remember { mutableStateOf(false) }
    var delayMasterMix by remember { mutableFloatStateOf(initialSession.delayMasterMix) }
    var delayLowCutHz by remember { mutableFloatStateOf(20f) }
    var delayHighCutHz by remember { mutableFloatStateOf(19500f) }
    var delayStereoWidth by remember { mutableFloatStateOf(initialSession.delayStereoWidth) }
    var orbitDepth by remember { mutableFloatStateOf(initialSession.orbitDepth) }

    // Stereo Reverb States
    var reverbEnabled by remember { mutableStateOf(initialSession.reverbEnabled) }
    var reverbMode by remember { mutableIntStateOf(initialSession.reverbMode) }
    var reverbRoomSize by remember { mutableFloatStateOf(initialSession.reverbRoomSize) }
    var reverbDamping by remember { mutableFloatStateOf(initialSession.reverbDamping) }
    var reverbPreDelayMs by remember { mutableFloatStateOf(initialSession.reverbPreDelayMs) }
    var reverbLowCutHz by remember { mutableFloatStateOf(initialSession.reverbLowCutHz) }
    var reverbWidth by remember { mutableFloatStateOf(initialSession.reverbWidth) }
    var reverbMix by remember { mutableFloatStateOf(initialSession.reverbMix) }

    // Presets & Import/Export States
    var allPresets by remember { mutableStateOf(PresetRepository.getAllPresets(context)) }
    var activePresetId by remember { mutableStateOf(initialSession.id) }
    var newPresetName by remember { mutableStateOf("") }
    var importPresetCode by remember { mutableStateOf("") }

    // Recordings List & Audio File Player
    var recordedFiles by remember { mutableStateOf(listRecordedWavFiles(context)) }
    var playingRecordingPath by remember { mutableStateOf<String?>(null) }
    var renameTargetFile by remember { mutableStateOf<File?>(null) }
    var renameText by remember { mutableStateOf("") }

    var selectedFileUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf("—") }
    var isFilePlaying by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            } catch (_: Exception) {
            }
            mediaPlayer = null
            isFilePlaying = false
            playingRecordingPath = null
            selectedFileUri = uri
            selectedFileName = uri.lastPathSegment?.substringAfterLast("/") ?: "Selected Audio"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            } catch (_: Exception) {
            }
            mediaPlayer = null
        }
    }

    // Tabs & Compact Mic Control Sheet
    var activeDockTab by remember { mutableIntStateOf(0) }
    var showMicControlSheet by remember { mutableStateOf(false) }
    var showBrandDialog by remember { mutableStateOf(false) }

    // Footswitch Hardware Handler
    val footswitchHandler = remember { FootswitchHandler(context) }
    var learningAction by remember { mutableStateOf<FootswitchAction?>(null) }
    var lastDetectedKey by remember { mutableStateOf("None") }
    var footswitchVersion by remember { mutableIntStateOf(0) }

    fun currentSessionSnapshot(name: String = "Last Session", id: String = activePresetId): DdmPreset = DdmPreset(
        id = id,
        name = name,
        isFactory = false,
        inputGain = inputGain,
        outputGain = outputGain,
        softVoiceBoost = softVoiceBoost,
        noiseGateEnabled = noiseGateEnabled,
        noiseGateThreshDb = noiseGateThreshDb,
        deEsserAmount = deEsserAmount,
        antiFeedbackEnabled = antiFeedbackEnabled,
        vocalShine = vocalShine,
        eqEnabled = eqEnabled,
        eqLowGainDb = eqLowGainDb,
        eqMidFreqHz = eqMidFreqHz,
        eqMidGainDb = eqMidGainDb,
        eqHighGainDb = eqHighGainDb,
        compEnabled = compEnabled,
        compThresholdDb = compThresholdDb,
        compRatio = compRatio,
        compAttackMs = compAttackMs,
        compReleaseMs = compReleaseMs,
        compMakeupDb = compMakeupDb,
        delayAEnabled = delayAEnabled,
        delayAMode = delayAMode,
        delayATimeMs = delayATimeMs,
        delayAFeedback = delayAFeedback,
        delayAMix = delayAMix,
        delayATone = delayATone,
        delayAPan = delayAPan,
        delayBEnabled = delayBEnabled,
        delayBMode = delayBMode,
        delayBTimeMs = delayBTimeMs,
        delayBFeedback = delayBFeedback,
        delayBMix = delayBMix,
        delayBTone = delayBTone,
        delayBPan = delayBPan,
        delayBypass = delayBypass,
        pingPong = pingPong,
        delayMasterMix = delayMasterMix,
        delayLowCutHz = 20f,
        delayHighCutHz = 19500f,
        delayStereoWidth = delayStereoWidth,
        orbitDepth = orbitDepth,
        tempoDivision = tempoDivision,
        reverbEnabled = reverbEnabled,
        reverbMode = reverbMode,
        reverbRoomSize = reverbRoomSize,
        reverbDamping = reverbDamping,
        reverbPreDelayMs = reverbPreDelayMs,
        reverbLowCutHz = reverbLowCutHz,
        reverbWidth = reverbWidth,
        reverbMix = reverbMix
    )

    // Auto-Save Last Session (debounced so dragging knobs stays silky smooth)
    LaunchedEffect(
        inputGain, outputGain, softVoiceBoost, noiseGateEnabled, noiseGateThreshDb,
        deEsserAmount, antiFeedbackEnabled, vocalShine,
        eqEnabled, eqLowGainDb, eqMidFreqHz, eqMidGainDb, eqHighGainDb,
        compEnabled, compThresholdDb, compRatio, compMakeupDb,
        delayAMode, delayATimeMs, delayAFeedback, delayAMix, delayATone,
        delayBEnabled, delayBMode, delayBTimeMs, delayBFeedback, delayBMix,
        pingPong, delayMasterMix, delayStereoWidth, orbitDepth, tempoDivision,
        reverbEnabled, reverbMode, reverbRoomSize, reverbPreDelayMs, reverbMix
    ) {
        delay(500)
        PresetRepository.saveLastSession(context, currentSessionSnapshot())
    }

    fun syncAllParametersToNative() {
        NativeAudioBridge.setInputGain(inputGain)
        NativeAudioBridge.setOutputGain(outputGain)
        NativeAudioBridge.setBypass(globalBypass)

        NativeAudioBridge.setSoftVoiceBoost(softVoiceBoost)
        NativeAudioBridge.setNoiseGateEnabled(noiseGateEnabled)
        NativeAudioBridge.setNoiseGateThreshold(noiseGateThreshDb)
        NativeAudioBridge.setDeEsserAmount(deEsserAmount)
        NativeAudioBridge.setAntiFeedbackEnabled(antiFeedbackEnabled)
        NativeAudioBridge.setVocalShine(vocalShine)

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
        NativeAudioBridge.setDelayAMix(delayAMix)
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
            Toast.makeText(
                context,
                "Saved: Music/DigitalDelayMax/${finishedFile.name}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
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
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        hasMicPermission = grantedNow

        if (!grantedNow) {
            micStatusNote = "Allow Mic Permission..."
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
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
        if (isRecording) {
            stopWavRecordingInternal()
        }
        NativeAudioBridge.stopEngine()
        isRunning = false
        micStatusNote = null
    }

    fun toggleLiveMic() {
        if (!isRunning) {
            startOrRestartAudioEngine()
        } else {
            stopLiveMicCompletely()
        }
    }

    fun toggleStudioRecording() {
        if (isRecording) {
            stopWavRecordingInternal()
        } else {
            if (!isRunning) {
                pendingStartRecordingAfterMic = true
                startOrRestartAudioEngine()
            } else {
                startWavRecordingInternal()
            }
        }
    }

    // Cable Unplug Auto-Safety Mute BroadcastReceiver
    val latestSafetyMute by rememberUpdatedState(cableSafetyMuteEnabled)
    val latestIsRunning by rememberUpdatedState(isRunning)
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY &&
                    latestSafetyMute && latestIsRunning
                ) {
                    stopLiveMicCompletely()
                    micStatusNote = "Cable Unplugged — Safety Mute ON"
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
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(pendingAutoStart) {
        if (pendingAutoStart) {
            pendingAutoStart = false
            startOrRestartAudioEngine()
        }
    }

    fun applyPreset(preset: DdmPreset) {
        activePresetId = preset.id
        holdLoop = false

        inputGain = preset.inputGain
        outputGain = preset.outputGain
        softVoiceBoost = preset.softVoiceBoost
        noiseGateEnabled = preset.noiseGateEnabled
        noiseGateThreshDb = preset.noiseGateThreshDb
        deEsserAmount = preset.deEsserAmount
        antiFeedbackEnabled = preset.antiFeedbackEnabled
        vocalShine = preset.vocalShine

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
        baseTapMsA = preset.delayATimeMs
        delayAFeedback = preset.delayAFeedback
        delayAMix = preset.delayAMix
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
        tempoDivision = preset.tempoDivision.coerceIn(0, 2)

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

    fun applyTempoDivision(divIdx: Int) {
        tempoDivision = divIdx.coerceIn(0, 2)
        val mult = TempoDivision.fromIndex(tempoDivision).multiplier
        val newMs = (baseTapMsA * mult).coerceIn(20f, 3200f)
        delayATimeMs = newMs
        NativeAudioBridge.setDelayATimeMs(newMs)
    }

    fun triggerTapTempoA() {
        if (controlsLocked) return
        tapBlinkTrigger++
        val tappedQuarterMs = tapManagerA.registerTap()
        tapStateA = tapManagerA.state
        if (tappedQuarterMs != null) {
            baseTapMsA = tappedQuarterMs
            val mult = TempoDivision.fromIndex(tempoDivision).multiplier
            val effectiveMs = (tappedQuarterMs * mult).coerceIn(20f, 3200f)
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

    fun killAllEcho() {
        holdLoop = false
        NativeAudioBridge.setHoldLoop(false)
        NativeAudioBridge.clearDelayBuffers()
        NativeAudioBridge.clearReverbBuffers()
        Toast.makeText(context, s.killEcho, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(tapBlinkTrigger) {
        if (tapBlinkTrigger > 0) {
            isTapFlashing = true
            delay(130)
            isTapFlashing = false
        }
    }

    // Hardware Bluetooth/USB Footswitch Key Dispatcher
    LaunchedEffect(allPresets, activePresetId, globalBypass, controlsLocked, tempoDivision) {
        registerKeyDispatcher { keyCode, event ->
            val action = footswitchHandler.handleKeyDown(keyCode, event) { _, _ ->
                learningAction = null
                footswitchVersion++
            }
            lastDetectedKey = footswitchHandler.lastDetectedKeyName

            if (action != null) {
                when (action) {
                    FootswitchAction.TOGGLE_BYPASS -> {
                        globalBypass = !globalBypass
                        NativeAudioBridge.setBypass(globalBypass)
                    }
                    FootswitchAction.TAP_TEMPO -> triggerTapTempoA()
                    FootswitchAction.NEXT_PRESET -> {
                        if (allPresets.isNotEmpty()) {
                            val currentIndex = allPresets.indexOfFirst { it.id == activePresetId }
                            val nextIndex = if (currentIndex < 0) 0 else (currentIndex + 1) % allPresets.size
                            applyPreset(allPresets[nextIndex])
                        }
                    }
                    FootswitchAction.KILL_TAIL -> killAllEcho()
                }
                true
            } else {
                false
            }
        }
    }

    // Live Meter & Recording Duration Polling
    LaunchedEffect(isRunning, isRecording) {
        while (isRunning) {
            inputPeak = NativeAudioBridge.getInputPeak()
            outputPeak = NativeAudioBridge.getOutputPeak()
            compGrDb = NativeAudioBridge.getCompGainReductionDb()
            isClipping = NativeAudioBridge.isClipping()
            if (isRecording) {
                recordingDurationMs = NativeAudioBridge.getRecordingDurationMs()
            }
            delay(40)
        }
        inputPeak = 0f
        outputPeak = 0f
        compGrDb = 0f
        isClipping = false
    }

    // Colors — Signature Cream & Matte-Black DDM Hardware Pedal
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

    val currentModeA = DdmMode.fromIndex(delayAMode)
    val currentModeB = DdmMode.fromIndex(delayBMode)

    // Smart Sound-Check Status
    val soundCheckText = when {
        !isRunning -> null
        isClipping || inputPeak > 0.85f -> "HIGH"
        inputPeak > 0.10f -> "PERFECT"
        inputPeak > 0.015f -> "LOW"
        else -> null
    }
    val soundCheckColor = when (soundCheckText) {
        "HIGH" -> ledRed
        "PERFECT" -> ledGreen
        "LOW" -> amberGold
        else -> Color(0xFF9CA3AF)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(outerBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (activeDockTab == 0) {
                // ==================== FULL-SCREEN CREAM & MATTE-BLACK DDM PEDAL ====================
                val pedalScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .shadow(14.dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(pedalCreamTop, pedalCreamBottom)))
                        .border(2.dp, Color(0xFFD5CCB6), RoundedCornerShape(22.dp))
                        .then(if (delayBEnabled) Modifier.verticalScroll(pedalScroll) else Modifier)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(if (delayBEnabled) 8.dp else 10.dp)
                ) {
                    // --- TOP MATTE BLACK KNOB PANEL (ECHO 1 + EXPANDABLE DUAL ECHO 2 ROW) ---
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.verticalGradient(listOf(darkFaceplateTop, darkFaceplateBottom)))
                            .border(1.5.dp, Color(0xFF0A0B0E), RoundedCornerShape(16.dp))
                            .padding(horizontal = 9.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        // Row 1: IN/OUT LED + Smart Sound-Check | CHECK LED | Active 9-Mode Readout
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1.42f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    SegmentedLedRow(label = s.inLabel, level = inputPeak, isClipping = false)
                                    if (soundCheckText != null) {
                                        Text(
                                            text = soundCheckText,
                                            color = soundCheckColor,
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                }
                                SegmentedLedRow(label = s.outLabel, level = outputPeak, isClipping = isClipping)
                            }

                            Column(
                                modifier = Modifier.weight(0.58f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = s.checkLabel,
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                val checkLedLit = (isRunning && !globalBypass) || isTapFlashing
                                GlowingLed(
                                    isOn = checkLedLit,
                                    onColor = if (isTapFlashing) amberGold else ledRed,
                                    size = 18.dp
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1.22f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text(
                                    text = s.modeHeader,
                                    color = Color(0xFF9CA3AF),
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = currentModeA.code,
                                    color = cyanText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = modeDisplayName(currentModeA, appLang),
                                    color = Color(0xFFD1D5DB),
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Row 2: ECHO 1 — 4 Blue Hardware Rotary Knobs (1-100 on Level & Feedback + 9-Mode Dial)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PedalBlueKnob(
                                modifier = Modifier.weight(0.86f),
                                title = s.echoLevel,
                                value = delayMasterMix,
                                valueLabel = "${toScale100(delayMasterMix)}",
                                knobSize = 56.dp,
                                locked = controlsLocked,
                                onValueChange = { v ->
                                    delayMasterMix = v
                                    delayAMix = (0.55f + v * 0.45f).coerceIn(0f, 1f)
                                    NativeAudioBridge.setDelayMasterMix(v)
                                    NativeAudioBridge.setDelayAMix(delayAMix)
                                }
                            )

                            PedalBlueKnob(
                                modifier = Modifier.weight(0.86f),
                                title = s.feedback,
                                value = (delayAFeedback / 0.95f).coerceIn(0f, 1f),
                                valueLabel = "${toScale100((delayAFeedback / 0.95f).coerceIn(0f, 1f))}",
                                knobSize = 56.dp,
                                locked = controlsLocked,
                                onValueChange = { v ->
                                    delayAFeedback = (v * 0.95f).coerceIn(0f, 0.95f)
                                    NativeAudioBridge.setDelayAFeedback(delayAFeedback)
                                }
                            )

                            val timeNormA = modeDelayMsToNormalized(delayATimeMs, currentModeA)
                            PedalBlueKnob(
                                modifier = Modifier.weight(0.86f),
                                title = s.time,
                                value = timeNormA,
                                valueLabel = "${delayATimeMs.roundToInt()}ms",
                                knobSize = 56.dp,
                                locked = controlsLocked,
                                onValueChange = { v ->
                                    val newMs = normalizedToModeDelayMs(v, currentModeA)
                                    delayATimeMs = newMs
                                    baseTapMsA = newMs
                                    tapStateA = tapManagerA.setManualDelayMs(newMs.coerceIn(20f, 3200f))
                                    NativeAudioBridge.setDelayATimeMs(newMs)
                                }
                            )

                            NineModeDialKnob(
                                modifier = Modifier.weight(1.42f),
                                currentModeIndex = delayAMode,
                                dialHeight = 104.dp,
                                locked = controlsLocked,
                                onModeChanged = { newIdx ->
                                    delayAMode = newIdx
                                    val modeObj = DdmMode.fromIndex(newIdx)
                                    if (delayATimeMs > modeObj.maxTimeMs) {
                                        delayATimeMs = modeObj.maxTimeMs
                                        NativeAudioBridge.setDelayATimeMs(delayATimeMs)
                                    }
                                    NativeAudioBridge.setDelayAMode(newIdx)
                                }
                            )
                        }

                        // ==================== DUAL ECHO 2ND ROW (4 KNOBS + CHHOTA TAP TEMPO) ====================
                        if (delayBEnabled) {
                            SimpleDivider()

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${s.echo2Header} • ${currentModeB.code}",
                                    color = amberGold,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )

                                // Chhota Tap Tempo button right on Echo 2 row
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Brush.horizontalGradient(listOf(brightBlue, royalBlue)))
                                        .border(1.dp, cyanText, RoundedCornerShape(10.dp))
                                        .clickable { triggerTapTempoB() }
                                        .padding(horizontal = 10.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "TAP 2 • ${tapStateB.bpm} BPM",
                                        color = Color.White,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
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
                                    value = delayBMix,
                                    valueLabel = "${toScale100(delayBMix)}",
                                    knobSize = 50.dp,
                                    locked = controlsLocked,
                                    onValueChange = { v ->
                                        delayBMix = v
                                        NativeAudioBridge.setDelayBMix(v)
                                    }
                                )

                                PedalBlueKnob(
                                    modifier = Modifier.weight(0.86f),
                                    title = "${s.feedback} 2",
                                    value = (delayBFeedback / 0.95f).coerceIn(0f, 1f),
                                    valueLabel = "${toScale100((delayBFeedback / 0.95f).coerceIn(0f, 1f))}",
                                    knobSize = 50.dp,
                                    locked = controlsLocked,
                                    onValueChange = { v ->
                                        delayBFeedback = (v * 0.95f).coerceIn(0f, 0.95f)
                                        NativeAudioBridge.setDelayBFeedback(delayBFeedback)
                                    }
                                )

                                val timeNormB = modeDelayMsToNormalized(delayBTimeMs, currentModeB)
                                PedalBlueKnob(
                                    modifier = Modifier.weight(0.86f),
                                    title = "${s.time} 2",
                                    value = timeNormB,
                                    valueLabel = "${delayBTimeMs.roundToInt()}ms",
                                    knobSize = 50.dp,
                                    locked = controlsLocked,
                                    onValueChange = { v ->
                                        val newMs = normalizedToModeDelayMs(v, currentModeB)
                                        delayBTimeMs = newMs
                                        tapStateB = tapManagerB.setManualDelayMs(newMs.coerceIn(20f, 3200f))
                                        NativeAudioBridge.setDelayBTimeMs(newMs)
                                    }
                                )

                                NineModeDialKnob(
                                    modifier = Modifier.weight(1.42f),
                                    currentModeIndex = delayBMode,
                                    dialHeight = 96.dp,
                                    locked = controlsLocked,
                                    onModeChanged = { newIdx ->
                                        delayBMode = newIdx
                                        val modeObj = DdmMode.fromIndex(newIdx)
                                        if (delayBTimeMs > modeObj.maxTimeMs) {
                                            delayBTimeMs = modeObj.maxTimeMs
                                            NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
                                        }
                                        NativeAudioBridge.setDelayBMode(newIdx)
                                    }
                                )
                            }
                        }

                        // Compact Status Line inside Dark Faceplate (Clean — no language button here)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = micStatusNote
                                    ?: when {
                                        isRecording -> "● REC ${formatDurationMs(recordingDurationMs)} • 48kHz Stereo WAV"
                                        isRunning -> "LIVE • $sampleRate Hz • ${if (pingPong) "ORBIT" else "MONO"}"
                                        else -> "Tap '${s.dockMic}' below to start Mic"
                                    },
                                color = when {
                                    micStatusNote != null -> Color(0xFFF87171)
                                    isRecording -> ledRed
                                    isRunning -> ledGreen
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
                                    .background(if (keepScreenOn) Color(0xFF92400E) else Color(0xFF262A32))
                                    .border(
                                        1.dp,
                                        if (keepScreenOn) amberGold else Color(0xFF3E4451),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { keepScreenOn = !keepScreenOn }
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (keepScreenOn) "☀ ON" else "☀ OFF",
                                    color = if (keepScreenOn) Color.White else Color(0xFFD1D5DB),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // --- MIDDLE CREAM CONTROLS (STUDIO RECORD, PING-PONG ORBIT, BYPASS/KILL, HOLD LOOP) ---
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(if (delayBEnabled) 8.dp else 11.dp)
                    ) {
                        // Row 1: RECORD (48kHz Stereo WAV) | [● REC] | [L ↔ R] | PING-PONG (Swirl Orbit)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = s.recordTitle,
                                    color = if (isRecording) Color(0xFFB91C1C) else royalBlue,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (isRecording) formatDurationMs(recordingDurationMs) else s.recordReady,
                                    color = if (isRecording) Color(0xFFB91C1C) else royalBlue,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            // Real 48kHz Stereo WAV Recording Button
                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(40.dp),
                                isActive = isRecording,
                                activeGradient = listOf(Color(0xFFDC2626), Color(0xFF991B1B)),
                                onClick = { toggleStudioRecording() }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    GlowingLed(
                                        isOn = true,
                                        onColor = if (isRecording) Color(0xFFFCA5A5) else ledRed,
                                        size = 11.dp
                                    )
                                    Text(
                                        text = if (isRecording) "STOP" else "REC",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            // Ping-Pong Circular Stereo Orbit Button
                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(40.dp),
                                isActive = pingPong,
                                activeGradient = listOf(Color(0xFF2563EB), Color(0xFF1E40AF)),
                                onClick = {
                                    pingPong = !pingPong
                                    NativeAudioBridge.setPingPong(pingPong)
                                }
                            ) {
                                Text(
                                    text = "L ↔ R",
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text(
                                    text = s.pingPongTitle,
                                    color = royalBlue,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (pingPong) s.onState else s.offState,
                                    color = if (pingPong) Color(0xFF15803D) else royalBlue,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Row 2: BYPASS (Short Tap = Smooth Tails Bypass, Long Press = Kill Echo!) | HOLD LOOP
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = s.bypassTitle,
                                    color = royalBlue,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (globalBypass) s.bypassOn else s.bypassOff,
                                    color = if (globalBypass) Color(0xFFB91C1C) else Color(0xFF15803D),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            // Bypass Button with Long-Press Kill Echo Shortcut
                            val latestBypass by rememberUpdatedState(globalBypass)
                            Box(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(40.dp)
                                    .shadow(if (!globalBypass) 6.dp else 3.dp, RoundedCornerShape(10.dp))
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        Brush.verticalGradient(
                                            if (globalBypass) {
                                                listOf(Color(0xFFDC2626), Color(0xFF991B1B))
                                            } else {
                                                listOf(Color(0xFF3378F6), Color(0xFF1E40AF))
                                            }
                                        )
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (globalBypass) Color(0xFFFCA5A5) else Color(0xFF93C5FD),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onTap = {
                                                val nextBypass = !latestBypass
                                                globalBypass = nextBypass
                                                NativeAudioBridge.setBypass(nextBypass)
                                            },
                                            onLongPress = {
                                                killAllEcho()
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = s.bypassTitle,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(40.dp),
                                isActive = holdLoop,
                                activeGradient = listOf(Color(0xFF16A34A), Color(0xFF15803D)),
                                onClick = {
                                    holdLoop = !holdLoop
                                    NativeAudioBridge.setHoldLoop(holdLoop)
                                }
                            ) {
                                Text(
                                    text = s.loopBtn,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text(
                                    text = s.holdTitle,
                                    color = royalBlue,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (holdLoop) s.holdOn else s.holdOff,
                                    color = if (holdLoop) Color(0xFF15803D) else royalBlue,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // SINGLE / DUAL ECHO Pill Toggle (Opens 2nd 4-Knob Row + Chhota Tap Tempo)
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
                                        if (!delayBEnabled) {
                                            Brush.horizontalGradient(listOf(brightBlue, royalBlue))
                                        } else {
                                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                        }
                                    )
                                    .clickable {
                                        delayBEnabled = false
                                        NativeAudioBridge.setDelayBEnabled(false)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = s.singleBtn,
                                    color = if (!delayBEnabled) Color.White else royalBlue,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (delayBEnabled) {
                                            Brush.horizontalGradient(listOf(brightBlue, royalBlue))
                                        } else {
                                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                        }
                                    )
                                    .clickable {
                                        delayBEnabled = true
                                        NativeAudioBridge.setDelayBEnabled(true)
                                        NativeAudioBridge.setDelayBMode(delayBMode)
                                        NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
                                        NativeAudioBridge.setDelayBFeedback(delayBFeedback)
                                        NativeAudioBridge.setDelayBMix(delayBMix)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = s.dualBtn,
                                    color = if (delayBEnabled) Color.White else royalBlue,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    // --- BRANDING: Digital Delay | @madni | [🔒] | MAX ---
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Digital Delay",
                            color = royalBlue,
                            fontSize = if (delayBEnabled) 27.sp else 32.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.5.sp
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 1.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "@madni",
                                color = royalBlue,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { showBrandDialog = true }
                            )

                            Box(
                                modifier = Modifier
                                    .width(54.dp)
                                    .height(26.dp)
                                    .shadow(4.dp, RoundedCornerShape(13.dp))
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(
                                        if (controlsLocked) {
                                            Brush.verticalGradient(listOf(amberGold, Color(0xFFD97706)))
                                        } else {
                                            Brush.verticalGradient(listOf(brightBlue, royalBlue))
                                        }
                                    )
                                    .clickable {
                                        controlsLocked = !controlsLocked
                                        tapStateA = tapManagerA.toggleLock()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                LockCanvasIcon(
                                    isLocked = controlsLocked,
                                    color = if (controlsLocked) Color.Black else Color.White,
                                    size = 14.dp
                                )
                            }

                            Text(
                                text = "MAX",
                                color = royalBlue,
                                fontSize = if (delayBEnabled) 21.sp else 24.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 1.5.sp
                            )
                        }
                    }

                    // --- BOTTOM LARGE BLACK STOMP PAD = TAP TEMPO + RHYTHM DIVISION (1/4 • Dotted • 1/8) ---
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (delayBEnabled) Modifier.height(144.dp) else Modifier.weight(1f)
                            )
                            .shadow(8.dp, RoundedCornerShape(14.dp))
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.verticalGradient(
                                    if (isTapFlashing) {
                                        listOf(Color(0xFF333942), Color(0xFF1F2329))
                                    } else {
                                        listOf(Color(0xFF282B30), Color(0xFF15171A))
                                    }
                                )
                            )
                            .border(
                                width = 2.dp,
                                color = if (isTapFlashing) cyanText else Color(0xFF101215),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { triggerTapTempoA() },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "DDM",
                                color = Color(0xFF3A3F47),
                                fontSize = if (delayBEnabled) 36.sp else 46.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 3.sp
                            )
                            Text(
                                text = "DIGITAL DELAY MAX",
                                color = Color(0xFF454B54),
                                fontSize = if (delayBEnabled) 15.sp else 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.2.sp
                            )

                            // Tap Tempo BPM Pill
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFF101215))
                                    .border(1.dp, Color(0xFF2E333B), RoundedCornerShape(18.dp))
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                GlowingLed(
                                    isOn = isTapFlashing || !controlsLocked,
                                    onColor = if (isTapFlashing) amberGold else ledRed,
                                    size = 11.dp
                                )
                                Text(
                                    text = if (controlsLocked) {
                                        "${s.tempoLocked} • ${tapStateA.bpm} BPM"
                                    } else {
                                        "${s.tapTempo} • ${tapStateA.bpm} BPM (${delayATimeMs.roundToInt()}ms)"
                                    },
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            // Tempo Rhythm Switch: 1/4 | Dotted (Pakistani Tarannum) | 1/8
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TempoDivision.entries.forEach { div ->
                                    val selected = tempoDivision == div.index
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) brightBlue else Color(0xFF181B20))
                                            .border(
                                                1.dp,
                                                if (selected) cyanText else Color(0xFF343A44),
                                                RoundedCornerShape(10.dp)
                                            )
                                            .clickable { applyTempoDivision(div.index) }
                                            .padding(horizontal = 10.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = div.label,
                                            color = if (selected) Color.White else Color(0xFF9CA3AF),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // ==================== OTHER 4 CLEAN ORGANIZED TABS ====================
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (activeDockTab == 1) {
                        // ==================== TAB 2: STUDIO WAV RECORDINGS & AUDIO FILE ECHO ====================
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = s.recordingsTitle,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                OutlinedButton(
                                    onClick = { recordedFiles = listRecordedWavFiles(context) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(s.refresh, color = cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            if (recordedFiles.isEmpty()) {
                                Text(
                                    text = s.noRecordings,
                                    color = Color(0xFF9CA3AF),
                                    fontSize = 12.sp
                                )
                            } else {
                                recordedFiles.forEach { wavFile ->
                                    val isThisPlaying = playingRecordingPath == wavFile.absolutePath && isFilePlaying
                                    val kbSize = (wavFile.length() / 1024L).coerceAtLeast(1L)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF262B34))
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = wavFile.name,
                                            color = Color.White,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "$kbSize KB • 48kHz Stereo WAV",
                                            color = Color(0xFF9CA3AF),
                                            fontSize = 10.5.sp
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Button(
                                                onClick = {
                                                    if (isThisPlaying) {
                                                        try {
                                                            mediaPlayer?.pause()
                                                        } catch (_: Exception) {
                                                        }
                                                        isFilePlaying = false
                                                    } else {
                                                        try {
                                                            mediaPlayer?.stop()
                                                            mediaPlayer?.release()
                                                            mediaPlayer = MediaPlayer().apply {
                                                                setDataSource(wavFile.absolutePath)
                                                                prepare()
                                                                setOnCompletionListener {
                                                                    isFilePlaying = false
                                                                    playingRecordingPath = null
                                                                }
                                                                start()
                                                            }
                                                            playingRecordingPath = wavFile.absolutePath
                                                            isFilePlaying = true
                                                        } catch (_: Exception) {
                                                            isFilePlaying = false
                                                        }
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (isThisPlaying) amberGold else ledGreen
                                                )
                                            ) {
                                                Text(
                                                    text = if (isThisPlaying) s.pause else s.play,
                                                    color = Color.Black,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    renameTargetFile = wavFile
                                                    renameText = wavFile.name.removeSuffix(".wav")
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(s.rename, color = Color.White, fontSize = 11.sp)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    val uri = findMediaStoreAudioUri(context, wavFile.name)
                                                        ?: exportWavToPublicMusicFolder(context, wavFile)
                                                    if (uri != null) {
                                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "audio/wav"
                                                            putExtra(Intent.EXTRA_STREAM, uri)
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(Intent.createChooser(shareIntent, s.share))
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            "File saved at: ${wavFile.absolutePath}",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(s.share, color = cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    if (playingRecordingPath == wavFile.absolutePath) {
                                                        try {
                                                            mediaPlayer?.stop()
                                                            mediaPlayer?.release()
                                                        } catch (_: Exception) {
                                                        }
                                                        mediaPlayer = null
                                                        isFilePlaying = false
                                                        playingRecordingPath = null
                                                    }
                                                    wavFile.delete()
                                                    recordedFiles = listRecordedWavFiles(context)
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

                            // Phone Audio File Player
                            Text(
                                text = s.phoneAudioTitle,
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = selectedFileName,
                                color = amberGold,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { filePickerLauncher.launch(arrayOf("audio/*")) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = brightBlue)
                                ) {
                                    Text(s.pickFile, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }

                                Button(
                                    onClick = {
                                        val uri = selectedFileUri ?: return@Button
                                        val isPlayingPicked = isFilePlaying && playingRecordingPath == null
                                        if (isPlayingPicked) {
                                            try {
                                                mediaPlayer?.pause()
                                            } catch (_: Exception) {
                                            }
                                            isFilePlaying = false
                                        } else {
                                            try {
                                                mediaPlayer?.stop()
                                                mediaPlayer?.release()
                                                mediaPlayer = MediaPlayer().apply {
                                                    setDataSource(context, uri)
                                                    prepare()
                                                    setOnCompletionListener { isFilePlaying = false }
                                                    start()
                                                }
                                                playingRecordingPath = null
                                                isFilePlaying = true
                                            } catch (_: Exception) {
                                                isFilePlaying = false
                                            }
                                        }
                                    },
                                    enabled = selectedFileUri != null,
                                    modifier = Modifier.weight(0.9f),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isFilePlaying && playingRecordingPath == null) amberGold else ledGreen
                                    )
                                ) {
                                    Text(
                                        text = if (isFilePlaying && playingRecordingPath == null) s.pause else s.play,
                                        color = Color.Black,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        try {
                                            mediaPlayer?.stop()
                                            mediaPlayer?.release()
                                        } catch (_: Exception) {
                                        }
                                        mediaPlayer = null
                                        isFilePlaying = false
                                        playingRecordingPath = null
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(s.stop, color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            SimpleDivider()

                            ParameterSlider(
                                label = "Echo Tone / Clarity: ${toScale100(delayATone)}",
                                value = delayATone,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    delayATone = it
                                    NativeAudioBridge.setDelayATone(it)
                                }
                            )
                            ParameterSlider(
                                label = "Stereo Width (3D Spread): ${(delayStereoWidth * 100).roundToInt()}%",
                                value = delayStereoWidth,
                                range = 0f..1.5f,
                                accentColor = brightBlue,
                                onValueChange = {
                                    delayStereoWidth = it
                                    NativeAudioBridge.setDelayStereoWidth(it)
                                }
                            )
                        }
                    } else if (activeDockTab == 2) {
                        // ==================== TAB 3: PRESETS + WHATSAPP BACKUP & SHARE ====================
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = s.savePresetTitle,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = newPresetName,
                                    onValueChange = { newPresetName = it },
                                    singleLine = true,
                                    placeholder = {
                                        Text(s.presetNameHint, color = Color(0xFF9CA3AF), fontSize = 12.sp)
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = cyanText,
                                        unfocusedBorderColor = Color(0xFF4B5563)
                                    ),
                                    modifier = Modifier.weight(1f)
                                )

                                Button(
                                    onClick = {
                                        val trimmed = newPresetName.trim()
                                        if (trimmed.isNotEmpty()) {
                                            val custom = currentSessionSnapshot(
                                                name = trimmed,
                                                id = "custom_${System.currentTimeMillis()}"
                                            )
                                            PresetRepository.saveCustomPreset(context, custom)
                                            allPresets = PresetRepository.getAllPresets(context)
                                            activePresetId = custom.id
                                            newPresetName = ""
                                        }
                                    },
                                    modifier = Modifier.height(52.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ledGreen)
                                ) {
                                    Text(s.save, color = Color.Black, fontWeight = FontWeight.ExtraBold)
                                }
                            }

                            // Preset List with Share Backup button on each preset
                            allPresets.forEach { preset ->
                                val isSelected = preset.id == activePresetId
                                val modeTag = DdmMode.fromIndex(preset.delayAMode).code
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) brightBlue else Color(0xFF262B34))
                                        .clickable {
                                            applyPreset(preset)
                                            activeDockTab = 0
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = preset.name,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "$modeTag • ${preset.delayATimeMs.roundToInt()}ms • FB ${toScale100((preset.delayAFeedback / 0.95f).coerceIn(0f, 1f))}" +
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
                                                    putExtra(
                                                        Intent.EXTRA_TEXT,
                                                        "DDM Naat Preset (${preset.name}):\n$code"
                                                    )
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, s.share))
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(s.share, color = cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        if (!preset.isFactory) {
                                            TextButton(
                                                onClick = {
                                                    PresetRepository.deleteCustomPreset(context, preset.id)
                                                    allPresets = PresetRepository.getAllPresets(context)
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

                            // Import Preset Backup Code
                            Text(
                                text = s.importTitle,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = importPresetCode,
                                    onValueChange = { importPresetCode = it },
                                    singleLine = true,
                                    placeholder = {
                                        Text(s.importHint, color = Color(0xFF9CA3AF), fontSize = 11.sp)
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = amberGold,
                                        unfocusedBorderColor = Color(0xFF4B5563)
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        val imported = PresetRepository.importPresetFromShareCode(importPresetCode)
                                        if (imported != null) {
                                            PresetRepository.saveCustomPreset(context, imported)
                                            allPresets = PresetRepository.getAllPresets(context)
                                            applyPreset(imported)
                                            importPresetCode = ""
                                            Toast.makeText(context, "Preset Imported: ${imported.name}", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "Invalid Preset Code", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.height(52.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = amberGold)
                                ) {
                                    Text(s.importBtn, color = Color.Black, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    } else if (activeDockTab == 3) {
                        // ==================== TAB 4: EQ + VOCAL SHINE + COMP + GATE + DE-ESSER + REVERB ====================
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("3-Band Vocal EQ & Shine", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = eqEnabled,
                                    onCheckedChange = {
                                        eqEnabled = it
                                        NativeAudioBridge.setEqEnabled(it)
                                    }
                                )
                            }

                            ParameterSlider(
                                label = "Vocal Shine (Khanak): ${(vocalShine * 100).roundToInt()}%",
                                value = vocalShine,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    vocalShine = it
                                    NativeAudioBridge.setVocalShine(it)
                                }
                            )
                            ParameterSlider(
                                label = "Low / Bass (180 Hz): ${String.format(Locale.US, "%.1f", eqLowGainDb)} dB",
                                value = eqLowGainDb,
                                range = -12f..12f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqLowGainDb = it
                                    NativeAudioBridge.setEqLowGain(it)
                                }
                            )
                            ParameterSlider(
                                label = "Mid Frequency: ${eqMidFreqHz.roundToInt()} Hz",
                                value = eqMidFreqHz,
                                range = 600f..5000f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqMidFreqHz = it
                                    NativeAudioBridge.setEqMidFreq(it)
                                }
                            )
                            ParameterSlider(
                                label = "Mid Clarity: ${String.format(Locale.US, "%.1f", eqMidGainDb)} dB",
                                value = eqMidGainDb,
                                range = -12f..12f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqMidGainDb = it
                                    NativeAudioBridge.setEqMidGain(it)
                                }
                            )
                            ParameterSlider(
                                label = "High / Air (7.5 kHz): ${String.format(Locale.US, "%.1f", eqHighGainDb)} dB",
                                value = eqHighGainDb,
                                range = -12f..12f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqHighGainDb = it
                                    NativeAudioBridge.setEqHighGain(it)
                                }
                            )

                            SimpleDivider()

                            // Noise Gate & Soft De-Esser
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Smart Noise Gate & De-Esser", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = noiseGateEnabled,
                                    onCheckedChange = {
                                        noiseGateEnabled = it
                                        NativeAudioBridge.setNoiseGateEnabled(it)
                                    }
                                )
                            }
                            if (noiseGateEnabled) {
                                ParameterSlider(
                                    label = "Noise Gate Threshold: ${noiseGateThreshDb.roundToInt()} dB",
                                    value = noiseGateThreshDb,
                                    range = -60f..-20f,
                                    accentColor = brightBlue,
                                    onValueChange = {
                                        noiseGateThreshDb = it
                                        NativeAudioBridge.setNoiseGateThreshold(it)
                                    }
                                )
                            }
                            ParameterSlider(
                                label = "Soft De-Esser (S / Sh Control): ${(deEsserAmount * 100).roundToInt()}%",
                                value = deEsserAmount,
                                range = 0f..1f,
                                accentColor = brightBlue,
                                onValueChange = {
                                    deEsserAmount = it
                                    NativeAudioBridge.setDeEsserAmount(it)
                                }
                            )

                            SimpleDivider()

                            // Studio Compressor
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Studio Vocal Compressor", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text("GR: -${abs(compGrDb).roundToInt()} dB", color = amberGold, fontSize = 11.sp)
                                }
                                Switch(
                                    checked = compEnabled,
                                    onCheckedChange = {
                                        compEnabled = it
                                        NativeAudioBridge.setCompEnabled(it)
                                    }
                                )
                            }

                            ParameterSlider(
                                label = "Threshold: ${String.format(Locale.US, "%.1f", compThresholdDb)} dB",
                                value = compThresholdDb,
                                range = -40f..0f,
                                accentColor = amberGold,
                                onValueChange = {
                                    compThresholdDb = it
                                    NativeAudioBridge.setCompThreshold(it)
                                }
                            )
                            ParameterSlider(
                                label = "Ratio: ${String.format(Locale.US, "%.1f", compRatio)} : 1",
                                value = compRatio,
                                range = 1f..10f,
                                accentColor = amberGold,
                                onValueChange = {
                                    compRatio = it
                                    NativeAudioBridge.setCompRatio(it)
                                }
                            )
                            ParameterSlider(
                                label = "Makeup Gain: +${String.format(Locale.US, "%.1f", compMakeupDb)} dB",
                                value = compMakeupDb,
                                range = 0f..16f,
                                accentColor = amberGold,
                                onValueChange = {
                                    compMakeupDb = it
                                    NativeAudioBridge.setCompMakeup(it)
                                }
                            )

                            SimpleDivider()

                            // Stereo Reverb (Hall / Plate / Room)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Stereo Reverb (Hall / Plate / Room)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = reverbEnabled,
                                    onCheckedChange = {
                                        reverbEnabled = it
                                        NativeAudioBridge.setReverbEnabled(it)
                                    }
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("HALL", "PLATE", "ROOM").forEachIndexed { idx, label ->
                                    val selected = reverbMode == idx
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (selected) brightBlue else Color(0xFF262B34))
                                            .clickable {
                                                reverbMode = idx
                                                NativeAudioBridge.setReverbMode(idx)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            ParameterSlider(
                                label = "Reverb Mix: ${(reverbMix * 100).roundToInt()}%",
                                value = reverbMix,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    reverbMix = it
                                    NativeAudioBridge.setReverbMix(it)
                                }
                            )
                            ParameterSlider(
                                label = "Hall Decay Size: ${(reverbRoomSize * 100).roundToInt()}%",
                                value = reverbRoomSize,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    reverbRoomSize = it
                                    NativeAudioBridge.setReverbRoomSize(it)
                                }
                            )
                            ParameterSlider(
                                label = "Pre-Delay: ${reverbPreDelayMs.roundToInt()} ms",
                                value = reverbPreDelayMs,
                                range = 0f..100f,
                                accentColor = cyanText,
                                onValueChange = {
                                    reverbPreDelayMs = it
                                    NativeAudioBridge.setReverbPreDelay(it)
                                }
                            )
                        }
                    } else {
                        // ==================== TAB 5: CLEAN SETTINGS (4 LANGUAGES, SCREEN ON, BACKGROUND, SAFETY, DEVICES, FOOTSWITCH) ====================
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 4 Languages Selector (Settings Only — Never on Main Pedal)
                            Text(
                                text = s.languageTitle,
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AppLang.entries.forEach { langOption ->
                                    val selected = appLang == langOption
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) brightBlue else Color(0xFF262B34))
                                            .border(
                                                1.dp,
                                                if (selected) cyanText else Color(0xFF3A414E),
                                                RoundedCornerShape(10.dp)
                                            )
                                            .clickable { appLang = langOption },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = langOption.nativeLabel,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            SimpleDivider()

                            // Keep Screen Always On
                            SettingsToggleRow(
                                title = s.keepScreenTitle,
                                checked = keepScreenOn,
                                accentColor = ledGreen,
                                onCheckedChange = { keepScreenOn = it }
                            )

                            // Background Audio for Reading Naat Lyrics
                            SettingsToggleRow(
                                title = s.backgroundTitle,
                                checked = backgroundAudioEnabled,
                                accentColor = cyanText,
                                onCheckedChange = { backgroundAudioEnabled = it }
                            )

                            // Cable Unplug Auto-Mute Safety
                            SettingsToggleRow(
                                title = s.cableSafetyTitle,
                                checked = cableSafetyMuteEnabled,
                                accentColor = amberGold,
                                onCheckedChange = { cableSafetyMuteEnabled = it }
                            )

                            SimpleDivider()

                            // Audio Devices (USB / Wired)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(s.audioDevicesTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                OutlinedButton(
                                    onClick = {
                                        inputDevices = AudioDeviceHelper.getInputDevices(context)
                                        outputDevices = AudioDeviceHelper.getOutputDevices(context)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(s.refresh, color = Color.White, fontSize = 11.sp)
                                }
                            }

                            Text("Input Mic:", color = Color(0xFF9CA3AF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            inputDevices.forEach { dev ->
                                val selected = selectedInputDeviceId == dev.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) brightBlue else Color(0xFF262B34))
                                        .clickable {
                                            selectedInputDeviceId = dev.id
                                            if (isRunning) startOrRestartAudioEngine()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(dev.label, color = Color.White, fontSize = 12.sp)
                                    Text(dev.badge, color = amberGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Text("Output Headphones / Amp:", color = Color(0xFF9CA3AF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            outputDevices.forEach { dev ->
                                val selected = selectedOutputDeviceId == dev.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) brightBlue else Color(0xFF262B34))
                                        .clickable {
                                            selectedOutputDeviceId = dev.id
                                            if (isRunning) startOrRestartAudioEngine()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(dev.label, color = Color.White, fontSize = 12.sp)
                                    Text(dev.badge, color = amberGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            SimpleDivider()

                            // Bluetooth / USB Footswitch
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(s.footswitchTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text("Last Key: $lastDetectedKey", color = amberGold, fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        footswitchHandler.resetBindings()
                                        learningAction = null
                                        footswitchVersion++
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(s.reset, color = Color.White, fontSize = 11.sp)
                                }
                            }

                            key(footswitchVersion, learningAction) {
                                FootswitchAction.entries.forEach { action ->
                                    val isLearningThis = learningAction == action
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
                                            Text(
                                                text = "Key: ${footswitchHandler.getBoundKeyLabel(action)}",
                                                color = Color(0xFF9CA3AF),
                                                fontSize = 10.sp
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                if (isLearningThis) {
                                                    footswitchHandler.cancelLearning()
                                                    learningAction = null
                                                } else {
                                                    footswitchHandler.startLearning(action)
                                                    learningAction = action
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isLearningThis) amberGold else brightBlue
                                            )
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
                }
            }

            // ==================== CLEAN 5-BUTTON HARDWARE DOCK ====================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val dockItems = listOf(
                    if (isRunning) s.dockMicOn else s.dockMic,
                    s.dockFile,
                    s.dockPreset,
                    s.dockEq,
                    s.dockSettings
                )
                dockItems.forEachIndexed { idx, label ->
                    val selected = activeDockTab == idx
                    val isMicLiveButton = (idx == 0 && isRunning)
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
                                    selected -> cyanText
                                    else -> Color(0xFF3A3F47)
                                },
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                if (idx == 0) {
                                    if (activeDockTab != 0) {
                                        activeDockTab = 0
                                    } else {
                                        showMicControlSheet = !showMicControlSheet
                                    }
                                } else {
                                    showMicControlSheet = false
                                    activeDockTab = idx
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
                                selected -> cyanText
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

        // ==================== COMPACT LIVE MIC & VOLUME POP-UP PANEL ====================
        if (showMicControlSheet) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .clickable { showMicControlSheet = false },
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 64.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(darkCard)
                        .border(1.5.dp, cyanText, RoundedCornerShape(20.dp))
                        .clickable(enabled = false) {}
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = s.micPanelTitle,
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        TextButton(onClick = { showMicControlSheet = false }) {
                            Text(s.close, color = cyanText, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Main Mic ON / OFF Button + Kill Echo
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { toggleLiveMic() },
                            modifier = Modifier
                                .weight(1.4f)
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isRunning) Color(0xFFDC2626) else ledGreen
                            )
                        ) {
                            Text(
                                text = if (isRunning) s.stopMic else s.startMic,
                                color = if (isRunning) Color.White else Color.Black,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        OutlinedButton(
                            onClick = { killAllEcho() },
                            modifier = Modifier
                                .weight(0.7f)
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(s.killEcho, color = Color(0xFFF87171), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    ParameterSlider(
                        label = "${s.inputVol}: ${(inputGain * 100).roundToInt()}%",
                        value = inputGain,
                        range = 0f..3.0f,
                        accentColor = ledGreen,
                        onValueChange = {
                            inputGain = it
                            NativeAudioBridge.setInputGain(it)
                        }
                    )

                    ParameterSlider(
                        label = "${s.outputVol}: ${(outputGain * 100).roundToInt()}%",
                        value = outputGain,
                        range = 0f..1.6f,
                        accentColor = brightBlue,
                        onValueChange = {
                            outputGain = it
                            NativeAudioBridge.setOutputGain(it)
                        }
                    )

                    ParameterSlider(
                        label = "${s.softBoost}: ${(softVoiceBoost * 100).roundToInt()}%",
                        value = softVoiceBoost,
                        range = 0f..1f,
                        accentColor = amberGold,
                        onValueChange = {
                            softVoiceBoost = it
                            NativeAudioBridge.setSoftVoiceBoost(it)
                        }
                    )

                    ParameterSlider(
                        label = "${s.swirlOrbit}: ${(orbitDepth * 100).roundToInt()}%",
                        value = orbitDepth,
                        range = 0f..1f,
                        accentColor = cyanText,
                        onValueChange = {
                            orbitDepth = it
                            NativeAudioBridge.setOrbitDepth(it)
                        }
                    )

                    SettingsToggleRow(
                        title = s.antiSeeti,
                        checked = antiFeedbackEnabled,
                        accentColor = Color(0xFFF87171),
                        onCheckedChange = {
                            antiFeedbackEnabled = it
                            NativeAudioBridge.setAntiFeedbackEnabled(it)
                        }
                    )
                }
            }
        }
    }

    // Rename Recording Dialog
    if (renameTargetFile != null) {
        AlertDialog(
            onDismissRequest = { renameTargetFile = null },
            containerColor = darkCard,
            title = { Text(s.rename, color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = cyanText,
                        unfocusedBorderColor = Color(0xFF4B5563)
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { renameTargetFile = null }) {
                    Text(s.close, color = Color(0xFF9CA3AF))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = renameTargetFile
                        val clean = renameText.trim().replace(Regex("[^a-zA-Z0-9_\\- ]"), "")
                        if (target != null && clean.isNotEmpty()) {
                            val newFile = File(target.parentFile, "$clean.wav")
                            if (target.renameTo(newFile)) {
                                recordedFiles = listRecordedWavFiles(context)
                            }
                        }
                        renameTargetFile = null
                    }
                ) {
                    Text(s.save, color = cyanText, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showBrandDialog) {
        AlertDialog(
            onDismissRequest = { showBrandDialog = false },
            containerColor = darkCard,
            title = { Text("Digital Delay MAX (@madni)", color = cyanText, fontWeight = FontWeight.ExtraBold) },
            text = {
                Text(
                    text = "Engine: Ultra-Low Latency C++ Oboe DSP\n" +
                        "Modes: 9-Mode Pro + Owais Swirl Orbit\n" +
                        "Dual Echo: Independent 9-Mode 3D Layers\n" +
                        "Recording: 48kHz Stereo WAV Studio\n" +
                        "Sample Rate: $sampleRate Hz | Burst: $burstFrames frames",
                    color = Color(0xFFE5E7EB),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { showBrandDialog = false }) {
                    Text("OK", color = cyanText, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

// ==================== HARDWARE PEDAL UI COMPONENTS ====================

@Composable
private fun SimpleDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color(0xFF2D333E))
    )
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
            .border(
                1.dp,
                if (checked) accentColor.copy(alpha = 0.6f) else Color(0xFF3A414E),
                RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SegmentedLedRow(label: String, level: Float, isClipping: Boolean) {
    val activeSegments = (level.coerceIn(0f, 1f) * 10f).roundToInt()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp)
    ) {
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
            Box(
                modifier = Modifier
                    .width(3.8.dp)
                    .height(8.5.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(color)
            )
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
                colors = if (isOn) {
                    listOf(Color.White.copy(alpha = 0.85f), onColor, onColor.copy(alpha = 0.8f))
                } else {
                    listOf(Color(0xFF4B2323), Color(0xFF240F0F))
                },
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
    val currentValue by rememberUpdatedState(value)
    val currentLocked by rememberUpdatedState(locked)
    val currentOnChange by rememberUpdatedState(onValueChange)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            color = Color(0xFFE5E7EB),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Box(
            modifier = Modifier
                .size(knobSize)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        if (!currentLocked) {
                            val delta = -dragAmount / 240f
                            currentOnChange((currentValue + delta).coerceIn(0f, 1f))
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
                drawCircle(
                    color = Color.White.copy(alpha = 0.22f),
                    radius = r * 0.78f,
                    style = Stroke(width = 1.5f)
                )

                val angleDeg = -135f + (value.coerceIn(0f, 1f) * 270f)
                val rad = (angleDeg - 90f) * (PI / 180.0)
                val start = Offset(
                    x = center.x + (r * 0.12f * cos(rad)).toFloat(),
                    y = center.y + (r * 0.12f * sin(rad)).toFloat()
                )
                val end = Offset(
                    x = center.x + (r * 0.72f * cos(rad)).toFloat(),
                    y = center.y + (r * 0.72f * sin(rad)).toFloat()
                )
                drawLine(
                    color = Color(0xFF111317),
                    start = start,
                    end = end,
                    strokeWidth = 5.5f,
                    cap = StrokeCap.Round
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(3.5.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF6B7280))
            )
            Text(
                text = valueLabel,
                color = Color(0xFF56C8FF),
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .size(3.5.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF6B7280))
            )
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

    // Exact 9 Modes arranged cleanly around the 4th knob: Photo 8 Modes + 9th DUCK Mode
    val dialLabels = remember {
        listOf("50", "200", "800", "3.2s", "ANLG", "TAPE", "MOD", "WARM", "DUCK")
    }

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
                        val dist = hypot(dx, dy)
                        val minDim = minOf(size.width, size.height).toFloat()

                        if (dist < minDim * 0.27f) {
                            latestOnChanged((latestMode + 1) % 9)
                        } else {
                            var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0
                            if (deg > 180.0) deg -= 360.0
                            val clamped = deg.coerceIn(-140.0, 140.0)
                            val targetIdx = (((clamped + 140.0) / 280.0) * 8.0).roundToInt().coerceIn(0, 8)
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
                                val step = if (dragAccumulator > 0f) 1 else -1
                                val next = (latestMode + step).coerceIn(0, 8)
                                if (next != latestMode) {
                                    latestOnChanged(next)
                                }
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

                val lx = center.x + labelRx * cosA
                val ly = center.y + labelRy * sinA + (labelPaint.textSize * 0.35f)
                drawContext.canvas.nativeCanvas.drawText(dialLabels[i], lx, ly, labelPaint)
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
            drawCircle(
                color = Color.White.copy(alpha = 0.22f),
                radius = knobOuterR * 0.76f,
                style = Stroke(width = 1.4f)
            )

            val ptrAngleDeg = -140f + ((currentModeIndex.coerceIn(0, 8) / 8f) * 280f)
            val ptrRad = (ptrAngleDeg - 90f) * (PI / 180.0)
            val start = Offset(
                x = center.x + (knobOuterR * 0.10f * cos(ptrRad)).toFloat(),
                y = center.y + (knobOuterR * 0.10f * sin(ptrRad)).toFloat()
            )
            val end = Offset(
                x = center.x + (knobOuterR * 0.72f * cos(ptrRad)).toFloat(),
                y = center.y + (knobOuterR * 0.72f * sin(ptrRad)).toFloat()
            )
            drawLine(
                color = Color(0xFF111317),
                start = start,
                end = end,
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
            .border(
                width = 1.dp,
                color = if (isActive) Color(0xFF93C5FD) else Color(0xFF1D3B7A),
                shape = RoundedCornerShape(10.dp)
            )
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
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.2f, h * 0.45f),
            size = Size(w * 0.6f, h * 0.45f),
            cornerRadius = CornerRadius(3f, 3f)
        )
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
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.34f, h * 0.1f),
                    size = Size(w * 0.32f, h * 0.48f),
                    cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                    style = stroke
                )
                drawArc(
                    color = color,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.2f, h * 0.3f),
                    size = Size(w * 0.6f, h * 0.42f),
                    style = stroke
                )
                drawLine(color, Offset(w * 0.5f, h * 0.72f), Offset(w * 0.5f, h * 0.92f), 2.4f, StrokeCap.Round)
            }
            1 -> {
                drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.28f, h * 0.74f), style = stroke)
                drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.74f, h * 0.64f), style = stroke)
                drawLine(color, Offset(w * 0.42f, h * 0.72f), Offset(w * 0.42f, h * 0.2f), 2.4f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.88f, h * 0.62f), Offset(w * 0.88f, h * 0.14f), 2.4f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.42f, h * 0.2f), Offset(w * 0.88f, h * 0.14f), 2.8f, StrokeCap.Round)
            }
            2 -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.24f, h * 0.14f),
                    size = Size(w * 0.52f, h * 0.72f),
                    cornerRadius = CornerRadius(4f, 4f),
                    style = stroke
                )
                drawLine(color, Offset(w * 0.36f, h * 0.38f), Offset(w * 0.64f, h * 0.38f), 2.2f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.36f, h * 0.56f), Offset(w * 0.64f, h * 0.56f), 2.2f, StrokeCap.Round)
            }
            3 -> {
                drawLine(color, Offset(w * 0.22f, h * 0.14f), Offset(w * 0.22f, h * 0.86f), 2.2f, StrokeCap.Round)
                drawCircle(color, radius = w * 0.10f, center = Offset(w * 0.22f, h * 0.65f))
                drawLine(color, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.86f), 2.2f, StrokeCap.Round)
                drawCircle(color, radius = w * 0.10f, center = Offset(w * 0.50f, h * 0.35f))
                drawLine(color, Offset(w * 0.78f, h * 0.14f), Offset(w * 0.78f, h * 0.86f), 2.2f, StrokeCap.Round)
                drawCircle(color, radius = w * 0.10f, center = Offset(w * 0.78f, h * 0.58f))
            }
            else -> {
                drawCircle(color, radius = w * 0.22f, center = center, style = stroke)
                for (i in 0 until 8) {
                    val rad = (i * 45.0) * (PI / 180.0)
                    val p1 = Offset(center.x + (w * 0.28f * cos(rad)).toFloat(), center.y + (h * 0.28f * sin(rad)).toFloat())
                    val p2 = Offset(center.x + (w * 0.42f * cos(rad)).toFloat(), center.y + (h * 0.42f * sin(rad)).toFloat())
                    drawLine(color, p1, p2, 2.4f, StrokeCap.Round)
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
    Column {
        Text(
            text = label,
            color = Color(0xFFE2E8F0),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = value,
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
