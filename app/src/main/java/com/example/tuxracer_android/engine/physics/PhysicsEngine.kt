package com.example.tuxracer_android.engine.physics

import com.example.tuxracer_android.engine.character.CharShape
import com.example.tuxracer_android.engine.data.LoadedCourse
import com.example.tuxracer_android.engine.math.EPS
import com.example.tuxracer_android.engine.math.Mat4d
import com.example.tuxracer_android.engine.math.OdeData
import com.example.tuxracer_android.engine.math.Plane
import com.example.tuxracer_android.engine.math.Quat
import com.example.tuxracer_android.engine.math.Vec3d
import com.example.tuxracer_android.engine.math.clamp
import com.example.tuxracer_android.engine.math.conjugateQuaternion
import com.example.tuxracer_android.engine.math.dot
import com.example.tuxracer_android.engine.math.linearInterp
import com.example.tuxracer_android.engine.math.projectToPlane
import com.example.tuxracer_android.engine.math.radToDeg
import com.example.tuxracer_android.engine.math.rotateAboutVectorMatrix
import com.example.tuxracer_android.engine.math.rotateVector
import com.example.tuxracer_android.engine.math.times
import com.example.tuxracer_android.engine.math.transformVector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class CameraViewMode(val label: String) {
    FOLLOW("Follow"),
    BEHIND("Behind"),
    ABOVE("Above")
}

data class RaceInputState(
    var steerValue: Float = 0f,     // -1.0 (full left) to +1.0 (full right) from gyro or touch
    var paddling: Boolean = false,
    var braking: Boolean = false,
    var jumpCharging: Boolean = false,
    var trickModifier: Boolean = false
)

interface PhysicsEventListener {
    fun onTreeHit()
    fun onHerringCollected(totalHerring: Int)
    fun onRaceFinished(timeSec: Double, herring: Int, score: Int)
    fun onEmitSnowParticles(pos: Vec3d, vel: Vec3d, turnFact: Double, isBraking: Boolean, speed: Double, dt: Double)
}

/**
 * Exact port of Extreme Tux Racer's CControl physics & CRacing control loop.
 */
class PlayerControl(
    val course: LoadedCourse,
    val shape: CharShape,
    private val listener: PhysicsEventListener? = null
) {
    // View state (used by CameraController)
    var viewPos = Vec3d()
    var plyrPos = Vec3d()
    var viewDir = Vec3d(0.0, 0.0, -1.0)
    var viewUp = Vec3d(0.0, 1.0, 0.0)
    var viewMat = Mat4d()
    var viewMode = CameraViewMode.FOLLOW
    var viewInit = false

    // Physics state
    var cpos = Vec3d()
    var cvel = Vec3d()
    var lastPos = Vec3d()
    var cnetForce = Vec3d()
    var cdirection = Vec3d(0.0, 0.0, -1.0)
    var corientation = Quat()
    var way = 0.0
    var planeNml = Vec3d(0.0, 1.0, 0.0)

    // Steering & jump state
    var turnFact = 0.0
    var turnAnimation = 0.0
    var paddleTime = 0.0
    var jumpAmt = 0.0
    var jumpStartTime = 0.0
    var chargeStartTime = 0.0
    var isPaddling = false
    var isBraking = false
    var beginJump = false
    var jumping = false
    var jumpCharging = false
    var orientationInitialized = false

    // Tricks & airborne
    var frontFlip = false
    var backFlip = false
    var cairborne = false
    var rollLeft = false
    var rollRight = false
    var rollFactor = 0.0
    var flipFactor = 0.0

    // Race state
    var raceTime = 0.0
    var herring = 0
    var finished = false
    var raceEnded = false
    var currentTerrainSound = ""

    private var minSpeed = MIN_TUX_SPEED
    private var minFrictSpeed = MIN_FRICT_SPEED
    private var odeTimeStep = -1.0
    private var finishSpeed = 0.0

    // Cached collision
    private var lastCollision = false
    private var lastCollisionTreeLoc = Vec3d(-999.0, -999.0, -999.0)
    private var lastCollisionPos = Vec3d(-999.0, -999.0, -999.0)

    // Force scratch fields (matching TForce)
    private var ffSurfnml = Vec3d(0.0, 1.0, 0.0)
    private var ffRollnml = Vec3d(0.0, 1.0, 0.0)
    private var ffPos = Vec3d()
    private var ffVel = Vec3d()
    private var ffFrictdir = Vec3d()
    private var ffFrictCoeff = 0.35
    private var ffCompDepth = 0.1
    private var ffSurfDistance = 0.0
    private var ffCompression = 0.0
    private val surfWeights = DoubleArray(course.repo.terrainTypes.size)

    // Reusable ODE data structs
    private val odeX = OdeData()
    private val odeY = OdeData()
    private val odeZ = OdeData()
    private val odeVx = OdeData()
    private val odeVy = OdeData()
    private val odeVz = OdeData()

    fun initAtStart() {
        course.resetCollectables()
        cpos = Vec3d(course.startPt.x, 0.0, course.startPt.y)
        cpos.y = course.findYCoord(cpos.x, cpos.z)

        val nml = course.findCourseNormal(cpos.x, cpos.z)
        val rotMat = Mat4d.rotation(-90.0, 'x')
        val initVel = transformVector(rotMat, nml) * INIT_TUX_SPEED

        turnFact = 0.0
        turnAnimation = 0.0
        isBraking = false
        jumpAmt = 0.0
        isPaddling = false
        jumping = false
        jumpCharging = false
        beginJump = false
        cvel = initVel
        lastPos = cpos.copyOf()
        cnetForce = Vec3d(0.0, 0.0, 0.0)
        orientationInitialized = false
        planeNml = nml
        cdirection = initVel.copyOf()
        cairborne = false
        way = 0.0

        frontFlip = false
        backFlip = false
        rollLeft = false
        rollRight = false
        rollFactor = 0.0
        flipFactor = 0.0

        raceTime = 0.0
        herring = 0
        finished = false
        raceEnded = false
        odeTimeStep = -1.0
        finishSpeed = 0.0
        viewInit = false
        lastCollision = false
        lastCollisionPos = Vec3d(-999.0, -999.0, -999.0)

        setTuxPosition(cvel.length())
        shape.adjustOrientation(this, 0.016, 0.0, nml)
        shape.adjustJoints(0.0, false, 0.0, cvel.length(), Vec3d(), 0.0)
    }

    fun step(dtRaw: Float, input: RaceInputState) {
        if (raceEnded) return
        val dt = dtRaw.coerceIn(0.001f, 0.05f)
        val yCoord = course.findYCoord(cpos.x, cpos.z)
        val airborne = cpos.y > (yCoord + JUMP_MAX_START_HEIGHT)

        calcTrickControls(dt, input, airborne)
        if (!finished) {
            calcSteeringControls(dt, input)
        } else {
            calcFinishControls(dt)
        }

        // Determine terrain sound
        if (!airborne) {
            val terrIdx = course.getTerrainIdx(cpos.x, cpos.z, 0.5)
            currentTerrainSound = if (terrIdx in course.repo.terrainTypes.indices) {
                val t = course.repo.terrainTypes[terrIdx]
                t.soundName.ifEmpty { if (t.particles) "snow_sound" else "" }
            } else ""
        } else {
            currentTerrainSound = ""
        }

        updatePlayerPos(dt)
        if (!finished) {
            raceTime += dt
        }
    }

    private fun calcSteeringControls(dt: Float, input: RaceInputState) {
        val steer = clamp(-1.0, input.steerValue.toDouble(), 1.0)
        if (abs(steer) > 0.01) {
            turnFact = steer
            turnAnimation += turnFact * 2.0 * dt
            turnAnimation = clamp(-1.0, turnAnimation, 1.0)
        } else {
            turnFact = 0.0
            if (dt < ROLL_DECAY) {
                turnAnimation *= 1.0 - dt / ROLL_DECAY
            } else {
                turnAnimation = 0.0
            }
        }

        if (input.paddling && !isPaddling) {
            isPaddling = true
            paddleTime = raceTime
        }
        isBraking = input.braking

        // Jump charge & release
        if (jumpCharging) {
            jumpAmt = min(MAX_JUMP_AMT, raceTime - chargeStartTime)
        } else if (jumping) {
            jumpAmt *= (1.0 - (raceTime - jumpStartTime) / JUMP_FORCE_DURATION).coerceAtLeast(0.0)
        } else {
            jumpAmt = 0.0
        }

        if (input.jumpCharging && !jumpCharging && !jumping) {
            jumpCharging = true
            chargeStartTime = raceTime
        }
        if (!input.jumpCharging && jumpCharging) {
            jumpCharging = false
            beginJump = true
        }
    }

    private fun calcFinishControls(dt: Float) {
        val speed = cvel.length()
        val dirAngle = if (abs(cvel.z) > EPS) radToDeg(atan(cvel.x / cvel.z)) else 0.0
        if (abs(dirAngle) > 5.0 && speed > 5.0) {
            turnFact = clamp(-1.0, dirAngle / 20.0, 1.0)
            turnAnimation = clamp(-1.0, turnAnimation + turnFact * 2.0 * dt, 1.0)
        } else {
            turnFact = 0.0
            if (dt < ROLL_DECAY) {
                turnAnimation *= 1.0 - dt / ROLL_DECAY
            } else {
                turnAnimation = 0.0
            }
        }
    }

    private fun calcTrickControls(dt: Float, input: RaceInputState, airborne: Boolean) {
        if (airborne && input.trickModifier) {
            if (input.steerValue < -0.25f) rollLeft = true
            if (input.steerValue > 0.25f) rollRight = true
            if (input.paddling) frontFlip = true
            if (input.braking) backFlip = true
        }
        if (rollLeft || rollRight) {
            rollFactor += (if (rollLeft) -1.0 else 1.0) * 0.15 * dt / 0.05
            if (rollFactor > 1.0 || rollFactor < -1.0) {
                rollFactor = 0.0
                rollLeft = false
                rollRight = false
            }
        }
        if (frontFlip || backFlip) {
            flipFactor += (if (backFlip) -1.0 else 1.0) * 0.15 * dt / 0.05
            if (flipFactor > 1.0 || flipFactor < -1.0) {
                flipFactor = 0.0
                frontFlip = false
                backFlip = false
            }
        }
    }

    private fun checkTreeCollisions(pos: Vec3d): Vec3d? {
        val distVec = pos - lastCollisionPos
        if (distVec.lengthSquared() < COLL_TOLERANCE) {
            return if (lastCollision && !cairborne) lastCollisionTreeLoc else null
        }

        var hitLoc: Vec3d? = null
        val collArr = course.collidables
        for (i in collArr.indices) {
            val obj = collArr[i]
            val loc = obj.pt
            val dx = loc.x - pos.x
            val dz = loc.z - pos.z
            val maxDist = obj.diam / 2.0 + 0.6
            if (dx * dx + dz * dz > maxDist * maxDist) continue

            val ph = course.repo.treePolyhedron.copy()
            ph.transform(Mat4d.scaling(obj.diam, obj.height, obj.diam))
            ph.transform(Mat4d.translation(loc.x, loc.y, loc.z))

            if (shape.checkCollision(pos, ph)) {
                hitLoc = loc
                listener?.onTreeHit()
                break
            }
        }

        lastCollisionTreeLoc = hitLoc ?: Vec3d()
        lastCollisionPos = pos.copyOf()
        lastCollision = hitLoc != null
        return hitLoc
    }

    private fun adjustTreeCollision(pos: Vec3d, vel: Vec3d) {
        val treeLoc = checkTreeCollisions(pos) ?: return
        val treeNml = Vec3d(pos.x - treeLoc.x, 0.0, pos.z - treeLoc.z)
        treeNml.norm()

        var speed = vel.norm()
        speed *= 0.8

        val cosTheta = dot(vel, treeNml)
        if (cosTheta < 0.0) {
            val factor = if (cairborne) 0.5 else 1.5
            vel.addAssign(treeNml * (-factor * cosTheta))
            vel.norm()
        }
        speed = max(speed, minSpeed)
        vel.scaleAssign(speed)
    }

    private fun checkItemCollection(pos: Vec3d) {
        val items = course.items
        for (i in items.indices) {
            val item = items[i]
            if (item.collectable != 1) continue
            val loc = item.pt
            val dx = loc.x - pos.x
            val dy = loc.y - pos.y
            val dz = loc.z - pos.z
            val maxDist = item.diam / 2.0 + 0.7
            if (dx * dx + dy * dy + dz * dz <= maxDist * maxDist) {
                item.collectable = 0
                herring += 1
                listener?.onHerringCollected(herring)
            }
        }
    }

    private fun adjustVelocity() {
        var speed = cvel.norm()
        speed = max(minSpeed, speed)
        cvel.scaleAssign(speed)
        if (finished && speed < 3.0 && !raceEnded) {
            completeRace()
        }
    }

    private fun completeRace() {
        raceEnded = true
        val timeBonus = max(0, (10000 - (raceTime * 100.0).toInt()))
        val score = herring * 200 + timeBonus
        listener?.onRaceFinished(raceTime, herring, score)
    }

    private fun adjustPosition(surfPlane: Plane, distFromSurface: Double) {
        if (distFromSurface < -MAX_SURF_PEN) {
            val displace = -MAX_SURF_PEN - distFromSurface
            cpos.addAssign(surfPlane.nml * displace)
        }
    }

    private fun setTuxPosition(speed: Double) {
        val playSize = course.info.playSize
        val courseSize = course.info.size
        val boundaryWidth = (courseSize.x - playSize.x) / 2.0
        if (cpos.x < boundaryWidth) cpos.x = boundaryWidth
        if (cpos.x > courseSize.x - boundaryWidth) cpos.x = courseSize.x - boundaryWidth
        if (cpos.z > 0.0) cpos.z = 0.0

        if (!finished && -cpos.z >= playSize.y) {
            finished = true
            finishSpeed = speed
        }

        val dispY = cpos.y + TUX_Y_CORR
        shape.resetNode(0)
        shape.translateNode(0, Vec3d(cpos.x, dispY, cpos.z))
    }

    private fun calcRollNormal(speed: Double): Vec3d {
        val vel = projectToPlane(ffSurfnml, ffVel)
        vel.norm()
        val rollAngle = if (isBraking) BRAKING_ROLL_ANGLE else MAX_ROLL_ANGLE
        val angle = turnFact * rollAngle *
            min(1.0, max(0.0, ffFrictCoeff) / IDEAL_ROLL_FRIC) *
            min(1.0, max(0.0, speed - minSpeed) / (IDEAL_ROLL_SPEED - minSpeed))
        val rotMat = rotateAboutVectorMatrix(vel, angle)
        return transformVector(rotMat, ffSurfnml)
    }

    private fun calcAirForce(): Vec3d {
        val windVec = -ffVel
        val windSpeed = windVec.length()
        if (windSpeed < EPS) return Vec3d()
        val re = 34600.0 * windSpeed
        val interp = linearInterp(AIR_LOG, AIR_DRAG, log10(re))
        val dragCoeff = 10.0.pow(interp)
        val airFact = 0.104 * dragCoeff * windSpeed
        return windVec * airFact
    }

    private fun calcSpringForce(): Vec3d {
        val springVel = dot(ffVel, ffRollnml)
        var springFact = min(ffCompression, 0.05) * 1500.0
        springFact += clamp(0.0, ffCompression - 0.05, 0.12) * 3000.0
        springFact += max(0.0, ffCompression - 0.17) * 10000.0
        springFact -= springVel * if (ffCompression <= 0.05) 1500.0 else 500.0
        springFact = clamp(0.0, springFact, 3000.0)
        return ffRollnml * springFact
    }

    private fun calcNormalForce(): Vec3d {
        if (ffSurfDistance <= -ffCompDepth) {
            ffCompression = -ffSurfDistance - ffCompDepth
            return calcSpringForce()
        }
        return Vec3d()
    }

    private fun calcJumpForce(): Vec3d {
        val jumpForce = Vec3d()
        if (beginJump) {
            beginJump = false
            if (!cairborne) {
                jumping = true
                jumpStartTime = raceTime
            } else {
                jumping = false
            }
        }
        if (jumping && (raceTime - jumpStartTime < JUMP_FORCE_DURATION)) {
            jumpForce.y = 294.0 + jumpAmt * 294.0
        } else {
            jumping = false
        }
        return jumpForce
    }

    private fun calcFrictionForce(speed: Double, nmlForce: Vec3d): Vec3d {
        if ((!cairborne && speed > minFrictSpeed) || finished) {
            var fricMag = nmlForce.length() * ffFrictCoeff
            fricMag = min(MAX_FRICT_FORCE, fricMag)
            var frictForce = ffFrictdir * fricMag

            var steerAngle = turnFact * MAX_TURN_ANGLE
            if (fricMag > EPS && abs(fricMag * sin(steerAngle * PI / 180.0)) > MAX_TURN_PERP) {
                val ratio = clamp(-1.0, MAX_TURN_PERP / fricMag, 1.0)
                steerAngle = radToDeg(asin(ratio)) * (if (turnFact >= 0.0) 1.0 else -1.0)
            }
            val rotMat = rotateAboutVectorMatrix(ffSurfnml, steerAngle)
            frictForce = transformVector(rotMat, frictForce)
            return frictForce * (1.0 + MAX_TURN_PEN)
        }
        return Vec3d()
    }

    private fun calcBrakeForce(speed: Double): Vec3d {
        return if (!finished) {
            if (!cairborne && speed > minFrictSpeed && speed > minSpeed && isBraking) {
                ffFrictdir * (ffFrictCoeff * BRAKE_FORCE)
            } else {
                Vec3d()
            }
        } else {
            if (!cairborne) {
                isBraking = true
                ffFrictdir * (finishSpeed * course.info.finishBrake)
            } else {
                ffFrictdir * (finishSpeed * FIN_AIR_BRAKE)
            }
        }
    }

    private fun calcPaddleForce(speed: Double): Vec3d {
        if (isPaddling && raceTime - paddleTime >= PADDLING_DURATION) {
            isPaddling = false
        }
        if (!isPaddling) return Vec3d()
        val paddleForce = if (cairborne) {
            rotateVector(corientation, Vec3d(0.0, 0.0, -TUX_MASS * EARTH_GRAV / 4.0))
        } else {
            val factor = -min(
                MAX_PADD_FORCE,
                MAX_PADD_FORCE * (MAX_PADDLING_SPEED - speed) / MAX_PADDLING_SPEED *
                    min(1.0, ffFrictCoeff / IDEAL_PADD_FRIC)
            )
            ffFrictdir * factor
        }
        return paddleForce * PADDLE_FACT
    }

    private fun calcGravitationForce(): Vec3d = if (!finished) {
        Vec3d(0.0, -EARTH_GRAV * TUX_MASS, 0.0)
    } else {
        Vec3d(0.0, if (cairborne) -FIN_AIR_GRAV else -FIN_GRAV, 0.0)
    }

    private fun calcNetForce(pos: Vec3d, vel: Vec3d): Vec3d {
        ffPos = pos
        ffVel = vel

        ffFrictdir = vel.copyOf()
        val speed = ffFrictdir.norm()
        ffFrictdir.scaleAssign(-1.0)

        course.getSurfaceType(pos.x, pos.z, surfWeights)
        ffFrictCoeff = 0.0
        ffCompDepth = 0.0
        val terrains = course.repo.terrainTypes
        for (i in terrains.indices) {
            val w = surfWeights[i]
            if (w > 0.0) {
                ffFrictCoeff += w * terrains[i].friction
                ffCompDepth += w * terrains[i].depth
            }
        }

        val surfPlane = course.getLocalCoursePlane(pos)
        ffSurfnml = surfPlane.nml
        ffRollnml = calcRollNormal(speed)
        ffSurfDistance = surfPlane.distanceTo(pos)
        cairborne = ffSurfDistance > 0.0

        val grav = calcGravitationForce()
        val nml = calcNormalForce()
        val jump = calcJumpForce()
        val frict = calcFrictionForce(speed, nml)
        val brake = calcBrakeForce(speed)
        val air = calcAirForce()
        val paddle = calcPaddleForce(speed)

        return jump + grav + nml + frict + air + brake + paddle
    }

    private fun adjustTimeStep(hIn: Double, vel: Vec3d): Double {
        val speed = vel.length().coerceAtLeast(EPS)
        var h = clamp(MIN_TIME_STEP, hIn, MAX_STEP_DIST / speed)
        h = min(h, MAX_TIME_STEP)
        return h
    }

    private fun solveOdeSystem(timestep: Double) {
        var h = odeTimeStep
        if (h < 0.0) h = adjustTimeStep(timestep, cvel)

        var t = 0.0
        val tFinal = timestep
        var newPos = cpos.copyOf()
        var newVel = cvel.copyOf()
        var newF = cnetForce.copyOf()

        var done = false
        var safetyIter = 0
        while (!done && safetyIter++ < 64) {
            if (t >= tFinal) break
            if (1.1 * h > tFinal - t) {
                h = tFinal - t
                done = true
            }
            val savedPos = newPos.copyOf()
            val savedVel = newVel.copyOf()
            val savedF = newF.copyOf()

            var failed = false
            var err = 0.0
            var tol = MAX_POS_ERR
            var subIter = 0
            while (subIter++ < 12) {
                odeX.init(newPos.x, h); odeY.init(newPos.y, h); odeZ.init(newPos.z, h)
                odeVx.init(newVel.x, h); odeVy.init(newVel.y, h); odeVz.init(newVel.z, h)

                odeX.updateEstimate(0, newVel.x); odeY.updateEstimate(0, newVel.y); odeZ.updateEstimate(0, newVel.z)
                odeVx.updateEstimate(0, newF.x / TUX_MASS)
                odeVy.updateEstimate(0, newF.y / TUX_MASS)
                odeVz.updateEstimate(0, newF.z / TUX_MASS)

                for (i in 1 until OdeData.NUM_ESTIMATES) {
                    newPos = Vec3d(odeX.nextValue(i), odeY.nextValue(i), odeZ.nextValue(i))
                    newVel = Vec3d(odeVx.nextValue(i), odeVy.nextValue(i), odeVz.nextValue(i))

                    odeX.updateEstimate(i, newVel.x)
                    odeY.updateEstimate(i, newVel.y)
                    odeZ.updateEstimate(i, newVel.z)

                    newF = calcNetForce(newPos, newVel)
                    odeVx.updateEstimate(i, newF.x / TUX_MASS)
                    odeVy.updateEstimate(i, newF.y / TUX_MASS)
                    odeVz.updateEstimate(i, newF.z / TUX_MASS)
                }

                newPos = Vec3d(odeX.finalEstimate(), odeY.finalEstimate(), odeZ.finalEstimate())
                newVel = Vec3d(odeVx.finalEstimate(), odeVy.finalEstimate(), odeVz.finalEstimate())

                val px = odeX.estimateError(); val py = odeY.estimateError(); val pz = odeZ.estimateError()
                val vx = odeVx.estimateError(); val vy = odeVy.estimateError(); val vz = odeVz.estimateError()
                val totPosErr = sqrt(px * px + py * py + pz * pz)
                val totVelErr = sqrt(vx * vx + vy * vy + vz * vz)

                if (totPosErr / MAX_POS_ERR > totVelErr / MAX_VEL_ERR) {
                    err = totPosErr; tol = MAX_POS_ERR
                } else {
                    err = totVelErr; tol = MAX_VEL_ERR
                }

                if (err > tol && h > MIN_TIME_STEP + EPS) {
                    done = false
                    if (!failed) {
                        failed = true
                        h *= max(0.5, 0.8 * (tol / err).pow(OdeData.TIMESTEP_EXPONENT))
                    } else {
                        h *= 0.5
                    }
                    h = adjustTimeStep(h, savedVel)
                    newPos = savedPos.copyOf()
                    newVel = savedVel.copyOf()
                    newF = savedF.copyOf()
                } else {
                    break
                }
            }

            t += h
            val speed = newVel.length()
            if (!cairborne) {
                val terrIdx = course.getTerrainIdx(newPos.x, newPos.z, 0.5)
                if (terrIdx in course.repo.terrainTypes.indices && course.repo.terrainTypes[terrIdx].particles) {
                    listener?.onEmitSnowParticles(newPos, newVel, turnFact, isBraking, speed, h)
                }
            }

            newF = calcNetForce(newPos, newVel)

            if (!failed && err > EPS) {
                val temp = 1.25 * (err / tol).pow(OdeData.TIMESTEP_EXPONENT)
                h = if (temp > 0.2) h / temp else 5.0 * h
            }
            h = adjustTimeStep(h, newVel)
            adjustTreeCollision(newPos, newVel)
            checkItemCollection(newPos)
        }

        odeTimeStep = h
        cnetForce = newF
        cvel = newVel
        lastPos = cpos.copyOf()
        cpos = newPos
        way += (cpos - lastPos).length()
    }

    private fun updatePlayerPos(dt: Float) {
        if (finished) {
            minSpeed = 0.0
            minFrictSpeed = 0.0
        } else {
            minSpeed = MIN_TUX_SPEED
            minFrictSpeed = MIN_FRICT_SPEED
        }

        if (dt > 2.0 * EPS) {
            solveOdeSystem(dt.toDouble())
        }

        val surfPlane = course.getLocalCoursePlane(cpos)
        val surfNml = surfPlane.nml
        val distFromSurface = surfPlane.distanceTo(cpos)

        val speed = cvel.length()
        adjustVelocity()
        adjustPosition(surfPlane, distFromSurface)
        setTuxPosition(speed)
        shape.adjustOrientation(this, dt.toDouble(), distFromSurface, surfNml)

        var paddlingFactor = 0.0
        var flapFactor = 0.0
        if (isPaddling) {
            val factor = (raceTime - paddleTime) / PADDLING_DURATION
            if (cairborne) {
                flapFactor = factor
            } else {
                paddlingFactor = factor
            }
        }
        val localForce = rotateVector(conjugateQuaternion(corientation), cnetForce)
        if (jumping) {
            flapFactor = (raceTime - jumpStartTime) / JUMP_FORCE_DURATION
        }
        shape.adjustJoints(turnAnimation, isBraking, paddlingFactor, speed, localForce, flapFactor)
    }

    val speedKmh: Float
        get() = (cvel.length() * 3.6).toFloat()

    val progressFraction: Float
        get() = clamp(0.0, (-cpos.z) / course.info.playSize.y, 1.0).toFloat()

    companion object {
        const val MAX_PADDLING_SPEED = 60.0 / 3.6
        const val PADDLE_FACT = 1.0
        const val EARTH_GRAV = 9.81
        const val JUMP_FORCE_DURATION = 0.20
        const val TUX_MASS = 20.0
        const val MIN_TUX_SPEED = 1.4
        const val INIT_TUX_SPEED = 3.0
        const val COLL_TOLERANCE = 0.1
        const val MAX_SURF_PEN = 0.2
        const val TUX_Y_CORR = 0.36
        const val IDEAL_ROLL_SPEED = 6.0
        const val IDEAL_ROLL_FRIC = 0.35
        const val MIN_FRICT_SPEED = 2.8
        const val MAX_FRICT_FORCE = 800.0
        const val MAX_TURN_ANGLE = 45.0
        const val MAX_TURN_PERP = 400.0
        const val MAX_TURN_PEN = 0.15
        const val PADDLING_DURATION = 0.40
        const val IDEAL_PADD_FRIC = 0.35
        const val MAX_PADD_FORCE = 122.5
        const val BRAKE_FORCE = 200.0
        const val MIN_TIME_STEP = 0.01
        const val MAX_TIME_STEP = 0.10
        const val MAX_STEP_DIST = 0.20
        const val MAX_POS_ERR = 0.005
        const val MAX_VEL_ERR = 0.05
        const val MAX_ROLL_ANGLE = 30.0
        const val BRAKING_ROLL_ANGLE = 55.0
        const val FIN_AIR_GRAV = 500.0
        const val FIN_GRAV = 500.0
        const val FIN_AIR_BRAKE = 20.0
        const val MAX_JUMP_AMT = 1.0
        const val ROLL_DECAY = 0.2
        const val JUMP_MAX_START_HEIGHT = 0.30

        private val AIR_LOG = doubleArrayOf(-1.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0)
        private val AIR_DRAG = doubleArrayOf(2.25, 1.35, 0.6, 0.0, -0.35, -0.45, -0.33, -0.9)
    }
}
