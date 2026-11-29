package com.tinnomore.progress

import com.tinnomore.crisis.CrisisEvent
import com.tinnomore.data.db.entity.CrisisRecord
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.data.db.entity.TherapySession
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class PatientProgressTest {
    private val utc = ZoneId.of("UTC")
    private fun time(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun therapy(id: Long, patient: Long = 1, timestamp: Long, seconds: Int = 60) =
        TherapySession(id, patient, timestamp, 4000, 0.1f, seconds)
    private fun crisis(id: String, timestamp: Long, patient: Long = 1, kind: String = "manual", label: Int? = null) =
        CrisisEvent(id, patient, timestamp, "{}", kind = kind, feedbackLabel = label)

    @Test fun sixMonthsUsesCalendarMonthsAndLeapYearRatherThan180Days() {
        val now = time("2024-08-31T14:22:00Z")
        assertEquals(time("2024-02-29T14:22:00Z"), ProgressDates.history(now, utc).fromMs)
        assertEquals(now, ProgressDates.history(now, utc).throughMs)
        assertEquals(time("2025-09-30T14:22:00Z"),
            ProgressDates.history(time("2026-03-31T14:22:00Z"), utc).fromMs)
    }

    @Test fun localCalendarDayWindowKeepsWallTimeAcrossChileDaylightSaving() {
        val zone = ZoneId.of("America/Santiago")
        val now = ZonedDateTime.of(2026, 9, 8, 12, 0, 0, 0, zone)
        val window = ProgressDates.period(ProgressPeriod.WEEK, now.toInstant().toEpochMilli(), zone)
        assertEquals(now.minusDays(7).toInstant().toEpochMilli(), window.fromMs)
        assertEquals(12, Instant.ofEpochMilli(window.fromMs).atZone(zone).hour)
    }

    @Test fun historyIsCompleteChronologicalAndDoesNotCountNoiseAsCrisis() {
        val sessions = (1L..7).map { therapy(it, timestamp = it * 100) }
        val events = listOf(crisis("recent", 900), crisis("middle", 650),
            crisis("unconfirmed", 800, kind = "observation"),
            crisis("negative", 850, kind = "observation", label = 0),
            crisis("confirmed", 780, kind = "observation", label = 1))
        val noise = listOf(CrisisRecord(1, 1, 750, null, 44f, false, null))
        val progress = PatientProgress.fromRecords(1, ProgressWindow(0, 1000), sessions, events, noise)
        assertEquals(7, progress.sessions.size)
        assertEquals(3, progress.crisisCount)
        assertEquals(11, progress.history.size)
        assertEquals(listOf(900L, 780, 750, 700, 650, 600, 500, 400, 300, 200, 100), progress.history.map { it.timestamp })
        assertTrue(progress.history[2] is HistoryRecord.NoiseAnalysis)
    }

    @Test fun patientAndWindowBoundariesAreEnforcedForEveryRecordType() {
        val sessions = listOf(therapy(1, timestamp = 10), therapy(2, timestamp = 20),
            therapy(3, timestamp = 9), therapy(4, timestamp = 21), therapy(5, patient = 2, timestamp = 15))
        val events = listOf(crisis("start", 10), crisis("end", 20), crisis("old", 9),
            crisis("future", 21), crisis("other", 15, patient = 2))
        val noises = listOf(CrisisRecord(1, 2, 15, null, 60f, false, null),
            CrisisRecord(2, 1, 9, null, 60f, false, null))
        val symptoms = listOf(SymptomEntry(1, 2, 15, 5, null, null, null),
            SymptomEntry(2, 1, 21, 7, null, null, null))
        val result = PatientProgress.fromRecords(1, ProgressWindow(10, 20), sessions, events, noises, symptoms)
        assertEquals(listOf(1L, 2L), result.sessions.map { it.id })
        assertEquals(listOf("start", "end"), result.crises.map { it.eventId })
        assertTrue(result.noiseAnalyses.isEmpty())
        assertTrue(result.symptoms.isEmpty())
    }

    @Test fun weeklyAndMonthlySnapshotsUseOnlyTheirActualPlaybackAndSymptoms() {
        val now = time("2026-10-04T12:00:00Z")
        val week = ProgressDates.period(ProgressPeriod.WEEK, now, utc)
        val month = ProgressDates.period(ProgressPeriod.MONTH, now, utc)
        val recent = time("2026-10-03T12:00:00Z")
        val older = time("2026-09-20T12:00:00Z")
        val sessions = listOf(therapy(1, timestamp = recent, seconds = 1200), therapy(2, timestamp = older, seconds = 2400),
            therapy(3, timestamp = recent, seconds = -1))
        val events = listOf(crisis("recent", recent), crisis("older", older))
        val symptoms = listOf(SymptomEntry(1, 1, recent, 4, null, null, null),
            SymptomEntry(2, 1, older, 8, null, null, null))
        val weekly = PatientProgress.fromRecords(1, week, sessions, events, symptoms = symptoms)
        val monthly = PatientProgress.fromRecords(1, month, sessions, events, symptoms = symptoms)
        assertEquals(1200L, weekly.therapySeconds)
        assertEquals(1.0, monthly.therapyHours, 0.0001)
        assertEquals(1, weekly.crisisCount)
        assertEquals(2, monthly.crisisCount)
        assertEquals(1, weekly.intensityPoints(utc).size)
        assertEquals(2, monthly.intensityPoints(utc).size)
    }

    @Test fun intensityAveragesOnlyValidRealReportsAndDoesNotInventMissingDays() {
        val timestamp = time("2026-10-03T12:00:00Z")
        val symptoms = listOf(SymptomEntry(1, 1, timestamp, 4, null, null, null),
            SymptomEntry(2, 1, timestamp + 1000, 8, null, null, null),
            SymptomEntry(3, 1, timestamp + 2000, 0, null, null, null))
        val result = PatientProgress.fromRecords(1, ProgressWindow(timestamp - 86400000, timestamp + 3000),
            emptyList(), emptyList(), symptoms = symptoms)
        val points = result.intensityPoints(utc)
        assertEquals(1, points.size)
        assertEquals(6.0, points.single().average, 0.0001)
        assertEquals(2, points.single().reports)
        assertTrue(PatientProgress(ProgressWindow(0, 10)).intensityPoints(utc).isEmpty())
    }
}
