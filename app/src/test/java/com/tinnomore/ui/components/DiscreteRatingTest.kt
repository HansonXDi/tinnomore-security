package com.tinnomore.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscreteRatingTest {
    @Test fun allTicksRemainSelectableDespiteFloatingPointNoise() {
        for(value in 0..10) {
            assertEquals(value,ratingFromSlider(value.toFloat()))
            assertEquals(value,ratingFromSlider(value-0.00001f))
            assertEquals(value,ratingFromSlider(value+0.00001f))
        }
        assertEquals(9,ratingFromSlider(8.999999f))
        assertEquals(0,ratingFromSlider(-0.1f))
        assertEquals(10,ratingFromSlider(10.1f))
    }
}
