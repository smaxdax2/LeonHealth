package com.leonhealth.obd.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import com.leonhealth.obd.model.GpsMotionSample
import com.leonhealth.obd.model.MotionPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Privacy-safe phone GPS motion profile tracker.
 * Computes speed, altitude, road slope/grade %, acceleration (m/s²), cumulative distance,
 * and movement phase (STOPPED / ACCEL / CRUISE / DECEL) WITHOUT ever storing raw lat/lon coordinates.
 */
class GpsMotionTracker(context: Context) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val _motionState = MutableStateFlow(GpsMotionSample())
    val motionState: StateFlow<GpsMotionSample> = _motionState.asStateFlow()

    private var isTracking = false
    private var lastLocation: Location? = null
    private var lastSpeedMps: Double? = null
    private var lastTimeMs: Long = 0L

    // Rolling elevation reference window (~25 m horizontal movement) to avoid noisy GPS grade spikes
    private var gradeAnchorLocation: Location? = null
    private var gradeAnchorAltitude: Double? = null
    private var lastValidGradePct: Double = 0.0

    private var totalDistMeters = 0.0
    private var stoppedSec = 0L
    private var movingSec = 0L
    private var accelSec = 0L
    private var cruiseSec = 0L
    private var decelSec = 0L
    private var maxSpeedKmh = 0.0
    private var elevGainM = 0.0
    private var elevLossM = 0.0

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            processLocation(location)
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    fun startTracking() {
        stopTracking()
        resetCounters()
        val mgr = locationManager ?: return
        try {
            if (mgr.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mgr.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000L,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                isTracking = true
            }
        } catch (_: Exception) {
            isTracking = false
        }
    }

    fun stopTracking() {
        if (isTracking) {
            runCatching { locationManager?.removeUpdates(listener) }
            isTracking = false
        }
    }

    fun resetCounters() {
        lastLocation = null
        lastSpeedMps = null
        lastTimeMs = 0L
        gradeAnchorLocation = null
        gradeAnchorAltitude = null
        lastValidGradePct = 0.0
        totalDistMeters = 0.0
        stoppedSec = 0L
        movingSec = 0L
        accelSec = 0L
        cruiseSec = 0L
        decelSec = 0L
        maxSpeedKmh = 0.0
        elevGainM = 0.0
        elevLossM = 0.0
        _motionState.value = GpsMotionSample()
    }

    /**
     * Used in Demo mode to drive realistic simulated GPS motion profiles.
     */
    fun updateSimulatedSample(
        speedKmh: Double,
        altitudeM: Double,
        gradePct: Double,
        accelMps2: Double,
        dtSeconds: Long = 1L
    ) {
        val phase = classifyPhase(speedKmh, accelMps2)
        totalDistMeters += (speedKmh / 3.6) * dtSeconds
        if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh
        if (phase == MotionPhase.STOPPED) {
            stoppedSec += dtSeconds
        } else {
            movingSec += dtSeconds
            when (phase) {
                MotionPhase.ACCEL -> accelSec += dtSeconds
                MotionPhase.CRUISE -> cruiseSec += dtSeconds
                MotionPhase.DECEL -> decelSec += dtSeconds
                else -> {}
            }
        }
        val dAlt = (speedKmh / 3.6) * dtSeconds * (gradePct / 100.0)
        if (dAlt > 0) elevGainM += dAlt else elevLossM += abs(dAlt)

        _motionState.value = GpsMotionSample(
            hasFix = true,
            accuracyM = 4.0f,
            speedKmh = speedKmh,
            altitudeM = altitudeM,
            gradePct = gradePct,
            accelMps2 = accelMps2,
            totalDistKm = totalDistMeters / 1000.0,
            motionPhase = phase,
            stoppedSeconds = stoppedSec,
            movingSeconds = movingSec,
            accelSeconds = accelSec,
            cruiseSeconds = cruiseSec,
            decelSeconds = decelSec,
            maxSpeedKmh = maxSpeedKmh,
            elevationGainM = elevGainM,
            elevationLossM = elevLossM
        )
    }

    private fun processLocation(loc: Location) {
        val acc = if (loc.hasAccuracy()) loc.accuracy else 99f
        val nowMs = if (loc.time > 0) loc.time else System.currentTimeMillis()
        val prevLoc = lastLocation

        val dtSec = if (lastTimeMs > 0L) {
            ((nowMs - lastTimeMs).coerceIn(200L, 5000L)) / 1000.0
        } else {
            1.0
        }

        val speedMps = if (loc.hasSpeed()) {
            loc.speed.toDouble().coerceAtLeast(0.0)
        } else if (prevLoc != null && dtSec > 0.2) {
            (prevLoc.distanceTo(loc).toDouble() / dtSec).coerceAtLeast(0.0)
        } else {
            0.0
        }

        // Suppress tiny GPS drift while stopped
        val speedKmh = if (speedMps * 3.6 < 1.8) 0.0 else speedMps * 3.6
        if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh

        val accelMps2 = if (lastSpeedMps != null && dtSec > 0.2) {
            ((speedMps - lastSpeedMps!!) / dtSec).coerceIn(-9.0, 9.0)
        } else {
            0.0
        }

        if (prevLoc != null && acc <= 35f && speedKmh >= 1.8) {
            val stepDist = prevLoc.distanceTo(loc).toDouble()
            if (stepDist in 0.5..200.0) {
                totalDistMeters += stepDist
            }
        }

        val altM = if (loc.hasAltitude()) loc.altitude else null
        if (altM != null && acc <= 25f) {
            val anchorLoc = gradeAnchorLocation
            val anchorAlt = gradeAnchorAltitude
            if (anchorLoc == null || anchorAlt == null) {
                gradeAnchorLocation = loc
                gradeAnchorAltitude = altM
            } else {
                val horizDist = anchorLoc.distanceTo(loc).toDouble()
                if (horizDist >= 25.0) {
                    val dAlt = altM - anchorAlt
                    lastValidGradePct = ((dAlt / horizDist) * 100.0).coerceIn(-25.0, 25.0)
                    if (dAlt > 0.8) elevGainM += dAlt
                    else if (dAlt < -0.8) elevLossM += abs(dAlt)
                    gradeAnchorLocation = loc
                    gradeAnchorAltitude = altM
                }
            }
        }

        val phase = classifyPhase(speedKmh, accelMps2)
        val wholeSec = dtSec.toLong().coerceIn(1L, 3L)
        if (phase == MotionPhase.STOPPED) {
            stoppedSec += wholeSec
        } else {
            movingSec += wholeSec
            when (phase) {
                MotionPhase.ACCEL -> accelSec += wholeSec
                MotionPhase.CRUISE -> cruiseSec += wholeSec
                MotionPhase.DECEL -> decelSec += wholeSec
                else -> {}
            }
        }

        lastLocation = loc
        lastSpeedMps = speedMps
        lastTimeMs = nowMs

        _motionState.value = GpsMotionSample(
            hasFix = true,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
            speedKmh = speedKmh,
            altitudeM = altM,
            gradePct = if (phase == MotionPhase.STOPPED) 0.0 else lastValidGradePct,
            accelMps2 = accelMps2,
            totalDistKm = totalDistMeters / 1000.0,
            motionPhase = phase,
            stoppedSeconds = stoppedSec,
            movingSeconds = movingSec,
            accelSeconds = accelSec,
            cruiseSeconds = cruiseSec,
            decelSeconds = decelSec,
            maxSpeedKmh = maxSpeedKmh,
            elevationGainM = elevGainM,
            elevationLossM = elevLossM
        )
    }

    companion object {
        fun classifyPhase(speedKmh: Double, accelMps2: Double): MotionPhase = when {
            speedKmh < 2.0 -> MotionPhase.STOPPED
            accelMps2 >= 0.45 -> MotionPhase.ACCEL
            accelMps2 <= -0.45 -> MotionPhase.DECEL
            else -> MotionPhase.CRUISE
        }
    }
}
