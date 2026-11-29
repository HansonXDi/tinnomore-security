package com.tinnomore.sprint3

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.util.GlobalNotchDesign
import com.tinnomore.util.GlobalNotchEffect
import com.tinnomore.util.GlobalNotchPlan
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Checks Android's native parameter round trip. Acoustic response is measured
 * separately by the PCM bench; this does not record Spotify or a phone output. */
@RunWith(AndroidJUnit4::class)
class GlobalNotchDeviceTest {
    @After fun cleanup() { GlobalNotchEffect.release() }

    private fun withEffect(plan: GlobalNotchPlan, action: (DynamicsProcessing) -> Unit) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(plan.sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(65536).setTransferMode(AudioTrack.MODE_STREAM).build()
        try {
            val effect = DynamicsProcessing(100, track.audioSessionId, GlobalNotchEffect.configuration(plan))
            try {
                GlobalNotchEffect.applyPlan(effect, plan)
                assertEquals(AudioEffect.SUCCESS, effect.setEnabled(true))
                assertTrue(effect.hasControl())
                action(effect)
            } finally { effect.release() }
        } finally { track.release() }
    }

    private fun assertReadback(effect: DynamicsProcessing, plan: GlobalNotchPlan) {
        assertTrue(effect.enabled)
        assertEquals(plan.frameDurationMs, effect.config.preferredFrameDuration, .01f)
        for (channel in 0..1) {
            val eq = effect.getPostEqByChannelIndex(channel)
            assertTrue(eq.isEnabled)
            assertEquals(plan.bands.size, eq.bandCount)
            plan.bands.forEachIndexed { index, band ->
                val actual = eq.getBand(index)
                assertTrue(actual.isEnabled)
                assertEquals(band.cutoffHz, actual.cutoffFrequency, .02f)
                assertEquals(band.gainDb, actual.gain, .001f)
            }
        }
    }

    @Test fun bothChannelsReceive4000HzOneOctavePlan() {
        val plan = GlobalNotchDesign.create(4000, -24f, 1f, 48000)
        withEffect(plan) { assertReadback(it, plan) }
    }

    @Test fun narrowBandKeepsRequestedNativeFrameDuration() {
        val plan = GlobalNotchDesign.create(250, -24f, .1f, 48000)
        assertEquals(16384, plan.blockSize)
        withEffect(plan) { assertReadback(it, plan) }
    }

    @Test fun liveParameterUpdateReplacesAllBandsOnBothChannels() {
        val before = GlobalNotchDesign.create(4000, -24f, 1f, 48000)
        val after = GlobalNotchDesign.create(2000, -24f, 3f, 48000)
        assertEquals(before.blockSize, after.blockSize)
        withEffect(before) { effect ->
            GlobalNotchEffect.applyPlan(effect, after)
            assertReadback(effect, after)
        }
    }

    @Test fun globalLifecycleRecreatesForNarrowBandAndReleases() {
        GlobalNotchEffect.start(4000, -24f, 1f, 48000)
        assertNull(GlobalNotchEffect.error.value)
        assertTrue(GlobalNotchEffect.isActive)
        GlobalNotchEffect.update(4000, -24f, .1f, 48000)
        assertNull(GlobalNotchEffect.error.value)
        assertTrue(GlobalNotchEffect.isActive)
        GlobalNotchEffect.release()
        assertFalse(GlobalNotchEffect.isActive)
    }

    @Test fun unsupportedBandReportsReasonAndNeverClaimsActive() {
        GlobalNotchEffect.start(12000, -24f, 3f, 48000)
        assertFalse(GlobalNotchEffect.isActive)
        assertTrue(GlobalNotchEffect.error.value.orEmpty().contains("supera el rango"))
    }

    @Test fun upperBandBeyond12000CanBeAppliedOnAndroid() {
        val plan=GlobalNotchDesign.create(8000,-24f,1.5f,48000)
        assertTrue(plan.upperHz>12000)
        withEffect(plan) {assertReadback(it,plan)}
    }

    @Test fun competingClientTakesControlAndProducesVisibleFailure() {
        // Native competition on the SAME engine, without playing any audio.
        // This is not a universal detector of equalizers using other engines.
        val plan=GlobalNotchDesign.create(4000,-24f,1f,48000)
        GlobalNotchEffect.start(4000,-24f,1f,48000)
        assertTrue(GlobalNotchEffect.isActive)
        val competitor=DynamicsProcessing(200,0,GlobalNotchEffect.configuration(plan))
        try {
            val until=android.os.SystemClock.elapsedRealtime()+5000
            while(GlobalNotchEffect.error.value==null && android.os.SystemClock.elapsedRealtime()<until) Thread.sleep(50)
            assertTrue(competitor.hasControl())
            assertFalse(GlobalNotchEffect.isActive)
            assertEquals(GlobalNotchEffect.FAILURE,GlobalNotchEffect.error.value)
        }finally{competitor.release()}
    }
}
