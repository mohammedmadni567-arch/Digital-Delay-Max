package com.ddm.digitaldelaymax.presets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class DdmPreset(
    val id: String,
    val name: String,
    val isFactory: Boolean = false,
    // Vocal EQ
    val eqEnabled: Boolean = true,
    val eqLowGainDb: Float = 0.0f,
    val eqMidFreqHz: Float = 2400.0f,
    val eqMidGainDb: Float = 1.5f,
    val eqHighGainDb: Float = 1.0f,
    // Studio Compressor
    val compEnabled: Boolean = true,
    val compThresholdDb: Float = -18.0f,
    val compRatio: Float = 3.0f,
    val compAttackMs: Float = 12.0f,
    val compReleaseMs: Float = 120.0f,
    val compMakeupDb: Float = 2.0f,
    // Delay A
    val delayAEnabled: Boolean = true,
    val delayATimeMs: Float = 380.0f,
    val delayAFeedback: Float = 0.38f,
    val delayAMix: Float = 0.50f,
    val delayATone: Float = 0.45f,
    val delayAPan: Float = -0.15f,
    // Delay B
    val delayBEnabled: Boolean = false,
    val delayBTimeMs: Float = 570.0f,
    val delayBFeedback: Float = 0.30f,
    val delayBMix: Float = 0.35f,
    val delayBTone: Float = 0.40f,
    val delayBPan: Float = 0.15f,
    // Global Delay & Ping-Pong
    val delayBypass: Boolean = false,
    val pingPong: Boolean = false,
    val delayMasterMix: Float = 0.50f,
    val delayLowCutHz: Float = 110.0f,
    val delayHighCutHz: Float = 7200.0f,
    val delayStereoWidth: Float = 1.0f,
    // Stereo Reverb (0 = Hall, 1 = Plate, 2 = Room)
    val reverbEnabled: Boolean = true,
    val reverbMode: Int = 0,
    val reverbRoomSize: Float = 0.72f,
    val reverbDamping: Float = 0.45f,
    val reverbPreDelayMs: Float = 28.0f,
    val reverbLowCutHz: Float = 140.0f,
    val reverbWidth: Float = 1.0f,
    val reverbMix: Float = 0.32f
)

object PresetRepository {
    private const val PREFS_NAME = "ddm_user_presets_prefs"
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

    val factoryPresets: List<DdmPreset> = listOf(
        DdmPreset(
            id = "factory_mehfil_naat",
            name = "Mehfil-e-Naat Classic",
            isFactory = true,
            eqEnabled = true,
            eqLowGainDb = 1.5f,
            eqMidFreqHz = 2500f,
            eqMidGainDb = 2.5f,
            eqHighGainDb = 1.5f,
            compEnabled = true,
            compThresholdDb = -19f,
            compRatio = 3.2f,
            compAttackMs = 10f,
            compReleaseMs = 130f,
            compMakeupDb = 2.5f,
            delayAEnabled = true,
            delayATimeMs = 390f,
            delayAFeedback = 0.40f,
            delayAMix = 0.52f,
            delayATone = 0.42f,
            delayAPan = -0.15f,
            delayBEnabled = true,
            delayBTimeMs = 585f,
            delayBFeedback = 0.28f,
            delayBMix = 0.30f,
            delayBTone = 0.35f,
            delayBPan = 0.15f,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.52f,
            delayLowCutHz = 130f,
            delayHighCutHz = 6500f,
            delayStereoWidth = 1.1f,
            reverbEnabled = true,
            reverbMode = 0, // Grand Hall
            reverbRoomSize = 0.78f,
            reverbDamping = 0.42f,
            reverbPreDelayMs = 34f,
            reverbLowCutHz = 160f,
            reverbWidth = 1.15f,
            reverbMix = 0.36f
        ),
        DdmPreset(
            id = "factory_studio_vocal",
            name = "Studio Vocal Polish",
            isFactory = true,
            eqEnabled = true,
            eqLowGainDb = 0.5f,
            eqMidFreqHz = 2800f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 2.2f,
            compEnabled = true,
            compThresholdDb = -17f,
            compRatio = 3.5f,
            compAttackMs = 8f,
            compReleaseMs = 110f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayATimeMs = 340f,
            delayAFeedback = 0.32f,
            delayAMix = 0.42f,
            delayATone = 0.55f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.45f,
            delayLowCutHz = 140f,
            delayHighCutHz = 8200f,
            delayStereoWidth = 1.0f,
            reverbEnabled = true,
            reverbMode = 1, // Studio Plate
            reverbRoomSize = 0.65f,
            reverbDamping = 0.35f,
            reverbPreDelayMs = 24f,
            reverbLowCutHz = 170f,
            reverbWidth = 1.1f,
            reverbMix = 0.28f
        ),
        DdmPreset(
            id = "factory_ping_pong",
            name = "Wide Ping-Pong Tarannum",
            isFactory = true,
            eqEnabled = true,
            eqLowGainDb = 1.0f,
            eqMidFreqHz = 2400f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.8f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.0f,
            compAttackMs = 12f,
            compReleaseMs = 120f,
            compMakeupDb = 2.0f,
            delayAEnabled = true,
            delayATimeMs = 420f,
            delayAFeedback = 0.44f,
            delayAMix = 0.58f,
            delayATone = 0.48f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBypass = false,
            pingPong = true,
            delayMasterMix = 0.56f,
            delayLowCutHz = 140f,
            delayHighCutHz = 7000f,
            delayStereoWidth = 1.35f,
            reverbEnabled = true,
            reverbMode = 0, // Hall
            reverbRoomSize = 0.74f,
            reverbDamping = 0.45f,
            reverbPreDelayMs = 30f,
            reverbLowCutHz = 150f,
            reverbWidth = 1.2f,
            reverbMix = 0.30f
        ),
        DdmPreset(
            id = "factory_dd6_classic",
            name = "DD-6 Classic 380ms",
            isFactory = true,
            eqEnabled = true,
            eqLowGainDb = 0.0f,
            eqMidFreqHz = 2200f,
            eqMidGainDb = 1.5f,
            eqHighGainDb = 1.0f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 2.8f,
            compAttackMs = 14f,
            compReleaseMs = 120f,
            compMakeupDb = 1.5f,
            delayAEnabled = true,
            delayATimeMs = 380f,
            delayAFeedback = 0.36f,
            delayAMix = 0.50f,
            delayATone = 0.50f,
            delayAPan = 0.0f,
            delayBEnabled = false,
            delayBypass = false,
            pingPong = false,
            delayMasterMix = 0.50f,
            delayLowCutHz = 110f,
            delayHighCutHz = 7500f,
            delayStereoWidth = 1.0f,
            reverbEnabled = true,
            reverbMode = 2, // Room
            reverbRoomSize = 0.55f,
            reverbDamping = 0.50f,
            reverbPreDelayMs = 18f,
            reverbLowCutHz = 130f,
            reverbWidth = 1.0f,
            reverbMix = 0.22f
        ),
        DdmPreset(
            id = "factory_dry_mic",
            name = "Clean Studio Mic (No Echo)",
            isFactory = true,
            eqEnabled = true,
            eqLowGainDb = 0.5f,
            eqMidFreqHz = 2600f,
            eqMidGainDb = 2.0f,
            eqHighGainDb = 1.5f,
            compEnabled = true,
            compThresholdDb = -18f,
            compRatio = 3.0f,
            compAttackMs = 10f,
            compReleaseMs = 110f,
            compMakeupDb = 2.0f,
            delayBypass = true,
            reverbEnabled = false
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
        eqEnabled = obj.optBoolean("eqEnabled", true),
        eqLowGainDb = obj.optDouble("eqLowGainDb", 0.0).toFloat(),
        eqMidFreqHz = obj.optDouble("eqMidFreqHz", 2400.0).toFloat(),
        eqMidGainDb = obj.optDouble("eqMidGainDb", 1.5).toFloat(),
        eqHighGainDb = obj.optDouble("eqHighGainDb", 1.0).toFloat(),
        compEnabled = obj.optBoolean("compEnabled", true),
        compThresholdDb = obj.optDouble("compThresholdDb", -18.0).toFloat(),
        compRatio = obj.optDouble("compRatio", 3.0).toFloat(),
        compAttackMs = obj.optDouble("compAttackMs", 12.0).toFloat(),
        compReleaseMs = obj.optDouble("compReleaseMs", 120.0).toFloat(),
        compMakeupDb = obj.optDouble("compMakeupDb", 2.0).toFloat(),
        delayAEnabled = obj.optBoolean("delayAEnabled", true),
        delayATimeMs = obj.optDouble("delayATimeMs", 380.0).toFloat(),
        delayAFeedback = obj.optDouble("delayAFeedback", 0.38).toFloat(),
        delayAMix = obj.optDouble("delayAMix", 0.50).toFloat(),
        delayATone = obj.optDouble("delayATone", 0.45).toFloat(),
        delayAPan = obj.optDouble("delayAPan", -0.15).toFloat(),
        delayBEnabled = obj.optBoolean("delayBEnabled", false),
        delayBTimeMs = obj.optDouble("delayBTimeMs", 570.0).toFloat(),
        delayBFeedback = obj.optDouble("delayBFeedback", 0.30).toFloat(),
        delayBMix = obj.optDouble("delayBMix", 0.35).toFloat(),
        delayBTone = obj.optDouble("delayBTone", 0.40).toFloat(),
        delayBPan = obj.optDouble("delayBPan", 0.15).toFloat(),
        delayBypass = obj.optBoolean("delayBypass", false),
        pingPong = obj.optBoolean("pingPong", false),
        delayMasterMix = obj.optDouble("delayMasterMix", 0.50).toFloat(),
        delayLowCutHz = obj.optDouble("delayLowCutHz", 110.0).toFloat(),
        delayHighCutHz = obj.optDouble("delayHighCutHz", 7200.0).toFloat(),
        delayStereoWidth = obj.optDouble("delayStereoWidth", 1.0).toFloat(),
        reverbEnabled = obj.optBoolean("reverbEnabled", true),
        reverbMode = obj.optInt("reverbMode", 0),
        reverbRoomSize = obj.optDouble("reverbRoomSize", 0.72).toFloat(),
        reverbDamping = obj.optDouble("reverbDamping", 0.45).toFloat(),
        reverbPreDelayMs = obj.optDouble("reverbPreDelayMs", 28.0).toFloat(),
        reverbLowCutHz = obj.optDouble("reverbLowCutHz", 140.0).toFloat(),
        reverbWidth = obj.optDouble("reverbWidth", 1.0).toFloat(),
        reverbMix = obj.optDouble("reverbMix", 0.32).toFloat()
    )
}
