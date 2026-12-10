package com.ddm.digitaldelaymax.presets

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

// 9 Authentic Modes: Photo 8 Modes + 9th Auto-Ducking Mode
enum class DdmMode(
    val index: Int,
    val dialLabel: String,
    val code: String,
    val hindiName: String,
    val englishName: String,
    val romanName: String,
    val urduName: String,
    val maxTimeMs: Float
) {
    MS_50(0, "50", "50ms", "50ms (शॉर्ट)", "50ms (Tight)", "50ms (Short)", "50ms (شارٹ)", 50f),
    MS_200(1, "200", "200ms", "200ms (तेज़)", "200ms (Crisp)", "200ms (Tez)", "200ms (تیز)", 200f),
    MS_800(2, "800", "800ms", "800ms (क्लासिक)", "800ms (Classic)", "800ms (Classic)", "800ms (کلاسک)", 800f),
    MS_3200(3, "3.2s", "3.2s", "3.2s (लंबा)", "3.2s (Long)", "3.2s (Lamba)", "3.2s (لمبا)", 3200f),
    ANLG(4, "ANLG", "ANALOG", "एनालॉग", "Analog", "Analog", "اینالاگ", 1600f),
    TAPE(5, "TAPE", "TAPE", "टेप इको", "Tape Echo", "Tape Echo", "ٹیپ ایکو", 1600f),
    MOD(6, "MOD", "MOD", "मॉड्यूलेट", "Modulate", "Modulate", "ماڈیولیٹ", 2000f),
    WARM(7, "WARM", "WARM", "वॉर्म नात", "Warm Naat", "Warm Naat", "وارم نعت", 2000f),
    DUCK(8, "DUCK", "DUCK", "डक (ऑटो)", "Auto-Duck", "Auto-Duck", "آٹو ڈک", 2000f);

    companion object {
        fun fromIndex(index: Int): DdmMode {
            return entries.firstOrNull { it.index == index } ?: MS_800
        }
    }
}

// Tempo Rhythm Division for Tap Tempo (1/4, Dotted Pakistani Tarannum, 1/8)
enum class TempoDivision(val index: Int, val label: String, val multiplier: Float) {
    QUARTER(0, "1/4", 1.0f),
    DOTTED(1, "Dotted", 0.75f),
    EIGHTH(2, "1/8", 0.5f);

    companion object {
        fun fromIndex(index: Int): TempoDivision {
            return entries.firstOrNull { it.index == index } ?: QUARTER
        }
    }
}

data class DdmPreset(
    val id: String,
    val name: String,
    val isFactory: Boolean = false,

    // Master Input / Output & Smart Vocal Polish
    val inputGain: Float = 1.25f,
    val outputGain: Float = 1.05f,
    val softVoiceBoost: Float = 0.55f,
    val noiseGateEnabled: Boolean = true,
    val noiseGateThreshDb: Float = -46.0f,
    val deEsserAmount: Float = 0.35f,
    val antiFeedbackEnabled: Boolean = false,
    val vocalShine: Float = 0.38f,

    // 3-Band Vocal EQ
    val eqEnabled: Boolean = true,
    val eqLowGainDb: Float = 1.2f,
    val eqMidFreqHz: Float = 2500.0f,
    val eqMidGainDb: Float = 2.2f,
    val eqHighGainDb: Float = 1.8f,

    // Studio Compressor
    val compEnabled: Boolean = true,
    val compThresholdDb: Float = -19.0f,
    val compRatio: Float = 3.0f,
    val compAttackMs: Float = 10.0f,
    val compReleaseMs: Float = 130.0f,
    val compMakeupDb: Float = 2.2f,

    // Echo 1 (Delay Engine A — 9 Modes)
    val delayAEnabled: Boolean = true,
    val delayAMode: Int = DdmMode.MS_800.index,
    val delayATimeMs: Float = 390.0f,
    val delayAFeedback: Float = 0.56f,
    val delayAMix: Float = 0.82f,
    val delayATone: Float = 0.90f,
    val delayAPan: Float = 0.0f,

    // Echo 2 (Delay Engine B — Dual Echo 2nd Row, Independent 9 Modes)
    val delayBEnabled: Boolean = false,
    val delayBMode: Int = DdmMode.MOD.index,
    val delayBTimeMs: Float = 585.0f,
    val delayBFeedback: Float = 0.46f,
    val delayBMix: Float = 0.56f,
    val delayBTone: Float = 0.88f,
    val delayBPan: Float = 0.16f,

    // Global Delay, Ping-Pong Circular Orbit & Rhythm
    val delayBypass: Boolean = false,
    val pingPong: Boolean = true,
    val delayMasterMix: Float = 0.72f,
    val delayLowCutHz: Float = 20.0f,
    val delayHighCutHz: Float = 19500.0f,
    val delayStereoWidth: Float = 1.24f,
    val orbitDepth: Float = 0.78f,
    val tempoDivision: Int = TempoDivision.QUARTER.index,

    // Stereo Reverb (0 = Hall, 1 = Plate, 2 = Room)
    val reverbEnabled: Boolean = true,
    val reverbMode: Int = 0,
    val reverbRoomSize: Float = 0.76f,
    val reverbDamping: Float = 0.36f,
    val reverbPreDelayMs: Float = 32.0f,
    val reverbLowCutHz: Float = 120.0f,
    val reverbWidth: Float = 1.18f,
    val reverbMix: Float = 0.26f
)

object PresetRepository {
    private const val PREFS_NAME = "ddm_user_presets_prefs"
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"
    private const val KEY_LAST_SESSION = "last_session_state_json"
    private const val SHARE_PREFIX = "DDM_PRESET_V2:"

    val factoryPresets: List<DdmPreset> = listOf(
        DdmPreset(
            id = "factory_swirl_orbit_naat",
            name = "Mehfil-e-Naat (Swirl Orbit)",
            isFactory = true,
            softVoiceBoost = 0.60f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.38f,
            vocalShine = 0.42f,
            eqEnabled = true,
            eqLowGainDb = 1.4f,
            eqMidFreqHz = 2450f,
            eqMidGainDb = 2.4f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.0f,
            compMakeupDb = 2.4f,
            delayAEnabled = true,
            delayAMode = DdmMode.WARM.index,
            delayATimeMs = 395f,
            delayAFeedback = 0.60f,
            delayAMix = 0.85f,
            delayATone = 0.90f,
            delayAPan = 0.0f,
            delayBEnabled = true,
            delayBMode = DdmMode.MOD.index,
            delayBTimeMs = 592f,
            delayBFeedback = 0.46f,
            delayBMix = 0.52f,
            delayBTone = 0.88f,
            delayBPan = 0.14f,
            pingPong = true,
            delayMasterMix = 0.74f,
            delayStereoWidth = 1.28f,
            orbitDepth = 0.85f,
            tempoDivision = TempoDivision.QUARTER.index,
            reverbEnabled = true,
            reverbMode = 0, // Grand Hall
            reverbRoomSize = 0.80f,
            reverbDamping = 0.35f,
            reverbPreDelayMs = 34f,
            reverbMix = 0.28f
        ),
        DdmPreset(
            id = "factory_pakistani_dual_3d",
            name = "Pakistani Mehfil (Dual 3D)",
            isFactory = true,
            softVoiceBoost = 0.62f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -45f,
            deEsserAmount = 0.40f,
            vocalShine = 0.45f,
            eqEnabled = true,
            eqLowGainDb = 1.5f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.5f,
            eqHighGainDb = 2.0f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.2f,
            compMakeupDb = 2.6f,
            delayAEnabled = true,
            delayAMode = DdmMode.MS_800.index,
            delayATimeMs = 380f,
            delayAFeedback = 0.58f,
            delayAMix = 0.84f,
            delayATone = 0.92f,
            delayAPan = -0.10f,
            delayBEnabled = true,
            delayBMode = DdmMode.WARM.index,
            delayBTimeMs = 570f,
            delayBFeedback = 0.48f,
            delayBMix = 0.58f,
            delayBTone = 0.86f,
            delayBPan = 0.10f,
            pingPong = true,
            delayMasterMix = 0.76f,
            delayStereoWidth = 1.32f,
            orbitDepth = 0.88f,
            tempoDivision = TempoDivision.DOTTED.index,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.82f,
            reverbDamping = 0.34f,
            reverbPreDelayMs = 36f,
            reverbMix = 0.30f
        ),
        DdmPreset(
            id = "factory_duck_tarannum",
            name = "Tarannum Auto-Duck (DUCK)",
            isFactory = true,
            softVoiceBoost = 0.55f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.36f,
            vocalShine = 0.40f,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2600f,
            eqMidGainDb = 2.2f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.0f,
            compMakeupDb = 2.2f,
            delayAEnabled = true,
            delayAMode = DdmMode.DUCK.index,
            delayATimeMs = 420f,
            delayAFeedback = 0.64f,
            delayAMix = 0.88f,
            delayATone = 0.92f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.78f,
            delayStereoWidth = 1.26f,
            orbitDepth = 0.78f,
            tempoDivision = TempoDivision.QUARTER.index,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.78f,
            reverbDamping = 0.36f,
            reverbPreDelayMs = 32f,
            reverbMix = 0.28f
        ),
        DdmPreset(
            id = "factory_classic_800",
            name = "BOSS Classic 800ms (Crystal)",
            isFactory = true,
            softVoiceBoost = 0.50f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.32f,
            vocalShine = 0.36f,
            eqEnabled = true,
            eqLowGainDb = 1.0f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.6f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 2.8f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayAMode = DdmMode.MS_800.index,
            delayATimeMs = 390f,
            delayAFeedback = 0.52f,
            delayAMix = 0.80f,
            delayATone = 0.95f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.70f,
            delayStereoWidth = 1.20f,
            orbitDepth = 0.72f,
            reverbEnabled = true,
            reverbMode = 1, // Studio Plate
            reverbRoomSize = 0.72f,
            reverbDamping = 0.38f,
            reverbPreDelayMs = 28f,
            reverbMix = 0.24f
        ),
        DdmPreset(
            id = "factory_modulate_shimmer",
            name = "Modulate Mehfil (MOD)",
            isFactory = true,
            softVoiceBoost = 0.55f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.35f,
            vocalShine = 0.40f,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.0f,
            compMakeupDb = 2.2f,
            delayAEnabled = true,
            delayAMode = DdmMode.MOD.index,
            delayATimeMs = 430f,
            delayAFeedback = 0.58f,
            delayAMix = 0.82f,
            delayATone = 0.92f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.74f,
            delayStereoWidth = 1.32f,
            orbitDepth = 0.84f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.80f,
            reverbDamping = 0.36f,
            reverbPreDelayMs = 32f,
            reverbMix = 0.30f
        ),
        DdmPreset(
            id = "factory_tape_analog_warm",
            name = "Velvet Tape & Analog (TAPE)",
            isFactory = true,
            softVoiceBoost = 0.55f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.35f,
            vocalShine = 0.30f,
            eqEnabled = true,
            eqLowGainDb = 1.8f,
            eqMidFreqHz = 2250f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.2f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 2.8f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayAMode = DdmMode.TAPE.index,
            delayATimeMs = 370f,
            delayAFeedback = 0.54f,
            delayAMix = 0.80f,
            delayATone = 0.84f,
            delayBEnabled = true,
            delayBMode = DdmMode.ANLG.index,
            delayBTimeMs = 555f,
            delayBFeedback = 0.42f,
            delayBMix = 0.48f,
            delayBTone = 0.80f,
            pingPong = true,
            delayMasterMix = 0.72f,
            delayStereoWidth = 1.24f,
            orbitDepth = 0.76f,
            reverbEnabled = true,
            reverbMode = 1,
            reverbRoomSize = 0.70f,
            reverbDamping = 0.42f,
            reverbPreDelayMs = 26f,
            reverbMix = 0.25f
        )
    )

    fun getAllPresets(context: Context): List<DdmPreset> {
        return factoryPresets + loadCustomPresets(context)
    }

    fun loadCustomPresets(context: Context): List<DdmPreset> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawJson = prefs.getString(KEY_CUSTOM_PRESETS, null) ?: return emptyList()
        return try {
            val array = JSONArray(rawJson)
            val result = mutableListOf<DdmPreset>()
            for (i in 0 until array.length()) {
                result.add(fromJson(array.getJSONObject(i)))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCustomPreset(context: Context, preset: DdmPreset) {
        val existing = loadCustomPresets(context).toMutableList()
        existing.removeAll { it.id == preset.id }
        existing.add(preset.copy(isFactory = false))

        val array = JSONArray()
        existing.forEach { array.put(toJson(it)) }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_PRESETS, array.toString())
            .apply()
    }

    fun deleteCustomPreset(context: Context, presetId: String) {
        val existing = loadCustomPresets(context).filterNot { it.id == presetId }
        val array = JSONArray()
        existing.forEach { array.put(toJson(it)) }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_PRESETS, array.toString())
            .apply()
    }

    // ==================== AUTO-SAVE LAST SESSION ====================
    fun saveLastSession(context: Context, state: DdmPreset) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_SESSION, toJson(state).toString())
                .apply()
        } catch (_: Exception) {
        }
    }

    fun loadLastSession(context: Context): DdmPreset? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LAST_SESSION, null) ?: return null
        return try {
            fromJson(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    // ==================== PRESET BACKUP & SHARE (WHATSAPP / CLIPBOARD) ====================
    fun exportPresetToShareCode(preset: DdmPreset): String {
        val json = toJson(preset.copy(isFactory = false)).toString()
        val encoded = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "$SHARE_PREFIX$encoded"
    }

    fun importPresetFromShareCode(rawInput: String): DdmPreset? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val jsonStr = if (trimmed.startsWith(SHARE_PREFIX)) {
                val b64 = trimmed.removePrefix(SHARE_PREFIX).trim()
                String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            } else if (trimmed.contains(SHARE_PREFIX)) {
                val b64 = trimmed.substringAfter(SHARE_PREFIX).trim().split(Regex("\\s+")).first()
                String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            } else {
                trimmed
            }
            val parsed = fromJson(JSONObject(jsonStr))
            parsed.copy(
                id = "imported_${System.currentTimeMillis()}",
                isFactory = false
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun toJson(p: DdmPreset): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("inputGain", p.inputGain.toDouble())
        put("outputGain", p.outputGain.toDouble())
        put("softVoiceBoost", p.softVoiceBoost.toDouble())
        put("noiseGateEnabled", p.noiseGateEnabled)
        put("noiseGateThreshDb", p.noiseGateThreshDb.toDouble())
        put("deEsserAmount", p.deEsserAmount.toDouble())
        put("antiFeedbackEnabled", p.antiFeedbackEnabled)
        put("vocalShine", p.vocalShine.toDouble())

        put("eqEnabled", p.eqEnabled)
        put("eqLowGainDb", p.eqLowGainDb.toDouble())
        put("eqMidFreqHz", p.eqMidFreqHz.toDouble())
        put("eqMidGainDb", p.eqMidGainDb.toDouble())
        put("eqHighGainDb", p.eqHighGainDb.toDouble())

        put("compEnabled", p.compEnabled)
        put("compThresholdDb", p.compThresholdDb.toDouble())
        put("compRatio", p.compRatio.toDouble())
        put("compAttackMs", p.compAttackMs.toDouble())
        put("compReleaseMs", p.compReleaseMs.toDouble())
        put("compMakeupDb", p.compMakeupDb.toDouble())

        put("delayAEnabled", p.delayAEnabled)
        put("delayAMode", p.delayAMode)
        put("delayATimeMs", p.delayATimeMs.toDouble())
        put("delayAFeedback", p.delayAFeedback.toDouble())
        put("delayAMix", p.delayAMix.toDouble())
        put("delayATone", p.delayATone.toDouble())
        put("delayAPan", p.delayAPan.toDouble())

        put("delayBEnabled", p.delayBEnabled)
        put("delayBMode", p.delayBMode)
        put("delayBTimeMs", p.delayBTimeMs.toDouble())
        put("delayBFeedback", p.delayBFeedback.toDouble())
        put("delayBMix", p.delayBMix.toDouble())
        put("delayBTone", p.delayBTone.toDouble())
        put("delayBPan", p.delayBPan.toDouble())

        put("delayBypass", p.delayBypass)
        put("pingPong", p.pingPong)
        put("delayMasterMix", p.delayMasterMix.toDouble())
        put("delayLowCutHz", p.delayLowCutHz.toDouble())
        put("delayHighCutHz", p.delayHighCutHz.toDouble())
        put("delayStereoWidth", p.delayStereoWidth.toDouble())
        put("orbitDepth", p.orbitDepth.toDouble())
        put("tempoDivision", p.tempoDivision)

        put("reverbEnabled", p.reverbEnabled)
        put("reverbMode", p.reverbMode)
        put("reverbRoomSize", p.reverbRoomSize.toDouble())
        put("reverbDamping", p.reverbDamping.toDouble())
        put("reverbPreDelayMs", p.reverbPreDelayMs.toDouble())
        put("reverbLowCutHz", p.reverbLowCutHz.toDouble())
        put("reverbWidth", p.reverbWidth.toDouble())
        put("reverbMix", p.reverbMix.toDouble())
    }

    private fun fromJson(obj: JSONObject): DdmPreset {
        val fallbackMode = obj.optInt("delayMode", DdmMode.MS_800.index).coerceIn(0, 8)
        return DdmPreset(
            id = obj.optString("id", "custom_${System.currentTimeMillis()}"),
            name = obj.optString("name", "Custom Preset"),
            isFactory = false,
            inputGain = obj.optDouble("inputGain", 1.25).toFloat().coerceIn(0f, 3.0f),
            outputGain = obj.optDouble("outputGain", 1.05).toFloat().coerceIn(0f, 1.6f),
            softVoiceBoost = obj.optDouble("softVoiceBoost", 0.55).toFloat().coerceIn(0f, 1f),
            noiseGateEnabled = obj.optBoolean("noiseGateEnabled", true),
            noiseGateThreshDb = obj.optDouble("noiseGateThreshDb", -46.0).toFloat().coerceIn(-60f, -15f),
            deEsserAmount = obj.optDouble("deEsserAmount", 0.35).toFloat().coerceIn(0f, 1f),
            antiFeedbackEnabled = obj.optBoolean("antiFeedbackEnabled", false),
            vocalShine = obj.optDouble("vocalShine", 0.38).toFloat().coerceIn(0f, 1f),
            eqEnabled = obj.optBoolean("eqEnabled", true),
            eqLowGainDb = obj.optDouble("eqLowGainDb", 1.2).toFloat(),
            eqMidFreqHz = obj.optDouble("eqMidFreqHz", 2500.0).toFloat(),
            eqMidGainDb = obj.optDouble("eqMidGainDb", 2.2).toFloat(),
            eqHighGainDb = obj.optDouble("eqHighGainDb", 1.8).toFloat(),
            compEnabled = obj.optBoolean("compEnabled", true),
            compThresholdDb = obj.optDouble("compThresholdDb", -19.0).toFloat(),
            compRatio = obj.optDouble("compRatio", 3.0).toFloat(),
            compAttackMs = obj.optDouble("compAttackMs", 10.0).toFloat(),
            compReleaseMs = obj.optDouble("compReleaseMs", 130.0).toFloat(),
            compMakeupDb = obj.optDouble("compMakeupDb", 2.2).toFloat(),
            delayAEnabled = obj.optBoolean("delayAEnabled", true),
            delayAMode = obj.optInt("delayAMode", fallbackMode).coerceIn(0, 8),
            delayATimeMs = obj.optDouble("delayATimeMs", 390.0).toFloat().coerceIn(1f, 3200f),
            delayAFeedback = obj.optDouble("delayAFeedback", 0.56).toFloat().coerceIn(0f, 0.96f),
            delayAMix = obj.optDouble("delayAMix", 0.82).toFloat().coerceIn(0f, 1f),
            delayATone = obj.optDouble("delayATone", 0.90).toFloat().coerceIn(0f, 1f),
            delayAPan = obj.optDouble("delayAPan", 0.0).toFloat().coerceIn(-1f, 1f),
            delayBEnabled = obj.optBoolean("delayBEnabled", false),
            delayBMode = obj.optInt("delayBMode", DdmMode.MOD.index).coerceIn(0, 8),
            delayBTimeMs = obj.optDouble("delayBTimeMs", 585.0).toFloat().coerceIn(1f, 3200f),
            delayBFeedback = obj.optDouble("delayBFeedback", 0.46).toFloat().coerceIn(0f, 0.96f),
            delayBMix = obj.optDouble("delayBMix", 0.56).toFloat().coerceIn(0f, 1f),
            delayBTone = obj.optDouble("delayBTone", 0.88).toFloat().coerceIn(0f, 1f),
            delayBPan = obj.optDouble("delayBPan", 0.16).toFloat().coerceIn(-1f, 1f),
            delayBypass = obj.optBoolean("delayBypass", false),
            pingPong = obj.optBoolean("pingPong", true),
            delayMasterMix = obj.optDouble("delayMasterMix", 0.72).toFloat().coerceIn(0f, 1f),
            delayLowCutHz = obj.optDouble("delayLowCutHz", 20.0).toFloat(),
            delayHighCutHz = obj.optDouble("delayHighCutHz", 19500.0).toFloat(),
            delayStereoWidth = obj.optDouble("delayStereoWidth", 1.24).toFloat().coerceIn(0f, 1.5f),
            orbitDepth = obj.optDouble("orbitDepth", 0.78).toFloat().coerceIn(0f, 1f),
            tempoDivision = obj.optInt("tempoDivision", 0).coerceIn(0, 2),
            reverbEnabled = obj.optBoolean("reverbEnabled", true),
            reverbMode = obj.optInt("reverbMode", 0).coerceIn(0, 2),
            reverbRoomSize = obj.optDouble("reverbRoomSize", 0.76).toFloat().coerceIn(0f, 1f),
            reverbDamping = obj.optDouble("reverbDamping", 0.36).toFloat().coerceIn(0f, 1f),
            reverbPreDelayMs = obj.optDouble("reverbPreDelayMs", 32.0).toFloat().coerceIn(0f, 120f),
            reverbLowCutHz = obj.optDouble("reverbLowCutHz", 120.0).toFloat(),
            reverbWidth = obj.optDouble("reverbWidth", 1.18).toFloat().coerceIn(0f, 1.5f),
            reverbMix = obj.optDouble("reverbMix", 0.26).toFloat().coerceIn(0f, 1f)
        )
    }
}
