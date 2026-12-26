package com.example.tuxracer_android.input

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign

enum class SteeringMode(val title: String, val subtitle: String) {
    GYRO_TILT("Gyro Steering Wheel", "Turn / tilt phone left & right like a steering wheel"),
    GYRO_YAW("Gyro Yaw Turn", "Turn phone horizontally left & right to steer"),
    TOUCH_ONLY("Touch Buttons", "On-screen left & right steering buttons")
}

data class GyroSettings(
    val mode: SteeringMode = SteeringMode.GYRO_TILT,
    val sensitivity: Float = 1.25f,     // 0.5..2.5 (higher = sharper turn for smaller angle)
    val deadzoneDeg: Float = 2.5f,      // degrees around neutral ignored
    val invert: Boolean = false
)

/**
 * Android Gyroscope steering controller for Extreme Tux Racer.
 *
 * Uses Sensor.TYPE_GAME_ROTATION_VECTOR (hardware gyroscope + accelerometer fusion) for
 * ultra-responsive, drift-free steering, with automatic fallback to TYPE_ROTATION_VECTOR,
 * raw TYPE_GYROSCOPE (integrated angular velocity), or TYPE_ACCELEROMETER.
 */
class GyroSteeringController(
    context: Context,
    private val displayRotationProvider: () -> Int
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gameRotSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val rotSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    @Volatile
    var settings: GyroSettings = GyroSettings()

    @Volatile
    var steerValue: Float = 0f
        private set

    @Volatile
    var rawAngleDeg: Float = 0f
        private set

    @Volatile
    var activeSensorName: String = detectBestSensorName()
        private set

    private var registered = false
    private val rotMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    // Calibration offsets
    private var centerTiltDeg = 0f
    private var centerYawRad = 0f
    private var needsRecenter = false
    private var lastTiltDeg = 0f
    private var lastYawRad = 0f

    // Raw gyro integration fallback state
    private var integratedAngleDeg = 0f
    private var lastGyroTimestampNs = 0L

    // Smoothed steer output
    private var smoothedSteer = 0f

    private fun detectBestSensorName(): String = when {
        gameRotSensor != null -> "Game Rotation Gyro"
        rotSensor != null -> "Rotation Vector Gyro"
        gyroSensor != null -> "Hardware Gyroscope"
        accelSensor != null -> "Accelerometer (Fallback)"
        else -> "No Motion Sensor"
    }

    fun start() {
        if (registered) return
        registered = true
        lastGyroTimestampNs = 0L
        integratedAngleDeg = 0f

        when {
            gameRotSensor != null -> {
                sensorManager.registerListener(this, gameRotSensor, SensorManager.SENSOR_DELAY_GAME)
                activeSensorName = "Game Rotation Gyro"
            }
            rotSensor != null -> {
                sensorManager.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_GAME)
                activeSensorName = "Rotation Vector Gyro"
            }
            gyroSensor != null -> {
                sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME)
                activeSensorName = "Hardware Gyroscope"
            }
            accelSensor != null -> {
                sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME)
                activeSensorName = "Accelerometer (Fallback)"
            }
            else -> {
                activeSensorName = "No Motion Sensor"
            }
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        sensorManager.unregisterListener(this)
    }

    /**
     * Captures the phone's current orientation as straight-ahead (0 degrees).
     */
    fun recenter() {
        centerTiltDeg = lastTiltDeg
        centerYawRad = lastYawRad
        integratedAngleDeg = 0f
        smoothedSteer = 0f
        steerValue = 0f
        needsRecenter = true
    }

    override fun onSensorChanged(event: SensorEvent) {
        val cfg = settings
        if (cfg.mode == SteeringMode.TOUCH_ONLY) {
            steerValue = 0f
            rawAngleDeg = 0f
            return
        }

        val rotation = displayRotationProvider()

        val angleDeg: Float = when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                if (cfg.mode == SteeringMode.GYRO_YAW) {
                    computeYawAngleDeg(rotation)
                } else {
                    computeTiltAngleDegFromRotMatrix(rotation)
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                computeIntegratedGyroDeg(event, rotation, cfg.mode)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                computeTiltAngleDegFromGravity(event.values[0], event.values[1], event.values[2], rotation)
            }
            else -> return
        }

        rawAngleDeg = angleDeg

        val absAngle = abs(angleDeg)
        val deadzone = cfg.deadzoneDeg.coerceIn(0f, 10f)
        val maxAngle = (32f / cfg.sensitivity.coerceIn(0.4f, 3.0f)).coerceIn(10f, 65f)

        val targetSteer = if (absAngle <= deadzone) {
            0f
        } else {
            val linear = ((absAngle - deadzone) / (maxAngle - deadzone).coerceAtLeast(5f)).coerceIn(0f, 1f)
            // Mild non-linear curve for fine precision near center and strong carving at full turn
            val curved = linear.pow(1.15f)
            val signed = curved * sign(angleDeg)
            if (cfg.invert) -signed else signed
        }

        // Low-pass filter for silky smooth yet snappy steering
        smoothedSteer += (targetSteer - smoothedSteer) * 0.38f
        steerValue = smoothedSteer.coerceIn(-1f, 1f)
    }

    private fun computeTiltAngleDegFromRotMatrix(displayRotation: Int): Float {
        // Third row of R is world-UP (+Z_world) expressed in device coordinates
        return computeTiltAngleDegFromGravity(rotMatrix[6], rotMatrix[7], rotMatrix[8], displayRotation)
    }

    private fun computeTiltAngleDegFromGravity(uxDev: Float, uyDev: Float, uzDev: Float, displayRotation: Int): Float {
        // Transform world-UP vector from device axes into screen axes (+X right, +Y up, +Z out)
        val uxScr: Float
        val uyScr: Float
        val uzScr = uzDev
        when (displayRotation) {
            Surface.ROTATION_90 -> {
                uxScr = -uyDev
                uyScr = uxDev
            }
            Surface.ROTATION_180 -> {
                uxScr = -uxDev
                uyScr = -uyDev
            }
            Surface.ROTATION_270 -> {
                uxScr = uyDev
                uyScr = -uxDev
            }
            else -> {
                uxScr = uxDev
                uyScr = uyDev
            }
        }
        val tiltDeg = Math.toDegrees(atan2(-uxScr.toDouble(), hypot(uyScr.toDouble(), uzScr.toDouble()))).toFloat()
        lastTiltDeg = tiltDeg
        if (needsRecenter) {
            centerTiltDeg = tiltDeg
            needsRecenter = false
        }
        return tiltDeg - centerTiltDeg
    }

    private fun computeYawAngleDeg(displayRotation: Int): Float {
        val (axisX, axisY) = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(rotMatrix, axisX, axisY, remappedMatrix)
        SensorManager.getOrientation(remappedMatrix, orientation)
        val yawRad = orientation[0]
        lastYawRad = yawRad
        if (needsRecenter) {
            centerYawRad = yawRad
            needsRecenter = false
        }
        var diff = (yawRad - centerYawRad).toDouble()
        while (diff > PI) diff -= 2.0 * PI
        while (diff < -PI) diff += 2.0 * PI
        return Math.toDegrees(diff).toFloat()
    }

    private fun computeIntegratedGyroDeg(event: SensorEvent, displayRotation: Int, mode: SteeringMode): Float {
        val ts = event.timestamp
        if (lastGyroTimestampNs == 0L || needsRecenter) {
            lastGyroTimestampNs = ts
            if (needsRecenter) {
                integratedAngleDeg = 0f
                needsRecenter = false
            }
            return integratedAngleDeg
        }
        val dt = ((ts - lastGyroTimestampNs) * 1e-9).toFloat().coerceIn(0f, 0.1f)
        lastGyroTimestampNs = ts

        val wx = event.values[0]
        val wy = event.values[1]
        val wz = event.values[2]

        // Angular velocity around screen Z (steering wheel) or screen Y (yaw)
        val rateRadPerSec = if (mode == SteeringMode.GYRO_YAW) {
            when (displayRotation) {
                Surface.ROTATION_90 -> -wx
                Surface.ROTATION_270 -> wx
                Surface.ROTATION_180 -> wy
                else -> -wy
            }
        } else {
            -wz
        }
        integratedAngleDeg = (integratedAngleDeg + Math.toDegrees(rateRadPerSec.toDouble()).toFloat() * dt)
            .coerceIn(-45f, 45f)
        // Very gentle drift decay so raw gyro doesn't wander permanently
        integratedAngleDeg *= (1f - 0.15f * dt)
        return integratedAngleDeg
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
