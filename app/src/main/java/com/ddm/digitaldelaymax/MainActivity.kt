package com.ddm.digitaldelaymax

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import com.ddm.digitaldelaymax.audio.NativeAudioBridge
import com.ddm.digitaldelaymax.presets.DelaySubdivision
import com.ddm.digitaldelaymax.presets.TapTempoManager
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Phase2DualDelayScreen()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (NativeAudioBridge.isRunning()) {
            NativeAudioBridge.stopEngine()
        }
    }
}

@Composable
fun Phase2DualDelayScreen() {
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
    var inputPeak by remember { mutableFloatStateOf(0f) }
    var outputPeak by remember { mutableFloatStateOf(0f) }
    var isClipping by remember { mutableStateOf(false) }

    // Tap Tempo Manager
    val tapManager = remember { TapTempoManager(minDelayMs = 10f, maxDelayMs = 2400f, defaultDelayMs = 380f) }
    var tapState by remember { mutableStateOf(tapManager.state) }

    // Global Delay & Ping-Pong States
    var delayBypass by remember { mutableStateOf(false) }
    var pingPong by remember { mutableStateOf(false) }
    var delayMasterMix by remember { mutableFloatStateOf(0.50f) }
    var delayLowCutHz by remember { mutableFloatStateOf(110f) }
    var delayHighCutHz by remember { mutableFloatStateOf(7200f) }
    var delayStereoWidth by remember { mutableFloatStateOf(1.0f) }

    // Delay Engine A States
    var delayAEnabled by remember { mutableStateOf(true) }
    var delayATimeMs by remember { mutableFloatStateOf(380f) }
    var delayAFeedback by remember { mutableFloatStateOf(0.38f) }
    var delayAMix by remember { mutableFloatStateOf(0.50f) }
    var delayATone by remember { mutableFloatStateOf(0.45f) }
    var delayAPan by remember { mutableFloatStateOf(-0.15f) }

    // Delay Engine B States
    var delayBEnabled by remember { mutableStateOf(false) }
    var delayBTimeMs by remember { mutableFloatStateOf(570f) }
    var delayBFeedback by remember { mutableFloatStateOf(0.32f) }
    var delayBMix by remember { mutableFloatStateOf(0.40f) }
    var delayBTone by remember { mutableFloatStateOf(0.40f) }
    var delayBPan by remember { mutableFloatStateOf(0.15f) }

    // Active Delay Tab (0 = Engine A, 1 = Engine B)
    var selectedEngineTab by remember { mutableIntStateOf(0) }

    fun syncAllParametersToNative() {
        NativeAudioBridge.setInputGain(inputGain)
        NativeAudioBridge.setOutputGain(outputGain)
        NativeAudioBridge.setBypass(globalBypass)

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
    }

    // Live meter polling (UI thread only)
    LaunchedEffect(isRunning) {
        while (isRunning) {
            inputPeak = NativeAudioBridge.getInputPeak()
            outputPeak = NativeAudioBridge.getOutputPeak()
            isClipping = NativeAudioBridge.isClipping()
            delay(40)
        }
        inputPeak = 0f
        outputPeak = 0f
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
        // 1. Hardware Header & Engine Status
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(matteBlackPanel)
                .padding(14.dp)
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
                    Text(
                        text = "PHASE 2 • DUAL DELAY A/B + PING-PONG DSP",
                        color = Color(0xFFA0A8B4),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) ledRed else Color(0xFF421616))
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (isRunning) {
                    "LIVE • $sampleRate Hz • BURST $burstFrames FRAMES"
                } else {
                    "STOPPED • CONNECT WIRED HEADPHONES TO MONITOR"
                },
                color = if (isRunning) ledGreen else Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Start/Stop + Global Bypass + Panic Clear
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (!hasMicPermission) {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else if (!isRunning) {
                            if (NativeAudioBridge.startEngine(0, 0, 0)) {
                                isRunning = true
                                sampleRate = NativeAudioBridge.getActualSampleRate()
                                burstFrames = NativeAudioBridge.getFramesPerBurst()
                                syncAllParametersToNative()
                            }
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
                        text = if (globalBypass) "BYPASSED" else "ACTIVE",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (globalBypass) Color.Black else Color.White
                    )
                }

                Button(
                    onClick = { NativeAudioBridge.clearDelayBuffers() },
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
        }

        // 2. Tap Tempo & BPM Hardware Deck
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
                        .height(48.dp),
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
                            .height(48.dp)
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

        // 3. Dual Delay Engine A & Engine B Control Deck
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(matteBlackPanel)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Engine A / Engine B Selector Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isTabA = selectedEngineTab == 0
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isTabA) pedalBlue else darkCard)
                        .border(
                            width = 1.dp,
                            color = if (delayAEnabled) ledGreen else Color.Transparent,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable { selectedEngineTab = 0 },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (delayAEnabled) "DELAY A • ON" else "DELAY A • OFF",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                val isTabB = selectedEngineTab == 1
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isTabB) amberGold else darkCard)
                        .border(
                            width = 1.dp,
                            color = if (delayBEnabled) ledGreen else Color.Transparent,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable { selectedEngineTab = 1 },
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

            if (selectedEngineTab == 0) {
                // DELAY ENGINE A CONTROLS
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ENGINE A (PRIMARY ECHO)",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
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
                // DELAY ENGINE B CONTROLS
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ENGINE B (HARMONIC / SLAPBACK)",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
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

        // 4. Ping-Pong Stereo & Echo Tone Shaping Panel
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
                Text(
                    text = "STEREO PING-PONG & ECHO FILTER",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )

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
                label = "ECHO LOW CUT (MUD REMOVE): ${delayLowCutHz.roundToInt()} Hz",
                value = delayLowCutHz,
                range = 20f..800f,
                accentColor = pedalBlue,
                onValueChange = {
                    delayLowCutHz = it
                    NativeAudioBridge.setDelayLowCut(it)
                }
            )

            ParameterSlider(
                label = "ECHO HIGH CUT (WARMTH): ${delayHighCutHz.roundToInt()} Hz",
                value = delayHighCutHz,
                range = 1500f..16000f,
                accentColor = pedalBlue,
                onValueChange = {
                    delayHighCutHz = it
                    NativeAudioBridge.setDelayHighCut(it)
                }
            )

            ParameterSlider(
                label = "STEREO WIDTH: ${(delayStereoWidth * 100).roundToInt()}%",
                value = delayStereoWidth,
                range = 0f..1.5f,
                accentColor = pedalBlue,
                onValueChange = {
                    delayStereoWidth = it
                    NativeAudioBridge.setDelayStereoWidth(it)
                }
            )
        }

        // 5. Gain Staging & Live Metering
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(matteBlackPanel)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ParameterSlider(
                label = "MIC INPUT GAIN: ${(inputGain * 100).roundToInt()}%",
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

            Text(text = "INPUT PEAK", color = Color(0xFFA0A8B4), fontSize = 11.sp)
            LinearProgressIndicator(
                progress = { inputPeak.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = ledGreen,
                trackColor = Color(0xFF2B2F36)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "OUTPUT PEAK", color = Color(0xFFA0A8B4), fontSize = 11.sp)
                Text(
                    text = if (isClipping) "CLIPPING!" else "CLEAN HEADROOM",
                    color = if (isClipping) ledRed else ledGreen,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            LinearProgressIndicator(
                progress = { outputPeak.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (isClipping) ledRed else pedalBlue,
                trackColor = Color(0xFF2B2F36)
            )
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
