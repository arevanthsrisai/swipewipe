package com.swipewipe.feature.clean

import androidx.compose.ui.geometry.Offset
import com.swipewipe.core.model.ReviewDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwipeCardTest {
    @Test
    fun leftDistanceMeansDelete() {
        assertEquals(
            ReviewDecision.DELETE,
            reviewDecisionForRelease(Offset(-330f, 0f), 0f, 0f, 320f, 240f, 950f),
        )
    }

    @Test
    fun rightDistanceMeansKeep() {
        assertEquals(
            ReviewDecision.KEEP,
            reviewDecisionForRelease(Offset(330f, 0f), 0f, 0f, 320f, 240f, 950f),
        )
    }

    @Test
    fun upDistanceMeansFavoriteAndKeep() {
        assertEquals(
            ReviewDecision.FAVORITE,
            reviewDecisionForRelease(Offset(20f, -250f), 0f, 0f, 320f, 240f, 950f),
        )
    }

    @Test
    fun fastLeftFlingCanDeleteBelowDistanceThreshold() {
        assertEquals(
            ReviewDecision.DELETE,
            reviewDecisionForRelease(Offset(-90f, 10f), -1_200f, 0f, 320f, 240f, 950f),
        )
    }

    @Test
    fun slowShortDragSpringsBack() {
        assertNull(reviewDecisionForRelease(Offset(-80f, 10f), -100f, 0f, 320f, 240f, 950f))
    }

    @Test
    fun downwardDragNeverDeletes() {
        assertNull(reviewDecisionForRelease(Offset(0f, 500f), 0f, 1_500f, 320f, 240f, 950f))
    }

    @Test
    fun mostlyVerticalMotionDoesNotTurnIntoHorizontalDeletion() {
        assertNull(reviewDecisionForRelease(Offset(-340f, 1_000f), 0f, 0f, 320f, 240f, 950f))
    }
}
