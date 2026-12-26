package com.example.tuxracer_android.engine.data

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.tuxracer_android.engine.math.Plane
import com.example.tuxracer_android.engine.math.Polygon
import com.example.tuxracer_android.engine.math.Polyhedron
import com.example.tuxracer_android.engine.math.Vec2d
import com.example.tuxracer_android.engine.math.Vec2i
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.math.cross
import com.example.tuxracer_android.engine.math.degToRad
import com.example.tuxracer_android.engine.math.dot
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.tan
import kotlin.random.Random

enum class LightCondition(val dirName: String, val label: String) {
    SUNNY("sunny", "Sunny"),
    CLOUDY("cloudy", "Cloudy"),
    EVENING("evening", "Evening"),
    NIGHT("night", "Night");

    companion object {
        fun fromName(name: String): LightCondition =
            entries.firstOrNull { it.dirName.equals(name, ignoreCase = true) } ?: SUNNY
    }
}

data class TerrainType(
    val index: Int,
    val name: String,
    val textureFile: String,
    val soundName: String,
    val colorR: Int,
    val colorG: Int,
    val colorB: Int,
    val particles: Boolean,
    val trackmarks: Boolean,
    val shiny: Boolean,
    val friction: Double,
    val depth: Double
)

data class ObjectType(
    val index: Int,
    val name: String,
    val textureFile: String,
    val collectable: Int, // 1 = collectable (herring), -1 = not collectable
    val collidable: Boolean,
    val drawable: Boolean,
    val resetPoint: Boolean,
    val useNormal: Boolean,
    val normal: Vec3d
)

data class CourseCollidable(
    var pt: Vec3d,
    val height: Double,
    val diam: Double,
    val treeType: Int
)

data class CourseItem(
    var pt: Vec3d,
    val height: Double,
    val diam: Double,
    var collectable: Int, // 1 = active, 0 = collected, -1 = non-collectable
    val type: ObjectType
)

data class CourseInfo(
    val name: String,
    val dir: String,
    val author: String,
    val description: String,
    val size: Vec2d,
    val playSize: Vec2d,
    val angle: Double,
    val scale: Double,
    val start: Vec2d,
    val envName: String,
    val musicTheme: String,
    val finishBrake: Double,
    val useKeyframe: Boolean,
    val previewAssetPath: String
)

data class RaceEventInfo(
    val id: String,
    val courseDir: String,
    val light: LightCondition,
    val snow: Boolean,
    val wind: Boolean,
    val targetHerring: Int,
    val targetTimeSec: Int,
    val musicTheme: String
)

data class CupInfo(
    val id: String,
    val name: String,
    val description: String,
    val races: List<RaceEventInfo>
)

data class CharacterInfo(
    val name: String,
    val dir: String
)

data class LightConfig(
    val enabled: Boolean,
    val position: FloatArray,
    val diffuse: FloatArray,
    val ambient: FloatArray,
    val specular: FloatArray
)

data class EnvConfig(
    val envDir: String,
    val fogEnabled: Boolean,
    val fogStart: Float,
    val fogEnd: Float,
    val fogColor: FloatArray,
    val particleColor: FloatArray,
    val light0: LightConfig,
    val light1: LightConfig
)

class CourseRepository(private val assets: AssetManager) {
    val terrainTypes: List<TerrainType>
    val objectTypes: List<ObjectType>
    val objectIndex: Map<String, Int>
    val courses: List<CourseInfo>
    val cups: List<CupInfo>
    val characters: List<CharacterInfo>
    val treePolyhedron: Polyhedron

    init {
        terrainTypes = loadTerrainTypes()
        objectTypes = loadObjectTypes()
        objectIndex = objectTypes.associate { it.name to it.index }
        courses = loadDefaultCourses()
        cups = loadCups()
        characters = loadCharacters()
        treePolyhedron = makeTreePolyhedron()
    }

    private fun ensurePng(file: String): String {
        if (file.isEmpty()) return ""
        return if (file.endsWith(".png", ignoreCase = true)) file else "$file.png"
    }

    private fun loadTerrainTypes(): List<TerrainType> {
        val lines = SpListParser.load(assets, "etr/terrains/terrains.lst")
        return lines.mapIndexed { idx, line ->
            val col = SpListParser.spColorRgb(line, "col")
            TerrainType(
                index = idx,
                name = SpListParser.spStr(line, "name", "terrain_$idx"),
                textureFile = ensurePng(SpListParser.spStr(line, "texture", "snow.png")),
                soundName = SpListParser.spStr(line, "sound", ""),
                colorR = col[0],
                colorG = col[1],
                colorB = col[2],
                particles = SpListParser.spBool(line, "part", false),
                trackmarks = SpListParser.spBool(line, "trackmarks", false),
                shiny = SpListParser.spBool(line, "shiny", false),
                friction = SpListParser.spDouble(line, "friction", 0.5),
                depth = SpListParser.spDouble(line, "depth", 0.01)
            )
        }
    }

    private fun loadObjectTypes(): List<ObjectType> {
        val lines = SpListParser.load(assets, "etr/objects/object_types.lst")
        return lines.mapIndexed { idx, line ->
            val drawable = SpListParser.spBool(line, "draw", true)
            val snap = SpListParser.spBool(line, "snap", true)
            val useNorm = SpListParser.spBool(line, "usenorm", false)
            val norm = if (useNorm) {
                SpListParser.spVec3(line, "norm", Vec3d(0.0, 1.0, 0.0)).normalized()
            } else {
                Vec3d(0.0, 1.0, 0.0)
            }
            ObjectType(
                index = idx,
                name = SpListParser.spStr(line, "name", "obj_$idx"),
                textureFile = if (drawable) ensurePng(SpListParser.spStr(line, "texture", "")) else "",
                collectable = if (snap) 1 else -1,
                collidable = SpListParser.spBool(line, "coll", false),
                drawable = drawable,
                resetPoint = SpListParser.spBool(line, "reset", false),
                useNormal = useNorm,
                normal = norm
            )
        }
    }

    private fun loadDefaultCourses(): List<CourseInfo> {
        val lines = SpListParser.load(assets, "etr/courses/default/courses.lst")
        val list = ArrayList<CourseInfo>(lines.size)
        for (line in lines) {
            val name = SpListParser.spStr(line, "name")
            val dir = SpListParser.spStr(line, "dir")
            if (dir.isEmpty()) continue
            val dimLines = SpListParser.load(assets, "etr/courses/default/$dir/course.dim")
            val dim = dimLines.firstOrNull() ?: ""
            val descLine = if (dimLines.size >= 2) dimLines.last() else dim
            val desc = SpListParser.spStr(descLine, "desc", "Race down the mountain and collect herring!")
            list.add(
                CourseInfo(
                    name = name.ifEmpty { dir },
                    dir = dir,
                    author = SpListParser.spStr(dim, "author", "Extreme Tux Racer"),
                    description = desc,
                    size = Vec2d(
                        SpListParser.spDouble(dim, "width", 100.0),
                        SpListParser.spDouble(dim, "length", 1000.0)
                    ),
                    playSize = Vec2d(
                        SpListParser.spDouble(dim, "play_width", 90.0),
                        SpListParser.spDouble(dim, "play_length", 900.0)
                    ),
                    angle = SpListParser.spDouble(dim, "angle", 10.0),
                    scale = SpListParser.spDouble(dim, "scale", 10.0),
                    start = Vec2d(
                        SpListParser.spDouble(dim, "startx", 50.0),
                        SpListParser.spDouble(dim, "starty", 5.0)
                    ),
                    envName = SpListParser.spStr(dim, "env", "etr"),
                    musicTheme = SpListParser.spStr(dim, "theme", "normal"),
                    finishBrake = SpListParser.spDouble(dim, "finish_brake", 20.0),
                    useKeyframe = SpListParser.spBool(dim, "use_keyframe", false),
                    previewAssetPath = "etr/courses/default/$dir/preview.png"
                )
            )
        }
        return list
    }

    private fun loadCups(): List<CupInfo> {
        val lines = SpListParser.load(assets, "etr/courses/events.lst")
        val racesById = LinkedHashMap<String, RaceEventInfo>()
        val result = ArrayList<CupInfo>()
        for (line in lines) {
            when (SpListParser.spInt(line, "struct", -1)) {
                0 -> {
                    val id = SpListParser.spStr(line, "race")
                    val herrings = SpListParser.spIntArray(line, "herring", 3, 15)
                    val times = SpListParser.spIntArray(line, "time", 3, 60)
                    racesById[id] = RaceEventInfo(
                        id = id,
                        courseDir = SpListParser.spStr(line, "course"),
                        light = LightCondition.fromName(SpListParser.spStr(line, "light", "sunny")),
                        snow = SpListParser.spInt(line, "snow", 0) > 0,
                        wind = SpListParser.spInt(line, "wind", 0) > 0,
                        targetHerring = herrings[0],
                        targetTimeSec = times[0],
                        musicTheme = SpListParser.spStr(line, "theme", "normal")
                    )
                }
                1 -> {
                    val id = SpListParser.spStr(line, "cup")
                    val name = SpListParser.spStr(line, "name", id)
                    val desc = SpListParser.spStr(line, "desc", "")
                    val count = SpListParser.spInt(line, "num", 0)
                    val cupRaces = ArrayList<RaceEventInfo>()
                    for (i in 1..count) {
                        val rId = SpListParser.spStr(line, i.toString())
                        racesById[rId]?.let { cupRaces.add(it) }
                    }
                    if (cupRaces.isNotEmpty()) {
                        result.add(CupInfo(id, name, desc, cupRaces))
                    }
                }
            }
        }
        return result
    }

    private fun loadCharacters(): List<CharacterInfo> {
        val lines = SpListParser.load(assets, "etr/char/characters.lst")
        val list = lines.mapNotNull { line ->
            val name = SpListParser.spStr(line, "name")
            val dir = SpListParser.spStr(line, "dir")
            if (name.isNotEmpty() && dir.isNotEmpty()) CharacterInfo(name, dir) else null
        }
        return list.ifEmpty { listOf(CharacterInfo("Tux", "tux")) }
    }

    fun loadEnvConfig(envName: String, light: LightCondition): EnvConfig {
        val folder = if (envName.equals("tuxracer", ignoreCase = true)) "tuxracer" else "etr"
        val dir = "etr/env/$folder/${light.dirName}"
        val lines = SpListParser.load(assets, "$dir/light.lst")

        var fogOn = true
        var fogStart = 20f
        var fogEnd = 85f
        var fogColor = floatArrayOf(0.88f, 0.92f, 1.0f, 1.0f)
        var partColor = floatArrayOf(0.85f, 0.9f, 1.0f, 1.0f)

        var light0 = LightConfig(
            enabled = true,
            position = floatArrayOf(1f, 2f, 2f, 0f),
            diffuse = floatArrayOf(1f, 0.9f, 1f, 1f),
            ambient = floatArrayOf(0.45f, 0.53f, 0.75f, 1f),
            specular = floatArrayOf(0.6f, 0.6f, 0.6f, 1f)
        )
        var light1 = LightConfig(
            enabled = false,
            position = floatArrayOf(-1f, 1f, 2f, 0f),
            diffuse = floatArrayOf(0.3f, 0.3f, 0.3f, 1f),
            ambient = floatArrayOf(0f, 0f, 0f, 0f),
            specular = floatArrayOf(0.8f, 0.8f, 0.8f, 1f)
        )

        for (line in lines) {
            val lightIdxStr = SpListParser.spStr(line, "light", "")
            if (lightIdxStr.isEmpty()) {
                fogOn = SpListParser.spBool(line, "fog", true)
                fogStart = SpListParser.spFloat(line, "fogstart", 20f)
                fogEnd = SpListParser.spFloat(line, "fogend", 85f)
                fogColor = SpListParser.spFloatArray(line, "fogcol", 4, 1f)
                partColor = SpListParser.spFloatArray(line, "partcol", 4, 1f)
            } else {
                val idx = lightIdxStr.toIntOrNull() ?: -1
                val cfg = LightConfig(
                    enabled = true,
                    position = SpListParser.spFloatArray(line, "pos", 4, 0f),
                    diffuse = SpListParser.spFloatArray(line, "diff", 4, 1f),
                    ambient = SpListParser.spFloatArray(line, "amb", 4, 0f),
                    specular = SpListParser.spFloatArray(line, "spec", 4, 0f)
                )
                if (idx == 0) light0 = cfg
                else if (idx == 1) light1 = cfg
            }
        }
        return EnvConfig(dir, fogOn, fogStart, fogEnd, fogColor, partColor, light0, light1)
    }

    fun loadCourse(courseInfo: CourseInfo, mirrored: Boolean = false): LoadedCourse {
        return LoadedCourse(assets, this, courseInfo, mirrored)
    }

    fun loadPreviewBitmap(courseInfo: CourseInfo): Bitmap? {
        return try {
            assets.open(courseInfo.previewAssetPath).use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun makeTreePolyhedron(): Polyhedron {
        val verts = mutableListOf(
            Vec3d(0.0, 0.0, 0.0),
            Vec3d(0.0, 0.15, 0.5),
            Vec3d(0.5, 0.15, 0.0),
            Vec3d(0.0, 0.15, -0.5),
            Vec3d(-0.5, 0.15, 0.0),
            Vec3d(0.0, 1.0, 0.0)
        )
        val polys = listOf(
            Polygon(intArrayOf(0, 1, 4)),
            Polygon(intArrayOf(0, 2, 1)),
            Polygon(intArrayOf(0, 3, 2)),
            Polygon(intArrayOf(0, 4, 3)),
            Polygon(intArrayOf(1, 5, 4)),
            Polygon(intArrayOf(2, 5, 1)),
            Polygon(intArrayOf(3, 5, 2)),
            Polygon(intArrayOf(4, 5, 3))
        )
        return Polyhedron(verts, polys)
    }
}

/**
 * Exact port of Extreme Tux Racer's CCourse (elevation map, terrain map, normals,
 * barycentric interpolation, surface weights, trees/items, and mirroring).
 */
class LoadedCourse(
    assets: AssetManager,
    val repo: CourseRepository,
    val info: CourseInfo,
    val mirrored: Boolean
) {
    val nx: Int
    val ny: Int
    val elevations: DoubleArray
    val normals: Array<Vec3d>
    val terrainIds: IntArray
    val collidables = ArrayList<CourseCollidable>()
    val items = ArrayList<CourseItem>()
    val startPt: Vec2d
    val totalHerring: Int

    private val baseHeightValue = 127.0
    private val courseDir = "etr/courses/default/${info.dir}"

    init {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val elevBmp = assets.open("$courseDir/elev.png").use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("Unable to open $courseDir/elev.png")

        nx = elevBmp.width
        ny = elevBmp.height
        elevations = DoubleArray(nx * ny)
        normals = Array(nx * ny) { Vec3d(0.0, 1.0, 0.0) }
        terrainIds = IntArray(nx * ny)

        val slope = tan(degToRad(info.angle))
        val elevPixels = IntArray(nx * ny)
        elevBmp.getPixels(elevPixels, 0, nx, 0, 0, nx, ny)
        elevBmp.recycle()

        // Match ETR's flipVertically() + Fields[(nx - 1 - x) + nx * (ny - 1 - y)]:
        // Top-down bitmap row py=0 maps to fieldY=0 (start, z=0), and px flips horizontally to nx-1-px.
        for (py in 0 until ny) {
            val rowOffset = py * nx
            val slopeDrop = (py.toDouble() / ny.toDouble()) * info.size.y * slope
            for (px in 0 until nx) {
                val red = (elevPixels[rowOffset + px] shr 16) and 0xFF
                val fieldX = nx - 1 - px
                val fieldY = py
                elevations[fieldX + nx * fieldY] =
                    ((red - baseHeightValue) / 255.0) * info.scale - slopeDrop
            }
        }

        // Load terrain map
        val terrBmp = assets.open("$courseDir/terrain.png").use { BitmapFactory.decodeStream(it, null, opts) }
        if (terrBmp != null) {
            val tw = terrBmp.width
            val th = terrBmp.height
            val terrPixels = IntArray(tw * th)
            terrBmp.getPixels(terrPixels, 0, tw, 0, 0, tw, th)
            terrBmp.recycle()
            for (py in 0 until ny) {
                val sy = (py * th / ny).coerceIn(0, th - 1)
                for (px in 0 until nx) {
                    val sx = (px * tw / nx).coerceIn(0, tw - 1)
                    val argb = terrPixels[sy * tw + sx]
                    val r = (argb shr 16) and 0xFF
                    val g = (argb shr 8) and 0xFF
                    val b = argb and 0xFF
                    val fieldX = nx - 1 - px
                    val fieldY = py
                    terrainIds[fieldX + nx * fieldY] = matchTerrain(r, g, b)
                }
            }
        }

        calcNormals()

        // Load items.lst if present, else fall back to trees.png
        val itemLines = SpListParser.load(assets, "$courseDir/items.lst")
        if (itemLines.isNotEmpty()) {
            loadItemsFromList(itemLines)
        } else {
            loadItemsFromTreesPng(assets, opts)
        }

        val sx = if (mirrored) info.size.x - info.start.x else info.start.x
        startPt = Vec2d(sx, -info.start.y)

        if (mirrored) {
            mirrorData()
        }

        totalHerring = items.count { it.collectable == 1 }
    }

    private fun matchTerrain(r: Int, g: Int, b: Int): Int {
        val list = repo.terrainTypes
        for (i in list.indices) {
            val t = list[i]
            if (abs(r - t.colorR) < 30 && abs(g - t.colorG) < 30 && abs(b - t.colorB) < 30) {
                return i
            }
        }
        return 0
    }

    private fun xCoord(x: Int): Double = x.toDouble() / (nx - 1.0) * info.size.x
    private fun zCoord(y: Int): Double = -y.toDouble() / (ny - 1.0) * info.size.y
    private fun nmlPoint(x: Int, y: Int): Vec3d = Vec3d(xCoord(x), elevations[x + nx * y], zCoord(y))

    private fun calcNormals() {
        for (y in 0 until ny) {
            for (x in 0 until nx) {
                val nml = Vec3d(0.0, 0.0, 0.0)
                val p0 = nmlPoint(x, y)

                if ((x + y) % 2 == 0) {
                    if (x > 0 && y > 0) {
                        addFaceNormal(nml, p0, nmlPoint(x, y - 1), nmlPoint(x - 1, y - 1), swap = true)
                        addFaceNormal(nml, p0, nmlPoint(x - 1, y - 1), nmlPoint(x - 1, y), swap = true)
                    }
                    if (x > 0 && y < ny - 1) {
                        addFaceNormal(nml, p0, nmlPoint(x - 1, y), nmlPoint(x - 1, y + 1), swap = true)
                        addFaceNormal(nml, p0, nmlPoint(x - 1, y + 1), nmlPoint(x, y + 1), swap = true)
                    }
                    if (x < nx - 1 && y > 0) {
                        addFaceNormal(nml, p0, nmlPoint(x + 1, y), nmlPoint(x + 1, y - 1), swap = true)
                        addFaceNormal(nml, p0, nmlPoint(x + 1, y - 1), nmlPoint(x, y - 1), swap = true)
                    }
                    if (x < nx - 1 && y < ny - 1) {
                        addFaceNormal(nml, p0, nmlPoint(x + 1, y), nmlPoint(x + 1, y + 1), swap = false)
                        addFaceNormal(nml, p0, nmlPoint(x + 1, y + 1), nmlPoint(x, y + 1), swap = false)
                    }
                } else {
                    if (x > 0 && y > 0) {
                        addFaceNormal(nml, p0, nmlPoint(x, y - 1), nmlPoint(x - 1, y), swap = true)
                    }
                    if (x > 0 && y < ny - 1) {
                        addFaceNormal(nml, p0, nmlPoint(x - 1, y), nmlPoint(x, y + 1), swap = true)
                    }
                    if (x < nx - 1 && y > 0) {
                        addFaceNormal(nml, p0, nmlPoint(x + 1, y), nmlPoint(x, y - 1), swap = true)
                    }
                    if (x < nx - 1 && y < ny - 1) {
                        addFaceNormal(nml, p0, nmlPoint(x + 1, y), nmlPoint(x, y + 1), swap = false)
                    }
                }
                nml.norm()
                normals[x + nx * y] = nml
            }
        }
    }

    private fun addFaceNormal(acc: Vec3d, p0: Vec3d, p1: Vec3d, p2: Vec3d, swap: Boolean) {
        val v1 = p1 - p0
        val v2 = p2 - p0
        val n = if (swap) cross(v2, v1) else cross(v1, v2)
        n.norm()
        acc.addAssign(n)
    }

    private fun loadItemsFromList(lines: List<String>) {
        for (line in lines) {
            val ix = SpListParser.spInt(line, "x", 0)
            val iz = SpListParser.spInt(line, "z", 0)
            val height = SpListParser.spDouble(line, "height", 1.0)
            val diam = SpListParser.spDouble(line, "diam", 1.0)
            val name = SpListParser.spStr(line, "name")
            val typeIdx = repo.objectIndex[name] ?: continue
            val objType = repo.objectTypes[typeIdx]

            val xx = (nx - ix).toDouble() / (nx - 1.0) * info.size.x
            val zz = -(ny - iz).toDouble() / (ny - 1.0) * info.size.y
            val yy = findYCoord(xx, zz)

            if (objType.collidable) {
                collidables.add(CourseCollidable(Vec3d(xx, yy, zz), height, diam, typeIdx))
            } else {
                items.add(CourseItem(Vec3d(xx, yy, zz), height, diam, objType.collectable, objType))
            }
        }
    }

    private fun loadItemsFromTreesPng(assets: AssetManager, opts: BitmapFactory.Options) {
        val treeBmp = try {
            assets.open("$courseDir/trees.png").use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Exception) {
            null
        } ?: return

        val tw = treeBmp.width
        val th = treeBmp.height
        val pixels = IntArray(tw * th)
        treeBmp.getPixels(pixels, 0, tw, 0, 0, tw, th)
        treeBmp.recycle()

        val rng = Random(info.dir.hashCode())
        for (py in 0 until min(ny, th)) {
            val yFlipped = ny - 1 - py
            for (px in 0 until min(nx, tw)) {
                val argb = pixels[py * tw + px]
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                val typeIdx = matchTreePixel(r, g, b)
                if (typeIdx < 0 || typeIdx >= repo.objectTypes.size) continue
                val objType = repo.objectTypes[typeIdx]

                val xx = (nx - px).toDouble() / (nx - 1.0) * info.size.x
                val zz = -(ny - yFlipped).toDouble() / (ny - 1.0) * info.size.y
                val yy = findYCoord(xx, zz)

                val height: Double
                val diam: Double
                when (typeIdx) {
                    5 -> {
                        height = rng.nextDouble(2.0, 5.0)
                        diam = rng.nextDouble(height / 1.4, height)
                    }
                    6 -> {
                        height = rng.nextDouble(3.0, 6.5)
                        diam = rng.nextDouble(height / 1.4, height)
                    }
                    7 -> {
                        height = rng.nextDouble(1.0, 2.2)
                        diam = rng.nextDouble(height / 1.4, height)
                    }
                    2, 3 -> {
                        height = 6.0; diam = 9.0
                    }
                    else -> {
                        height = 1.0; diam = 1.0
                    }
                }

                if (objType.collidable) {
                    collidables.add(CourseCollidable(Vec3d(xx, yy, zz), height, diam, typeIdx))
                } else {
                    items.add(CourseItem(Vec3d(xx, yy, zz), height, diam, objType.collectable, objType))
                }
            }
        }
    }

    private fun matchTreePixel(r: Int, g: Int, b: Int): Int = when {
        r < 150 && b > 200 -> 0
        abs(r - 194) < 10 && abs(g - 40) < 10 && abs(b - 40) < 10 -> 1
        abs(r - 128) < 10 && abs(g - 128) < 10 && b < 10 -> 2
        r > 220 && g > 220 && b < 20 -> 3
        r > 220 && abs(g - 128) < 10 && b > 220 -> 4
        r > 220 && g > 220 && b > 220 -> 5
        r > 220 && abs(g - 96) < 10 && b < 40 -> 6
        r < 40 && g > 220 && b < 80 -> 7
        else -> -1
    }

    private fun mirrorData() {
        for (y in 0 until ny) {
            for (x in 0 until nx / 2) {
                val i1 = x + nx * y
                val i2 = (nx - 1 - x) + nx * y
                val tmpE = elevations[i1]
                elevations[i1] = elevations[i2]
                elevations[i2] = tmpE

                val tmpT = terrainIds[i1]
                terrainIds[i1] = terrainIds[i2]
                terrainIds[i2] = tmpT

                val tmpN = normals[i1]
                normals[i1] = normals[i2]
                normals[i2] = tmpN
                normals[i1].x *= -1.0
                normals[i2].x *= -1.0
            }
        }
        for (c in collidables) {
            c.pt.x = info.size.x - c.pt.x
            c.pt.y = findYCoord(c.pt.x, c.pt.z)
        }
        for (it in items) {
            it.pt.x = info.size.x - it.pt.x
            it.pt.y = findYCoord(it.pt.x, it.pt.z)
        }
    }

    fun resetCollectables() {
        for (it in items) {
            if (it.type.collectable == 1) {
                it.collectable = 1
            }
        }
    }

    fun getBaseHeight(distance: Double): Double {
        val slope = tan(degToRad(info.angle))
        return -slope * distance - baseHeightValue / 255.0 * info.scale
    }

    fun getMaxHeight(distance: Double): Double = getBaseHeight(distance) + info.scale

    private data class BaryResult(
        val idx0: Vec2i,
        val idx1: Vec2i,
        val idx2: Vec2i,
        val u: Double,
        val v: Double
    )

    private fun findBarycentric(x: Double, z: Double): BaryResult {
        var xidx = x / info.size.x * (nx - 1.0)
        var yidx = -z / info.size.y * (ny - 1.0)
        val rawX = xidx
        val rawY = yidx

        if (xidx < 0.0) xidx = 0.0 else if (xidx > nx - 1) xidx = (nx - 1).toDouble()
        if (yidx < 0.0) yidx = 0.0 else if (yidx > ny - 1) yidx = (ny - 1).toDouble()

        var x0 = floor(xidx).toInt()
        var x1 = ceil(xidx).toInt()
        var y0 = floor(yidx).toInt()
        var y1 = ceil(yidx).toInt()

        if (x0 == x1) {
            if (x1 < nx - 1) x1++ else x0--
        }
        if (y0 == y1) {
            if (y1 < ny - 1) y1++ else y0--
        }

        val i0: Vec2i
        val i1: Vec2i
        val i2: Vec2i
        if ((x0 + y0) % 2 == 0) {
            if (rawY - y0 < rawX - x0) {
                i0 = Vec2i(x0, y0); i1 = Vec2i(x1, y0); i2 = Vec2i(x1, y1)
            } else {
                i0 = Vec2i(x1, y1); i1 = Vec2i(x0, y1); i2 = Vec2i(x0, y0)
            }
        } else {
            if (rawY - y0 + rawX - x0 < 1.0) {
                i0 = Vec2i(x0, y0); i1 = Vec2i(x1, y0); i2 = Vec2i(x0, y1)
            } else {
                i0 = Vec2i(x1, y1); i1 = Vec2i(x0, y1); i2 = Vec2i(x1, y0)
            }
        }

        val dx = (i0.x - i2.x).toDouble()
        val dz = (i0.y - i2.y).toDouble()
        val ex = (i1.x - i2.x).toDouble()
        val ez = (i1.y - i2.y).toDouble()
        val qx = rawX - i2.x
        val qz = rawY - i2.y
        val invDet = 1.0 / (dx * ez - dz * ex)
        val u = (qx * ez - qz * ex) * invDet
        val v = (qz * dx - qx * dz) * invDet
        return BaryResult(i0, i1, i2, u, v)
    }

    fun findYCoord(x: Double, z: Double): Double {
        val b = findBarycentric(x, z)
        val y0 = elevations[b.idx0.x + nx * b.idx0.y]
        val y1 = elevations[b.idx1.x + nx * b.idx1.y]
        val y2 = elevations[b.idx2.x + nx * b.idx2.y]
        return b.u * y0 + b.v * y1 + (1.0 - b.u - b.v) * y2
    }

    fun findCourseNormal(x: Double, z: Double): Vec3d {
        val b = findBarycentric(x, z)
        val n0 = normals[b.idx0.x + nx * b.idx0.y]
        val n1 = normals[b.idx1.x + nx * b.idx1.y]
        val n2 = normals[b.idx2.x + nx * b.idx2.y]

        val p0 = nmlPoint(b.idx0.x, b.idx0.y)
        val p1 = nmlPoint(b.idx1.x, b.idx1.y)
        val p2 = nmlPoint(b.idx2.x, b.idx2.y)

        val w2 = 1.0 - b.u - b.v
        val smoothNml = Vec3d(
            b.u * n0.x + b.v * n1.x + w2 * n2.x,
            b.u * n0.y + b.v * n1.y + w2 * n2.y,
            b.u * n0.z + b.v * n1.z + w2 * n2.z
        )
        val triNml = cross(p1 - p0, p2 - p0)
        triNml.norm()

        val minBary = min(b.u, min(b.v, w2))
        val interpFactor = min(minBary / NORM_INTERPOL, 1.0).coerceAtLeast(0.0)
        val interpNml = triNml * interpFactor + smoothNml * (1.0 - interpFactor)
        interpNml.norm()
        return interpNml
    }

    fun getSurfaceType(x: Double, z: Double, weights: DoubleArray) {
        val b = findBarycentric(x, z)
        val t0 = terrainIds[b.idx0.x + nx * b.idx0.y]
        val t1 = terrainIds[b.idx1.x + nx * b.idx1.y]
        val t2 = terrainIds[b.idx2.x + nx * b.idx2.y]
        weights.fill(0.0)
        if (t0 in weights.indices) weights[t0] += b.u
        if (t1 in weights.indices) weights[t1] += b.v
        if (t2 in weights.indices) weights[t2] += (1.0 - b.u - b.v)
    }

    fun getTerrainIdx(x: Double, z: Double, level: Double = 0.5): Int {
        val b = findBarycentric(x, z)
        val t0 = terrainIds[b.idx0.x + nx * b.idx0.y]
        val t1 = terrainIds[b.idx1.x + nx * b.idx1.y]
        val t2 = terrainIds[b.idx2.x + nx * b.idx2.y]
        val w2 = 1.0 - b.u - b.v
        val candidates = intArrayOf(t0, t1, t2)
        for (c in candidates) {
            var w = 0.0
            if (t0 == c) w += b.u
            if (t1 == c) w += b.v
            if (t2 == c) w += w2
            if (w > level) return c
        }
        return t0
    }

    fun getLocalCoursePlane(pt: Vec3d): Plane {
        val y = findYCoord(pt.x, pt.z)
        val nml = findCourseNormal(pt.x, pt.z)
        val onPlane = Vec3d(pt.x, y, pt.z)
        return Plane(nml, -dot(nml, onPlane))
    }

    companion object {
        private const val NORM_INTERPOL = 0.05
    }
}
