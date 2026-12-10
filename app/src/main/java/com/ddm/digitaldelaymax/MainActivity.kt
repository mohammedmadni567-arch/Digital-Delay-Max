package com.ddm.digitaldelaymax

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ddm.digitaldelaymax.audio.AudioDeviceHelper
import com.ddm.digitaldelaymax.audio.NativeAudioBridge
import com.ddm.digitaldelaymax.hardware.FootswitchAction
import com.ddm.digitaldelaymax.hardware.FootswitchHandler
import com.ddm.digitaldelaymax.presets.DdmPreset
import com.ddm.digitaldelaymax.presets.DelaySubdivision
import com.ddm.digitaldelaymax.presets.PresetRepository
import com.ddm.digitaldelaymax.presets.TapTempoManager
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var keyEventDispatcher: ((Int, KeyEvent?) -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DigitalDelayMaxApp(
                registerKeyDispatcher = { dispatcher ->
                    keyEventDispatcher = dispatcher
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

@Composable
fun DigitalDelayMaxApp(
    registerKeyDispatcher: ((Int, KeyEvent?) -> Boolean) -> Unit
) {
    val context = LocalContext.current

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
    }

    // Engine & Master States
    var isRunning by remember { mutableStateOf(false) }
    var sampleRate by remember { mutableIntStateOf(0) }
    var burstFrames by remember { mutableIntStateOf(0) }
    var inputGain by remember { mutableFloatStateOf(1.0f) }
    var outputGain by remember { mutableFloatStateOf(1.0f) }
    var globalBypass by remember { mutableStateOf(false) }

    // Live Meters
    var inputPeak by remember { mutableFloatStateOf(0f) }
    var outputPeak by remember { mutableFloatStateOf(0f) }
    var compGrDb by remember { mutableFloatStateOf(0f) }
    var isClipping by remember { mutableStateOf(false) }

    // Audio Device Routing States
    var inputDevices by remember { mutableStateOf(AudioDeviceHelper.getInputDevices(context)) }
    var outputDevices by remember { mutableStateOf(AudioDeviceHelper.getOutputDevices(context)) }
    var selectedInputDeviceId by remember { mutableIntStateOf(0) }
    var selectedOutputDeviceId by remember { mutableIntStateOf(0) }

    // Tap Tempo Manager
    val tapManager = remember {
        TapTempoManager(minDelayMs = 10f, maxDelayMs = 2400f, defaultDelayMs = 390f)
    }
    var tapState by remember { mutableStateOf(tapManager.state) }

    // 3-Band Vocal EQ States
    var eqEnabled by remember { mutableStateOf(true) }
    var eqLowGainDb by remember { mutableFloatStateOf(1.5f) }
    var eqMidFreqHz by remember { mutableFloatStateOf(2500f) }
    var eqMidGainDb by remember { mutableFloatStateOf(2.5f) }
    var eqHighGainDb by remember { mutableFloatStateOf(1.5f) }

    // Studio Compressor States
    var compEnabled by remember { mutableStateOf(true) }
    var compThresholdDb by remember { mutableFloatStateOf(-19f) }
    var compRatio by remember { mutableFloatStateOf(3.2f) }
    var compAttackMs by remember { mutableFloatStateOf(10f) }
    var compReleaseMs by remember { mutableFloatStateOf(130f) }
    var compMakeupDb by remember { mutableFloatStateOf(2.5f) }

    // Delay Engine A States
    var delayAEnabled by remember { mutableStateOf(true) }
    var delayATimeMs by remember { mutableFloatStateOf(390f) }
    var delayAFeedback by remember { mutableFloatStateOf(0.40f) }
    var delayAMix by remember { mutableFloatStateOf(0.52f) }
    var delayATone by remember { mutableFloatStateOf(0.42f) }
    var delayAPan by remember { mutableFloatStateOf(-0.15f) }

    // Delay Engine B States
    var delayBEnabled by remember { mutableStateOf(true) }
    var delayBTimeMs by remember { mutableFloatStateOf(585f) }
    var delayBFeedback by remember { mutableFloatStateOf(0.28f) }
    var delayBMix by remember { mutableFloatStateOf(0.30f) }
    var delayBTone by remember { mutableFloatStateOf(0.35f) }
    var delayBPan by remember { mutableFloatStateOf(0.15f) }

    // Global Delay & Ping-Pong States
    var delayBypass by remember { mutableStateOf(false) }
    var pingPong by remember { mutableStateOf(false) }
    var delayMasterMix by remember { mutableFloatStateOf(0.52f) }
    var delayLowCutHz by remember { mutableFloatStateOf(130f) }
    var delayHighCutHz by remember { mutableFloatStateOf(6500f) }
    var delayStereoWidth by remember { mutableFloatStateOf(1.1f) }

    // Stereo Reverb States (0 = Hall, 1 = Plate, 2 = Room)
    var reverbEnabled by remember { mutableStateOf(true) }
    var reverbMode by remember { mutableIntStateOf(0) }
    var reverbRoomSize by remember { mutableFloatStateOf(0.78f) }
    var reverbDamping by remember { mutableFloatStateOf(0.42f) }
    var reverbPreDelayMs by remember { mutableFloatStateOf(34f) }
    var reverbLowCutHz by remember { mutableFloatStateOf(160f) }
    var reverbWidth by remember { mutableFloatStateOf(1.15f) }
    var reverbMix by remember { mutableFloatStateOf(0.36f) }

    // Presets State
    var allPresets by remember { mutableStateOf(PresetRepository.getAllPresets(context)) }
    var activePresetId by remember { mutableStateOf("factory_mehfil_naat") }
    var newPresetName by remember { mutableStateOf("") }

    // Navigation Tabs: 0 = DELAY, 1 = VOCAL/REV, 2 = PRESETS, 3 = I/O & PEDAL
    var mainTab by remember { mutableIntStateOf(0) }
    var selectedDelaySubTab by remember { mutableIntStateOf(0) }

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

    fun applyPreset(preset: DdmPreset) {
        activePresetId = preset.id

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

        tapState = tapManager.setManualDelayMs(preset.delayATimeMs)
        syncAllParametersToNative()
    }

    fun startOrRestartAudioEngine() {
        if (!hasMicPermission) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (NativeAudioBridge.startEngine(0, selectedInputDeviceId, selectedOutputDeviceId)) {
            isRunning = true
            sampleRate = NativeAudioBridge.getActualSampleRate()
            burstFrames = NativeAudioBridge.getFramesPerBurst()
            syncAllParametersToNative()
        }
    }

    // Register hardware Bluetooth/USB footswitch handler
    LaunchedEffect(allPresets, activePresetId, globalBypass) {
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
                    FootswitchAction.TAP_TEMPO -> {
                        val newDelayMs = tapManager.registerTap()
                        tapState = tapManager.state
                        if (newDelayMs != null) {
                            delayATimeMs = newDelayMs
                            NativeAudioBridge.setDelayATimeMs(newDelayMs)
                        }
                    }
                    FootswitchAction.NEXT_PRESET -> {
                        if (allPresets.isNotEmpty()) {
                            val currentIndex = allPresets.indexOfFirst { it.id == activePresetId }
                            val nextIndex = if (currentIndex < 0) 0 else (currentIndex + 1) % allPresets.size
                            applyPreset(allPresets[nextIndex])
                        }
                    }
                    FootswitchAction.KILL_TAIL -> {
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

    // Live meter polling (UI thread only)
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

    val creamEnclosure = Color(0xFFF3EFE6)
    val matteBlackPanel = Color(0xFF181A1E)
    val darkCard = Color(0xFF22262C)
    val pedalBlue = Color(0xFF1E6BF1)
    val amberGold = Color(0xFFF59E0B)
    val ledRed = Color(0xFFFF2B2B)
    val ledGreen = Color(0xFF22C55E)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(creamEnclosure)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Hardware Header, Stomp Controls & Live Metering
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(matteBlackPanel)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "DDM • DIGITAL DELAY MAX",
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    val activePresetName = allPresets.firstOrNull { it.id == activePresetId }?.name ?: "Custom"
                    Text(
                        text = "PRESET: $activePresetName",
                        color = amberGold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (isRunning && !globalBypass) ledRed else Color(0xFF421616))
                )
            }

            Text(
                text = if (isRunning) {
                    "LIVE DSP • $sampleRate Hz • BURST $burstFrames FRAMES"
                } else {
                    "ENGINE READY • USE WIRED HEADPHONES OR USB INTERFACE"
                },
                color = if (isRunning) ledGreen else Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )

            // Primary Hardware Stomp Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (!isRunning) {
                            startOrRestartAudioEngine()
                        } else {
                            NativeAudioBridge.stopEngine()
                            isRunning = false
                        }
                    },
                    modifier = Modifier
                        .weight(1.3f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRunning) ledRed else pedalBlue
                    )
                ) {
                    Text(
                        text = when {
                            !hasMicPermission -> "ALLOW MIC"
                            isRunning -> "STOP"
                            else -> "START ENGINE"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Button(
                    onClick = {
                        globalBypass = !globalBypass
                        NativeAudioBridge.setBypass(globalBypass)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (globalBypass) amberGold else darkCard
                    )
                ) {
                    Text(
                        text = if (globalBypass) "BYPASSED" else "EFFECT ON",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (globalBypass) Color.Black else Color.White
                    )
                }

                Button(
                    onClick = {
                        NativeAudioBridge.clearDelayBuffers()
                        NativeAudioBridge.clearReverbBuffers()
                    },
                    modifier = Modifier
                        .weight(0.9f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = darkCard)
                ) {
                    Text(
                        text = "KILL TAIL",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF87171)
                    )
                }
            }

            // Compact Live Peak & Compressor GR Meters
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("IN PEAK", color = Color(0xFFA0A8B4), fontSize = 10.sp)
                    LinearProgressIndicator(
                        progress = { inputPeak.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = ledGreen,
                        trackColor = Color(0xFF2B2F36)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isClipping) "OUT CLIP!" else "OUT PEAK",
                        color = if (isClipping) ledRed else Color(0xFFA0A8B4),
                        fontSize = 10.sp,
                        fontWeight = if (isClipping) FontWeight.Bold else FontWeight.Normal
                    )
                    LinearProgressIndicator(
                        progress = { outputPeak.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (isClipping) ledRed else pedalBlue,
                        trackColor = Color(0xFF2B2F36)
                    )
                }
                Column(modifier = Modifier.weight(0.85f)) {
                    Text(
                        text = "COMP GR: -${abs(compGrDb).roundToInt()}dB",
                        color = Color(0xFFA0A8B4),
                        fontSize = 10.sp
                    )
                    LinearProgressIndicator(
                        progress = { (abs(compGrDb) / 18f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = amberGold,
                        trackColor = Color(0xFF2B2F36)
                    )
                }
            }
        }

        // 2. Main 4-Section Pedalboard Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(matteBlackPanel)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val tabs = listOf("DELAY", "VOCAL/REV", "PRESETS", "I/O & PEDAL")
            tabs.forEachIndexed { index, title ->
                val selected = mainTab == index
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) pedalBlue else darkCard)
                        .clickable { mainTab = index },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 3. Active Section Content
        when (mainTab) {
            0 -> {
                // ==================== TAB 1: DUAL DELAY & TAP TEMPO ====================
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "TAP TEMPO & RHYTHM SYNC",
                                color = Color(0xFFA0A8B4),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${tapState.bpm} BPM  •  ${tapState.delayTimeMs.roundToInt()} ms",
                                color = amberGold,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = tapState.isLocked,
                                onClick = { tapState = tapManager.toggleLock() },
                                label = {
                                    Text(
                                        text = if (tapState.isLocked) "LOCKED" else "LOCK",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            )
                            OutlinedButton(
                                onClick = {
                                    tapState = tapManager.resetTempo()
                                    delayATimeMs = tapState.delayTimeMs
                                    NativeAudioBridge.setDelayATimeMs(delayATimeMs)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("RESET", color = Color.White, fontSize = 11.sp)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val newDelayMs = tapManager.registerTap()
                                tapState = tapManager.state
                                if (newDelayMs != null) {
                                    delayATimeMs = newDelayMs
                                    NativeAudioBridge.setDelayATimeMs(newDelayMs)
                                }
                            },
                            enabled = !tapState.isLocked,
                            modifier = Modifier
                                .weight(1.2f)
                                .height(46.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = amberGold)
                        ) {
                            Text(
                                text = "TAP TEMPO",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                        }

                        DelaySubdivision.entries.forEach { sub ->
                            val selected = tapState.subdivision == sub
                            Box(
                                modifier = Modifier
                                    .weight(0.65f)
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) pedalBlue else darkCard)
                                    .clickable {
                                        tapState = tapManager.setSubdivision(sub)
                                        delayATimeMs = tapState.delayTimeMs
                                        NativeAudioBridge.setDelayATimeMs(delayATimeMs)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = sub.label,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                // Dual Delay Engine A & B Deck
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isTabA = selectedDelaySubTab == 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isTabA) pedalBlue else darkCard)
                                .border(
                                    width = 1.dp,
                                    color = if (delayAEnabled) ledGreen else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedDelaySubTab = 0 },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (delayAEnabled) "DELAY A • ON" else "DELAY A • OFF",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }

                        val isTabB = selectedDelaySubTab == 1
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isTabB) amberGold else darkCard)
                                .border(
                                    width = 1.dp,
                                    color = if (delayBEnabled) ledGreen else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedDelaySubTab = 1 },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (delayBEnabled) "DELAY B • ON" else "DELAY B • OFF",
                                color = if (isTabB) Color.Black else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }

                    if (selectedDelaySubTab == 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("ENGINE A (PRIMARY ECHO)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Switch(
                                checked = delayAEnabled,
                                onCheckedChange = {
                                    delayAEnabled = it
                                    NativeAudioBridge.setDelayAEnabled(it)
                                }
                            )
                        }

                        ParameterSlider(
                            label = "DELAY A TIME: ${delayATimeMs.roundToInt()} ms",
                            value = delayATimeMs,
                            range = 10f..2400f,
                            accentColor = pedalBlue,
                            onValueChange = {
                                if (!tapState.isLocked) {
                                    delayATimeMs = it
                                    tapState = tapManager.setManualDelayMs(it)
                                    NativeAudioBridge.setDelayATimeMs(it)
                                }
                            }
                        )

                        ParameterSlider(
                            label = "DELAY A FEEDBACK (REPEATS): ${(delayAFeedback * 100).roundToInt()}%",
                            value = delayAFeedback,
                            range = 0f..0.96f,
                            accentColor = pedalBlue,
                            onValueChange = {
                                delayAFeedback = it
                                NativeAudioBridge.setDelayAFeedback(it)
                            }
                        )

                        ParameterSlider(
                            label = "DELAY A LEVEL: ${(delayAMix * 100).roundToInt()}%",
                            value = delayAMix,
                            range = 0f..1.0f,
                            accentColor = pedalBlue,
                            onValueChange = {
                                delayAMix = it
                                NativeAudioBridge.setDelayAMix(it)
                            }
                        )

                        ParameterSlider(
                            label = "ECHO A TONE (WARM ↔ CRISP): ${(delayATone * 100).roundToInt()}%",
                            value = delayATone,
                            range = 0f..1.0f,
                            accentColor = pedalBlue,
                            onValueChange = {
                                delayATone = it
                                NativeAudioBridge.setDelayATone(it)
                            }
                        )

                        ParameterSlider(
                            label = "ECHO A PAN (L ↔ R): ${(delayAPan * 100).roundToInt()}%",
                            value = delayAPan,
                            range = -1.0f..1.0f,
                            accentColor = pedalBlue,
                            onValueChange = {
                                delayAPan = it
                                NativeAudioBridge.setDelayAPan(it)
                            }
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("ENGINE B (HARMONIC / SLAPBACK)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Switch(
                                checked = delayBEnabled,
                                onCheckedChange = {
                                    delayBEnabled = it
                                    NativeAudioBridge.setDelayBEnabled(it)
                                }
                            )
                        }

                        ParameterSlider(
                            label = "DELAY B TIME: ${delayBTimeMs.roundToInt()} ms",
                            value = delayBTimeMs,
                            range = 10f..2400f,
                            accentColor = amberGold,
                            onValueChange = {
                                delayBTimeMs = it
                                NativeAudioBridge.setDelayBTimeMs(it)
                            }
                        )

                        ParameterSlider(
                            label = "DELAY B FEEDBACK (REPEATS): ${(delayBFeedback * 100).roundToInt()}%",
                            value = delayBFeedback,
                            range = 0f..0.96f,
                            accentColor = amberGold,
                            onValueChange = {
                                delayBFeedback = it
                                NativeAudioBridge.setDelayBFeedback(it)
                            }
                        )

                        ParameterSlider(
                            label = "DELAY B LEVEL: ${(delayBMix * 100).roundToInt()}%",
                            value = delayBMix,
                            range = 0f..1.0f,
                            accentColor = amberGold,
                            onValueChange = {
                                delayBMix = it
                                NativeAudioBridge.setDelayBMix(it)
                            }
                        )

                        ParameterSlider(
                            label = "ECHO B TONE (WARM ↔ CRISP): ${(delayBTone * 100).roundToInt()}%",
                            value = delayBTone,
                            range = 0f..1.0f,
                            accentColor = amberGold,
                            onValueChange = {
                                delayBTone = it
                                NativeAudioBridge.setDelayBTone(it)
                            }
                        )

                        ParameterSlider(
                            label = "ECHO B PAN (L ↔ R): ${(delayBPan * 100).roundToInt()}%",
                            value = delayBPan,
                            range = -1.0f..1.0f,
                            accentColor = amberGold,
                            onValueChange = {
                                delayBPan = it
                                NativeAudioBridge.setDelayBPan(it)
                            }
                        )
                    }
                }

                // Ping-Pong Stereo & Global Echo Filter
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("STEREO PING-PONG & ECHO FILTER", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Button(
                            onClick = {
                                pingPong = !pingPong
                                NativeAudioBridge.setPingPong(pingPong)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (pingPong) ledGreen else darkCard
                            )
                        ) {
                            Text(
                                text = if (pingPong) "PING-PONG: ON" else "PING-PONG: OFF",
                                color = if (pingPong) Color.Black else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    ParameterSlider(
                        label = "MASTER ECHO MIX: ${(delayMasterMix * 100).roundToInt()}%",
                        value = delayMasterMix,
                        range = 0f..1.0f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            delayMasterMix = it
                            NativeAudioBridge.setDelayMasterMix(it)
                        }
                    )

                    ParameterSlider(
                        label = "ECHO LOW CUT: ${delayLowCutHz.roundToInt()} Hz",
                        value = delayLowCutHz,
                        range = 20f..800f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            delayLowCutHz = it
                            NativeAudioBridge.setDelayLowCut(it)
                        }
                    )

                    ParameterSlider(
                        label = "ECHO HIGH CUT: ${delayHighCutHz.roundToInt()} Hz",
                        value = delayHighCutHz,
                        range = 1500f..16000f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            delayHighCutHz = it
                            NativeAudioBridge.setDelayHighCut(it)
                        }
                    )

                    ParameterSlider(
                        label = "ECHO STEREO WIDTH: ${(delayStereoWidth * 100).roundToInt()}%",
                        value = delayStereoWidth,
                        range = 0f..1.5f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            delayStereoWidth = it
                            NativeAudioBridge.setDelayStereoWidth(it)
                        }
                    )
                }
            }

            1 -> {
                // ==================== TAB 2: VOCAL EQ, COMPRESSOR & REVERB ====================
                // 3-Band Vocal EQ
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("3-BAND VOCAL EQ (+80Hz CLEAN)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Switch(
                            checked = eqEnabled,
                            onCheckedChange = {
                                eqEnabled = it
                                NativeAudioBridge.setEqEnabled(it)
                            }
                        )
                    }

                    ParameterSlider(
                        label = "LOW WARMTH (180 Hz): ${String.format("%.1f", eqLowGainDb)} dB",
                        value = eqLowGainDb,
                        range = -12f..12f,
                        accentColor = ledGreen,
                        onValueChange = {
                            eqLowGainDb = it
                            NativeAudioBridge.setEqLowGain(it)
                        }
                    )

                    ParameterSlider(
                        label = "MID PRESENCE FREQ: ${eqMidFreqHz.roundToInt()} Hz",
                        value = eqMidFreqHz,
                        range = 600f..5000f,
                        accentColor = ledGreen,
                        onValueChange = {
                            eqMidFreqHz = it
                            NativeAudioBridge.setEqMidFreq(it)
                        }
                    )

                    ParameterSlider(
                        label = "MID PRESENCE GAIN: ${String.format("%.1f", eqMidGainDb)} dB",
                        value = eqMidGainDb,
                        range = -12f..12f,
                        accentColor = ledGreen,
                        onValueChange = {
                            eqMidGainDb = it
                            NativeAudioBridge.setEqMidGain(it)
                        }
                    )

                    ParameterSlider(
                        label = "HIGH CLARITY / AIR (7.5 kHz): ${String.format("%.1f", eqHighGainDb)} dB",
                        value = eqHighGainDb,
                        range = -12f..12f,
                        accentColor = ledGreen,
                        onValueChange = {
                            eqHighGainDb = it
                            NativeAudioBridge.setEqHighGain(it)
                        }
                    )
                }

                // Studio Vocal Compressor
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("STUDIO VOCAL COMPRESSOR", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Switch(
                            checked = compEnabled,
                            onCheckedChange = {
                                compEnabled = it
                                NativeAudioBridge.setCompEnabled(it)
                            }
                        )
                    }

                    ParameterSlider(
                        label = "THRESHOLD: ${String.format("%.1f", compThresholdDb)} dB",
                        value = compThresholdDb,
                        range = -40f..0f,
                        accentColor = amberGold,
                        onValueChange = {
                            compThresholdDb = it
                            NativeAudioBridge.setCompThreshold(it)
                        }
                    )

                    ParameterSlider(
                        label = "RATIO: ${String.format("%.1f", compRatio)} : 1",
                        value = compRatio,
                        range = 1.0f..12.0f,
                        accentColor = amberGold,
                        onValueChange = {
                            compRatio = it
                            NativeAudioBridge.setCompRatio(it)
                        }
                    )

                    ParameterSlider(
                        label = "ATTACK: ${compAttackMs.roundToInt()} ms",
                        value = compAttackMs,
                        range = 1f..80f,
                        accentColor = amberGold,
                        onValueChange = {
                            compAttackMs = it
                            NativeAudioBridge.setCompAttack(it)
                        }
                    )

                    ParameterSlider(
                        label = "RELEASE: ${compReleaseMs.roundToInt()} ms",
                        value = compReleaseMs,
                        range = 20f..500f,
                        accentColor = amberGold,
                        onValueChange = {
                            compReleaseMs = it
                            NativeAudioBridge.setCompRelease(it)
                        }
                    )

                    ParameterSlider(
                        label = "MAKEUP GAIN: +${String.format("%.1f", compMakeupDb)} dB",
                        value = compMakeupDb,
                        range = 0f..18f,
                        accentColor = amberGold,
                        onValueChange = {
                            compMakeupDb = it
                            NativeAudioBridge.setCompMakeup(it)
                        }
                    )
                }

                // Stereo Hall / Plate / Room Reverb
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("STEREO STUDIO REVERB", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
                        val modes = listOf("HALL", "PLATE", "ROOM")
                        modes.forEachIndexed { idx, label ->
                            val selected = reverbMode == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) pedalBlue else darkCard)
                                    .clickable {
                                        reverbMode = idx
                                        NativeAudioBridge.setReverbMode(idx)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    ParameterSlider(
                        label = "REVERB MIX: ${(reverbMix * 100).roundToInt()}%",
                        value = reverbMix,
                        range = 0f..1.0f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            reverbMix = it
                            NativeAudioBridge.setReverbMix(it)
                        }
                    )

                    ParameterSlider(
                        label = "ROOM SIZE / DECAY: ${(reverbRoomSize * 100).roundToInt()}%",
                        value = reverbRoomSize,
                        range = 0f..1.0f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            reverbRoomSize = it
                            NativeAudioBridge.setReverbRoomSize(it)
                        }
                    )

                    ParameterSlider(
                        label = "PRE-DELAY (VOCAL CLARITY): ${reverbPreDelayMs.roundToInt()} ms",
                        value = reverbPreDelayMs,
                        range = 0f..120f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            reverbPreDelayMs = it
                            NativeAudioBridge.setReverbPreDelay(it)
                        }
                    )

                    ParameterSlider(
                        label = "HIGH DAMPING: ${(reverbDamping * 100).roundToInt()}%",
                        value = reverbDamping,
                        range = 0f..1.0f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            reverbDamping = it
                            NativeAudioBridge.setReverbDamping(it)
                        }
                    )

                    ParameterSlider(
                        label = "REVERB LOW CUT: ${reverbLowCutHz.roundToInt()} Hz",
                        value = reverbLowCutHz,
                        range = 20f..600f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            reverbLowCutHz = it
                            NativeAudioBridge.setReverbLowCut(it)
                        }
                    )

                    ParameterSlider(
                        label = "REVERB STEREO WIDTH: ${(reverbWidth * 100).roundToInt()}%",
                        value = reverbWidth,
                        range = 0f..1.5f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            reverbWidth = it
                            NativeAudioBridge.setReverbWidth(it)
                        }
                    )
                }
            }

            2 -> {
                // ==================== TAB 3: NAAT & STUDIO PRESET BANK ====================
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "SAVE CURRENT SETTINGS AS PRESET",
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
                            value = newPresetName,
                            onValueChange = { newPresetName = it },
                            singleLine = true,
                            placeholder = { Text("Preset name (e.g. Live Mehfil)", fontSize = 12.sp) },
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
                                        delayLowCutHz = delayLowCutHz,
                                        delayHighCutHz = delayHighCutHz,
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
                            Text("SAVE", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                        }
                    }

                    Text(
                        text = "FACTORY & SAVED PRESETS (TAP TO LOAD)",
                        color = Color(0xFFA0A8B4),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )

                    allPresets.forEach { preset ->
                        val isSelected = preset.id == activePresetId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) pedalBlue else darkCard)
                                .clickable { applyPreset(preset) }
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
                                    text = if (preset.isFactory) {
                                        "FACTORY • ${preset.delayATimeMs.roundToInt()}ms • FB ${(preset.delayAFeedback * 100).roundToInt()}%"
                                    } else {
                                        "USER SAVED • ${preset.delayATimeMs.roundToInt()}ms"
                                    },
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
                                    Text("DEL", color = Color(0xFFF87171), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            3 -> {
                // ==================== TAB 4: I/O GAIN, AUDIO DEVICES & FOOTSWITCH ====================
                // Master Gain Staging
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("MASTER INPUT & OUTPUT GAIN", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)

                    ParameterSlider(
                        label = "MIC / INTERFACE INPUT GAIN: ${(inputGain * 100).roundToInt()}%",
                        value = inputGain,
                        range = 0f..3.0f,
                        accentColor = ledGreen,
                        onValueChange = {
                            inputGain = it
                            NativeAudioBridge.setInputGain(it)
                        }
                    )

                    ParameterSlider(
                        label = "MASTER OUTPUT LEVEL: ${(outputGain * 100).roundToInt()}%",
                        value = outputGain,
                        range = 0f..1.5f,
                        accentColor = pedalBlue,
                        onValueChange = {
                            outputGain = it
                            NativeAudioBridge.setOutputGain(it)
                        }
                    )
                }

                // USB / Wired Audio Interface Routing
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("AUDIO ROUTING (USB / WIRED)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        OutlinedButton(
                            onClick = {
                                inputDevices = AudioDeviceHelper.getInputDevices(context)
                                outputDevices = AudioDeviceHelper.getOutputDevices(context)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("REFRESH", color = Color.White, fontSize = 11.sp)
                        }
                    }

                    Text("INPUT MICROPHONE / INTERFACE:", color = Color(0xFFA0A8B4), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    inputDevices.forEach { dev ->
                        val selected = selectedInputDeviceId == dev.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) pedalBlue else darkCard)
                                .clickable {
                                    selectedInputDeviceId = dev.id
                                    if (isRunning) startOrRestartAudioEngine()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(dev.label, color = Color.White, fontSize = 12.sp)
                            Text(dev.badge, color = amberGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text("OUTPUT HEADPHONES / LINE OUT:", color = Color(0xFFA0A8B4), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    outputDevices.forEach { dev ->
                        val selected = selectedOutputDeviceId == dev.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) pedalBlue else darkCard)
                                .clickable {
                                    selectedOutputDeviceId = dev.id
                                    if (isRunning) startOrRestartAudioEngine()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(dev.label, color = Color.White, fontSize = 12.sp)
                            Text(dev.badge, color = amberGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Hardware Footswitch / Bluetooth Pedal Binding
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(matteBlackPanel)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("BLUETOOTH / USB FOOTSWITCH", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Last Pedal Key: $lastDetectedKey", color = amberGold, fontSize = 11.sp)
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
                            Text("RESET KEYS", color = Color.White, fontSize = 11.sp)
                        }
                    }

                    // Force recomposition when footswitch bindings update
                    key(footswitchVersion, learningAction) {
                        FootswitchAction.entries.forEach { action ->
                            val isLearningThis = learningAction == action
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(darkCard)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(action.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "Key: ${footswitchHandler.getBoundKeyLabel(action)}",
                                        color = Color(0xFFA0A8B4),
                                        fontSize = 11.sp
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
                                        containerColor = if (isLearningThis) amberGold else pedalBlue
                                    )
                                ) {
                                    Text(
                                        text = if (isLearningThis) "PRESS PEDAL..." else "LEARN",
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
