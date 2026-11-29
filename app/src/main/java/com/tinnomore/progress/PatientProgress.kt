package com.tinnomore.progress

import com.tinnomore.crisis.CrisisEvent
import com.tinnomore.data.db.entity.CrisisRecord
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.data.db.entity.TherapySession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ProgressPeriod(val label: String) { WEEK("Semanal"), MONTH("Mensual") }

data class ProgressWindow(val fromMs: Long, val throughMs: Long) {
    operator fun contains(timestamp: Long) = timestamp in fromMs..throughMs
}

/** Calendar arithmetic also handles leap years and local daylight-saving transitions. */
object ProgressDates {
    fun history(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): ProgressWindow {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        return ProgressWindow(now.minusMonths(6).toInstant().toEpochMilli(), nowMs)
    }

    fun period(period: ProgressPeriod, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): ProgressWindow {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val from = when (period) {
            ProgressPeriod.WEEK -> now.minusDays(7)
            ProgressPeriod.MONTH -> now.minusMonths(1)
        }
        return ProgressWindow(from.toInstant().toEpochMilli(), nowMs)
    }
}

sealed interface HistoryRecord {
    val key: String
    val timestamp: Long

    data class Therapy(val session: TherapySession) : HistoryRecord {
        override val key = "therapy_${session.id}"
        override val timestamp = session.timestamp
    }
    data class Crisis(val event: CrisisEvent) : HistoryRecord {
        override val key = "crisis_${event.eventId}"
        override val timestamp = event.capturedAtMs
    }
    data class NoiseAnalysis(val record: CrisisRecord) : HistoryRecord {
        override val key = "noise_${record.id}"
        override val timestamp = record.timestamp
    }
}

data class IntensityPoint(val date: LocalDate, val average: Double, val reports: Int)

data class PatientProgress(
    val window: ProgressWindow,
    val sessions: List<TherapySession> = emptyList(),
    val crises: List<CrisisEvent> = emptyList(),
    val noiseAnalyses: List<CrisisRecord> = emptyList(),
    val symptoms: List<SymptomEntry> = emptyList()
) {
    // Duration is elapsed playback saved by the audio engine, never the planned preset length.
    val therapySeconds: Long get() = sessions.sumOf { it.durationSeconds.coerceAtLeast(0).toLong() }
    val therapyHours: Double get() = therapySeconds / 3600.0
    val crisisCount: Int get() = crises.size
    val history: List<HistoryRecord> get() = buildList {
        addAll(sessions.map { HistoryRecord.Therapy(it) })
        addAll(crises.map { HistoryRecord.Crisis(it) })
        addAll(noiseAnalyses.map { HistoryRecord.NoiseAnalysis(it) })
    }.sortedWith(compareByDescending<HistoryRecord> { it.timestamp }.thenBy { it.key })

    fun intensityPoints(zone: ZoneId = ZoneId.systemDefault()): List<IntensityPoint> = symptoms
        .filter { it.intensity in 1..10 }
        .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
        .map { (date, entries) -> IntensityPoint(date, entries.map { it.intensity }.average(), entries.size) }
        .sortedBy { it.date }

    companion object {
        /** Defense in depth: no caller can mix another patient's data or future records into a view. */
        fun fromRecords(
            patientId: Long,
            window: ProgressWindow,
            sessions: List<TherapySession>,
            crises: List<CrisisEvent>,
            noiseAnalyses: List<CrisisRecord> = emptyList(),
            symptoms: List<SymptomEntry> = emptyList()
        ) = PatientProgress(
            window = window,
            sessions = sessions.filter { it.patientId == patientId && it.timestamp in window },
            crises = crises.filter {
                it.patientId == patientId && it.capturedAtMs in window && (it.kind == "manual" || it.feedbackLabel == 1)
            },
            noiseAnalyses = noiseAnalyses.filter { it.patientId == patientId && it.timestamp in window },
            symptoms = symptoms.filter { it.patientId == patientId && it.timestamp in window }
        )
    }
}
