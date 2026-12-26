package com.example.tuxracer_android.ui

import android.app.Activity
import android.graphics.BitmapFactory
import android.opengl.GLSurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.tuxracer_android.audio.GameAudioManager
import com.example.tuxracer_android.data.GamePreferences
import com.example.tuxracer_android.engine.data.CourseRepository
import com.example.tuxracer_android.engine.data.RaceEventInfo
import com.example.tuxracer_android.engine.physics.CameraViewMode
import com.example.tuxracer_android.engine.physics.RaceInputState
import com.example.tuxracer_android.engine.renderer.GameRenderer
import com.example.tuxracer_android.engine.renderer.RaceHudSnapshot
import com.example.tuxracer_android.engine.renderer.RaceSessionConfig
import com.example.tuxracer_android.input.GyroSteeringController
import com.example.tuxracer_android.input.SteeringMode
import kotlinx.coroutines.delay
import java.util.Locale

data class RaceResultData(
    val timeSec: Double,
    val herring: Int,
    val score: Int,
    val isNewBest: Boolean,
    val cupPassed: Boolean?
)

@Composable
fun RaceScreen(
    repo: CourseRepository,
    prefs: GamePreferences,
    audio: GameAudioManager,
    gyro: GyroSteeringController,
    sessionConfig: RaceSessionConfig,
    cupRaceInfo: RaceEventInfo?,
    hasNextCupRace: Boolean,
    onOpenSettings: () -> Unit,
    onNextCupRace: () -> Unit,
    onExitToMenu: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isPaused by remember { mutableStateOf(false) }
    var hud by remember { mutableStateOf(RaceHudSnapshot()) }
    var raceResult by remember { mutableStateOf<RaceResultData?>(null) }
    var liveSteer by remember { mutableFloatStateOf(0f) }
    var liveAngleDeg by remember { mutableFloatStateOf(0f) }
    var viewModeLabel by remember { mutableStateOf(CameraViewMode.FOLLOW.label) }
    var recenterFlash by remember { mutableStateOf(false) }

    // Touch inputs (thread-safe volatile fields read by GL render thread)
    val touchState = remember {
        object {
            @Volatile var left = false
            @Volatile var right = false
            @Volatile var paddle = false
            @Volatile var brake = false
            @Volatile var jump = false
            @Volatile var trick = false
        }
    }

    val herringIcon = remember {
        try {
            context.assets.open("etr/textures/herringicon.png").use {
                BitmapFactory.decodeStream(it)?.asImageBitmap()
            }
        } catch (_: Exception) {
            null
        }
    }

    val renderer = remember(sessionConfig) {
        GameRenderer(
            assets = context.assets,
            repo = repo,
            sessionConfig = sessionConfig,
            inputProvider = {
                val gyroMode = gyro.settings.mode
                val touchSteer = (if (touchState.right) 1f else 0f) - (if (touchState.left) 1f else 0f)
                val steer = if (gyroMode == SteeringMode.TOUCH_ONLY || touchSteer != 0f) {
                    touchSteer
                } else {
                    gyro.steerValue
                }
                RaceInputState(
                    steerValue = steer,
                    paddling = touchState.paddle,
                    braking = touchState.brake,
                    jumpCharging = touchState.jump,
                    trickModifier = touchState.trick
                )
            },
            onTreeHit = { audio.playTreeHit() },
            onHerringCollected = { audio.playHerringPickup() },
            onTerrainSoundChanged = { name, speedNorm -> audio.updateTerrainSlide(name, speedNorm) },
            onHudUpdated = { snapshot -> hud = snapshot },
            onRaceFinished = { timeSec, herring, score ->
                audio.stopTerrainSlide()
                val newBest = prefs.updateBestRecord(sessionConfig.courseInfo.dir, score, timeSec, herring)
                val cupPassed = cupRaceInfo?.let {
                    herring >= it.targetHerring && timeSec <= it.targetTimeSec
                }
                audio.playFinishMusic(cupPassed ?: true)
                raceResult = RaceResultData(timeSec, herring, score, newBest, cupPassed)
            }
        )
    }

    var glViewRef by remember { mutableStateOf<GLSurfaceView?>(null) }

    // Keep screen on & start race music & recenter gyro on entry
    DisposableEffect(sessionConfig) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        gyro.recenter()
        audio.playRaceMusic(cupRaceInfo?.musicTheme ?: sessionConfig.courseInfo.musicTheme)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            audio.stopTerrainSlide()
        }
    }

    // Sync pause state with renderer
    LaunchedEffect(isPaused, raceResult) {
        renderer.paused = isPaused || raceResult != null
    }

    // Poll live gyro value for smooth HUD indicator
    LaunchedEffect(Unit) {
        while (true) {
            liveSteer = gyro.steerValue
            liveAngleDeg = gyro.rawAngleDeg
            delay(33L)
        }
    }

    LaunchedEffect(recenterFlash) {
        if (recenterFlash) {
            delay(900L)
            recenterFlash = false
        }
    }

    // Pause/Resume GLSurfaceView with Activity lifecycle
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isPaused = true
                    glViewRef?.onPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    glViewRef?.onResume()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    BackHandler {
        if (raceResult != null) {
            onExitToMenu()
        } else {
            isPaused = !isPaused
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // 3D OpenGL ES 2.0 Surface
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    setEGLContextClientVersion(2)
                    setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                    preserveEGLContextOnPause = true
                    setRenderer(renderer)
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                    glViewRef = this
                }
            }
        )

        // Top HUD bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            // Top-Left: Speed, Herring, Timer, Progress
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xA60B1D33))
                    .border(1.dp, Color(0x5588D4FF), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%3.0f km/h", hud.speedKmh),
                        color = Color(0xFF7BE3FF),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                    Text(
                        text = formatRaceTime(hud.raceTimeSec),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (herringIcon != null) {
                            Image(
                                bitmap = herringIcon,
                                contentDescription = "Herring",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        val targetSuffix = cupRaceInfo?.let { "/${it.targetHerring}" }
                            ?: if (hud.totalHerring > 0) "/${hud.totalHerring}" else ""
                        Text(
                            text = "${hud.herring}$targetSuffix",
                            color = Color(0xFFFFE066),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                }

                // Jump charge + Course progress bars
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProgressPill(
                        label = "DIST",
                        fraction = hud.progress,
                        fillColor = Color(0xFF4CC9F0),
                        modifier = Modifier.width(105.dp)
                    )
                    ProgressPill(
                        label = "JUMP",
                        fraction = hud.jumpCharge,
                        fillColor = Color(0xFFFFB703),
                        modifier = Modifier.width(85.dp)
                    )
                }
            }

            // Top-Center: Live Gyro Steering Indicator + Quick Zero Button
            if (gyro.settings.mode != SteeringMode.TOUCH_ONLY) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x990B1D33))
                        .border(1.dp, Color(0x5588D4FF), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (recenterFlash) "GYRO CENTERED!" else String.format(Locale.US, "GYRO %+.0f°", liveAngleDeg),
                            color = if (recenterFlash) Color(0xFF80FF9A) else Color(0xFFD9F2FF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0x5538BDF8))
                                .clickable {
                                    gyro.recenter()
                                    recenterFlash = true
                                }
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text("ZERO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    GyroSteerBar(
                        steer = liveSteer,
                        modifier = Modifier.width(148.dp).height(10.dp)
                    )
                }
            }

            // Top-Right: Camera View + Pause
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudIconChip(label = "CAM: $viewModeLabel") {
                    viewModeLabel = renderer.cycleViewMode().label
                }
                HudIconChip(label = "PAUSE") {
                    isPaused = true
                }
            }
        }

        // Bottom Touch Controls (hidden while paused/finished)
        if (!isPaused && raceResult == null) {
            // Bottom-Left: Brake + Trick (+ optional Left/Right if Touch mode)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .safeDrawingPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (gyro.settings.mode == SteeringMode.TOUCH_ONLY) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HoldActionButton(
                            label = "◀",
                            accent = Color(0xFF38BDF8),
                            sizeDp = 64,
                            onPressedChange = { touchState.left = it }
                        )
                        HoldActionButton(
                            label = "▶",
                            accent = Color(0xFF38BDF8),
                            sizeDp = 64,
                            onPressedChange = { touchState.right = it }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HoldActionButton(
                        label = "BRAKE",
                        accent = Color(0xFFEF476F),
                        sizeDp = 76,
                        onPressedChange = { touchState.brake = it }
                    )
                    HoldActionButton(
                        label = "TRICK",
                        accent = Color(0xFFA855F7),
                        sizeDp = 64,
                        onPressedChange = { touchState.trick = it }
                    )
                }
            }

            // Bottom-Right: Paddle + Jump (hold to charge, release to jump!)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .safeDrawingPadding()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                HoldActionButton(
                    label = "PADDLE",
                    accent = Color(0xFF2EC4B6),
                    sizeDp = 74,
                    onPressedChange = { touchState.paddle = it }
                )
                HoldActionButton(
                    label = "JUMP",
                    accent = Color(0xFFFFB703),
                    sizeDp = 84,
                    onPressedChange = { touchState.jump = it }
                )
            }
        }

        // Pause Overlay
        if (isPaused && raceResult == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB8040E1A)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xF010253F),
                    modifier = Modifier
                        .width(360.dp)
                        .border(1.5.dp, Color(0x667DD3FC), RoundedCornerShape(22.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("PAUSED", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        Text(
                            text = sessionConfig.courseInfo.name,
                            color = Color(0xFF93C5FD),
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { isPaused = false },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text("Resume Race", fontWeight = FontWeight.Bold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    gyro.recenter()
                                    recenterFlash = true
                                    isPaused = false
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Center Gyro", color = Color(0xFFBAE6FD))
                            }
                            OutlinedButton(
                                onClick = {
                                    renderer.requestRestart()
                                    gyro.recenter()
                                    isPaused = false
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Restart", color = Color(0xFFBAE6FD))
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenSettings,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Gyro Settings", color = Color(0xFFBAE6FD))
                            }
                            OutlinedButton(
                                onClick = onExitToMenu,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Quit Course", color = Color(0xFFFCA5A5))
                            }
                        }
                    }
                }
            }
        }

        // Race Finish Overlay
        raceResult?.let { res ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xC4040E1A)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xF510253F),
                    modifier = Modifier
                        .width(400.dp)
                        .border(2.dp, Color(0x9938BDF8), RoundedCornerShape(22.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val header = when (res.cupPassed) {
                            true -> "CUP RACE CLEARED!"
                            false -> "TRY AGAIN!"
                            null -> "COURSE COMPLETE!"
                        }
                        Text(
                            text = header,
                            color = if (res.cupPassed == false) Color(0xFFFCA5A5) else Color(0xFF7DD3FC),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text(sessionConfig.courseInfo.name, color = Color.White, fontSize = 15.sp)

                        if (res.isNewBest) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x33FFD166))
                                    .border(1.dp, Color(0xFFFFD166), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("NEW PERSONAL BEST!", color = Color(0xFFFFE066), fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x55061529))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            ResultStat("TIME", formatRaceTime(res.timeSec))
                            ResultStat("HERRING", "${res.herring}")
                            ResultStat("SCORE", "${res.score}")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    raceResult = null
                                    renderer.requestRestart()
                                    gyro.recenter()
                                    audio.playRaceMusic(cupRaceInfo?.musicTheme ?: sessionConfig.courseInfo.musicTheme)
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                            ) {
                                Text("Race Again", fontWeight = FontWeight.Bold)
                            }
                            if (res.cupPassed == true && hasNextCupRace) {
                                Button(
                                    onClick = onNextCupRace,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
                                ) {
                                    Text("Next Race", fontWeight = FontWeight.Bold)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onExitToMenu,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Courses", color = Color(0xFFBAE6FD))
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
private fun ResultStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun HudIconChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xA60B1D33))
            .border(1.dp, Color(0x5588D4FF), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ProgressPill(
    label: String,
    fraction: Float,
    fillColor: Color,
    modifier: Modifier = Modifier
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Text(label, color = Color(0xFFCBD5E1), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x44FFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(6.dp)
                    .background(fillColor)
            )
        }
    }
}

@Composable
fun GyroSteerBar(steer: Float, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        drawRoundRect(
            color = Color(0x44FFFFFF),
            cornerRadius = CornerRadius(h / 2f, h / 2f)
        )
        val clamped = steer.coerceIn(-1f, 1f)
        val barW = kotlin.math.abs(clamped) * (w * 0.5f)
        if (barW > 1f) {
            val left = if (clamped < 0f) cx - barW else cx
            drawRoundRect(
                color = if (clamped < 0f) Color(0xFF38BDF8) else Color(0xFF34D399),
                topLeft = Offset(left, 0f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f)
            )
        }
        // Center tick
        drawLine(
            color = Color.White,
            start = Offset(cx, 0f),
            end = Offset(cx, h),
            strokeWidth = 2.5f
        )
    }
}

@Composable
private fun HoldActionButton(
    label: String,
    accent: Color,
    sizeDp: Int,
    onPressedChange: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = if (pressed) {
                        listOf(accent.copy(alpha = 0.85f), accent.copy(alpha = 0.45f))
                    } else {
                        listOf(Color(0x990F223A), Color(0x66061322))
                    }
                )
            )
            .border(
                width = if (pressed) 3.dp else 1.8.dp,
                color = if (pressed) Color.White else accent.copy(alpha = 0.85f),
                shape = CircleShape
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onPressedChange(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onPressedChange(false)
                }
            }
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = if (label.length <= 2) 22.sp else 12.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

fun formatRaceTime(sec: Double): String {
    val totalHundredths = (sec * 100.0).toInt().coerceAtLeast(0)
    val mins = totalHundredths / 6000
    val secs = (totalHundredths % 6000) / 100
    val cs = totalHundredths % 100
    return String.format(Locale.US, "%02d:%02d.%02d", mins, secs, cs)
}
