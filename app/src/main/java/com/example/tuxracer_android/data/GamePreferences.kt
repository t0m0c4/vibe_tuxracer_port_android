package com.example.tuxracer_android.data

import android.content.Context
import com.example.tuxracer_android.input.GyroSettings
import com.example.tuxracer_android.input.SteeringMode

data class CourseBestRecord(
    val bestScore: Int = 0,
    val bestTimeSec: Double = 0.0,
    val bestHerring: Int = 0
)

class GamePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("etr_android_prefs", Context.MODE_PRIVATE)

    fun loadGyroSettings(): GyroSettings {
        val modeName = prefs.getString("gyro_mode", SteeringMode.GYRO_TILT.name) ?: SteeringMode.GYRO_TILT.name
        val mode = SteeringMode.entries.firstOrNull { it.name == modeName } ?: SteeringMode.GYRO_TILT
        return GyroSettings(
            mode = mode,
            sensitivity = prefs.getFloat("gyro_sens", 1.25f),
            deadzoneDeg = prefs.getFloat("gyro_deadzone", 2.5f),
            invert = prefs.getBoolean("gyro_invert", false)
        )
    }

    fun saveGyroSettings(settings: GyroSettings) {
        prefs.edit()
            .putString("gyro_mode", settings.mode.name)
            .putFloat("gyro_sens", settings.sensitivity)
            .putFloat("gyro_deadzone", settings.deadzoneDeg)
            .putBoolean("gyro_invert", settings.invert)
            .apply()
    }

    var selectedCharacterDir: String
        get() = prefs.getString("char_dir", "tux") ?: "tux"
        set(value) = prefs.edit().putString("char_dir", value).apply()

    var musicEnabled: Boolean
        get() = prefs.getBoolean("music_on", true)
        set(value) = prefs.edit().putBoolean("music_on", value).apply()

    var sfxEnabled: Boolean
        get() = prefs.getBoolean("sfx_on", true)
        set(value) = prefs.edit().putBoolean("sfx_on", value).apply()

    fun getBestRecord(courseDir: String): CourseBestRecord = CourseBestRecord(
        bestScore = prefs.getInt("best_score_$courseDir", 0),
        bestTimeSec = prefs.getFloat("best_time_$courseDir", 0f).toDouble(),
        bestHerring = prefs.getInt("best_herring_$courseDir", 0)
    )

    /**
     * Saves record if better score achieved; returns true if new personal best score!
     */
    fun updateBestRecord(courseDir: String, score: Int, timeSec: Double, herring: Int): Boolean {
        val prev = getBestRecord(courseDir)
        val isNewBest = score > prev.bestScore
        val edit = prefs.edit()
        if (isNewBest) edit.putInt("best_score_$courseDir", score)
        if (prev.bestTimeSec == 0.0 || timeSec < prev.bestTimeSec) {
            edit.putFloat("best_time_$courseDir", timeSec.toFloat())
        }
        if (herring > prev.bestHerring) {
            edit.putInt("best_herring_$courseDir", herring)
        }
        edit.apply()
        return isNewBest
    }
}
