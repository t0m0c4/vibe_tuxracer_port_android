package com.example.tuxracer_android.engine.renderer

import android.content.res.AssetManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.example.tuxracer_android.engine.camera.CameraController
import com.example.tuxracer_android.engine.character.CharShape
import com.example.tuxracer_android.engine.data.CourseInfo
import com.example.tuxracer_android.engine.data.CourseRepository
import com.example.tuxracer_android.engine.data.EnvConfig
import com.example.tuxracer_android.engine.data.LightCondition
import com.example.tuxracer_android.engine.data.LoadedCourse
import com.example.tuxracer_android.engine.math.Mat4d
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.particles.ParticleSystem
import com.example.tuxracer_android.engine.physics.CameraViewMode
import com.example.tuxracer_android.engine.physics.PhysicsEventListener
import com.example.tuxracer_android.engine.physics.PlayerControl
import com.example.tuxracer_android.engine.physics.RaceInputState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class RaceHudSnapshot(
    val speedKmh: Float = 0f,
    val raceTimeSec: Double = 0.0,
    val herring: Int = 0,
    val totalHerring: Int = 0,
    val jumpCharge: Float = 0f,
    val progress: Float = 0f,
    val airborne: Boolean = false,
    val finished: Boolean = false,
    val viewMode: CameraViewMode = CameraViewMode.FOLLOW
)

data class RaceSessionConfig(
    val courseInfo: CourseInfo,
    val characterDir: String,
    val lightCondition: LightCondition,
    val snowEnabled: Boolean,
    val mirrored: Boolean
)

/**
 * Full OpenGL ES 2.0 renderer for Extreme Tux Racer:
 * - 6-sided skyboxes
 * - Multi-terrain smooth-blended heightmap course mesh with lighting & distance fog
 * - Articulated 3D sphere-node character (Tux, Trixi, Boris, Samuel, Beastie) + ground shadow
 * - Cross-quad trees/shrubs and billboarded herring/flags/start/finish gates
 * - Snow spray particles, falling 3D snow, and snow track marks
 */
class GameRenderer(
    private val assets: AssetManager,
    private val repo: CourseRepository,
    private val sessionConfig: RaceSessionConfig,
    private val inputProvider: () -> RaceInputState,
    private val onTreeHit: () -> Unit,
    private val onHerringCollected: (Int) -> Unit,
    private val onTerrainSoundChanged: (String, Float) -> Unit,
    private val onHudUpdated: (RaceHudSnapshot) -> Unit,
    private val onRaceFinished: (timeSec: Double, herring: Int, score: Int) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile
    var paused: Boolean = false

    @Volatile
    private var pendingRestart = false

    @Volatile
    private var pendingViewMode: CameraViewMode? = null

    private lateinit var course: LoadedCourse
    private lateinit var charShape: CharShape
    private lateinit var playerCtrl: PlayerControl
    private lateinit var envConfig: EnvConfig
    private val camera = CameraController()
    private val particles = ParticleSystem()

    // Shaders
    private var skyProgram = 0
    private var terrainProgram = 0
    private var charProgram = 0
    private var objectProgram = 0
    private var particleProgram = 0

    // Geometry / Textures
    private var sphereLow: SphereMesh? = null
    private var sphereMed: SphereMesh? = null
    private var sphereHigh: SphereMesh? = null
    private val skyTextures = IntArray(6)
    private var skyVbo = 0
    private val terrainBatches = ArrayList<TerrainBatch>()
    private val objectTextures = HashMap<Int, Int>()
    private var snowParticleTex = 0
    private var snowTrackTex = 0

    // Matrices & scratch buffers
    private val projMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val normalMatrix = FloatArray(16)
    private val lightDir0 = FloatArray(3)
    private val lightDir1 = FloatArray(3)

    // Dynamic buffers for billboards / particles / tracks / shadow
    private val dynBuffer: FloatBuffer = ByteBuffer.allocateDirect(MAX_DYN_FLOATS * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val dynScratch = FloatArray(MAX_DYN_FLOATS)

    private var lastFrameNanos = 0L
    private var hudAccum = 0f
    private var lastTerrainSound = ""
    private var animTime = 0f
    private var initialized = false

    private class TerrainBatch(
        val terrainIdx: Int,
        val textureId: Int,
        val shiny: Boolean,
        val vbo: Int,
        val vertexCount: Int,
        val isOverlay: Boolean
    )

    fun requestRestart() {
        pendingRestart = true
    }

    fun cycleViewMode(): CameraViewMode {
        val current = pendingViewMode ?: if (::playerCtrl.isInitialized) playerCtrl.viewMode else CameraViewMode.FOLLOW
        val next = when (current) {
            CameraViewMode.FOLLOW -> CameraViewMode.BEHIND
            CameraViewMode.BEHIND -> CameraViewMode.ABOVE
            CameraViewMode.ABOVE -> CameraViewMode.FOLLOW
        }
        pendingViewMode = next
        return next
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        // Load shaders
        skyProgram = GlUtils.createProgram(SKY_VS, SKY_FS)
        terrainProgram = GlUtils.createProgram(TERRAIN_VS, TERRAIN_FS)
        charProgram = GlUtils.createProgram(CHAR_VS, CHAR_FS)
        objectProgram = GlUtils.createProgram(OBJECT_VS, OBJECT_FS)
        particleProgram = GlUtils.createProgram(PARTICLE_VS, PARTICLE_FS)

        // Pre-build sphere meshes for Tux
        sphereLow = SphereMesh(5)
        sphereMed = SphereMesh(8)
        sphereHigh = SphereMesh(12)

        // Load game data if first time
        if (!initialized) {
            course = repo.loadCourse(sessionConfig.courseInfo, sessionConfig.mirrored)
            charShape = CharShape()
            charShape.load(assets, sessionConfig.characterDir)
            envConfig = repo.loadEnvConfig(sessionConfig.courseInfo.envName, sessionConfig.lightCondition)

            normalizeDir(envConfig.light0.position, lightDir0)
            normalizeDir(envConfig.light1.position, lightDir1)

            val listener = object : PhysicsEventListener {
                override fun onTreeHit() = this@GameRenderer.onTreeHit()
                override fun onHerringCollected(totalHerring: Int) = this@GameRenderer.onHerringCollected(totalHerring)
                override fun onRaceFinished(timeSec: Double, herring: Int, score: Int) {
                    this@GameRenderer.onRaceFinished(timeSec, herring, score)
                }

                override fun onEmitSnowParticles(
                    pos: Vec3d,
                    vel: Vec3d,
                    turnFact: Double,
                    isBraking: Boolean,
                    speed: Double,
                    dt: Double
                ) {
                    particles.emitSpray(pos, vel, turnFact, isBraking, speed, dt)
                }
            }

            playerCtrl = PlayerControl(course, charShape, listener)
            playerCtrl.initAtStart()
            camera.reset()
            camera.update(playerCtrl, course, 0.016f)
            initialized = true
        }

        // Upload GL resources
        buildSkybox()
        buildTerrainMeshes()
        loadObjectTextures()
        snowParticleTex = GlUtils.loadTextureFromAsset(assets, "etr/textures/snowparticles.png", repeat = false)
        snowTrackTex = GlUtils.loadTextureFromAsset(assets, "etr/textures/snowtrack.png", repeat = true)

        val fc = envConfig.fogColor
        GLES20.glClearColor(fc[0], fc[1], fc[2], 1f)
        lastFrameNanos = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, w, h)
        val aspect = w.toFloat() / h.toFloat()
        Matrix.perspectiveM(projMatrix, 0, 58f, aspect, 0.15f, FORWARD_CLIP_DIST + 20f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val rawDt = ((now - lastFrameNanos) / 1_000_000_000.0).toFloat()
        lastFrameNanos = now
        val dt = rawDt.coerceIn(0.001f, 0.045f)

        if (pendingRestart) {
            pendingRestart = false
            particles.clear()
            playerCtrl.initAtStart()
            camera.reset()
            camera.update(playerCtrl, course, 0.016f)
            lastTerrainSound = ""
            onTerrainSoundChanged("", 0f)
        }

        pendingViewMode?.let { mode ->
            playerCtrl.viewMode = mode
            pendingViewMode = null
        }

        if (!paused) {
            animTime += dt
            val input = inputProvider()
            playerCtrl.step(dt, input)
            camera.update(playerCtrl, course, dt)
            particles.updateTrackMarks(playerCtrl, course)
            particles.update(dt, playerCtrl, sessionConfig.snowEnabled)

            val desiredSound = if (playerCtrl.raceEnded) "" else playerCtrl.currentTerrainSound
            val speedNorm = (playerCtrl.cvel.length().toFloat() / 22f).coerceIn(0f, 1f)
            if (desiredSound != lastTerrainSound || desiredSound.isNotEmpty()) {
                lastTerrainSound = desiredSound
                onTerrainSoundChanged(desiredSound, speedNorm)
            }
        } else {
            if (lastTerrainSound.isNotEmpty()) {
                lastTerrainSound = ""
                onTerrainSoundChanged("", 0f)
            }
        }

        hudAccum += dt
        if (hudAccum >= 0.05f) {
            hudAccum = 0f
            onHudUpdated(
                RaceHudSnapshot(
                    speedKmh = playerCtrl.speedKmh,
                    raceTimeSec = playerCtrl.raceTime,
                    herring = playerCtrl.herring,
                    totalHerring = course.totalHerring,
                    jumpCharge = playerCtrl.jumpAmt.toFloat(),
                    progress = playerCtrl.progressFraction,
                    airborne = playerCtrl.cairborne,
                    finished = playerCtrl.finished,
                    viewMode = playerCtrl.viewMode
                )
            )
        }

        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, camera.glViewMatrix, 0)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        drawSkybox()
        drawTerrain()
        drawTrackMarks()
        drawCharacterShadow()
        drawCharacter()
        drawTreesAndItems()
        drawParticles()
    }

    private fun buildSkybox() {
        val sideNames = arrayOf("front", "left", "right", "top", "bottom", "back")
        val fallbackDir = "etr/env/tuxracer/${sessionConfig.lightCondition.dirName}"
        for (i in 0 until 6) {
            val s = sideNames[i]
            var tid = GlUtils.loadTextureFromAsset(assets, "${envConfig.envDir}/$s.png", repeat = false, generateMipmap = false)
            if (tid == 0) {
                tid = GlUtils.loadTextureFromAsset(assets, "${envConfig.envDir}/${s}H.png", repeat = false, generateMipmap = false)
            }
            if (tid == 0) {
                tid = GlUtils.loadTextureFromAsset(assets, "$fallbackDir/$s.png", repeat = false, generateMipmap = false)
            }
            if (tid == 0) {
                tid = GlUtils.loadTextureFromAsset(assets, "etr/env/tuxracer/sunny/$s.png", repeat = false, generateMipmap = false)
            }
            skyTextures[i] = tid
        }

        val a = 0.004f
        val b = 0.996f
        // 6 faces * 6 vertices (2 triangles) * 5 floats (x,y,z,u,v)
        val faces = arrayOf(
            // front (-Z)
            floatArrayOf(-1f, -1f, -1f, a, b, 1f, -1f, -1f, b, b, 1f, 1f, -1f, b, a, -1f, 1f, -1f, a, a),
            // left (-X)
            floatArrayOf(-1f, -1f, 1f, a, b, -1f, -1f, -1f, b, b, -1f, 1f, -1f, b, a, -1f, 1f, 1f, a, a),
            // right (+X)
            floatArrayOf(1f, -1f, -1f, a, b, 1f, -1f, 1f, b, b, 1f, 1f, 1f, b, a, 1f, 1f, -1f, a, a),
            // top (+Y)
            floatArrayOf(-1f, 1f, -1f, a, b, 1f, 1f, -1f, b, b, 1f, 1f, 1f, b, a, -1f, 1f, 1f, a, a),
            // bottom (-Y)
            floatArrayOf(-1f, -1f, 1f, a, b, 1f, -1f, 1f, b, b, 1f, -1f, -1f, b, a, -1f, -1f, -1f, a, a),
            // back (+Z)
            floatArrayOf(1f, -1f, 1f, a, b, -1f, -1f, 1f, b, b, -1f, 1f, 1f, b, a, 1f, 1f, 1f, a, a)
        )
        val verts = FloatArray(6 * 6 * 5)
        var ptr = 0
        for (f in faces) {
            // tri 0: 0,1,2; tri 1: 0,2,3
            val order = intArrayOf(0, 1, 2, 0, 2, 3)
            for (idx in order) {
                val base = idx * 5
                for (k in 0 until 5) verts[ptr++] = f[base + k]
            }
        }
        skyVbo = GlUtils.createVbo(verts)
    }

    private fun buildTerrainMeshes() {
        terrainBatches.clear()
        val nx = course.nx
        val ny = course.ny
        val sx = course.info.size.x.toFloat() / (nx - 1f)
        val sz = -course.info.size.y.toFloat() / (ny - 1f)

        // Separate opaque base batches and alpha-blended transition overlay batches per terrain type
        val baseBuckets = HashMap<Int, FloatArrayList>()
        val overlayBuckets = HashMap<Int, FloatArrayList>()

        fun emitTri(
            bucket: HashMap<Int, FloatArrayList>,
            terrId: Int,
            x0: Int, y0: Int, a0: Float,
            x1: Int, y1: Int, a1: Float,
            x2: Int, y2: Int, a2: Float
        ) {
            val list = bucket.getOrPut(terrId) { FloatArrayList(4096) }
            addTerrainVert(list, x0, y0, sx, sz, a0)
            addTerrainVert(list, x1, y1, sx, sz, a1)
            addTerrainVert(list, x2, y2, sx, sz, a2)
        }

        fun processTri(x0: Int, y0: Int, x1: Int, y1: Int, x2: Int, y2: Int) {
            val t0 = course.terrainIds[x0 + nx * y0]
            val t1 = course.terrainIds[x1 + nx * y1]
            val t2 = course.terrainIds[x2 + nx * y2]
            val tMin = min(t0, min(t1, t2))
            // Base opaque pass for lowest terrain index
            emitTri(baseBuckets, tMin, x0, y0, 1f, x1, y1, 1f, x2, y2, 1f)
            // Smooth alpha blend pass for each higher terrain index present on this triangle
            if (t0 > tMin) {
                emitTri(
                    overlayBuckets, t0,
                    x0, y0, 1f,
                    x1, y1, if (t1 == t0) 1f else 0f,
                    x2, y2, if (t2 == t0) 1f else 0f
                )
            }
            if (t1 > tMin && t1 != t0) {
                emitTri(
                    overlayBuckets, t1,
                    x0, y0, 0f,
                    x1, y1, 1f,
                    x2, y2, if (t2 == t1) 1f else 0f
                )
            }
            if (t2 > tMin && t2 != t0 && t2 != t1) {
                emitTri(
                    overlayBuckets, t2,
                    x0, y0, 0f,
                    x1, y1, 0f,
                    x2, y2, 1f
                )
            }
        }

        for (y in 0 until ny - 1) {
            for (x in 0 until nx - 1) {
                if ((x + y) % 2 == 0) {
                    processTri(x, y, x + 1, y, x + 1, y + 1)
                    processTri(x + 1, y + 1, x, y + 1, x, y)
                } else {
                    processTri(x, y, x + 1, y, x, y + 1)
                    processTri(x + 1, y, x + 1, y + 1, x, y + 1)
                }
            }
        }

        val usedTerrainIds = (baseBuckets.keys + overlayBuckets.keys).sorted()
        val loadedTex = HashMap<Int, Int>()
        for (tid in usedTerrainIds) {
            val terr = repo.terrainTypes[tid]
            val glTex = GlUtils.loadTextureFromAsset(assets, "etr/terrains/${terr.textureFile}", repeat = true)
            loadedTex[tid] = glTex
        }

        // Opaque passes first, then alpha-blended overlays in ascending terrain order
        for (tid in usedTerrainIds) {
            val baseData = baseBuckets[tid]
            if (baseData != null && baseData.size > 0) {
                val arr = baseData.toArray()
                val terr = repo.terrainTypes[tid]
                terrainBatches.add(
                    TerrainBatch(tid, loadedTex[tid] ?: 0, terr.shiny, GlUtils.createVbo(arr), arr.size / 9, false)
                )
            }
        }
        for (tid in usedTerrainIds) {
            val ovData = overlayBuckets[tid]
            if (ovData != null && ovData.size > 0) {
                val arr = ovData.toArray()
                val terr = repo.terrainTypes[tid]
                terrainBatches.add(
                    TerrainBatch(tid, loadedTex[tid] ?: 0, terr.shiny, GlUtils.createVbo(arr), arr.size / 9, true)
                )
            }
        }
    }

    private fun addTerrainVert(list: FloatArrayList, gx: Int, gy: Int, sx: Float, sz: Float, alpha: Float) {
        val idx = gx + course.nx * gy
        val wx = gx * sx
        val wy = course.elevations[idx].toFloat()
        val wz = gy * sz
        val n = course.normals[idx]
        list.add9(
            wx, wy, wz,
            n.x.toFloat(), n.y.toFloat(), n.z.toFloat(),
            wx / TEX_SCALE, wz / TEX_SCALE,
            alpha
        )
    }

    private fun loadObjectTextures() {
        objectTextures.clear()
        for (obj in repo.objectTypes) {
            if (obj.drawable && obj.textureFile.isNotEmpty()) {
                val tid = GlUtils.loadTextureFromAsset(assets, "etr/objects/${obj.textureFile}", repeat = false)
                if (tid != 0) objectTextures[obj.index] = tid
            }
        }
    }

    private fun drawSkybox() {
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glUseProgram(skyProgram)
        val uMvp = GLES20.glGetUniformLocation(skyProgram, "uMVP")
        val uTex = GLES20.glGetUniformLocation(skyProgram, "uTex")
        val aPos = GLES20.glGetAttribLocation(skyProgram, "aPos")
        val aUv = GLES20.glGetAttribLocation(skyProgram, "aUv")

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(
            modelMatrix, 0,
            playerCtrl.viewPos.x.toFloat(),
            playerCtrl.viewPos.y.toFloat(),
            playerCtrl.viewPos.z.toFloat()
        )
        Matrix.scaleM(modelMatrix, 0, 50f, 50f, 50f)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyVbo)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 20, 0)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 20, 12)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(uTex, 0)
        for (face in 0 until 6) {
            if (skyTextures[face] == 0) continue
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, skyTextures[face])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, face * 6, 6)
        }

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun drawTerrain() {
        GLES20.glUseProgram(terrainProgram)
        val uMvp = GLES20.glGetUniformLocation(terrainProgram, "uMVP")
        val uTex = GLES20.glGetUniformLocation(terrainProgram, "uTex")
        val uCamPos = GLES20.glGetUniformLocation(terrainProgram, "uCamPos")
        val uLight0Dir = GLES20.glGetUniformLocation(terrainProgram, "uLight0Dir")
        val uLight0Diff = GLES20.glGetUniformLocation(terrainProgram, "uLight0Diff")
        val uLight0Amb = GLES20.glGetUniformLocation(terrainProgram, "uLight0Amb")
        val uLight1Dir = GLES20.glGetUniformLocation(terrainProgram, "uLight1Dir")
        val uLight1Diff = GLES20.glGetUniformLocation(terrainProgram, "uLight1Diff")
        val uFogColor = GLES20.glGetUniformLocation(terrainProgram, "uFogColor")
        val uFogParams = GLES20.glGetUniformLocation(terrainProgram, "uFogParams")
        val uShiny = GLES20.glGetUniformLocation(terrainProgram, "uShiny")

        val aPos = GLES20.glGetAttribLocation(terrainProgram, "aPos")
        val aNorm = GLES20.glGetAttribLocation(terrainProgram, "aNorm")
        val aUv = GLES20.glGetAttribLocation(terrainProgram, "aUv")
        val aAlpha = GLES20.glGetAttribLocation(terrainProgram, "aAlpha")

        GLES20.glUniformMatrix4fv(uMvp, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(
            uCamPos,
            playerCtrl.viewPos.x.toFloat(),
            playerCtrl.viewPos.y.toFloat(),
            playerCtrl.viewPos.z.toFloat()
        )
        GLES20.glUniform3fv(uLight0Dir, 1, lightDir0, 0)
        GLES20.glUniform3fv(uLight0Diff, 1, envConfig.light0.diffuse, 0)
        GLES20.glUniform3fv(uLight0Amb, 1, envConfig.light0.ambient, 0)
        GLES20.glUniform3fv(uLight1Dir, 1, lightDir1, 0)
        val l1d = if (envConfig.light1.enabled) envConfig.light1.diffuse else ZERO_VEC3
        GLES20.glUniform3fv(uLight1Diff, 1, l1d, 0)
        GLES20.glUniform3fv(uFogColor, 1, envConfig.fogColor, 0)
        GLES20.glUniform3f(
            uFogParams,
            envConfig.fogStart,
            envConfig.fogEnd.coerceAtLeast(envConfig.fogStart + 10f),
            if (envConfig.fogEnabled) 1f else 0f
        )

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(uTex, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aNorm)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glEnableVertexAttribArray(aAlpha)

        for (batch in terrainBatches) {
            if (batch.isOverlay) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDepthMask(false)
            } else {
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
            }
            GLES20.glUniform1f(uShiny, if (batch.shiny) 1f else 0f)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, batch.textureId)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, batch.vbo)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 36, 0)
            GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, 36, 12)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 36, 24)
            GLES20.glVertexAttribPointer(aAlpha, 1, GLES20.GL_FLOAT, false, 36, 32)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, batch.vertexCount)
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNorm)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDisableVertexAttribArray(aAlpha)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun drawCharacter() {
        GLES20.glUseProgram(charProgram)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)

        val uMvp = GLES20.glGetUniformLocation(charProgram, "uMVP")
        val uModel = GLES20.glGetUniformLocation(charProgram, "uModel")
        val uNormalMat = GLES20.glGetUniformLocation(charProgram, "uNormalMat")
        val uCamPos = GLES20.glGetUniformLocation(charProgram, "uCamPos")
        val uLight0Dir = GLES20.glGetUniformLocation(charProgram, "uLight0Dir")
        val uLight0Diff = GLES20.glGetUniformLocation(charProgram, "uLight0Diff")
        val uLight0Amb = GLES20.glGetUniformLocation(charProgram, "uLight0Amb")
        val uMatDiff = GLES20.glGetUniformLocation(charProgram, "uMatDiff")
        val uMatSpec = GLES20.glGetUniformLocation(charProgram, "uMatSpec")
        val uMatShine = GLES20.glGetUniformLocation(charProgram, "uMatShine")
        val uFogColor = GLES20.glGetUniformLocation(charProgram, "uFogColor")
        val uFogParams = GLES20.glGetUniformLocation(charProgram, "uFogParams")

        val aPos = GLES20.glGetAttribLocation(charProgram, "aPos")
        val aNorm = GLES20.glGetAttribLocation(charProgram, "aNorm")

        GLES20.glUniform3f(
            uCamPos,
            playerCtrl.viewPos.x.toFloat(),
            playerCtrl.viewPos.y.toFloat(),
            playerCtrl.viewPos.z.toFloat()
        )
        GLES20.glUniform3fv(uLight0Dir, 1, lightDir0, 0)
        GLES20.glUniform3fv(uLight0Diff, 1, envConfig.light0.diffuse, 0)
        GLES20.glUniform3fv(uLight0Amb, 1, envConfig.light0.ambient, 0)
        GLES20.glUniform3fv(uFogColor, 1, envConfig.fogColor, 0)
        GLES20.glUniform3f(
            uFogParams,
            envConfig.fogStart,
            envConfig.fogEnd.coerceAtLeast(envConfig.fogStart + 10f),
            if (envConfig.fogEnabled) 1f else 0f
        )

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aNorm)

        var boundMesh: SphereMesh? = null
        charShape.traverseVisible { mat: Mat4d, normMat: Mat4d, material, divisions, _ ->
            val mesh = when {
                divisions <= 5 -> sphereLow
                divisions <= 8 -> sphereMed
                else -> sphereHigh
            } ?: return@traverseVisible

            if (mesh !== boundMesh) {
                boundMesh = mesh
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vbo)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.ibo)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 24, 0)
                GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, 24, 12)
            }

            mat.toFloatArray(modelMatrix)
            normMat.toFloatArray(normalMatrix)
            Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
            GLES20.glUniformMatrix4fv(uNormalMat, 1, false, normalMatrix, 0)
            GLES20.glUniform3fv(uMatDiff, 1, material.diffuse, 0)
            GLES20.glUniform3fv(uMatSpec, 1, material.specular, 0)
            GLES20.glUniform1f(uMatShine, material.shininess.coerceAtLeast(2f))
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
        }

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNorm)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun drawCharacterShadow() {
        val px = playerCtrl.cpos.x
        val pz = playerCtrl.cpos.z
        val groundY = course.findYCoord(px, pz)
        val heightAbove = (playerCtrl.cpos.y - groundY).coerceAtLeast(0.0)
        val radius = (0.58 + heightAbove * 0.08).coerceAtMost(1.1)
        val alpha = (0.34 - heightAbove * 0.06).coerceIn(0.08, 0.34).toFloat()

        // 12-segment disc hugging the terrain height
        val segs = 12
        var ptr = 0
        val cy = (groundY + 0.04).toFloat()
        for (i in 0 until segs) {
            val a1 = 2.0 * Math.PI * i / segs
            val a2 = 2.0 * Math.PI * (i + 1) / segs
            val x1 = px + cos(a1) * radius
            val z1 = pz + sin(a1) * radius * 1.25
            val y1 = course.findYCoord(x1, z1) + 0.04
            val x2 = px + cos(a2) * radius
            val z2 = pz + sin(a2) * radius * 1.25
            val y2 = course.findYCoord(x2, z2) + 0.04

            // pos(3), uv(2), alpha(1)
            ptr = putPartVert(ptr, px.toFloat(), cy, pz.toFloat(), 0.5f, 0.5f, alpha)
            ptr = putPartVert(ptr, x1.toFloat(), y1.toFloat(), z1.toFloat(), 0.5f, 0.5f, 0f)
            ptr = putPartVert(ptr, x2.toFloat(), y2.toFloat(), z2.toFloat(), 0.5f, 0.5f, 0f)
        }
        drawDynamicParticles(ptr / 6, textureId = 0, r = 0.05f, g = 0.08f, b = 0.14f, useTexture = false)
    }

    private fun drawTrackMarks() {
        if (snowTrackTex == 0) return
        val vz = playerCtrl.viewPos.z.toFloat()
        var ptr = 0
        for (q in particles.trackMarks) {
            if (!q.active) continue
            if (vz - q.z1 > FORWARD_CLIP_DIST || q.z1 - vz > BACKWARD_CLIP_DIST + 12f) continue
            if (ptr + 36 > MAX_DYN_FLOATS) break
            // tri 1: v1, v2, v4; tri 2: v1, v4, v3
            ptr = putPartVert(ptr, q.x1, q.y1, q.z1, 0f, 0f, q.alpha)
            ptr = putPartVert(ptr, q.x2, q.y2, q.z2, 1f, 0f, q.alpha)
            ptr = putPartVert(ptr, q.x4, q.y4, q.z4, 1f, 1f, q.alpha)
            ptr = putPartVert(ptr, q.x1, q.y1, q.z1, 0f, 0f, q.alpha)
            ptr = putPartVert(ptr, q.x4, q.y4, q.z4, 1f, 1f, q.alpha)
            ptr = putPartVert(ptr, q.x3, q.y3, q.z3, 0f, 1f, q.alpha)
        }
        if (ptr > 0) {
            drawDynamicParticles(ptr / 6, snowTrackTex, 0.85f, 0.90f, 0.98f, useTexture = true)
        }
    }

    private fun drawTreesAndItems() {
        GLES20.glUseProgram(objectProgram)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val uMvp = GLES20.glGetUniformLocation(objectProgram, "uMVP")
        val uTex = GLES20.glGetUniformLocation(objectProgram, "uTex")
        val uCamPos = GLES20.glGetUniformLocation(objectProgram, "uCamPos")
        val uTint = GLES20.glGetUniformLocation(objectProgram, "uTint")
        val uFogColor = GLES20.glGetUniformLocation(objectProgram, "uFogColor")
        val uFogParams = GLES20.glGetUniformLocation(objectProgram, "uFogParams")

        val aPos = GLES20.glGetAttribLocation(objectProgram, "aPos")
        val aUv = GLES20.glGetAttribLocation(objectProgram, "aUv")

        GLES20.glUniformMatrix4fv(uMvp, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(
            uCamPos,
            playerCtrl.viewPos.x.toFloat(),
            playerCtrl.viewPos.y.toFloat(),
            playerCtrl.viewPos.z.toFloat()
        )
        // Lit tint from environment light0
        val amb = envConfig.light0.ambient
        val diff = envConfig.light0.diffuse
        GLES20.glUniform3f(
            uTint,
            (amb[0] + diff[0] * 0.65f).coerceAtMost(1.1f),
            (amb[1] + diff[1] * 0.65f).coerceAtMost(1.1f),
            (amb[2] + diff[2] * 0.65f).coerceAtMost(1.1f)
        )
        GLES20.glUniform3fv(uFogColor, 1, envConfig.fogColor, 0)
        GLES20.glUniform3f(
            uFogParams,
            envConfig.fogStart,
            envConfig.fogEnd.coerceAtLeast(envConfig.fogStart + 10f),
            if (envConfig.fogEnabled) 1f else 0f
        )

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(uTex, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)

        val vz = playerCtrl.viewPos.z
        val vx = playerCtrl.viewPos.x

        // Group trees & items by textureId for minimal state switches
        var currentTex = -1
        var ptr = 0

        fun flush() {
            if (ptr == 0 || currentTex <= 0) {
                ptr = 0
                return
            }
            dynBuffer.position(0)
            dynBuffer.put(dynScratch, 0, ptr)
            dynBuffer.position(0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currentTex)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 20, dynBuffer)
            dynBuffer.position(3)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 20, dynBuffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, ptr / 5)
            ptr = 0
        }

        // Draw cross-quad trees & shrubs
        for (tree in course.collidables) {
            val dz = vz - tree.pt.z
            if (dz > FORWARD_CLIP_DIST || -dz > BACKWARD_CLIP_DIST) continue
            val tid = objectTextures[tree.treeType] ?: continue
            if (tid != currentTex || ptr + 60 > MAX_DYN_FLOATS) {
                flush()
                currentTex = tid
            }
            val cx = tree.pt.x.toFloat()
            val cy = tree.pt.y.toFloat()
            val cz = tree.pt.z.toFloat()
            val r = (tree.diam * 0.5).toFloat()
            val h = tree.height.toFloat()

            // Quad 1 (X-aligned)
            ptr = putObjQuad(
                ptr,
                cx - r, cy, cz,
                cx + r, cy, cz,
                cx + r, cy + h, cz,
                cx - r, cy + h, cz
            )
            // Quad 2 (Z-aligned)
            ptr = putObjQuad(
                ptr,
                cx, cy, cz - r,
                cx, cy, cz + r,
                cx, cy + h, cz + r,
                cx, cy + h, cz - r
            )
        }
        flush()

        // Draw non-collidable items (herring, flags, start/finish gates)
        for (item in course.items) {
            if (item.collectable == 0 || !item.type.drawable) continue
            val dz = vz - item.pt.z
            if (dz > FORWARD_CLIP_DIST || -dz > BACKWARD_CLIP_DIST) continue
            val tid = objectTextures[item.type.index] ?: continue
            if (tid != currentTex || ptr + 30 > MAX_DYN_FLOATS) {
                flush()
                currentTex = tid
            }
            val cx = item.pt.x.toFloat()
            val bob = if (item.collectable == 1) (sin(animTime * 4.5f + cx) * 0.08f + 0.12f) else 0f
            val cy = item.pt.y.toFloat() + bob
            val cz = item.pt.z.toFloat()
            val r = (item.diam * 0.5).toFloat()
            val h = item.height.toFloat()

            var nx: Double
            var nz: Double
            if (item.type.useNormal) {
                nx = item.type.normal.x
                nz = item.type.normal.z
            } else {
                nx = vx - item.pt.x
                nz = vz - item.pt.z
            }
            val len = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-6)
            nx /= len
            nz /= len

            val rx = (-r * nz).toFloat()
            val rz = (r * nx).toFloat()
            ptr = putObjQuad(
                ptr,
                cx + rx, cy, cz + rz,
                cx - rx, cy, cz - rz,
                cx - rx, cy + h, cz - rz,
                cx + rx, cy + h, cz + rz
            )
        }
        flush()

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun drawParticles() {
        if (snowParticleTex == 0) return
        // Camera right and up vectors from view matrix rows
        val rightX = camera.glViewMatrix[0]
        val rightY = camera.glViewMatrix[4]
        val rightZ = camera.glViewMatrix[8]
        val upX = camera.glViewMatrix[1]
        val upY = camera.glViewMatrix[5]
        val upZ = camera.glViewMatrix[9]

        var ptr = 0
        for (p in particles.spray) {
            if (!p.active) continue
            if (ptr + 36 > MAX_DYN_FLOATS) break
            val lifeFrac = (p.age / p.death).coerceIn(0f, 1f)
            val sz = p.baseSize * (1f + lifeFrac * 1.4f)
            val alpha = (1f - lifeFrac) * 0.85f
            val u0 = if (p.tile == 1 || p.tile == 2) 0.5f else 0f
            val v0 = if (p.tile >= 2) 0.5f else 0f
            ptr = putBillboard(ptr, p.x, p.y, p.z, sz, rightX, rightY, rightZ, upX, upY, upZ, u0, v0, u0 + 0.5f, v0 + 0.5f, alpha)
        }

        if (sessionConfig.snowEnabled) {
            for (f in particles.snowflakes) {
                if (ptr + 36 > MAX_DYN_FLOATS) break
                ptr = putBillboard(ptr, f.x, f.y, f.z, f.size, rightX, rightY, rightZ, upX, upY, upZ, 0f, 0f, 0.5f, 0.5f, 0.78f)
            }
        }

        if (ptr > 0) {
            val pc = envConfig.particleColor
            drawDynamicParticles(ptr / 6, snowParticleTex, pc[0], pc[1], pc[2], useTexture = true)
        }
    }

    private fun putBillboard(
        startPtr: Int,
        cx: Float, cy: Float, cz: Float,
        s: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        u0: Float, v0: Float, u1: Float, v1: Float,
        alpha: Float
    ): Int {
        val ax = cx - rx * s - ux * s; val ay = cy - ry * s - uy * s; val az = cz - rz * s - uz * s
        val bx = cx + rx * s - ux * s; val by = cy + ry * s - uy * s; val bz = cz + rz * s - uz * s
        val cx2 = cx + rx * s + ux * s; val cy2 = cy + ry * s + uy * s; val cz2 = cz + rz * s + uz * s
        val dx = cx - rx * s + ux * s; val dy = cy - ry * s + uy * s; val dz = cz - rz * s + uz * s

        var ptr = startPtr
        ptr = putPartVert(ptr, ax, ay, az, u0, v1, alpha)
        ptr = putPartVert(ptr, bx, by, bz, u1, v1, alpha)
        ptr = putPartVert(ptr, cx2, cy2, cz2, u1, v0, alpha)
        ptr = putPartVert(ptr, ax, ay, az, u0, v1, alpha)
        ptr = putPartVert(ptr, cx2, cy2, cz2, u1, v0, alpha)
        ptr = putPartVert(ptr, dx, dy, dz, u0, v0, alpha)
        return ptr
    }

    private fun drawDynamicParticles(
        vertCount: Int,
        textureId: Int,
        r: Float,
        g: Float,
        b: Float,
        useTexture: Boolean
    ) {
        GLES20.glUseProgram(particleProgram)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)

        val uMvp = GLES20.glGetUniformLocation(particleProgram, "uMVP")
        val uTex = GLES20.glGetUniformLocation(particleProgram, "uTex")
        val uColor = GLES20.glGetUniformLocation(particleProgram, "uColor")
        val uUseTex = GLES20.glGetUniformLocation(particleProgram, "uUseTex")
        val aPos = GLES20.glGetAttribLocation(particleProgram, "aPos")
        val aUv = GLES20.glGetAttribLocation(particleProgram, "aUv")
        val aAlpha = GLES20.glGetAttribLocation(particleProgram, "aAlpha")

        GLES20.glUniformMatrix4fv(uMvp, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(uColor, r, g, b)
        GLES20.glUniform1f(uUseTex, if (useTexture) 1f else 0f)
        if (useTexture && textureId != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glUniform1i(uTex, 0)
        }

        dynBuffer.position(0)
        dynBuffer.put(dynScratch, 0, vertCount * 6)
        dynBuffer.position(0)

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glEnableVertexAttribArray(aAlpha)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 24, dynBuffer)
        dynBuffer.position(3)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 24, dynBuffer)
        dynBuffer.position(5)
        GLES20.glVertexAttribPointer(aAlpha, 1, GLES20.GL_FLOAT, false, 24, dynBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDisableVertexAttribArray(aAlpha)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun putObjQuad(
        startPtr: Int,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float
    ): Int {
        var p = startPtr
        // tri 1: 0,1,2
        dynScratch[p++] = x0; dynScratch[p++] = y0; dynScratch[p++] = z0; dynScratch[p++] = 0f; dynScratch[p++] = 1f
        dynScratch[p++] = x1; dynScratch[p++] = y1; dynScratch[p++] = z1; dynScratch[p++] = 1f; dynScratch[p++] = 1f
        dynScratch[p++] = x2; dynScratch[p++] = y2; dynScratch[p++] = z2; dynScratch[p++] = 1f; dynScratch[p++] = 0f
        // tri 2: 0,2,3
        dynScratch[p++] = x0; dynScratch[p++] = y0; dynScratch[p++] = z0; dynScratch[p++] = 0f; dynScratch[p++] = 1f
        dynScratch[p++] = x2; dynScratch[p++] = y2; dynScratch[p++] = z2; dynScratch[p++] = 1f; dynScratch[p++] = 0f
        dynScratch[p++] = x3; dynScratch[p++] = y3; dynScratch[p++] = z3; dynScratch[p++] = 0f; dynScratch[p++] = 0f
        return p
    }

    private fun putPartVert(p: Int, x: Float, y: Float, z: Float, u: Float, v: Float, a: Float): Int {
        dynScratch[p] = x
        dynScratch[p + 1] = y
        dynScratch[p + 2] = z
        dynScratch[p + 3] = u
        dynScratch[p + 4] = v
        dynScratch[p + 5] = a
        return p + 6
    }

    private fun normalizeDir(src: FloatArray, dst: FloatArray) {
        val len = sqrt(src[0] * src[0] + src[1] * src[1] + src[2] * src[2]).coerceAtLeast(1e-5f)
        dst[0] = src[0] / len
        dst[1] = src[1] / len
        dst[2] = src[2] / len
    }

    private class FloatArrayList(initialCapacity: Int) {
        private var data = FloatArray(initialCapacity)
        var size = 0
            private set

        fun add9(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Float, h: Float, i: Float) {
            if (size + 9 > data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = a; data[size++] = b; data[size++] = c
            data[size++] = d; data[size++] = e; data[size++] = f
            data[size++] = g; data[size++] = h; data[size++] = i
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }

    companion object {
        private const val TEX_SCALE = 6f
        private const val FORWARD_CLIP_DIST = 95f
        private const val BACKWARD_CLIP_DIST = 12f
        private const val MAX_DYN_FLOATS = 32768
        private val ZERO_VEC3 = floatArrayOf(0f, 0f, 0f)

        private const val SKY_VS = """
            uniform mat4 uMVP;
            attribute vec3 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val SKY_FS = """
            precision mediump float;
            uniform sampler2D uTex;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uTex, vUv);
            }
        """

        private const val TERRAIN_VS = """
            uniform mat4 uMVP;
            uniform vec3 uCamPos;
            attribute vec3 aPos;
            attribute vec3 aNorm;
            attribute vec2 aUv;
            attribute float aAlpha;
            varying vec3 vWorldPos;
            varying vec3 vNorm;
            varying vec2 vUv;
            varying float vAlpha;
            varying float vCamDist;
            void main() {
                vWorldPos = aPos;
                vNorm = aNorm;
                vUv = aUv;
                vAlpha = aAlpha;
                vCamDist = distance(aPos, uCamPos);
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val TERRAIN_FS = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec3 uCamPos;
            uniform vec3 uLight0Dir;
            uniform vec3 uLight0Diff;
            uniform vec3 uLight0Amb;
            uniform vec3 uLight1Dir;
            uniform vec3 uLight1Diff;
            uniform vec3 uFogColor;
            uniform vec3 uFogParams;
            uniform float uShiny;
            varying vec3 vWorldPos;
            varying vec3 vNorm;
            varying vec2 vUv;
            varying float vAlpha;
            varying float vCamDist;
            void main() {
                vec3 n = normalize(vNorm);
                float ndl0 = max(dot(n, uLight0Dir), 0.0);
                float ndl1 = max(dot(n, uLight1Dir), 0.0);
                vec3 lit = uLight0Amb + uLight0Diff * ndl0 + uLight1Diff * ndl1;
                vec4 texCol = texture2D(uTex, vUv);
                vec3 col = texCol.rgb * lit;
                if (uShiny > 0.5) {
                    vec3 viewDir = normalize(uCamPos - vWorldPos);
                    vec3 halfVec = normalize(uLight0Dir + viewDir);
                    float spec = pow(max(dot(n, halfVec), 0.0), 28.0);
                    col += vec3(0.45, 0.55, 0.7) * spec;
                }
                if (uFogParams.z > 0.5) {
                    float f = clamp((vCamDist - uFogParams.x) / (uFogParams.y - uFogParams.x), 0.0, 1.0);
                    col = mix(col, uFogColor, f);
                }
                gl_FragColor = vec4(col, vAlpha);
            }
        """

        private const val CHAR_VS = """
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform mat4 uNormalMat;
            uniform vec3 uCamPos;
            attribute vec3 aPos;
            attribute vec3 aNorm;
            varying vec3 vWorldPos;
            varying vec3 vNorm;
            varying float vCamDist;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorldPos = wp.xyz;
                vNorm = mat3(uNormalMat) * aNorm;
                vCamDist = distance(wp.xyz, uCamPos);
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val CHAR_FS = """
            precision mediump float;
            uniform vec3 uCamPos;
            uniform vec3 uLight0Dir;
            uniform vec3 uLight0Diff;
            uniform vec3 uLight0Amb;
            uniform vec3 uMatDiff;
            uniform vec3 uMatSpec;
            uniform float uMatShine;
            uniform vec3 uFogColor;
            uniform vec3 uFogParams;
            varying vec3 vWorldPos;
            varying vec3 vNorm;
            varying float vCamDist;
            void main() {
                vec3 n = normalize(vNorm);
                float ndl = max(dot(n, uLight0Dir), 0.0);
                vec3 viewDir = normalize(uCamPos - vWorldPos);
                vec3 halfVec = normalize(uLight0Dir + viewDir);
                float spec = pow(max(dot(n, halfVec), 0.0), uMatShine);
                vec3 col = uMatDiff * (uLight0Amb * 0.85 + uLight0Diff * ndl) + uMatSpec * spec;
                if (uFogParams.z > 0.5) {
                    float f = clamp((vCamDist - uFogParams.x) / (uFogParams.y - uFogParams.x), 0.0, 1.0);
                    col = mix(col, uFogColor, f * 0.65);
                }
                gl_FragColor = vec4(col, 1.0);
            }
        """

        private const val OBJECT_VS = """
            uniform mat4 uMVP;
            uniform vec3 uCamPos;
            attribute vec3 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            varying float vCamDist;
            void main() {
                vUv = aUv;
                vCamDist = distance(aPos, uCamPos);
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val OBJECT_FS = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec3 uTint;
            uniform vec3 uFogColor;
            uniform vec3 uFogParams;
            varying vec2 vUv;
            varying float vCamDist;
            void main() {
                vec4 texCol = texture2D(uTex, vUv);
                if (texCol.a < 0.35) discard;
                vec3 col = texCol.rgb * uTint;
                if (uFogParams.z > 0.5) {
                    float f = clamp((vCamDist - uFogParams.x) / (uFogParams.y - uFogParams.x), 0.0, 1.0);
                    col = mix(col, uFogColor, f);
                }
                gl_FragColor = vec4(col, texCol.a);
            }
        """

        private const val PARTICLE_VS = """
            uniform mat4 uMVP;
            attribute vec3 aPos;
            attribute vec2 aUv;
            attribute float aAlpha;
            varying vec2 vUv;
            varying float vAlpha;
            void main() {
                vUv = aUv;
                vAlpha = aAlpha;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val PARTICLE_FS = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec3 uColor;
            uniform float uUseTex;
            varying vec2 vUv;
            varying float vAlpha;
            void main() {
                if (uUseTex > 0.5) {
                    vec4 t = texture2D(uTex, vUv);
                    float a = t.a * vAlpha;
                    if (a < 0.02) discard;
                    gl_FragColor = vec4(t.rgb * uColor, a);
                } else {
                    gl_FragColor = vec4(uColor, vAlpha);
                }
            }
        """
    }
}
