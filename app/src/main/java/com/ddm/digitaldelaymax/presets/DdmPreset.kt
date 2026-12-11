package com.ddm.digitaldelaymax.presets

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

// 9 Authentic BOSS DD-Style Modes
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

data class DdmPreset(
    val id: String,
    val name: String,
    val isFactory: Boolean = false,

    // Master Input / Output & Clean Vocal Conditioning
    val inputGain: Float = 1.20f,
    val outputGain: Float = 1.15f,
    val softVoiceBoost: Float = 0.45f,
    val noiseGateEnabled: Boolean = true,
    val noiseGateThreshDb: Float = -46.0f,
    val deEsserAmount: Float = 0.30f,
    val antiFeedbackEnabled: Boolean = false,
    val vocalShine: Float = 0.35f,

    // 3-Band Vocal EQ
    val eqEnabled: Boolean = true,
    val eqLowGainDb: Float = 1.2f,
    val eqMidFreqHz: Float = 2500.0f,
    val eqMidGainDb: Float = 2.0f,
    val eqHighGainDb: Float = 1.5f,

    // Studio Compressor
    val compEnabled: Boolean = true,
    val compThresholdDb: Float = -20.0f,
    val compRatio: Float = 2.8f,
    val compAttackMs: Float = 12.0f,
    val compReleaseMs: Float = 140.0f,
    val compMakeupDb: Float = 2.0f,

    // Echo 1 (Delay Engine A — Full 1.0f Channel Gain for Real BOSS Loudness)
    val delayAEnabled: Boolean = true,
    val delayAMode: Int = DdmMode.MS_800.index,
    val delayATimeMs: Float = 390.0f,
    val delayAFeedback: Float = 0.48f,
    val delayAMix: Float = 1.0f,
    val delayATone: Float = 0.88f,
    val delayAPan: Float = 0.0f,

    // Echo 2 (Delay Engine B — Only Active When DUAL Is Turned ON)
    val delayBEnabled: Boolean = false,
    val delayBMode: Int = DdmMode.WARM.index,
    val delayBTimeMs: Float = 585.0f,
    val delayBFeedback: Float = 0.42f,
    val delayBMix: Float = 0.55f,
    val delayBTone: Float = 0.85f,
    val delayBPan: Float = 0.0f,

    // Global Delay & Crisp L <-> R Ping-Pong
    val delayBypass: Boolean = false,
    val pingPong: Boolean = true,
    val delayMasterMix: Float = 0.52f,
    val delayLowCutHz: Float = 20.0f,
    val delayHighCutHz: Float = 19500.0f,
    val delayStereoWidth: Float = 1.05f,
    val orbitDepth: Float = 0.85f,

    // Stereo Reverb (0 = Hall, 1 = Plate, 2 = Room)
    val reverbEnabled: Boolean = true,
    val reverbMode: Int = 0,
    val reverbRoomSize: Float = 0.72f,
    val reverbDamping: Float = 0.38f,
    val reverbPreDelayMs: Float = 28.0f,
    val reverbLowCutHz: Float = 130.0f,
    val reverbWidth: Float = 1.10f,
    val reverbMix: Float = 0.22f
)

object PresetRepository {
    private const val PREFS_NAME = "ddm_user_presets_prefs"
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"
    private const val SHARE_PREFIX = "DDM_PRESET_V2:"

    val factoryPresets: List<DdmPreset> = listOf(
        DdmPreset(
            id = "factory_boss_dd6_classic",
            name = "BOSS DD-6 Classic (800ms)",
            isFactory = true,
            inputGain = 1.20f,
            outputGain = 1.15f,
            softVoiceBoost = 0.45f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.30f,
            vocalShine = 0.35f,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.5f,
            compEnabled = true,
            compThresholdDb = -20f,
            compRatio = 2.8f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayAMode = DdmMode.MS_800.index,
            delayATimeMs = 390f,
            delayAFeedback = 0.48f,
            delayAMix = 1.0f,
            delayATone = 0.90f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.52f,
            delayStereoWidth = 1.05f,
            orbitDepth = 0.85f,
            reverbEnabled = true,
            reverbMode = 0, // Hall
            reverbRoomSize = 0.72f,
            reverbDamping = 0.38f,
            reverbPreDelayMs = 28f,
            reverbMix = 0.22f
        ),
        DdmPreset(
            id = "factory_mehfil_warm_naat",
            name = "Mehfil-e-Naat (Warm DD-6)",
            isFactory = true,
            inputGain = 1.22f,
            outputGain = 1.15f,
            softVoiceBoost = 0.48f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.32f,
            vocalShine = 0.38f,
            eqEnabled = true,
            eqLowGainDb = 1.4f,
            eqMidFreqHz = 2450f,
            eqMidGainDb = 2.2f,
            eqHighGainDb = 1.6f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.0f,
            compMakeupDb = 2.2f,
            delayAEnabled = true,
            delayAMode = DdmMode.WARM.index,
            delayATimeMs = 405f,
            delayAFeedback = 0.50f,
            delayAMix = 1.0f,
            delayATone = 0.88f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.55f,
            delayStereoWidth = 1.06f,
            orbitDepth = 0.86f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.76f,
            reverbDamping = 0.36f,
            reverbPreDelayMs = 32f,
            reverbMix = 0.25f
        ),
        DdmPreset(
            id = "factory_pakistani_dual_3d",
            name = "Pakistani Mehfil (Dual 3D)",
            isFactory = true,
            inputGain = 1.22f,
            outputGain = 1.15f,
            softVoiceBoost = 0.48f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -45f,
            deEsserAmount = 0.32f,
            vocalShine = 0.40f,
            eqEnabled = true,
            eqLowGainDb = 1.4f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.2f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.0f,
            compMakeupDb = 2.2f,
            delayAEnabled = true,
            delayAMode = DdmMode.MS_800.index,
            delayATimeMs = 380f,
            delayAFeedback = 0.47f,
            delayAMix = 1.0f,
            delayATone = 0.90f,
            delayBEnabled = true,
            delayBMode = DdmMode.WARM.index,
            delayBTimeMs = 570f,
            delayBFeedback = 0.42f,
            delayBMix = 0.52f,
            delayBTone = 0.84f,
            pingPong = true,
            delayMasterMix = 0.52f,
            delayStereoWidth = 1.08f,
            orbitDepth = 0.88f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.78f,
            reverbDamping = 0.35f,
            reverbPreDelayMs = 34f,
            reverbMix = 0.26f
        ),
        DdmPreset(
            id = "factory_duck_tarannum",
            name = "Tarannum Auto-Duck (DUCK)",
            isFactory = true,
            inputGain = 1.20f,
            outputGain = 1.15f,
            softVoiceBoost = 0.45f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.30f,
            vocalShine = 0.36f,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2600f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.6f,
            compEnabled = true,
            compThresholdDb = -20f,
            compRatio = 2.8f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayAMode = DdmMode.DUCK.index,
            delayATimeMs = 415f,
            delayAFeedback = 0.52f,
            delayAMix = 1.0f,
            delayATone = 0.90f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.58f,
            delayStereoWidth = 1.05f,
            orbitDepth = 0.85f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.74f,
            reverbDamping = 0.36f,
            reverbPreDelayMs = 30f,
            reverbMix = 0.24f
        ),
        DdmPreset(
            id = "factory_modulate_shimmer",
            name = "BOSS Modulate Shimmer (MOD)",
            isFactory = true,
            inputGain = 1.20f,
            outputGain = 1.15f,
            softVoiceBoost = 0.45f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.30f,
            vocalShine = 0.36f,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.6f,
            compEnabled = true,
            compThresholdDb = -20f,
            compRatio = 2.8f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayAMode = DdmMode.MOD.index,
            delayATimeMs = 420f,
            delayAFeedback = 0.50f,
            delayAMix = 1.0f,
            delayATone = 0.90f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.54f,
            delayStereoWidth = 1.08f,
            orbitDepth = 0.85f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.76f,
            reverbDamping = 0.36f,
            reverbPreDelayMs = 30f,
            reverbMix = 0.26f
        ),
        DdmPreset(
            id = "factory_tape_analog_warm",
            name = "Space Tape Echo (TAPE)",
            isFactory = true,
            inputGain = 1.20f,
            outputGain = 1.15f,
            softVoiceBoost = 0.45f,
            noiseGateEnabled = true,
            noiseGateThreshDb = -46f,
            deEsserAmount = 0.30f,
            vocalShine = 0.28f,
            eqEnabled = true,
            eqLowGainDb = 1.6f,
            eqMidFreqHz = 2250f,
            eqMidGainDb = 1.8f,
            eqHighGainDb = 1.2f,
            compEnabled = true,
            compThresholdDb = -20f,
            compRatio = 2.8f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayAMode = DdmMode.TAPE.index,
            delayATimeMs = 375f,
            delayAFeedback = 0.48f,
            delayAMix = 1.0f,
            delayATone = 0.84f,
            delayBEnabled = false,
            pingPong = true,
            delayMasterMix = 0.54f,
            delayStereoWidth = 1.05f,
            orbitDepth = 0.84f,
            reverbEnabled = true,
            reverbMode = 1, // Plate
            reverbRoomSize = 0.70f,
            reverbDamping = 0.40f,
            reverbPreDelayMs = 26f,
            reverbMix = 0.24f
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
        put("delayAMix", 1.0)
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
            inputGain = obj.optDouble("inputGain", 1.20).toFloat().coerceIn(0f, 3.0f),
            outputGain = obj.optDouble("outputGain", 1.15).toFloat().coerceIn(0f, 2.0f),
            softVoiceBoost = obj.optDouble("softVoiceBoost", 0.45).toFloat().coerceIn(0f, 1f),
            noiseGateEnabled = obj.optBoolean("noiseGateEnabled", true),
            noiseGateThreshDb = obj.optDouble("noiseGateThreshDb", -46.0).toFloat().coerceIn(-60f, -15f),
            deEsserAmount = obj.optDouble("deEsserAmount", 0.30).toFloat().coerceIn(0f, 1f),
            antiFeedbackEnabled = obj.optBoolean("antiFeedbackEnabled", false),
            vocalShine = obj.optDouble("vocalShine", 0.35).toFloat().coerceIn(0f, 1f),
            eqEnabled = obj.optBoolean("eqEnabled", true),
            eqLowGainDb = obj.optDouble("eqLowGainDb", 1.2).toFloat(),
            eqMidFreqHz = obj.optDouble("eqMidFreqHz", 2500.0).toFloat(),
            eqMidGainDb = obj.optDouble("eqMidGainDb", 2.0).toFloat(),
            eqHighGainDb = obj.optDouble("eqHighGainDb", 1.5).toFloat(),
            compEnabled = obj.optBoolean("compEnabled", true),
            compThresholdDb = obj.optDouble("compThresholdDb", -20.0).toFloat(),
            compRatio = obj.optDouble("compRatio", 2.8).toFloat(),
            compAttackMs = obj.optDouble("compAttackMs", 12.0).toFloat(),
            compReleaseMs = obj.optDouble("compReleaseMs", 140.0).toFloat(),
            compMakeupDb = obj.optDouble("compMakeupDb", 2.0).toFloat(),
            delayAEnabled = obj.optBoolean("delayAEnabled", true),
            delayAMode = obj.optInt("delayAMode", fallbackMode).coerceIn(0, 8),
            delayATimeMs = obj.optDouble("delayATimeMs", 390.0).toFloat().coerceIn(1f, 3200f),
            delayAFeedback = obj.optDouble("delayAFeedback", 0.48).toFloat().coerceIn(0f, 0.96f),
            delayAMix = 1.0f,
            delayATone = obj.optDouble("delayATone", 0.88).toFloat().coerceIn(0f, 1f),
            delayAPan = obj.optDouble("delayAPan", 0.0).toFloat().coerceIn(-1f, 1f),
            delayBEnabled = obj.optBoolean("delayBEnabled", false),
            delayBMode = obj.optInt("delayBMode", DdmMode.WARM.index).coerceIn(0, 8),
            delayBTimeMs = obj.optDouble("delayBTimeMs", 585.0).toFloat().coerceIn(1f, 3200f),
            delayBFeedback = obj.optDouble("delayBFeedback", 0.42).toFloat().coerceIn(0f, 0.96f),
            delayBMix = obj.optDouble("delayBMix", 0.55).toFloat().coerceIn(0f, 1f),
            delayBTone = obj.optDouble("delayBTone", 0.85).toFloat().coerceIn(0f, 1f),
            delayBPan = obj.optDouble("delayBPan", 0.0).toFloat().coerceIn(-1f, 1f),
            delayBypass = obj.optBoolean("delayBypass", false),
            pingPong = obj.optBoolean("pingPong", true),
            delayMasterMix = obj.optDouble("delayMasterMix", 0.52).toFloat().coerceIn(0f, 1f),
            delayLowCutHz = obj.optDouble("delayLowCutHz", 20.0).toFloat(),
            delayHighCutHz = obj.optDouble("delayHighCutHz", 19500.0).toFloat(),
            delayStereoWidth = obj.optDouble("delayStereoWidth", 1.05).toFloat().coerceIn(0f, 1.5f),
            orbitDepth = obj.optDouble("orbitDepth", 0.85).toFloat().coerceIn(0f, 1f),
            reverbEnabled = obj.optBoolean("reverbEnabled", true),
            reverbMode = obj.optInt("reverbMode", 0).coerceIn(0, 2),
            reverbRoomSize = obj.optDouble("reverbRoomSize", 0.72).toFloat().coerceIn(0f, 1f),
            reverbDamping = obj.optDouble("reverbDamping", 0.38).toFloat().coerceIn(0f, 1f),
            reverbPreDelayMs = obj.optDouble("reverbPreDelayMs", 28.0).toFloat().coerceIn(0f, 120f),
            reverbLowCutHz = obj.optDouble("reverbLowCutHz", 130.0).toFloat(),
            reverbWidth = obj.optDouble("reverbWidth", 1.10).toFloat().coerceIn(0f, 1.5f),
            reverbMix = obj.optDouble("reverbMix", 0.22).toFloat().coerceIn(0f, 1f)
        )
    }
}
