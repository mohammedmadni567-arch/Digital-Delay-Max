package com.ddm.digitaldelaymax

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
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
import com.ddm.digitaldelaymax.presets.Dd8Mode
import com.ddm.digitaldelaymax.presets.DdmPreset
import com.ddm.digitaldelaymax.presets.PresetRepository
import com.ddm.digitaldelaymax.presets.TapTempoManager
import kotlinx.coroutines.delay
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
                }
            )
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
        if (NativeAudioBridge.isRunning()) {
            NativeAudioBridge.stopEngine()
        }
    }
}

private fun normalizedToDelayMs(norm: Float, isLoopMode: Boolean): Float {
    val n = norm.coerceIn(0f, 1f)
    val minMs = 20f
    val maxMs = if (isLoopMode) 10000f else 3200f
    return (minMs * (maxMs / minMs).toDouble().pow(n.toDouble())).toFloat()
}

private fun delayMsToNormalized(ms: Float, isLoopMode: Boolean): Float {
    val minMs = 20f
    val maxMs = if (isLoopMode) 10000f else 3200f
    val clamped = ms.coerceIn(minMs, maxMs)
    return (ln((clamped / minMs).toDouble()) / ln((maxMs / minMs).toDouble())).toFloat().coerceIn(0f, 1f)
}

@Composable
fun DigitalDelayMaxApp(
    registerKeyDispatcher: ((Int, KeyEvent?) -> Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val uiPrefs = remember { context.getSharedPreferences("ddm_ui_prefs", Context.MODE_PRIVATE) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Keep Screen On Option (Saved & Instant Active)
    var keepScreenOn by remember {
        mutableStateOf(uiPrefs.getBoolean("keep_screen_on", false))
    }

    LaunchedEffect(keepScreenOn) {
        onKeepScreenOnChanged(keepScreenOn)
        uiPrefs.edit().putBoolean("keep_screen_on", keepScreenOn).apply()
    }

    // Engine & Master States
    var isRunning by remember { mutableStateOf(false) }
    var micStatusNote by remember { mutableStateOf<String?>(null) }
    var pendingAutoStart by remember { mutableStateOf(false) }
    var sampleRate by remember { mutableIntStateOf(48000) }
    var burstFrames by remember { mutableIntStateOf(192) }
    var inputGain by remember { mutableFloatStateOf(1.25f) }
    var outputGain by remember { mutableFloatStateOf(1.05f) }
    var globalBypass by remember { mutableStateOf(false) }
    var controlsLocked by remember { mutableStateOf(false) }

    // Live Meters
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

    // Tap Tempo Manager
    val tapManager = remember {
        TapTempoManager(minDelayMs = 20f, maxDelayMs = 3200f, defaultDelayMs = 390f)
    }
    var tapState by remember { mutableStateOf(tapManager.state) }

    // BOSS DD-8 Mode (0..10) & Hold Loop
    var delayMode by remember { mutableIntStateOf(Dd8Mode.STANDARD.index) }
    var holdLoop by remember { mutableStateOf(false) }

    // 3-Band Vocal EQ States
    var eqEnabled by remember { mutableStateOf(true) }
    var eqLowGainDb by remember { mutableFloatStateOf(1.2f) }
    var eqMidFreqHz by remember { mutableFloatStateOf(2500f) }
    var eqMidGainDb by remember { mutableFloatStateOf(2.2f) }
    var eqHighGainDb by remember { mutableFloatStateOf(1.8f) }

    // Studio Compressor States
    var compEnabled by remember { mutableStateOf(true) }
    var compThresholdDb by remember { mutableFloatStateOf(-19f) }
    var compRatio by remember { mutableFloatStateOf(3.0f) }
    var compAttackMs by remember { mutableFloatStateOf(10f) }
    var compReleaseMs by remember { mutableFloatStateOf(130f) }
    var compMakeupDb by remember { mutableFloatStateOf(2.2f) }

    // Delay Engine A States (Primary BOSS DD-8 Echo - Zero Cut)
    var delayAEnabled by remember { mutableStateOf(true) }
    var delayATimeMs by remember { mutableFloatStateOf(390f) }
    var delayAFeedback by remember { mutableFloatStateOf(0.46f) }
    var delayAMix by remember { mutableFloatStateOf(0.85f) }
    var delayATone by remember { mutableFloatStateOf(0.95f) }
    var delayAPan by remember { mutableFloatStateOf(0.0f) }

    // Delay Engine B States (Dual Mode)
    var delayBEnabled by remember { mutableStateOf(false) }
    var delayBTimeMs by remember { mutableFloatStateOf(585f) }
    var delayBFeedback by remember { mutableFloatStateOf(0.34f) }
    var delayBMix by remember { mutableFloatStateOf(0.48f) }
    var delayBTone by remember { mutableFloatStateOf(0.90f) }
    var delayBPan by remember { mutableFloatStateOf(0.20f) }

    // Global Delay & Ping-Pong (Wide Open 20Hz - 19.5kHz = Zero Echo Cut)
    var delayBypass by remember { mutableStateOf(false) }
    var pingPong by remember { mutableStateOf(false) }
    var delayMasterMix by remember { mutableFloatStateOf(0.72f) }
    var delayLowCutHz by remember { mutableFloatStateOf(20f) }
    var delayHighCutHz by remember { mutableFloatStateOf(19500f) }
    var delayStereoWidth by remember { mutableFloatStateOf(1.15f) }

    // Stereo Reverb States (0 = Hall, 1 = Plate, 2 = Room)
    var reverbEnabled by remember { mutableStateOf(true) }
    var reverbMode by remember { mutableIntStateOf(0) }
    var reverbRoomSize by remember { mutableFloatStateOf(0.76f) }
    var reverbDamping by remember { mutableFloatStateOf(0.38f) }
    var reverbPreDelayMs by remember { mutableFloatStateOf(32f) }
    var reverbLowCutHz by remember { mutableFloatStateOf(120f) }
    var reverbWidth by remember { mutableFloatStateOf(1.15f) }
    var reverbMix by remember { mutableFloatStateOf(0.28f) }

    // Presets State
    var allPresets by remember { mutableStateOf(PresetRepository.getAllPresets(context)) }
    var activePresetId by remember { mutableStateOf("factory_dd8_naat_standard") }
    var newPresetName by remember { mutableStateOf("") }

    // Audio File Player State (for फ़ाइल इको tab)
    var selectedFileUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf("कोई ऑडियो फ़ाइल नहीं चुनी गई") }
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
            selectedFileUri = uri
            selectedFileName = uri.lastPathSegment?.substringAfterLast("/") ?: "Selected Audio File"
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

    // Bottom Dock Tab: 0 = लाइव माइक (Full Screen Pedal + Direct Mic Toggle), 1 = फ़ाइल इको, 2 = प्रीसेट, 3 = इक्वलाइज़र, 4 = सेटिंग
    var activeDockTab by remember { mutableIntStateOf(0) }
    var showBrandDialog by remember { mutableStateOf(false) }

    // Footswitch Hardware Handler
    val footswitchHandler = remember { FootswitchHandler(context) }
    var learningAction by remember { mutableStateOf<FootswitchAction?>(null) }
    var lastDetectedKey by remember { mutableStateOf("None") }
    var footswitchVersion by remember { mutableIntStateOf(0) }

    fun syncAllParametersToNative() {
        NativeAudioBridge.setInputGain(inputGain)
        NativeAudioBridge.setOutputGain(outputGain)
        NativeAudioBridge.setBypass(globalBypass)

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

        NativeAudioBridge.setDelayMode(delayMode)
        NativeAudioBridge.setHoldLoop(holdLoop)
        NativeAudioBridge.setDelayBypass(delayBypass)
        NativeAudioBridge.setPingPong(pingPong)
        NativeAudioBridge.setDelayMasterMix(delayMasterMix)
        NativeAudioBridge.setDelayLowCut(delayLowCutHz)
        NativeAudioBridge.setDelayHighCut(delayHighCutHz)
        NativeAudioBridge.setDelayStereoWidth(delayStereoWidth)

        NativeAudioBridge.setDelayAEnabled(delayAEnabled)
        NativeAudioBridge.setDelayATimeMs(delayATimeMs)
        NativeAudioBridge.setDelayAFeedback(delayAFeedback)
        NativeAudioBridge.setDelayAMix(delayAMix)
        NativeAudioBridge.setDelayATone(delayATone)
        NativeAudioBridge.setDelayAPan(delayAPan)

        NativeAudioBridge.setDelayBEnabled(delayBEnabled)
        NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
        NativeAudioBridge.setDelayBFeedback(delayBFeedback)
        NativeAudioBridge.setDelayBMix(delayBMix)
        NativeAudioBridge.setDelayBTone(delayBTone)
        NativeAudioBridge.setDelayBPan(delayBPan)

        NativeAudioBridge.setReverbEnabled(reverbEnabled)
        NativeAudioBridge.setReverbMode(reverbMode)
        NativeAudioBridge.setReverbRoomSize(reverbRoomSize)
        NativeAudioBridge.setReverbDamping(reverbDamping)
        NativeAudioBridge.setReverbPreDelay(reverbPreDelayMs)
        NativeAudioBridge.setReverbLowCut(reverbLowCutHz)
        NativeAudioBridge.setReverbWidth(reverbWidth)
        NativeAudioBridge.setReverbMix(reverbMix)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            micStatusNote = null
            pendingAutoStart = true
        } else {
            micStatusNote = "माइक अनुमति (Permission) बंद है"
            pendingAutoStart = false
        }
    }

    fun startOrRestartAudioEngine() {
        val grantedNow = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        hasMicPermission = grantedNow

        if (!grantedNow) {
            micStatusNote = "माइक की अनुमति दें..."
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
        } else {
            isRunning = false
            micStatusNote = "माइक शुरू नहीं हुआ — दूसरा ऐप बंद करें या सेटिंग जांचें"
        }
    }

    fun toggleLiveMic() {
        if (!isRunning) {
            startOrRestartAudioEngine()
        } else {
            NativeAudioBridge.stopEngine()
            isRunning = false
            micStatusNote = null
        }
    }

    // Automatically start engine immediately once user taps Allow on Mic Permission popup
    LaunchedEffect(pendingAutoStart) {
        if (pendingAutoStart) {
            pendingAutoStart = false
            startOrRestartAudioEngine()
        }
    }

    fun applyPreset(preset: DdmPreset) {
        activePresetId = preset.id
        delayMode = preset.delayMode
        holdLoop = false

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
        delayATimeMs = preset.delayATimeMs
        delayAFeedback = preset.delayAFeedback
        delayAMix = preset.delayAMix
        delayATone = preset.delayATone
        delayAPan = preset.delayAPan

        delayBEnabled = preset.delayBEnabled
        delayBTimeMs = preset.delayBTimeMs
        delayBFeedback = preset.delayBFeedback
        delayBMix = preset.delayBMix
        delayBTone = preset.delayBTone
        delayBPan = preset.delayBPan

        delayBypass = preset.delayBypass
        pingPong = preset.pingPong
        delayMasterMix = preset.delayMasterMix
        delayLowCutHz = preset.delayLowCutHz
        delayHighCutHz = preset.delayHighCutHz
        delayStereoWidth = preset.delayStereoWidth

        reverbEnabled = preset.reverbEnabled
        reverbMode = preset.reverbMode
        reverbRoomSize = preset.reverbRoomSize
        reverbDamping = preset.reverbDamping
        reverbPreDelayMs = preset.reverbPreDelayMs
        reverbLowCutHz = preset.reverbLowCutHz
        reverbWidth = preset.reverbWidth
        reverbMix = preset.reverbMix

        tapState = tapManager.setManualDelayMs(preset.delayATimeMs.coerceIn(20f, 3200f))
        syncAllParametersToNative()
    }

    fun triggerTapTempo() {
        if (controlsLocked) return
        tapBlinkTrigger++
        val newDelayMs = tapManager.registerTap()
        tapState = tapManager.state
        if (newDelayMs != null) {
            delayATimeMs = newDelayMs
            NativeAudioBridge.setDelayATimeMs(newDelayMs)
            if (delayBEnabled) {
                delayBTimeMs = (newDelayMs * 1.5f).coerceAtMost(3200f)
                NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
            }
        }
    }

    LaunchedEffect(tapBlinkTrigger) {
        if (tapBlinkTrigger > 0) {
            isTapFlashing = true
            delay(130)
            isTapFlashing = false
        }
    }

    LaunchedEffect(allPresets, activePresetId, globalBypass, controlsLocked, delayBEnabled) {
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
                    FootswitchAction.TAP_TEMPO -> triggerTapTempo()
                    FootswitchAction.NEXT_PRESET -> {
                        if (allPresets.isNotEmpty()) {
                            val currentIndex = allPresets.indexOfFirst { it.id == activePresetId }
                            val nextIndex = if (currentIndex < 0) 0 else (currentIndex + 1) % allPresets.size
                            applyPreset(allPresets[nextIndex])
                        }
                    }
                    FootswitchAction.KILL_TAIL -> {
                        holdLoop = false
                        NativeAudioBridge.setHoldLoop(false)
                        NativeAudioBridge.clearDelayBuffers()
                        NativeAudioBridge.clearReverbBuffers()
                    }
                }
                true
            } else {
                false
            }
        }
    }

    LaunchedEffect(isRunning) {
        while (isRunning) {
            inputPeak = NativeAudioBridge.getInputPeak()
            outputPeak = NativeAudioBridge.getOutputPeak()
            compGrDb = NativeAudioBridge.getCompGainReductionDb()
            isClipping = NativeAudioBridge.isClipping()
            delay(40)
        }
        inputPeak = 0f
        outputPeak = 0f
        compGrDb = 0f
        isClipping = false
    }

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

    val currentDd8Mode = Dd8Mode.fromIndex(delayMode)
    val isLoopMode = delayMode == Dd8Mode.LOOP.index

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
                // ==================== FULL-SCREEN DDM BOSS DD-8 PEDAL ====================
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .shadow(14.dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(pedalCreamTop, pedalCreamBottom)))
                        .border(2.dp, Color(0xFFD5CCB6), RoundedCornerShape(22.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // --- TOP MATTE BLACK KNOB PANEL ---
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.verticalGradient(listOf(darkFaceplateTop, darkFaceplateBottom)))
                            .border(1.5.dp, Color(0xFF0A0B0E), RoundedCornerShape(16.dp))
                            .padding(horizontal = 9.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1.35f),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                SegmentedLedRow(label = "इन", level = inputPeak, isClipping = false)
                                SegmentedLedRow(label = "आउट", level = outputPeak, isClipping = isClipping)
                            }

                            Column(
                                modifier = Modifier.weight(0.65f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "जाँच",
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                val checkLedLit = (isRunning && !globalBypass) || isTapFlashing
                                GlowingLed(
                                    isOn = checkLedLit,
                                    onColor = if (isTapFlashing) amberGold else ledRed,
                                    size = 19.dp
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1.25f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text(
                                    text = "DD-8 मोड",
                                    color = Color(0xFF9CA3AF),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = currentDd8Mode.code,
                                    color = cyanText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = currentDd8Mode.hindiName,
                                    color = Color(0xFFD1D5DB),
                                    fontSize = 9.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // 4 Blue Hardware Rotary Knobs Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PedalBlueKnob(
                                modifier = Modifier.weight(0.86f),
                                title = "इको लेवल",
                                value = delayMasterMix,
                                valueLabel = String.format(Locale.US, "%.1f", delayMasterMix * 10f),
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
                                title = "फ़ीडबैक",
                                value = (delayAFeedback / 0.95f).coerceIn(0f, 1f),
                                valueLabel = String.format(Locale.US, "%.1f", (delayAFeedback / 0.95f) * 10f),
                                locked = controlsLocked,
                                onValueChange = { v ->
                                    delayAFeedback = (v * 0.95f).coerceIn(0f, 0.95f)
                                    NativeAudioBridge.setDelayAFeedback(delayAFeedback)
                                    if (delayBEnabled) {
                                        delayBFeedback = (delayAFeedback * 0.78f).coerceIn(0f, 0.92f)
                                        NativeAudioBridge.setDelayBFeedback(delayBFeedback)
                                    }
                                }
                            )

                            val timeNorm = delayMsToNormalized(delayATimeMs, isLoopMode)
                            PedalBlueKnob(
                                modifier = Modifier.weight(0.86f),
                                title = "टाइम",
                                value = timeNorm,
                                valueLabel = "${delayATimeMs.roundToInt()}ms",
                                locked = controlsLocked,
                                onValueChange = { v ->
                                    val newMs = normalizedToDelayMs(v, isLoopMode)
                                    delayATimeMs = newMs
                                    tapState = tapManager.setManualDelayMs(newMs.coerceIn(20f, 3200f))
                                    NativeAudioBridge.setDelayATimeMs(newMs)
                                    if (delayBEnabled) {
                                        delayBTimeMs = (newMs * 1.5f).coerceAtMost(3200f)
                                        NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
                                    }
                                }
                            )

                            Dd8ModeDialKnob(
                                modifier = Modifier.weight(1.42f),
                                currentModeIndex = delayMode,
                                locked = controlsLocked,
                                onModeChanged = { newIdx ->
                                    delayMode = newIdx
                                    NativeAudioBridge.setDelayMode(newIdx)
                                    if (newIdx == Dd8Mode.PLUS_RV.index && !reverbEnabled) {
                                        reverbEnabled = true
                                        NativeAudioBridge.setReverbEnabled(true)
                                    }
                                }
                            )
                        }

                        // Status + Quick Tappable Keep-Screen-On Badge inside dark faceplate
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = micStatusNote
                                    ?: if (isRunning) "लाइव माइक चालू • $sampleRate Hz" else "नीचे 'लाइव माइक' या 'रिकॉर्ड' दबाकर चालू करें",
                                color = if (micStatusNote != null) Color(0xFFF87171) else if (isRunning) ledGreen else Color(0xFFC7CDD6),
                                fontSize = 10.sp,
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
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (keepScreenOn) "☀ स्क्रीन: ON" else "☀ स्क्रीन: OFF",
                                    color = if (keepScreenOn) Color.White else Color(0xFFD1D5DB),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // --- MIDDLE CREAM CONTROLS (RECORD, PING-PONG, BYPASS, HOLD LOOP) ---
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Row 1: रिकॉर्ड (लाइव माइक) | [🔴/🟢] | [L ↔ R] | पिंग-पोंग
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "रिकॉर्ड",
                                    color = royalBlue,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (isRunning) "(माइक चालू)" else "(लाइव माइक)",
                                    color = if (isRunning) Color(0xFF15803D) else royalBlue,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(42.dp),
                                isActive = isRunning,
                                activeGradient = listOf(Color(0xFF16A34A), Color(0xFF15803D)),
                                onClick = { toggleLiveMic() }
                            ) {
                                GlowingLed(
                                    isOn = true,
                                    onColor = if (isRunning) Color(0xFF86EFAC) else ledRed,
                                    size = 14.dp
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(42.dp),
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
                                    text = "पिंग-पोंग",
                                    color = royalBlue,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (pingPong) "(चालू)" else "(बंद)",
                                    color = if (pingPong) Color(0xFF15803D) else royalBlue,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Row 2: बाईपास | [बाईपास] | [लूप] | होल्ड (इको लूप)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "बाईपास",
                                    color = royalBlue,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (globalBypass) "(इको बंद)" else "(इको चालू)",
                                    color = if (globalBypass) Color(0xFFB91C1C) else Color(0xFF15803D),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(42.dp),
                                isActive = !globalBypass,
                                activeGradient = if (globalBypass) {
                                    listOf(Color(0xFFDC2626), Color(0xFF991B1B))
                                } else {
                                    listOf(Color(0xFF3378F6), Color(0xFF1E40AF))
                                },
                                onClick = {
                                    globalBypass = !globalBypass
                                    NativeAudioBridge.setBypass(globalBypass)
                                }
                            ) {
                                Text(
                                    text = "बाईपास",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Pedal3DBlueButton(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(42.dp),
                                isActive = holdLoop,
                                activeGradient = if (holdLoop) {
                                    listOf(Color(0xFF16A34A), Color(0xFF15803D))
                                } else {
                                    listOf(Color(0xFF3378F6), Color(0xFF1E40AF))
                                },
                                onClick = {
                                    holdLoop = !holdLoop
                                    NativeAudioBridge.setHoldLoop(holdLoop)
                                }
                            ) {
                                Text(
                                    text = "लूप",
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
                                    text = "होल्ड",
                                    color = royalBlue,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (holdLoop) "(लूप चालू)" else "(इको लूप)",
                                    color = if (holdLoop) Color(0xFF15803D) else royalBlue,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // SINGLE / DUAL Pill Toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFFDCD6C3))
                                .border(1.dp, Color(0xFFC5BDA8), RoundedCornerShape(20.dp))
                                .padding(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(17.dp))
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
                                    text = "सिंगल",
                                    color = if (!delayBEnabled) Color.White else royalBlue,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(17.dp))
                                    .background(
                                        if (delayBEnabled) {
                                            Brush.horizontalGradient(listOf(brightBlue, royalBlue))
                                        } else {
                                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                        }
                                    )
                                    .clickable {
                                        delayBEnabled = true
                                        delayBTimeMs = (delayATimeMs * 1.5f).coerceAtMost(3200f)
                                        NativeAudioBridge.setDelayBEnabled(true)
                                        NativeAudioBridge.setDelayBTimeMs(delayBTimeMs)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "ड्यूल",
                                    color = if (delayBEnabled) Color.White else royalBlue,
                                    fontSize = 14.sp,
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
                            fontSize = 33.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.5.sp
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "@madni",
                                color = royalBlue,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { showBrandDialog = true }
                            )

                            Box(
                                modifier = Modifier
                                    .width(56.dp)
                                    .height(28.dp)
                                    .shadow(4.dp, RoundedCornerShape(14.dp))
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (controlsLocked) {
                                            Brush.verticalGradient(listOf(amberGold, Color(0xFFD97706)))
                                        } else {
                                            Brush.verticalGradient(listOf(brightBlue, royalBlue))
                                        }
                                    )
                                    .clickable {
                                        controlsLocked = !controlsLocked
                                        tapState = tapManager.toggleLock()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                LockCanvasIcon(
                                    isLocked = controlsLocked,
                                    color = if (controlsLocked) Color.Black else Color.White,
                                    size = 15.dp
                                )
                            }

                            Text(
                                text = "MAX",
                                color = royalBlue,
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 1.5.sp
                            )
                        }
                    }

                    // --- BOTTOM EXPANDED BLACK STOMP PAD = FULL TAP TEMPO PAD ---
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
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
                            .clickable { triggerTapTempo() },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "DDM",
                                color = Color(0xFF3A3F47),
                                fontSize = 48.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 3.sp
                            )
                            Text(
                                text = "DIGITAL DELAY MAX",
                                color = Color(0xFF454B54),
                                fontSize = 19.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.2.sp
                            )

                            Spacer(modifier = Modifier.height(6.dp))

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
                                    isOn = isTapFlashing || !controlsLocked,
                                    onColor = if (isTapFlashing) amberGold else ledRed,
                                    size = 12.dp
                                )
                                Text(
                                    text = if (controlsLocked) {
                                        "टेम्पो लॉक • ${tapState.bpm} BPM"
                                    } else {
                                        "टैप टेम्पो • ${tapState.bpm} BPM (${delayATimeMs.roundToInt()}ms)"
                                    },
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                // ==================== OTHER 4 SCROLLABLE TABS ====================
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (activeDockTab == 1) {
                        // DOCK TAB 2: फ़ाइल इको
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "फ़ाइल इको और ड्यूल डिले",
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        text = "ऑडियो फ़ाइल प्लेयर और DD-8 टोन कंट्रोल",
                                        color = cyanText,
                                        fontSize = 11.sp
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        holdLoop = false
                                        NativeAudioBridge.setHoldLoop(false)
                                        NativeAudioBridge.clearDelayBuffers()
                                        NativeAudioBridge.clearReverbBuffers()
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("किल इको", color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF262B34))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "फ़ोन से ऑडियो फ़ाइल चुनें (MP3 / WAV / M4A)",
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = selectedFileName,
                                    color = amberGold,
                                    fontSize = 12.sp,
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
                                        Text("फ़ाइल चुनें", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }

                                    Button(
                                        onClick = {
                                            val uri = selectedFileUri ?: return@Button
                                            if (isFilePlaying) {
                                                try {
                                                    mediaPlayer?.pause()
                                                } catch (_: Exception) {
                                                }
                                                isFilePlaying = false
                                            } else {
                                                try {
                                                    if (mediaPlayer == null) {
                                                        mediaPlayer = MediaPlayer().apply {
                                                            setDataSource(context, uri)
                                                            prepare()
                                                            setOnCompletionListener {
                                                                isFilePlaying = false
                                                            }
                                                        }
                                                    }
                                                    mediaPlayer?.start()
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
                                            containerColor = if (isFilePlaying) amberGold else ledGreen
                                        )
                                    ) {
                                        Text(
                                            text = if (isFilePlaying) "रोकें" else "चलाएं",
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
                                        },
                                        enabled = selectedFileUri != null,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("बंद", color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            SimpleDivider()

                            Text(
                                text = "DD-8 इको क्लैरिटी और ड्यूल डिले B",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )

                            ParameterSlider(
                                label = "इको क्लैरिटी / टोन (Warm ↔ Full Crystal): ${(delayATone * 100).roundToInt()}%",
                                value = delayATone,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    delayATone = it
                                    NativeAudioBridge.setDelayATone(it)
                                }
                            )

                            ParameterSlider(
                                label = "स्टीरियो चौड़ाई (Stereo Width): ${(delayStereoWidth * 100).roundToInt()}%",
                                value = delayStereoWidth,
                                range = 0f..1.5f,
                                accentColor = brightBlue,
                                onValueChange = {
                                    delayStereoWidth = it
                                    NativeAudioBridge.setDelayStereoWidth(it)
                                }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("ड्यूल डिले B (दूसरी इको लेयर)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = delayBEnabled,
                                    onCheckedChange = {
                                        delayBEnabled = it
                                        NativeAudioBridge.setDelayBEnabled(it)
                                    }
                                )
                            }

                            if (delayBEnabled) {
                                ParameterSlider(
                                    label = "डिले B टाइम: ${delayBTimeMs.roundToInt()} ms",
                                    value = delayBTimeMs,
                                    range = 20f..3200f,
                                    accentColor = amberGold,
                                    onValueChange = {
                                        delayBTimeMs = it
                                        NativeAudioBridge.setDelayBTimeMs(it)
                                    }
                                )
                                ParameterSlider(
                                    label = "डिले B फ़ीडबैक: ${(delayBFeedback * 100).roundToInt()}%",
                                    value = delayBFeedback,
                                    range = 0f..0.92f,
                                    accentColor = amberGold,
                                    onValueChange = {
                                        delayBFeedback = it
                                        NativeAudioBridge.setDelayBFeedback(it)
                                    }
                                )
                                ParameterSlider(
                                    label = "डिले B लेवल: ${(delayBMix * 100).roundToInt()}%",
                                    value = delayBMix,
                                    range = 0f..1f,
                                    accentColor = amberGold,
                                    onValueChange = {
                                        delayBMix = it
                                        NativeAudioBridge.setDelayBMix(it)
                                    }
                                )
                            }
                        }
                    } else if (activeDockTab == 2) {
                        // DOCK TAB 3: प्रीसेट
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "अपना नया नात प्रीसेट सेव करें",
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
                                        Text("नाम लिखें (जैसे: मेरी महफ़िल)", color = Color(0xFF9CA3AF), fontSize = 12.sp)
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
                                            val custom = DdmPreset(
                                                id = "custom_${System.currentTimeMillis()}",
                                                name = trimmed,
                                                isFactory = false,
                                                delayMode = delayMode,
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
                                                delayATimeMs = delayATimeMs,
                                                delayAFeedback = delayAFeedback,
                                                delayAMix = delayAMix,
                                                delayATone = delayATone,
                                                delayAPan = delayAPan,
                                                delayBEnabled = delayBEnabled,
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
                                                reverbEnabled = reverbEnabled,
                                                reverbMode = reverbMode,
                                                reverbRoomSize = reverbRoomSize,
                                                reverbDamping = reverbDamping,
                                                reverbPreDelayMs = reverbPreDelayMs,
                                                reverbLowCutHz = reverbLowCutHz,
                                                reverbWidth = reverbWidth,
                                                reverbMix = reverbMix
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
                                    Text("सेव", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                                }
                            }

                            Text(
                                text = "DD-8 नात और स्टूडियो प्रीसेट (टैप करके चुनें)",
                                color = Color(0xFF9CA3AF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )

                            allPresets.forEach { preset ->
                                val isSelected = preset.id == activePresetId
                                val modeTag = Dd8Mode.fromIndex(preset.delayMode).code
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) brightBlue else Color(0xFF262B34))
                                        .clickable {
                                            applyPreset(preset)
                                            activeDockTab = 0
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                            text = "DD-8 $modeTag • ${preset.delayATimeMs.roundToInt()}ms • FB ${(preset.delayAFeedback * 100).roundToInt()}%",
                                            color = Color(0xFFE2E8F0),
                                            fontSize = 11.sp
                                        )
                                    }
                                    if (!preset.isFactory) {
                                        TextButton(
                                            onClick = {
                                                PresetRepository.deleteCustomPreset(context, preset.id)
                                                allPresets = PresetRepository.getAllPresets(context)
                                            }
                                        ) {
                                            Text("हटाएं", color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    } else if (activeDockTab == 3) {
                        // DOCK TAB 4: इक्वलाइज़र (EQ, COMP & REVERB)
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
                                Text("3-बैंड वोकल इक्वलाइज़र (EQ)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Switch(
                                    checked = eqEnabled,
                                    onCheckedChange = {
                                        eqEnabled = it
                                        NativeAudioBridge.setEqEnabled(it)
                                    }
                                )
                            }

                            ParameterSlider(
                                label = "बेस / लो (180 Hz): ${String.format(Locale.US, "%.1f", eqLowGainDb)} dB",
                                value = eqLowGainDb,
                                range = -12f..12f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqLowGainDb = it
                                    NativeAudioBridge.setEqLowGain(it)
                                }
                            )
                            ParameterSlider(
                                label = "मिड फ्रीक्वेंसी: ${eqMidFreqHz.roundToInt()} Hz",
                                value = eqMidFreqHz,
                                range = 600f..5000f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqMidFreqHz = it
                                    NativeAudioBridge.setEqMidFreq(it)
                                }
                            )
                            ParameterSlider(
                                label = "मिड आवाज़ क्लैरिटी: ${String.format(Locale.US, "%.1f", eqMidGainDb)} dB",
                                value = eqMidGainDb,
                                range = -12f..12f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqMidGainDb = it
                                    NativeAudioBridge.setEqMidGain(it)
                                }
                            )
                            ParameterSlider(
                                label = "हाई / खनक (7.5 kHz): ${String.format(Locale.US, "%.1f", eqHighGainDb)} dB",
                                value = eqHighGainDb,
                                range = -12f..12f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    eqHighGainDb = it
                                    NativeAudioBridge.setEqHighGain(it)
                                }
                            )

                            SimpleDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("स्टूडियो वोकल कंप्रेसर", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
                                label = "थ्रेशोल्ड: ${String.format(Locale.US, "%.1f", compThresholdDb)} dB",
                                value = compThresholdDb,
                                range = -40f..0f,
                                accentColor = amberGold,
                                onValueChange = {
                                    compThresholdDb = it
                                    NativeAudioBridge.setCompThreshold(it)
                                }
                            )
                            ParameterSlider(
                                label = "रेशियो: ${String.format(Locale.US, "%.1f", compRatio)} : 1",
                                value = compRatio,
                                range = 1f..10f,
                                accentColor = amberGold,
                                onValueChange = {
                                    compRatio = it
                                    NativeAudioBridge.setCompRatio(it)
                                }
                            )
                            ParameterSlider(
                                label = "मेकअप गेन: +${String.format(Locale.US, "%.1f", compMakeupDb)} dB",
                                value = compMakeupDb,
                                range = 0f..16f,
                                accentColor = amberGold,
                                onValueChange = {
                                    compMakeupDb = it
                                    NativeAudioBridge.setCompMakeup(it)
                                }
                            )

                            SimpleDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("स्टीरियो रीवर्ब (हॉल / प्लेट / रूम)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
                                listOf("हॉल (HALL)", "प्लेट (PLATE)", "रूम (ROOM)").forEachIndexed { idx, label ->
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
                                label = "रीवर्ब लेवल (Mix): ${(reverbMix * 100).roundToInt()}%",
                                value = reverbMix,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    reverbMix = it
                                    NativeAudioBridge.setReverbMix(it)
                                }
                            )
                            ParameterSlider(
                                label = "हॉल साइज (Decay): ${(reverbRoomSize * 100).roundToInt()}%",
                                value = reverbRoomSize,
                                range = 0f..1f,
                                accentColor = cyanText,
                                onValueChange = {
                                    reverbRoomSize = it
                                    NativeAudioBridge.setReverbRoomSize(it)
                                }
                            )
                            ParameterSlider(
                                label = "प्री-डिले (आवाज़ साफ़ रखें): ${reverbPreDelayMs.roundToInt()} ms",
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
                        // DOCK TAB 5: सेटिंग (KEEP SCREEN ON, GAIN, I/O, FOOTSWITCH)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(darkCard)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (keepScreenOn) Color(0xFF1F3527) else Color(0xFF262B34))
                                    .border(
                                        1.dp,
                                        if (keepScreenOn) ledGreen else Color(0xFF3A414E),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "स्क्रीन हमेशा ऑन रखें (Keep Screen On)",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        text = if (keepScreenOn) {
                                            "चालू है — नात के दौरान स्क्रीन बंद नहीं होगी"
                                        } else {
                                            "इसे ऑन करते ही फ़ोन की स्क्रीन ऑफ़ नहीं होगी"
                                        },
                                        color = if (keepScreenOn) ledGreen else Color(0xFF9CA3AF),
                                        fontSize = 11.sp
                                    )
                                }
                                Switch(
                                    checked = keepScreenOn,
                                    onCheckedChange = { keepScreenOn = it }
                                )
                            }

                            SimpleDivider()

                            Text("माइक और आउटपुट गेन सेटिंग", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)

                            ParameterSlider(
                                label = "माइक इनपुट गेन: ${(inputGain * 100).roundToInt()}%",
                                value = inputGain,
                                range = 0f..3.0f,
                                accentColor = ledGreen,
                                onValueChange = {
                                    inputGain = it
                                    NativeAudioBridge.setInputGain(it)
                                }
                            )
                            ParameterSlider(
                                label = "मास्टर आउटपुट वॉल्यूम: ${(outputGain * 100).roundToInt()}%",
                                value = outputGain,
                                range = 0f..1.6f,
                                accentColor = brightBlue,
                                onValueChange = {
                                    outputGain = it
                                    NativeAudioBridge.setOutputGain(it)
                                }
                            )

                            SimpleDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("ऑडियो डिवाइस (USB / Wired)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                OutlinedButton(
                                    onClick = {
                                        inputDevices = AudioDeviceHelper.getInputDevices(context)
                                        outputDevices = AudioDeviceHelper.getOutputDevices(context)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("रिफ्रेश", color = Color.White, fontSize = 11.sp)
                                }
                            }

                            Text("इनपुट माइक चुनें:", color = Color(0xFF9CA3AF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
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

                            Text("आउटपुट हेडफ़ोन / एम्पलीफायर:", color = Color(0xFF9CA3AF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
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

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("ब्लूटूथ / USB फुटस्विच पेडल", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
                                    Text("रीसेट", color = Color.White, fontSize = 11.sp)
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
                                                text = if (isLearningThis) "पेडल दबाएं..." else "सेट करें",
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

            // ==================== CLEAN 5-BUTTON HARDWARE DOCK (MIC DIRECT ON/OFF) ====================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val dockItems = listOf(
                    if (isRunning) "माइक चालू" else "लाइव माइक",
                    "फ़ाइल इको",
                    "प्रीसेट",
                    "इक्वलाइज़र",
                    "सेटिंग"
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
                                        toggleLiveMic()
                                    }
                                } else {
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
    }

    if (showBrandDialog) {
        AlertDialog(
            onDismissRequest = { showBrandDialog = false },
            containerColor = darkCard,
            title = { Text("Digital Delay MAX (@madni)", color = cyanText, fontWeight = FontWeight.ExtraBold) },
            text = {
                Text(
                    text = "Engine: Native C++ Oboe Low-Latency DSP\n" +
                        "Mode: BOSS DD-8 (11 Modes • Zero Echo Cut)\n" +
                        "Sample Rate: $sampleRate Hz | Burst: $burstFrames frames\n" +
                        "Screen Always On: ${if (keepScreenOn) "ON" else "OFF"}\n" +
                        "Status: ${if (isRunning) "LIVE RUNNING" else "STANDBY"}",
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
private fun SegmentedLedRow(label: String, level: Float, isClipping: Boolean) {
    val activeSegments = (level.coerceIn(0f, 1f) * 10f).roundToInt()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            color = Color(0xFF9CA3AF),
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(30.dp)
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
                    .width(4.dp)
                    .height(9.dp)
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
        drawCircle(
            color = Color(0xFF0D0F12),
            radius = radius
        )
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
    locked: Boolean,
    onValueChange: (Float) -> Unit
) {
    val currentValue by rememberUpdatedState(value)
    val currentLocked by rememberUpdatedState(locked)
    val currentOnChange by rememberUpdatedState(onValueChange)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            color = Color(0xFFE5E7EB),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )

        Box(
            modifier = Modifier
                .size(58.dp)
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
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF6B7280))
            )
            Text(
                text = valueLabel,
                color = Color(0xFF56C8FF),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF6B7280))
            )
        }
    }
}

@Composable
private fun Dd8ModeDialKnob(
    modifier: Modifier = Modifier,
    currentModeIndex: Int,
    locked: Boolean,
    onModeChanged: (Int) -> Unit
) {
    val latestMode by rememberUpdatedState(currentModeIndex)
    val latestLocked by rememberUpdatedState(locked)
    val latestOnChanged by rememberUpdatedState(onModeChanged)
    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    val dialLabels = remember {
        listOf("STD", "ANA", "TAPE", "MOD", "WRM", "+RV", "SHM", "REV", "GLT", "WRP", "LOOP")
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
            .height(108.dp)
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

                        if (dist < minDim * 0.26f) {
                            latestOnChanged((latestMode + 1) % 11)
                        } else {
                            var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0
                            if (deg > 180.0) deg -= 360.0
                            val clamped = deg.coerceIn(-145.0, 145.0)
                            val targetIdx = (((clamped + 145.0) / 290.0) * 10.0).roundToInt().coerceIn(0, 10)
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
                            if (abs(dragAccumulator) >= 28f) {
                                val step = if (dragAccumulator > 0f) 1 else -1
                                val next = (latestMode + step).coerceIn(0, 10)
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
            val labelRx = size.width * 0.415f
            val labelRy = size.height * 0.42f

            val activeColor = Color(0xFF56C8FF).toArgb()
            val inactiveColor = Color(0xFFD1D5DB).toArgb()

            for (i in 0 until 11) {
                val angleDeg = -145f + (i / 10f) * 290f
                val rad = (angleDeg - 90f) * (PI / 180.0)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()

                val isActive = (i == currentModeIndex)

                drawCircle(
                    color = if (isActive) Color(0xFF56C8FF) else Color(0xFF6B7280),
                    radius = if (isActive) 3.6f else 1.8f,
                    center = Offset(center.x + dotR * cosA, center.y + dotR * sinA)
                )

                labelPaint.color = if (isActive) activeColor else inactiveColor
                labelPaint.textSize = if (isActive) 7.8.sp.toPx() else 6.8.sp.toPx()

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

            val ptrAngleDeg = -145f + ((currentModeIndex.coerceIn(0, 10) / 10f) * 290f)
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
