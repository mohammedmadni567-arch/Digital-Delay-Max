package com.ddm.digitaldelaymax

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Phase1EngineScreen()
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
fun Phase1EngineScreen() {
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

    var isRunning by remember { mutableStateOf(false) }
    var sampleRate by remember { mutableIntStateOf(0) }
    var burstFrames by remember { mutableIntStateOf(0) }
    var inputGain by remember { mutableFloatStateOf(1.0f) }
    var outputGain by remember { mutableFloatStateOf(1.0f) }
    var bypass by remember { mutableStateOf(false) }
    var inputPeak by remember { mutableFloatStateOf(0f) }
    var outputPeak by remember { mutableFloatStateOf(0f) }
    var isClipping by remember { mutableStateOf(false) }

    // Live meter polling (UI thread only - never blocks C++ audio thread)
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
    val pedalBlue = Color(0xFF1E6BF1)
    val ledRed = Color(0xFFFF2B2B)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(creamEnclosure)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hardware Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(matteBlackPanel)
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "DDM",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "DIGITAL DELAY MAX • PHASE 1 CORE",
                        color = Color(0xFFA0A8B4),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Red Status LED
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) ledRed else Color(0xFF421616))
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = if (isRunning) {
                    "ENGINE ACTIVE • $sampleRate Hz • BURST $burstFrames FRAMES"
                } else {
                    "ENGINE STOPPED • USE WIRED HEADPHONES FOR LIVE TEST"
                },
                color = if (isRunning) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Control Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(matteBlackPanel)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "INPUT GAIN: ${(inputGain * 100).toInt()}%",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Slider(
                value = inputGain,
                onValueChange = {
                    inputGain = it
                    NativeAudioBridge.setInputGain(it)
                },
                valueRange = 0f..3.0f,
                colors = SliderDefaults.colors(
                    thumbColor = pedalBlue,
                    activeTrackColor = pedalBlue
                )
            )

            Text(
                text = "OUTPUT LEVEL: ${(outputGain * 100).toInt()}%",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Slider(
                value = outputGain,
                onValueChange = {
                    outputGain = it
                    NativeAudioBridge.setOutputGain(it)
                },
                valueRange = 0f..1.5f,
                colors = SliderDefaults.colors(
                    thumbColor = pedalBlue,
                    activeTrackColor = pedalBlue
                )
            )

            // Live Meters
            Text(text = "INPUT PEAK", color = Color(0xFFA0A8B4), fontSize = 11.sp)
            LinearProgressIndicator(
                progress = { inputPeak.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp)),
                color = Color(0xFF22C55E),
                trackColor = Color(0xFF2B2F36)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "OUTPUT PEAK", color = Color(0xFFA0A8B4), fontSize = 11.sp)
                Text(
                    text = if (isClipping) "CLIP!" else "SAFE",
                    color = if (isClipping) ledRed else Color(0xFF4ADE80),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            LinearProgressIndicator(
                progress = { outputPeak.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp)),
                color = if (isClipping) ledRed else pedalBlue,
                trackColor = Color(0xFF2B2F36)
            )
        }

        // Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    if (!hasMicPermission) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else if (!isRunning) {
                        val started = NativeAudioBridge.startEngine(0, 0, 0)
                        if (started) {
                            isRunning = true
                            sampleRate = NativeAudioBridge.getActualSampleRate()
                            burstFrames = NativeAudioBridge.getFramesPerBurst()
                        }
                    } else {
                        NativeAudioBridge.stopEngine()
                        isRunning = false
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRunning) ledRed else pedalBlue
                )
            ) {
                Text(
                    text = when {
                        !hasMicPermission -> "ALLOW MIC"
                        isRunning -> "STOP ENGINE"
                        else -> "START ENGINE"
                    },
                    fontWeight = FontWeight.Bold
                )
            }

            Button(
                onClick = {
                    bypass = !bypass
                    NativeAudioBridge.setBypass(bypass)
                },
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (bypass) Color(0xFF475569) else matteBlackPanel
                )
            ) {
                Text(
                    text = if (bypass) "BYPASS: ON" else "BYPASS: OFF",
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}
