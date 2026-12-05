package com.swipewipe.data.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageAnalysisTest {
    @Test
    fun hammingDistanceUsesAll64Bits() {
        assertEquals(0, ImageAnalysis.hammingDistance(0, 0))
        assertEquals(64, ImageAnalysis.hammingDistance(0, -1))
        assertEquals(2, ImageAnalysis.hammingDistance(0b1010, 0b1001))
        assertEquals(1, ImageAnalysis.hammingDistance(Long.MIN_VALUE, 0))
    }
}
