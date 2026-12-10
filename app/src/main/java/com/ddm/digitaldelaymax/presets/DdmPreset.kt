package com.ddm.digitaldelaymax.presets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Dd8Mode(val index: Int, val code: String, val hindiName: String) {
    STANDARD(0, "STANDARD", "स्टैंडर्ड (DD-8)"),
    ANALOG(1, "ANALOG", "एनालॉग"),
    TAPE(2, "TAPE", "टेप इको"),
    MOD(3, "MOD", "मॉड्यूलेट"),
    WARM(4, "WARM", "वॉर्म नात"),
    PLUS_RV(5, "+RV", "इको + रीवर्ब"),
    SHIMMER(6, "SHIMMER", "शिमर"),
    REVERSE(7, "REVERSE", "रिवर्स"),
    GLT(8, "GLT", "ग्लिच (GLT)"),
    WARP(9, "WARP", "वार्प (WARP)"),
    LOOP(10, "LOOP", "लूप (LOOP)");

    companion object {
        fun fromIndex(index: Int): Dd8Mode {
            return entries.firstOrNull { it.index == index } ?: STANDARD
        }
    }
}

data class DdmPreset(
    val id: String,
    val name: String,
    val isFactory: Boolean = false,
    // BOSS DD-8 Mode (0..10)
    val delayMode: Int = 0,
    // Vocal EQ
    val eqEnabled: Boolean = true,
    val eqLowGainDb: Float = 1.0f,
    val eqMidFreqHz: Float = 2500.0f,
    val eqMidGainDb: Float = 2.0f,
    val eqHighGainDb: Float = 1.5f,
    // Studio Compressor
    val compEnabled: Boolean = true,
    val compThresholdDb: Float = -19.0f,
    val compRatio: Float = 3.0f,
    val compAttackMs: Float = 10.0f,
    val compReleaseMs: Float = 130.0f,
    val compMakeupDb: Float = 2.0f,
    // Delay A (Primary DD-8 Engine)
    val delayAEnabled: Boolean = true,
    val delayATimeMs: Float = 390.0f,
    val delayAFeedback: Float = 0.44f,
    val delayAMix: Float = 0.72f,
    val delayATone: Float = 0.92f,
    val delayAPan: Float = 0.0f,
    // Delay B (Dual Harmonic Engine)
    val delayBEnabled: Boolean = false,
    val delayBTimeMs: Float = 585.0f,
    val delayBFeedback: Float = 0.34f,
    val delayBMix: Float = 0.42f,
    val delayBTone: Float = 0.88f,
    val delayBPan: Float = 0.15f,
    // Global Delay & Ping-Pong (Wide open filters = Zero Echo Cut)
    val delayBypass: Boolean = false,
    val pingPong: Boolean = false,
    val delayMasterMix: Float = 0.70f,
    val delayLowCutHz: Float = 20.0f,
    val delayHighCutHz: Float = 19500.0f,
    val delayStereoWidth: Float = 1.15f,
    // Stereo Reverb (0 = Hall, 1 = Plate, 2 = Room)
    val reverbEnabled: Boolean = true,
    val reverbMode: Int = 0,
    val reverbRoomSize: Float = 0.75f,
    val reverbDamping: Float = 0.38f,
    val reverbPreDelayMs: Float = 30.0f,
    val reverbLowCutHz: Float = 120.0f,
    val reverbWidth: Float = 1.15f,
    val reverbMix: Float = 0.28f
)

object PresetRepository {
    private const val PREFS_NAME = "ddm_user_presets_prefs"
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

    val factoryPresets: List<DdmPreset> = listOf(
        DdmPreset(
            id = "factory_dd8_naat_standard",
            name = "DD-8 महफ़िल-ए-नात (Standard)",
            isFactory = true,
            delayMode = Dd8Mode.STANDARD.index,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.2f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.0f,
            compAttackMs = 10f,
            compReleaseMs = 130f,
            compMakeupDb = 2.2f,
            delayAEnabled = true,
            delayATimeMs = 390f,
            delayAFeedback = 0.46f,
            delayAMix = 0.76f,
            delayATone = 0.95f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBTimeMs = 585f,
            delayBFeedback = 0.32f,
            delayBMix = 0.40f,
            delayBTone = 0.90f,
            delayBPan = 0.15f,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.72f,
            delayLowCutHz = 20f,
            delayHighCutHz = 19500f,
            delayStereoWidth = 1.15f,
            reverbEnabled = true,
            reverbMode = 0, // Grand Hall
            reverbRoomSize = 0.76f,
            reverbDamping = 0.38f,
            reverbPreDelayMs = 32f,
            reverbLowCutHz = 120f,
            reverbWidth = 1.15f,
            reverbMix = 0.28f
        ),
        DdmPreset(
            id = "factory_dd8_plus_rv",
            name = "DD-8 +RV (शाही हॉल इको)",
            isFactory = true,
            delayMode = Dd8Mode.PLUS_RV.index,
            eqEnabled = true,
            eqLowGainDb = 1.5f,
            eqMidFreqHz = 2400f,
            eqMidGainDb = 2.5f,
            eqHighGainDb = 2.0f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.2f,
            compAttackMs = 10f,
            compReleaseMs = 125f,
            compMakeupDb = 2.5f,
            delayAEnabled = true,
            delayATimeMs = 410f,
            delayAFeedback = 0.48f,
            delayAMix = 0.78f,
            delayATone = 0.94f,
            delayAPan = -0.10f,
            delayBEnabled = true,
            delayBTimeMs = 615f,
            delayBFeedback = 0.34f,
            delayBMix = 0.42f,
            delayBTone = 0.90f,
            delayBPan = 0.10f,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.74f,
            delayLowCutHz = 20f,
            delayHighCutHz = 19500f,
            delayStereoWidth = 1.20f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.82f,
            reverbDamping = 0.36f,
            reverbPreDelayMs = 36f,
            reverbLowCutHz = 120f,
            reverbWidth = 1.20f,
            reverbMix = 0.38f
        ),
        DdmPreset(
            id = "factory_dd8_modulate",
            name = "DD-8 मॉड्यूलेट तरन्नुम (MOD)",
            isFactory = true,
            delayMode = Dd8Mode.MOD.index,
            eqEnabled = true,
            eqLowGainDb = 1.0f,
            eqMidFreqHz = 2600f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.0f,
            compAttackMs = 10f,
            compReleaseMs = 120f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayATimeMs = 420f,
            delayAFeedback = 0.50f,
            delayAMix = 0.75f,
            delayATone = 0.92f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBypass = false,
            pingPong = true,
            delayMasterMix = 0.72f,
            delayLowCutHz = 20f,
            delayHighCutHz = 19500f,
            delayStereoWidth = 1.30f,
            reverbEnabled = true,
            reverbMode = 1, // Studio Plate
            reverbRoomSize = 0.72f,
            reverbDamping = 0.38f,
            reverbPreDelayMs = 28f,
            reverbLowCutHz = 120f,
            reverbWidth = 1.15f,
            reverbMix = 0.30f
        ),
        DdmPreset(
            id = "factory_dd8_warm_analog",
            name = "DD-8 वॉर्म एनालॉग (WARM)",
            isFactory = true,
            delayMode = Dd8Mode.WARM.index,
            eqEnabled = true,
            eqLowGainDb = 1.8f,
            eqMidFreqHz = 2200f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.2f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 2.8f,
            compAttackMs = 12f,
            compReleaseMs = 130f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayATimeMs = 370f,
            delayAFeedback = 0.45f,
            delayAMix = 0.74f,
            delayATone = 0.85f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.70f,
            delayLowCutHz = 20f,
            delayHighCutHz = 19500f,
            delayStereoWidth = 1.10f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.70f,
            reverbDamping = 0.42f,
            reverbPreDelayMs = 26f,
            reverbLowCutHz = 120f,
            reverbWidth = 1.10f,
            reverbMix = 0.26f
        ),
        DdmPreset(
            id = "factory_dd8_shimmer",
            name = "DD-8 शिमर महफ़िल (SHIMMER)",
            isFactory = true,
            delayMode = Dd8Mode.SHIMMER.index,
            eqEnabled = true,
            eqLowGainDb = 1.0f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 1.8f,
            eqHighGainDb = 1.5f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.0f,
            compAttackMs = 10f,
            compReleaseMs = 120f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayATimeMs = 450f,
            delayAFeedback = 0.52f,
            delayAMix = 0.72f,
            delayATone = 0.90f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBypass = false,
            pingPong = true,
            delayMasterMix = 0.68f,
            delayLowCutHz = 20f,
            delayHighCutHz = 19500f,
            delayStereoWidth = 1.35f,
            reverbEnabled = true,
            reverbMode = 0,
            reverbRoomSize = 0.84f,
            reverbDamping = 0.35f,
            reverbPreDelayMs = 34f,
            reverbLowCutHz = 120f,
            reverbWidth = 1.25f,
            reverbMix = 0.36f
        ),
        DdmPreset(
            id = "factory_dd8_tape_dual",
            name = "DD-8 ड्यूल टेप इको (TAPE)",
            isFactory = true,
            delayMode = Dd8Mode.TAPE.index,
            eqEnabled = true,
            eqLowGainDb = 1.2f,
            eqMidFreqHz = 2400f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.5f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.0f,
            compAttackMs = 10f,
            compReleaseMs = 120f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayATimeMs = 360f,
            delayAFeedback = 0.44f,
            delayAMix = 0.70f,
            delayATone = 0.88f,
            delayAPan = -0.25f,
            delayBEnabled = true,
            delayBTimeMs = 540f,
            delayBFeedback = 0.36f,
            delayBMix = 0.48f,
            delayBTone = 0.85f,
            delayBPan = 0.25f,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.72f,
            delayLowCutHz = 20f,
            delayHighCutHz = 19500f,
            delayStereoWidth = 1.25f,
            reverbEnabled = true,
            reverbMode = 1,
            reverbRoomSize = 0.68f,
            reverbDamping = 0.40f,
            reverbPreDelayMs = 26f,
            reverbLowCutHz = 120f,
            reverbWidth = 1.15f,
            reverbMix = 0.28f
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
                val obj = array.getJSONObject(i)
                result.add(fromJson(obj))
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

    private fun toJson(p: DdmPreset): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("delayMode", p.delayMode)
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
        put("delayATimeMs", p.delayATimeMs.toDouble())
        put("delayAFeedback", p.delayAFeedback.toDouble())
        put("delayAMix", p.delayAMix.toDouble())
        put("delayATone", p.delayATone.toDouble())
        put("delayAPan", p.delayAPan.toDouble())
        put("delayBEnabled", p.delayBEnabled)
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
        put("reverbEnabled", p.reverbEnabled)
        put("reverbMode", p.reverbMode)
        put("reverbRoomSize", p.reverbRoomSize.toDouble())
        put("reverbDamping", p.reverbDamping.toDouble())
        put("reverbPreDelayMs", p.reverbPreDelayMs.toDouble())
        put("reverbLowCutHz", p.reverbLowCutHz.toDouble())
        put("reverbWidth", p.reverbWidth.toDouble())
        put("reverbMix", p.reverbMix.toDouble())
    }

    private fun fromJson(obj: JSONObject): DdmPreset = DdmPreset(
        id = obj.optString("id", "custom_${System.currentTimeMillis()}"),
        name = obj.optString("name", "Custom Preset"),
        isFactory = false,
        delayMode = obj.optInt("delayMode", 0),
        eqEnabled = obj.optBoolean("eqEnabled", true),
        eqLowGainDb = obj.optDouble("eqLowGainDb", 1.0).toFloat(),
        eqMidFreqHz = obj.optDouble("eqMidFreqHz", 2500.0).toFloat(),
        eqMidGainDb = obj.optDouble("eqMidGainDb", 2.0).toFloat(),
        eqHighGainDb = obj.optDouble("eqHighGainDb", 1.5).toFloat(),
        compEnabled = obj.optBoolean("compEnabled", true),
        compThresholdDb = obj.optDouble("compThresholdDb", -19.0).toFloat(),
        compRatio = obj.optDouble("compRatio", 3.0).toFloat(),
        compAttackMs = obj.optDouble("compAttackMs", 10.0).toFloat(),
        compReleaseMs = obj.optDouble("compReleaseMs", 130.0).toFloat(),
        compMakeupDb = obj.optDouble("compMakeupDb", 2.0).toFloat(),
        delayAEnabled = obj.optBoolean("delayAEnabled", true),
        delayATimeMs = obj.optDouble("delayATimeMs", 390.0).toFloat(),
        delayAFeedback = obj.optDouble("delayAFeedback", 0.44).toFloat(),
        delayAMix = obj.optDouble("delayAMix", 0.72).toFloat(),
        delayATone = obj.optDouble("delayATone", 0.92).toFloat(),
        delayAPan = obj.optDouble("delayAPan", 0.0).toFloat(),
        delayBEnabled = obj.optBoolean("delayBEnabled", false),
        delayBTimeMs = obj.optDouble("delayBTimeMs", 585.0).toFloat(),
        delayBFeedback = obj.optDouble("delayBFeedback", 0.34).toFloat(),
        delayBMix = obj.optDouble("delayBMix", 0.42).toFloat(),
        delayBTone = obj.optDouble("delayBTone", 0.88).toFloat(),
        delayBPan = obj.optDouble("delayBPan", 0.15).toFloat(),
        delayBypass = obj.optBoolean("delayBypass", false),
        pingPong = obj.optBoolean("pingPong", false),
        delayMasterMix = obj.optDouble("delayMasterMix", 0.70).toFloat(),
        delayLowCutHz = obj.optDouble("delayLowCutHz", 20.0).toFloat(),
        delayHighCutHz = obj.optDouble("delayHighCutHz", 19500.0).toFloat(),
        delayStereoWidth = obj.optDouble("delayStereoWidth", 1.15).toFloat(),
        reverbEnabled = obj.optBoolean("reverbEnabled", true),
        reverbMode = obj.optInt("reverbMode", 0),
        reverbRoomSize = obj.optDouble("reverbRoomSize", 0.75).toFloat(),
        reverbDamping = obj.optDouble("reverbDamping", 0.38).toFloat(),
        reverbPreDelayMs = obj.optDouble("reverbPreDelayMs", 30.0).toFloat(),
        reverbLowCutHz = obj.optDouble("reverbLowCutHz", 120.0).toFloat(),
        reverbWidth = obj.optDouble("reverbWidth", 1.15).toFloat(),
        reverbMix = obj.optDouble("reverbMix", 0.28).toFloat()
    )
}
