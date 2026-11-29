package com.tinnomore.crisis

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.*
import android.location.LocationManager
import android.media.*
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.*

data class CrisisSnapshot(val metrics: JSONObject = JSONObject(), val latitude: Double? = null, val longitude: Double? = null)

/** Foreground only, opt-in. No audio file is produced or uploaded. */
class CrisisSensors(private val context: Context) {
    companion object {
        fun permissions(context: Context): Array<String> = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            val manager=context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            if(manager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)!=null) add(Manifest.permission.BODY_SENSORS)
        }.toTypedArray()
    }
    private fun allowed(permission: String) = ContextCompat.checkSelfPermission(context,permission)==PackageManager.PERMISSION_GRANTED
    suspend fun capture(enabled: Boolean): CrisisSnapshot {
        if (!enabled) return CrisisSnapshot()
        val m=JSONObject()
        withContext(Dispatchers.IO) {
            if(allowed(Manifest.permission.RECORD_AUDIO)) {
                var recorder: AudioRecord?=null
                try {
                    val size=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
                    if(size>0) {
                        recorder=AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,max(size,16000))
                        if(recorder.state==AudioRecord.STATE_INITIALIZED) {
                            recorder.startRecording()
                            val samples=ShortArray(8000)
                            val n=recorder.read(samples,0,samples.size)
                            if(n>0) {
                                val rms=sqrt((0 until n).sumOf { samples[it].toDouble().pow(2) }/n)/32768.0
                                m.put("noise_dbfs",(20*log10(max(rms,1e-6))).coerceIn(-120.0,0.0))
                            }
                        }
                    }
                } catch (_: SecurityException) { } catch (_: IllegalStateException) { }
                finally { runCatching { recorder?.stop() }; recorder?.release() }
            }
        }
        if(allowed(Manifest.permission.BODY_SENSORS)) {
            val manager=context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val sensor=manager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
            if(sensor!=null) {
                var listener: SensorEventListener?=null
                val heart=try {
                    withTimeoutOrNull(1000) {
                        suspendCancellableCoroutine<Float> { continuation ->
                            listener=object: SensorEventListener {
                                override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
                                override fun onSensorChanged(e: SensorEvent) {
                                    val v=e.values.firstOrNull()
                                    if(e.accuracy!=SensorManager.SENSOR_STATUS_UNRELIABLE && v!=null && v in 20f..250f && continuation.isActive)
                                        continuation.resume(v)
                                }
                            }
                            manager.registerListener(listener,sensor,SensorManager.SENSOR_DELAY_NORMAL)
                        }
                    }
                } catch (_: SecurityException) { null }
                finally { listener?.let { manager.unregisterListener(it) } }
                heart?.let { m.put("heart_rate_bpm",it.toDouble()) }
            }
        }
        val location=if(allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            val manager=context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            try { manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.takeIf {
                System.currentTimeMillis()-it.time in 0..600_000 && it.accuracy<=5000
            } } catch (_: SecurityException) { null } catch (_: IllegalArgumentException) { null }
        } else null
        return CrisisSnapshot(m,location?.latitude?.let { round(it/0.02)*0.02 },
            location?.longitude?.let { round(it/0.02)*0.02 })
    }
}
