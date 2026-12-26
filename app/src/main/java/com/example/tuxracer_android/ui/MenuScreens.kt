package com.example.tuxracer_android.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tuxracer_android.data.GamePreferences
import com.example.tuxracer_android.engine.data.CourseInfo
import com.example.tuxracer_android.engine.data.CourseRepository
import com.example.tuxracer_android.engine.data.CupInfo
import com.example.tuxracer_android.engine.data.LightCondition
import com.example.tuxracer_android.input.GyroSettings
import com.example.tuxracer_android.input.GyroSteeringController
import com.example.tuxracer_android.input.SteeringMode
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.random.Random

@Composable
fun AlpineBackdrop(content: @Composable () -> Unit) {
    var tick by remember { mutableLongStateOf(0L) }
    val flakes = remember {
        val rng = Random(42)
        List(70) {
            Triple(rng.nextFloat(), rng.nextFloat(), 0.002f + rng.nextFloat() * 0.005f)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(33L)
            tick++
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF071B34),
                        Color(0xFF0E355E),
                        Color(0xFF1A5276),
                        Color(0xFF0A213C)
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = tick.toFloat()
            for ((idx, flake) in flakes.withIndex()) {
                val x = ((flake.first + kotlin.math.sin(t * 0.03f + idx) * 0.015f) % 1f + 1f) % 1f
                val y = (flake.second + t * flake.third) % 1f
                drawCircle(
                    color = Color(0x44E0F2FE),
                    radius = 2f + (idx % 4) * 1.3f,
                    center = Offset(x * size.width, y * size.height)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) {
            content()
        }
    }
}

@Composable
fun HomeMenuScreen(
    repo: CourseRepository,
    gyro: GyroSteeringController,
    selectedCharDir: String,
    onSelectCharacter: (String) -> Unit,
    onQuickPlay: () -> Unit,
    onOpenCourses: () -> Unit,
    onOpenCups: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val titleLogo = remember {
        try {
            context.assets.open("etr/textures/menu_title.png").use {
                BitmapFactory.decodeStream(it)?.asImageBitmap()
            }
        } catch (_: Exception) {
            null
        }
    }

    AlpineBackdrop {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left hero panel
            Column(
                modifier = Modifier.weight(1.1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (titleLogo != null) {
                    Image(
                        bitmap = titleLogo,
                        contentDescription = "Extreme Tux Racer",
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(110.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text(
                        text = "EXTREME TUX RACER",
                        color = Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Text(
                    text = "Android Gyro Edition  •  22 Classic Linux Courses",
                    color = Color(0xFFBAE6FD),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )

                // Active Gyro sensor badge
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x4438BDF8))
                        .border(1.dp, Color(0x8838BDF8), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${gyro.settings.mode.title}  •  ${gyro.activeSensorName}",
                        color = Color(0xFFE0F2FE),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(Modifier.height(4.dp))

                // Character selector strip
                Text("CHARACTER", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(repo.characters) { ch ->
                        val selected = ch.dir == selectedCharDir
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Color(0xFF0284C7) else Color(0x550A1E36))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) Color(0xFF7DD3FC) else Color(0x44FFFFFF),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectCharacter(ch.dir) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = ch.name,
                                color = Color.White,
                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // Right action menu
            Column(
                modifier = Modifier
                    .weight(0.9f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0x9906162B))
                    .border(1.5.dp, Color(0x557DD3FC), RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onQuickPlay,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9))
                ) {
                    Text("QUICK RACE  •  BUNNY HILL", fontWeight = FontWeight.Black, fontSize = 15.sp)
                }

                Button(
                    onClick = onOpenCourses,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8))
                ) {
                    Text("PRACTICE  •  ALL 22 COURSES", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }

                Button(
                    onClick = onOpenCups,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E))
                ) {
                    Text("CLASSIC CUPS  •  CANADIAN & SWISS", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }

                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("GYRO CONTROLS & SETTINGS", color = Color(0xFFBAE6FD), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun CourseSelectScreen(
    repo: CourseRepository,
    prefs: GamePreferences,
    onBack: () -> Unit,
    onStartCourse: (course: CourseInfo, light: LightCondition, snow: Boolean, mirrored: Boolean) -> Unit
) {
    var selected by remember { mutableStateOf(repo.courses.first()) }
    var light by remember { mutableStateOf(LightCondition.SUNNY) }
    var snow by remember { mutableStateOf(false) }
    var mirrored by remember { mutableStateOf(false) }

    val previewCache = remember { HashMap<String, ImageBitmap?>() }
    fun getPreview(course: CourseInfo): ImageBitmap? =
        previewCache.getOrPut(course.dir) { repo.loadPreviewBitmap(course)?.asImageBitmap() }

    AlpineBackdrop {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onBack) { Text("← Back", color = Color.White) }
                Text("SELECT COURSE (${repo.courses.size})", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(80.dp))
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Left scrollable list of all 22 courses
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(repo.courses) { course ->
                        val isSel = course.dir == selected.dir
                        val best = prefs.getBestRecord(course.dir)
                        val thumb = getPreview(course)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSel) Color(0xCC0369A1) else Color(0x8807192E))
                                .border(
                                    width = if (isSel) 2.dp else 1.dp,
                                    color = if (isSel) Color(0xFF7DD3FC) else Color(0x33FFFFFF),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { selected = course }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = course.name,
                                    modifier = Modifier
                                        .size(width = 72.dp, height = 46.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = course.name,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (best.bestScore > 0) {
                                        "Best: ${formatRaceTime(best.bestTimeSec)}  •  ${best.bestHerring} fish  •  ${best.bestScore} pts"
                                    } else {
                                        "Slope ${course.angle.toInt()}°  •  ${course.playSize.y.toInt()}m"
                                    },
                                    color = Color(0xFFBAE6FD),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                // Right course detail & launch panel
                Column(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xAA07192E))
                        .border(1.dp, Color(0x557DD3FC), RoundedCornerShape(16.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        getPreview(selected)?.let { bmp ->
                            Image(
                                bitmap = bmp,
                                contentDescription = selected.name,
                                modifier = Modifier
                                    .size(width = 128.dp, height = 80.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(selected.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
                            Text("By ${selected.author}", color = Color(0xFF7DD3FC), fontSize = 11.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = selected.description,
                                color = Color(0xFFE2E8F0),
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Light condition selector
                    Text("LIGHTING", color = Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LightCondition.entries.forEach { cond ->
                            val active = light == cond
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) Color(0xFF0284C7) else Color(0x44FFFFFF))
                                    .clickable { light = cond }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(cond.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // Snow & Mirror toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Snowfall", color = Color.White, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = snow, onCheckedChange = { snow = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Mirror Course", color = Color.White, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = mirrored, onCheckedChange = { mirrored = it })
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    Button(
                        onClick = { onStartCourse(selected, light, snow, mirrored) },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9))
                    ) {
                        Text("START RACE!", fontWeight = FontWeight.Black, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun CupSelectScreen(
    repo: CourseRepository,
    onBack: () -> Unit,
    onStartCup: (CupInfo) -> Unit
) {
    AlpineBackdrop {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onBack) { Text("← Back", color = Color.White) }
                Text("TUX RACER CLASSICS CUPS", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(80.dp))
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                repo.cups.forEach { cup ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xAA07192E))
                            .border(1.5.dp, Color(0x6638BDF8), RoundedCornerShape(18.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(cup.name, color = Color(0xFF7DD3FC), fontSize = 20.sp, fontWeight = FontWeight.Black)
                        Text(cup.description, color = Color(0xFFE2E8F0), fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        cup.races.forEachIndexed { idx, race ->
                            val courseName = repo.courses.firstOrNull { it.dir == race.courseDir }?.name ?: race.courseDir
                            Text(
                                text = "${idx + 1}. $courseName  •  ${race.targetHerring} fish in ${race.targetTimeSec}s (${race.light.label})",
                                color = Color(0xFFBAE6FD),
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = { onStartCup(cup) },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E))
                        ) {
                            Text("ENTER ${cup.name.uppercase()}", fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GyroSettingsScreen(
    gyro: GyroSteeringController,
    initialSettings: GyroSettings,
    initialMusic: Boolean,
    initialSfx: Boolean,
    onUpdateGyro: (GyroSettings) -> Unit,
    onUpdateAudio: (music: Boolean, sfx: Boolean) -> Unit,
    onBack: () -> Unit
) {
    var settings by remember { mutableStateOf(initialSettings) }
    var musicOn by remember { mutableStateOf(initialMusic) }
    var sfxOn by remember { mutableStateOf(initialSfx) }
    var liveSteer by remember { mutableFloatStateOf(0f) }
    var liveAngle by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            liveSteer = gyro.steerValue
            liveAngle = gyro.rawAngleDeg
            delay(33L)
        }
    }

    AlpineBackdrop {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onBack) { Text("← Done", color = Color.White) }
                Text("GYRO STEERING & SETTINGS", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(80.dp))
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Left: Live gyro test + steering mode selection
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xAA07192E))
                        .border(1.dp, Color(0x557DD3FC), RoundedCornerShape(16.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("LIVE GYRO MONITOR", color = Color(0xFF7DD3FC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = "${gyro.activeSensorName}  •  ${String.format(Locale.US, "%+.1f°", liveAngle)}",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                        Button(
                            onClick = { gyro.recenter() },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text("Recenter Now", fontSize = 11.sp)
                        }
                    }

                    GyroSteerBar(steer = liveSteer, modifier = Modifier.fillMaxWidth().height(12.dp))

                    Text("STEERING MODE", color = Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Bold)

                    SteeringMode.entries.forEach { mode ->
                        val active = settings.mode == mode
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color(0xCC0369A1) else Color(0x44FFFFFF))
                                .border(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) Color(0xFF7DD3FC) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable {
                                    settings = settings.copy(mode = mode)
                                    onUpdateGyro(settings)
                                    gyro.recenter()
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(mode.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(mode.subtitle, color = Color(0xFFCBD5E1), fontSize = 10.sp, lineHeight = 13.sp)
                        }
                    }
                }

                // Right: Sensitivity, Deadzone, Invert, Audio
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xAA07192E))
                        .border(1.dp, Color(0x557DD3FC), RoundedCornerShape(16.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "Steering Sensitivity: %.2fx", settings.sensitivity),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = settings.sensitivity,
                        onValueChange = {
                            settings = settings.copy(sensitivity = it)
                            onUpdateGyro(settings)
                        },
                        valueRange = 0.5f..2.5f,
                        modifier = Modifier.height(34.dp),
                        colors = SliderDefaults.colors(thumbColor = Color(0xFF38BDF8), activeTrackColor = Color(0xFF38BDF8))
                    )

                    Text(
                        text = String.format(Locale.US, "Center Deadzone: %.1f°", settings.deadzoneDeg),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = settings.deadzoneDeg,
                        onValueChange = {
                            settings = settings.copy(deadzoneDeg = it)
                            onUpdateGyro(settings)
                        },
                        valueRange = 0f..8f,
                        modifier = Modifier.height(34.dp),
                        colors = SliderDefaults.colors(thumbColor = Color(0xFF38BDF8), activeTrackColor = Color(0xFF38BDF8))
                    )

                    SettingToggleRow("Invert Gyro Steering", settings.invert) {
                        settings = settings.copy(invert = it)
                        onUpdateGyro(settings)
                    }
                    SettingToggleRow("Music (OGG Soundtrack)", musicOn) {
                        musicOn = it
                        onUpdateAudio(musicOn, sfxOn)
                    }
                    SettingToggleRow("Sound Effects (Snow / Ice / Fish)", sfxOn) {
                        sfxOn = it
                        onUpdateAudio(musicOn, sfxOn)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
