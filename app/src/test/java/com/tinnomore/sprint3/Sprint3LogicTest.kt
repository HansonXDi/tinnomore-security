package com.tinnomore.sprint3

import org.junit.Assert.*
import org.junit.Test
import java.time.*
import com.tinnomore.data.db.entity.*
import kotlin.math.*

class Sprint3LogicTest {
    @Test fun reminderMovesToNextDayAtOrAfterChosenTime() {
        val now=ZonedDateTime.of(2026,10,17,20,0,0,0,ZoneId.of("America/Santiago"))
        assertEquals(now.plusDays(1),ReminderTime.next(20,0,now))
        assertEquals(now.plusMinutes(1),ReminderTime.next(20,1,now))
    }
    @Test fun reminderUsesWallClockAcrossDst() {
        val now=ZonedDateTime.of(2026,3,7,20,0,0,0,ZoneId.of("America/New_York"))
        val next=ReminderTime.next(20,0,now)
        assertEquals(20,next.hour);assertEquals(23L,Duration.between(now,next).toHours())
    }
    @Test fun reportDateRangeIncludesWholeLastLocalDay() {
        val p=ReportPeriod(LocalDate.parse("2026-10-01"),LocalDate.parse("2026-10-02"))
        val zone=ZoneId.of("America/Santiago")
        assertTrue(p.contains(ZonedDateTime.of(2026,10,2,23,59,59,0,zone).toInstant().toEpochMilli(),zone))
        assertFalse(p.contains(ZonedDateTime.of(2026,10,3,0,0,0,0,zone).toInstant().toEpochMilli(),zone))
    }
    @Test(expected=IllegalArgumentException::class) fun reportRejectsReversedDates(){ReportPeriod(LocalDate.parse("2026-10-03"),LocalDate.parse("2026-10-02"))}
    @Test fun csvEscapesAndNeutralizesSpreadsheetFormulas(){
        assertEquals("\"' =SUM(A1)\"",ReportFiles.csvCell(" =SUM(A1)"))
        assertEquals("\"Ana, \"\"T\"\"\"",ReportFiles.csvCell("Ana, \"T\""))
    }
    @Test fun csvKeepsMissingValuesEmptyAndNamesIntact(){
        val user=User(1,"María Ñ","12345678-5","test@example.com","",UserRole.PATIENT)
        val report=PatientReport(user,ReportPeriod(LocalDate.now(),LocalDate.now()),"Servidor",listOf(SymptomEntry(1,1,0,9,null,null,null)))
        val text=ReportFiles.csv(report)
        assertTrue(text.contains("María Ñ"));assertTrue(text.contains("\"9\",\"\",\"\",\"\""))
    }
    @Test fun specialistSearchAcceptsAccentsRutAndMail(){
        val user=User(1,"María Pérez","12.345.678-5","doctor@example.com","",UserRole.SPECIALIST)
        assertTrue(directoryMatches(user,"maria"));assertTrue(directoryMatches(user,"12345678-5"));assertTrue(directoryMatches(user,"doctor@"));assertFalse(directoryMatches(user,"no coincide"))
    }
    @Test fun logarithmicAudiogramAxisCalibration(){
        val points=listOf(250,500,1000,2000,4000,8000).map{log2(it.toDouble()) to (40+90*log2(it.toDouble()))}
        val fit=AudiogramAxes.fit(points)
        assertEquals(90.0,fit.slope,1e-8);assertEquals(0.0,fit.error,1e-8)
        assertEquals(4000,AudiogramAxes.hz("4k"));assertNull(AudiogramAxes.hz("texto"))
    }
    private fun rms(frequency:Int,signal:Int):Double {
        val filter=StreamingNotch(48000,frequency,1f,1)
        var sum=0.0
        repeat(48000){i->val sample=filter.sample(.2*sin(2*PI*signal*i/48000),0);if(i>4800)sum+=sample*sample}
        return sqrt(sum/(48000-4801))
    }
    @Test fun notchAttenuatesCentralToneButPreservesDistantTone(){
        assertTrue(rms(4000,4000)<.0001)
        assertTrue(rms(4000,500)>.12)
    }
    @Test fun channelsStayIndependent(){
        val f=StreamingNotch(44100,6000,.5f,2)
        repeat(1000){i->f.sample(if(i==0)1.0 else 0.0,0);assertEquals(0.0,f.sample(0.0,1),0.0)}
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsFrequencyBeyondNyquist(){StreamingNotch(16000,12000,1f,1)}
    @Test fun wideNotchRemainsFinite(){
        val f=StreamingNotch(44100,12000,3f,1)
        repeat(10000){assertTrue(f.sample(if(it%2==0).5 else -.5,0).isFinite())}
    }
}
