package com.fxstudio.app

import com.fxstudio.app.ui.INTENT_LIST
import com.fxstudio.app.ui.INTENT_SWIPE
import com.fxstudio.app.ui.INTENT_UNDECIDED
import com.fxstudio.app.ui.rowIntent
import org.junit.Assert.assertEquals
import org.junit.Test

/** The DJ library row: what a finger movement means (swipe to load vs. the list's own scroll). */
class LibraryGestureTests {
    private val slop = 24f

    @Test fun insideTheSlopNothingIsDecidedYet() {
        assertEquals(INTENT_UNDECIDED, rowIntent(10f, -12f, slop))
        assertEquals(INTENT_UNDECIDED, rowIntent(0f, 0f, slop))
    }

    @Test fun aClearlyHorizontalMoveToTheRightIsTheSwipe() {
        assertEquals(INTENT_SWIPE, rowIntent(40f, 3f, slop))
        assertEquals(INTENT_SWIPE, rowIntent(60f, -25f, slop))
    }

    @Test fun aThumbScrollThatDriftsRightStaysWithTheList() {
        // the case that used to freeze the list: x crosses the slop first, but the move is mostly vertical / diagonal
        assertEquals(INTENT_LIST, rowIntent(26f, -20f, slop))
        assertEquals(INTENT_LIST, rowIntent(30f, -30f, slop))
        assertEquals(INTENT_LIST, rowIntent(30f, -60f, slop))
        assertEquals(INTENT_LIST, rowIntent(10f, -30f, slop))
        assertEquals(INTENT_LIST, rowIntent(0f, 80f, slop))
    }

    @Test fun movesToTheLeftAreAlwaysTheLists() {
        assertEquals(INTENT_LIST, rowIntent(-40f, 2f, slop))
        assertEquals(INTENT_LIST, rowIntent(-30f, -30f, slop))
    }
}
