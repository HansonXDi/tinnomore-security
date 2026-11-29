package com.tinnomore.crisis

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** Fixed v1/v2 feature contracts shared with crisis/model.py. Anomaly history stays unchanged. */
object CrisisMath {
    fun hasPattern(anomaly: Double?, prediction: Double?): Boolean =
        prediction?.let { it>0.5 } ?: (anomaly!=null && anomaly>=3.0)
    val metrics = listOf("noise_dbfs", "heart_rate_bpm", "hrv_rmssd_ms", "steps_5min")
    private val centers = doubleArrayOf(-45.0, 80.0, 50.0, 100.0)
    private val scales = doubleArrayOf(30.0, 40.0, 50.0, 100.0)
    private val floors = doubleArrayOf(3.0, 5.0, 5.0, 10.0)
    val extraMetrics = listOf("systolic_mmhg","diastolic_mmhg","stress_0_10","ambient_noise_db_spl")
    private val extraCenters = doubleArrayOf(120.0,80.0,5.0,60.0)
    private val extraScales = doubleArrayOf(40.0,30.0,5.0,40.0)
    fun featureNames(schema: Int): List<String> {
        require(schema in 1..2)
        val base=listOf("hour_sin","hour_cos")+metrics+metrics.map { "${it}_missing" }
        return if(schema==1) base else base+extraMetrics+extraMetrics.map { "${it}_missing" }
    }
    fun value(o: JSONObject, key: String): Double? =
        if (o.isNull(key)) null else o.getDouble(key).takeIf { it.isFinite() }
    fun emptyBaseline() = JSONObject().put("rows", JSONArray()).put("next", 0)
        .put("count", JSONArray(listOf(0,0,0,0)))
        .put("sums", JSONArray(listOf(0.0,0.0,0.0,0.0)))
        .put("squares", JSONArray(listOf(0.0,0.0,0.0,0.0)))

    fun features(m: JSONObject, minute: Int, schema: Int=1): DoubleArray {
        require(schema in 1..2)
        val angle = 2 * PI * minute / 1440
        val base = doubleArrayOf(sin(angle), cos(angle)) +
            metrics.mapIndexed { i, k -> value(m,k)?.let { ((it-centers[i])/scales[i]).coerceIn(-3.0,3.0) } ?: 0.0 }.toDoubleArray() +
            metrics.map { if (value(m,it) == null) 1.0 else 0.0 }.toDoubleArray()
        return if(schema==1) base else base +
            extraMetrics.mapIndexed { i,k -> value(m,k)?.let { ((it-extraCenters[i])/extraScales[i]).coerceIn(-3.0,3.0) }?:0.0 }.toDoubleArray() +
            extraMetrics.map { if(value(m,it)==null) 1.0 else 0.0 }.toDoubleArray()
    }

    fun score(b: JSONObject, m: JSONObject): Double? {
        val z = metrics.mapIndexedNotNull { i,k ->
            val v = value(m,k) ?: return@mapIndexedNotNull null
            val n = b.getJSONArray("count").getInt(i)
            if (n < 20) return@mapIndexedNotNull null
            val mean = b.getJSONArray("sums").getDouble(i)/n
            val variance = max(0.0,(b.getJSONArray("squares").getDouble(i)-n*mean*mean)/(n-1))
            min(10.0, abs(v-mean)/max(floors[i],sqrt(variance)))
        }
        return if (z.isEmpty()) null else sqrt(z.sumOf { it*it }/z.size)
    }

    fun observe(b: JSONObject, m: JSONObject): JSONObject {
        val rows=b.getJSONArray("rows")
        val index=b.getInt("next")
        val old=if (rows.length()==64) rows.getJSONArray(index) else null
        val row=JSONArray()
        metrics.forEachIndexed { i,k ->
            val v=value(m,k)
            row.put(v ?: JSONObject.NULL)
            val previous=if (old==null || old.isNull(i)) null else old.getDouble(i)
            val counts=b.getJSONArray("count")
            val sums=b.getJSONArray("sums")
            val squares=b.getJSONArray("squares")
            counts.put(i,counts.getInt(i)+(if(v==null) 0 else 1)-(if(previous==null) 0 else 1))
            sums.put(i,sums.getDouble(i)+(v?:0.0)-(previous?:0.0))
            squares.put(i,squares.getDouble(i)+(v?.let { it*it }?:0.0)-(previous?.let { it*it }?:0.0))
        }
        rows.put(index,row)
        return b.put("next",(index+1)%64)
    }

    fun predict(model: JSONObject, m: JSONObject, minute: Int): Double? {
        if(model.getInt("schema_version") !in 1..2 || !model.getBoolean("ready")) return null
        val x=features(m,minute,model.getInt("schema_version"))
        val w=model.getJSONArray("coef")
        require(w.length()==x.size)
        val z=(x.indices.sumOf { x[it]*w.getDouble(it) }+model.getDouble("intercept")).coerceIn(-40.0,40.0)
        return 1.0/(1.0+exp(-z))
    }
}
