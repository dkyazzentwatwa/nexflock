package com.cypher.nexflock

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.cypher.nexflock.ui.state.GpsFix
import kotlin.math.abs

/** Which way the top of the screen points, in degrees from true north. */
class CompassPipeline(
    private val context: Context,
    private val position: () -> GpsFix?,
    private val onHeading: (Float) -> Unit,
) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var last = -1000f

    fun start() {
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        sensors?.unregisterListener(this)
        last = -1000f
    }

    @Suppress("DEPRECATION")
    override fun onSensorChanged(event: SensorEvent) {
        val matrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        val window = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (x, y) = when (window.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        val adjusted = FloatArray(9)
        SensorManager.remapCoordinateSystem(matrix, x, y, adjusted)
        var degrees = Math.toDegrees(
            SensorManager.getOrientation(adjusted, FloatArray(3))[0].toDouble()).toFloat()
        position()?.let {
            degrees += GeomagneticField(
                it.lat.toFloat(), it.lon.toFloat(), 0f, System.currentTimeMillis()).declination
        }
        degrees = (degrees + 360f) % 360f
        // Only redraw for a turn you would notice.
        if (abs(((degrees - last + 540f) % 360f) - 180f) >= 3f) {
            last = degrees
            onHeading(degrees)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
