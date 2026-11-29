package com.tinnomore.crisis

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.Instant
import kotlin.reflect.KClass

/** Foreground, read-only, recent measured values. No wearable pairing or background polling. */
internal class CrisisHealthConnect(private val context: Context) {
    companion object {
        val PULSE_PERMISSION=HealthPermission.getReadPermission(HeartRateRecord::class)
        val PRESSURE_PERMISSION=HealthPermission.getReadPermission(BloodPressureRecord::class)
        val PERMISSIONS=setOf(PULSE_PERMISSION,PRESSURE_PERMISSION)
        fun status(context: Context)=runCatching { HealthConnectClient.getSdkStatus(context) }
            .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
    }

    suspend fun grantedPermissions(): Set<String> = optional(emptySet()) {
        withTimeoutOrNull(1500) {
            if(status(context)!=HealthConnectClient.SDK_AVAILABLE) emptySet()
            else HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions().intersect(PERMISSIONS)
        } ?: emptySet()
    }

    suspend fun readRecent(): JSONObject = optional(JSONObject()) {
        withTimeoutOrNull(2500) {
            if(status(context)!=HealthConnectClient.SDK_AVAILABLE) return@withTimeoutOrNull JSONObject()
            val client=HealthConnectClient.getOrCreate(context)
            val granted=client.permissionController.getGrantedPermissions()
            val now=Instant.now()
            val range=TimeRangeFilter.between(now.minusSeconds(CrisisHealthReadings.MAX_AGE_SECONDS),now)
            val pulses=if(PULSE_PERMISSION in granted) optional(emptyList()) {
                readBounded(client,HeartRateRecord::class,range).flatMap { record ->
                    val measured=record.metadata.measured()
                    record.samples.map { CrisisHealthReadings.Pulse(it.time,it.beatsPerMinute.toDouble(),measured) }
                }
            } else emptyList()
            val pressures=if(PRESSURE_PERMISSION in granted) optional(emptyList()) {
                readBounded(client,BloodPressureRecord::class,range).map {
                    CrisisHealthReadings.Pressure(it.time,it.systolic.inMillimetersOfMercury,
                        it.diastolic.inMillimetersOfMercury,it.metadata.measured())
                }
            } else emptyList()
            CrisisHealthReadings.metrics(now,pulses,pressures)
        } ?: JSONObject()
    }

    private fun Metadata.measured()=device!=null && recordingMethod in setOf(
        Metadata.RECORDING_METHOD_ACTIVELY_RECORDED,Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED)

    private suspend fun <T: Record> readBounded(client: HealthConnectClient,type: KClass<T>,range: TimeRangeFilter): List<T> {
        val result=mutableListOf<T>()
        var token: String?=null
        // Bound cost even if a provider has produced unusually many duplicate records.
        repeat(2) {
            val page=client.readRecords(ReadRecordsRequest(type,range,ascendingOrder=false,pageSize=100,pageToken=token))
            result.addAll(page.records)
            token=page.pageToken ?: return result
        }
        return result
    }

    private suspend fun <T> optional(fallback: T,block: suspend () -> T): T = try { block() }
    catch(e: CancellationException) { throw e }
    catch(_: Exception) { fallback } // Revocation, unavailable provider or read errors never block saving.
}
