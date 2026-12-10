package com.ddm.digitaldelaymax.hardware

import android.content.Context
import android.view.KeyEvent

enum class FootswitchAction(val label: String) {
    TOGGLE_BYPASS("Toggle Global Bypass"),
    TAP_TEMPO("Tap Tempo"),
    NEXT_PRESET("Next Preset"),
    KILL_TAIL("Kill Echo & Reverb Tail")
}

class FootswitchHandler(context: Context) {
    private val prefs = context.getSharedPreferences("ddm_footswitch_prefs", Context.MODE_PRIVATE)

    var learningAction: FootswitchAction? = null
    var lastDetectedKeyName: String = "None"
        private set

    private val customBindings = mutableMapOf<Int, FootswitchAction>()

    init {
        loadDefaultBindings()
        loadSavedBindings()
    }

    private fun loadDefaultBindings() {
        customBindings.clear()
        // Switch 1 defaults (Bypass)
        customBindings[KeyEvent.KEYCODE_SPACE] = FootswitchAction.TOGGLE_BYPASS
        customBindings[KeyEvent.KEYCODE_ENTER] = FootswitchAction.TOGGLE_BYPASS
        customBindings[KeyEvent.KEYCODE_DPAD_CENTER] = FootswitchAction.TOGGLE_BYPASS

        // Switch 2 defaults (Tap Tempo)
        customBindings[KeyEvent.KEYCODE_T] = FootswitchAction.TAP_TEMPO
        customBindings[KeyEvent.KEYCODE_DPAD_RIGHT] = FootswitchAction.TAP_TEMPO
        customBindings[KeyEvent.KEYCODE_PAGE_DOWN] = FootswitchAction.TAP_TEMPO
        customBindings[KeyEvent.KEYCODE_MEDIA_NEXT] = FootswitchAction.TAP_TEMPO

        // Switch 3 defaults (Next Preset)
        customBindings[KeyEvent.KEYCODE_DPAD_LEFT] = FootswitchAction.NEXT_PRESET
        customBindings[KeyEvent.KEYCODE_PAGE_UP] = FootswitchAction.NEXT_PRESET
        customBindings[KeyEvent.KEYCODE_MEDIA_PREVIOUS] = FootswitchAction.NEXT_PRESET

        // Switch 4 defaults (Kill Tail)
        customBindings[KeyEvent.KEYCODE_ESCAPE] = FootswitchAction.KILL_TAIL
        customBindings[KeyEvent.KEYCODE_DEL] = FootswitchAction.KILL_TAIL
        customBindings[KeyEvent.KEYCODE_MEDIA_STOP] = FootswitchAction.KILL_TAIL
    }

    private fun loadSavedBindings() {
        for (action in FootswitchAction.entries) {
            val savedKey = prefs.getInt("bind_${action.name}", -1)
            if (savedKey > 0) {
                customBindings[savedKey] = action
            }
        }
    }

    fun startLearning(action: FootswitchAction) {
        learningAction = action
    }

    fun cancelLearning() {
        learningAction = null
    }

    fun resetBindings() {
        prefs.edit().clear().apply()
        learningAction = null
        loadDefaultBindings()
    }

    fun getBoundKeyLabel(action: FootswitchAction): String {
        val savedKey = prefs.getInt("bind_${action.name}", -1)
        if (savedKey > 0) {
            return KeyEvent.keyCodeToString(savedKey).removePrefix("KEYCODE_")
        }
        val defaultEntry = customBindings.entries.firstOrNull { it.value == action }
        return defaultEntry?.let {
            KeyEvent.keyCodeToString(it.key).removePrefix("KEYCODE_")
        } ?: "Unassigned"
    }

    /**
     * Handles hardware Bluetooth/USB pedal key presses.
     * Returns matched FootswitchAction if consumed, or null otherwise.
     */
    fun handleKeyDown(
        keyCode: Int,
        event: KeyEvent?,
        onLearned: ((FootswitchAction, String) -> Unit)? = null
    ): FootswitchAction? {
        // Ignore long-press auto-repeats so holding a footswitch never double-triggers
        if (event != null && event.repeatCount > 0) {
            return customBindings[keyCode]
        }

        // Do not intercept Android system back or volume buttons unless explicitly learned
        val keyName = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
        lastDetectedKeyName = keyName

        val pendingLearn = learningAction
        if (pendingLearn != null && keyCode != KeyEvent.KEYCODE_BACK) {
            customBindings[keyCode] = pendingLearn
            prefs.edit().putInt("bind_${pendingLearn.name}", keyCode).apply()
            learningAction = null
            onLearned?.invoke(pendingLearn, keyName)
            return pendingLearn
        }

        return customBindings[keyCode]
    }
}
