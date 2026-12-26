package com.example.tuxracer_android.engine.data

import android.content.res.AssetManager
import com.example.tuxracer_android.engine.math.Vec3d
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Parses Extreme Tux Racer's .lst / .dim files (CSPList format: records starting with '*',
 * comments starting with '#', fields formatted as "[tag] value").
 */
object SpListParser {

    fun load(assets: AssetManager, assetPath: String, newlineFlag: Boolean = false): List<String> {
        val result = ArrayList<String>()
        try {
            assets.open(assetPath).use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    var backFlag = false
                    var rawLine = reader.readLine()
                    while (rawLine != null) {
                        var line = rawLine.trimEnd('\r', '\n')
                        val trimmed = line.trimStart()
                        val valid = trimmed.isNotEmpty() && !trimmed.startsWith("#")
                        if (valid) {
                            if (!newlineFlag) {
                                if (trimmed.startsWith("*") || result.isEmpty()) {
                                    result.add(line)
                                } else {
                                    result[result.lastIndex] = result.last() + " " + line
                                }
                            } else {
                                var fwdFlag = false
                                if (line.endsWith("\\")) {
                                    line = line.dropLast(1)
                                    fwdFlag = true
                                }
                                if (!backFlag || result.isEmpty()) {
                                    result.add(line)
                                } else {
                                    result[result.lastIndex] = result.last() + " " + line
                                }
                                backFlag = fwdFlag
                            }
                        }
                        rawLine = reader.readLine()
                    }
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    fun spItem(line: String, tag: String): String {
        val marker = "[$tag]"
        val start = line.indexOf(marker)
        if (start < 0) return ""
        val valueStart = start + marker.length
        val nextTag = line.indexOf('[', valueStart)
        val raw = if (nextTag >= 0) {
            line.substring(valueStart, nextTag)
        } else {
            line.substring(valueStart)
        }
        // Strip inline comments starting with '#'
        val commentIdx = raw.indexOf('#')
        val clean = if (commentIdx >= 0) raw.substring(0, commentIdx) else raw
        return clean.trim()
    }

    fun spStr(line: String, tag: String, def: String = ""): String {
        val item = spItem(line, tag)
        return item.ifEmpty { def }
    }

    fun spInt(line: String, tag: String, def: Int = 0): Int {
        val item = spItem(line, tag)
        if (item.isEmpty()) return def
        val token = item.split(WHITESPACE_REGEX).firstOrNull() ?: return def
        return token.toIntOrNull() ?: token.toDoubleOrNull()?.toInt() ?: def
    }

    fun spFloat(line: String, tag: String, def: Float = 0f): Float {
        val item = spItem(line, tag)
        if (item.isEmpty()) return def
        val token = item.split(WHITESPACE_REGEX).firstOrNull() ?: return def
        return token.toFloatOrNull() ?: def
    }

    fun spDouble(line: String, tag: String, def: Double = 0.0): Double {
        val item = spItem(line, tag)
        if (item.isEmpty()) return def
        val token = item.split(WHITESPACE_REGEX).firstOrNull() ?: return def
        return token.toDoubleOrNull() ?: def
    }

    fun spBool(line: String, tag: String, def: Boolean = false): Boolean {
        val item = spItem(line, tag)
        if (item.isEmpty()) return def
        val token = item.split(WHITESPACE_REGEX).firstOrNull()?.lowercase() ?: return def
        return when (token) {
            "1", "true" -> true
            "0", "false" -> false
            else -> (token.toIntOrNull() ?: if (def) 1 else 0) != 0
        }
    }

    fun spVec3(line: String, tag: String, def: Vec3d = Vec3d()): Vec3d {
        val item = spItem(line, tag)
        if (item.isEmpty()) return def.copyOf()
        val parts = item.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        val x = parts.getOrNull(0)?.toDoubleOrNull() ?: def.x
        val y = parts.getOrNull(1)?.toDoubleOrNull() ?: def.y
        val z = parts.getOrNull(2)?.toDoubleOrNull() ?: def.z
        return Vec3d(x, y, z)
    }

    fun spFloatArray(line: String, tag: String, count: Int, def: Float = 1f): FloatArray {
        val out = FloatArray(count) { def }
        val item = spItem(line, tag)
        if (item.isEmpty()) return out
        val parts = item.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        for (i in 0 until minOf(count, parts.size)) {
            out[i] = parts[i].toFloatOrNull() ?: def
        }
        return out
    }

    fun spIntArray(line: String, tag: String, count: Int, def: Int = 0): IntArray {
        val out = IntArray(count) { def }
        val item = spItem(line, tag)
        if (item.isEmpty()) return out
        val parts = item.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        for (i in 0 until minOf(count, parts.size)) {
            out[i] = parts[i].toIntOrNull() ?: def
        }
        return out
    }

    fun spColorRgb(line: String, tag: String, defR: Int = 255, defG: Int = 255, defB: Int = 255): IntArray {
        val out = intArrayOf(defR, defG, defB)
        val item = spItem(line, tag)
        if (item.isEmpty()) return out
        val parts = item.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        for (i in 0 until minOf(3, parts.size)) {
            out[i] = parts[i].toIntOrNull() ?: out[i]
        }
        return out
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
