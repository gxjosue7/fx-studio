package com.fxstudio.app

import androidx.compose.ui.input.key.Key
import com.fxstudio.app.ui.components.PadKeyRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Computer keyboard on the MEUS pads (desktop): A S D F / Z X C V on deck A, U I O P / H J K L on deck B. */
class PadKeysTests {
    private class Rec { val log = mutableListOf<String>() }

    private fun PadKeyRegistry.pad(r: Rec, deck: Int, i: Int) = register(deck, i, { r.log += "down$deck$i" }, { r.log += "up$deck$i" })
    private fun PadKeyRegistry.press(k: Key, shift: Boolean = false, other: Boolean = false) = onKey(k, true, shift, other)
    private fun PadKeyRegistry.release(k: Key) = onKey(k, false, false, false)

    @Test fun lettersMapLeftToRightTopToBottomOnEachDeck() {
        val a = listOf(Key.A, Key.S, Key.D, Key.F, Key.Z, Key.X, Key.C, Key.V).map { PadKeyRegistry.KEYS[it] }
        val b = listOf(Key.U, Key.I, Key.O, Key.P, Key.H, Key.J, Key.K, Key.L).map { PadKeyRegistry.KEYS[it] }
        assertEquals((0..7).map { 0 to it }, a)
        assertEquals((0..7).map { 1 to it }, b)
        assertEquals(16, PadKeyRegistry.KEYS.size)
    }

    @Test fun aKeyPressesAndReleasesItsPadWithTheSameCodeAsAClick() {
        val keys = PadKeyRegistry(); val r = Rec()
        keys.pad(r, 0, 0); keys.pad(r, 1, 7)
        assertTrue(keys.press(Key.A)); assertTrue(keys.isDown(0, 0))
        assertTrue(keys.release(Key.A)); assertFalse(keys.isDown(0, 0))
        assertTrue(keys.press(Key.L)); assertTrue(keys.release(Key.L))
        assertEquals(listOf("down00", "up00", "down17", "up17"), r.log)
    }

    @Test fun autoRepeatOfAHeldKeyDoesNotFireAgain() {
        val keys = PadKeyRegistry(); val r = Rec(); keys.pad(r, 0, 1)
        keys.press(Key.S); keys.press(Key.S); keys.press(Key.S); keys.release(Key.S)
        assertEquals(listOf("down01", "up01"), r.log)
    }

    @Test fun keysOfAPadThatIsNotOnScreenAreLeftAlone() {
        val keys = PadKeyRegistry(); val r = Rec(); keys.pad(r, 0, 0)
        assertFalse("deck B is not on the MEUS bank: the key is not consumed", keys.press(Key.U))
        assertFalse(keys.press(Key.Q))  // not a pad key at all
        assertTrue(r.log.isEmpty())
    }

    @Test fun shortcutsWithCtrlAltMetaAndTypingInPanelsAreNotPads() {
        val keys = PadKeyRegistry(); val r = Rec(); keys.pad(r, 0, 0)
        assertFalse("Ctrl+A is select-all, not a pad", keys.press(Key.A, other = true))
        keys.blocked = true
        assertFalse("a panel with a text field is open", keys.press(Key.A))
        keys.blocked = false
        assertTrue(r.log.isEmpty())
        assertTrue(keys.press(Key.A))
    }

    @Test fun releaseAlwaysReachesThePadEvenIfAPanelOpenedMeanwhile() {
        val keys = PadKeyRegistry(); val r = Rec(); keys.pad(r, 0, 0)
        keys.press(Key.A); keys.blocked = true
        assertTrue(keys.release(Key.A))
        assertEquals(listOf("down00", "up00"), r.log)
    }

    @Test fun aPadLeavingTheScreenWhileHeldIsReleased() {
        val keys = PadKeyRegistry(); val r = Rec(); val remove = keys.pad(r, 0, 0)
        keys.press(Key.A)
        remove()  // the bank changed under the finger: REV / a hold effect must not stay on
        assertEquals(listOf("down00", "up00"), r.log)
        assertFalse(keys.isDown(0, 0))
        assertFalse(keys.release(Key.A))
    }

    @Test fun shiftIsTrackedAndTheLastClickedDeckIsTheActiveOne() {
        val keys = PadKeyRegistry()
        assertEquals(0, keys.activeDeck); assertFalse(keys.shiftHeld)
        keys.onKey(Key.ShiftLeft, true, true, false); assertTrue(keys.shiftHeld)
        keys.markActiveDeck(1); assertEquals(1, keys.activeDeck)
        keys.onKey(Key.ShiftLeft, false, false, false); assertFalse(keys.shiftHeld)
        keys.markActiveDeck(7); assertEquals("only decks 0 and 1 exist", 1, keys.activeDeck)
    }
}
