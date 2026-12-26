package com.example.tuxracer_android

import android.os.Build
import android.os.Bundle
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.tuxracer_android.audio.GameAudioManager
import com.example.tuxracer_android.data.GamePreferences
import com.example.tuxracer_android.engine.data.CourseRepository
import com.example.tuxracer_android.engine.data.CupInfo
import com.example.tuxracer_android.engine.data.LightCondition
import com.example.tuxracer_android.engine.renderer.RaceSessionConfig
import com.example.tuxracer_android.input.GyroSteeringController
import com.example.tuxracer_android.ui.CourseSelectScreen
import com.example.tuxracer_android.ui.CupSelectScreen
import com.example.tuxracer_android.ui.GyroSettingsScreen
import com.example.tuxracer_android.ui.HomeMenuScreen
import com.example.tuxracer_android.ui.RaceScreen
import com.example.tuxracer_android.ui.theme.Tuxracer_androidTheme

private enum class AppRoute {
    HOME, COURSES, CUPS, SETTINGS, RACING
}

class MainActivity : ComponentActivity() {
    private lateinit var repo: CourseRepository
    private lateinit var prefs: GamePreferences
    private lateinit var audio: GameAudioManager
    private lateinit var gyro: GyroSteeringController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureImmersiveBars()

        repo = CourseRepository(assets)
        prefs = GamePreferences(this)
        audio = GameAudioManager(this).apply {
            musicEnabled = prefs.musicEnabled
            sfxEnabled = prefs.sfxEnabled
        }
        gyro = GyroSteeringController(this) { currentDisplayRotation() }.apply {
            settings = prefs.loadGyroSettings()
        }

        audio.playMenuMusic()

        setContent {
            Tuxracer_androidTheme {
                var route by remember { mutableStateOf(AppRoute.HOME) }
                var showRaceSettingsOverlay by remember { mutableStateOf(false) }
                var selectedCharDir by remember { mutableStateOf(prefs.selectedCharacterDir) }
                var gyroSettings by remember { mutableStateOf(prefs.loadGyroSettings()) }
                var musicEnabled by remember { mutableStateOf(prefs.musicEnabled) }
                var sfxEnabled by remember { mutableStateOf(prefs.sfxEnabled) }

                var activeSession by remember { mutableStateOf<RaceSessionConfig?>(null) }
                var activeCup by remember { mutableStateOf<CupInfo?>(null) }
                var activeCupRaceIndex by remember { mutableIntStateOf(0) }

                fun launchCourse(
                    courseDir: String,
                    light: LightCondition,
                    snow: Boolean,
                    mirrored: Boolean,
                    cup: CupInfo? = null,
                    cupIdx: Int = 0
                ) {
                    val info = repo.courses.firstOrNull { it.dir == courseDir } ?: repo.courses.first()
                    activeCup = cup
                    activeCupRaceIndex = cupIdx
                    showRaceSettingsOverlay = false
                    activeSession = RaceSessionConfig(
                        courseInfo = info,
                        characterDir = selectedCharDir,
                        lightCondition = light,
                        snowEnabled = snow,
                        mirrored = mirrored
                    )
                    route = AppRoute.RACING
                }

                when (route) {
                    AppRoute.HOME -> HomeMenuScreen(
                        repo = repo,
                        gyro = gyro,
                        selectedCharDir = selectedCharDir,
                        onSelectCharacter = { dir ->
                            selectedCharDir = dir
                            prefs.selectedCharacterDir = dir
                        },
                        onQuickPlay = {
                            launchCourse("bunny_hill", LightCondition.SUNNY, snow = false, mirrored = false)
                        },
                        onOpenCourses = { route = AppRoute.COURSES },
                        onOpenCups = { route = AppRoute.CUPS },
                        onOpenSettings = { route = AppRoute.SETTINGS }
                    )

                    AppRoute.COURSES -> CourseSelectScreen(
                        repo = repo,
                        prefs = prefs,
                        onBack = { route = AppRoute.HOME },
                        onStartCourse = { course, light, snow, mirrored ->
                            launchCourse(course.dir, light, snow, mirrored)
                        }
                    )

                    AppRoute.CUPS -> CupSelectScreen(
                        repo = repo,
                        onBack = { route = AppRoute.HOME },
                        onStartCup = { cup ->
                            val first = cup.races.first()
                            launchCourse(first.courseDir, first.light, first.snow, mirrored = false, cup = cup, cupIdx = 0)
                        }
                    )

                    AppRoute.SETTINGS -> GyroSettingsScreen(
                        gyro = gyro,
                        initialSettings = gyroSettings,
                        initialMusic = musicEnabled,
                        initialSfx = sfxEnabled,
                        onUpdateGyro = { updated ->
                            gyroSettings = updated
                            gyro.settings = updated
                            prefs.saveGyroSettings(updated)
                        },
                        onUpdateAudio = { music, sfx ->
                            musicEnabled = music
                            sfxEnabled = sfx
                            prefs.musicEnabled = music
                            prefs.sfxEnabled = sfx
                            audio.musicEnabled = music
                            audio.sfxEnabled = sfx
                        },
                        onBack = { route = AppRoute.HOME }
                    )

                    AppRoute.RACING -> {
                        val session = activeSession
                        if (session == null) {
                            route = AppRoute.HOME
                        } else {
                            val cupRace = activeCup?.races?.getOrNull(activeCupRaceIndex)
                            val hasNext = activeCup != null && activeCupRaceIndex + 1 < (activeCup?.races?.size ?: 0)
                            androidx.compose.foundation.layout.Box {
                                RaceScreen(
                                    repo = repo,
                                    prefs = prefs,
                                    audio = audio,
                                    gyro = gyro,
                                    sessionConfig = session,
                                    cupRaceInfo = cupRace,
                                    hasNextCupRace = hasNext,
                                    onOpenSettings = { showRaceSettingsOverlay = true },
                                    onNextCupRace = {
                                        val cup = activeCup
                                        val nextIdx = activeCupRaceIndex + 1
                                        if (cup != null && nextIdx < cup.races.size) {
                                            val nextRace = cup.races[nextIdx]
                                            launchCourse(
                                                nextRace.courseDir,
                                                nextRace.light,
                                                nextRace.snow,
                                                mirrored = false,
                                                cup = cup,
                                                cupIdx = nextIdx
                                            )
                                        } else {
                                            audio.playMenuMusic()
                                            route = AppRoute.CUPS
                                        }
                                    },
                                    onExitToMenu = {
                                        showRaceSettingsOverlay = false
                                        audio.playMenuMusic()
                                        route = if (activeCup != null) AppRoute.CUPS else AppRoute.COURSES
                                    }
                                )
                                if (showRaceSettingsOverlay) {
                                    GyroSettingsScreen(
                                        gyro = gyro,
                                        initialSettings = gyroSettings,
                                        initialMusic = musicEnabled,
                                        initialSfx = sfxEnabled,
                                        onUpdateGyro = { updated ->
                                            gyroSettings = updated
                                            gyro.settings = updated
                                            prefs.saveGyroSettings(updated)
                                        },
                                        onUpdateAudio = { music, sfx ->
                                            musicEnabled = music
                                            sfxEnabled = sfx
                                            prefs.musicEnabled = music
                                            prefs.sfxEnabled = sfx
                                            audio.musicEnabled = music
                                            audio.sfxEnabled = sfx
                                        },
                                        onBack = { showRaceSettingsOverlay = false }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun configureImmersiveBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun currentDisplayRotation(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_90
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_90
        }
    }

    override fun onResume() {
        super.onResume()
        configureImmersiveBars()
        gyro.start()
        audio.onResume()
    }

    override fun onPause() {
        super.onPause()
        gyro.stop()
        audio.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        gyro.stop()
        audio.release()
    }
}
