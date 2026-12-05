package com.fxstudio.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * Computer keyboard for the pads of the DJ Mode (desktop). Starts with the MEUS bank:
 *  - deck A: A S D F (top row) / Z X C V (bottom row); deck B: U I O P / H J K L, left to right, top to bottom;
 *  - the SHIFT key is the controller's SHIFT (second page of 8) but only on the deck that was CLICKED last with the mouse;
 *  - a key does what a click on that pad does (it is the same press/release code), and only while the deck is on the MEUS bank.
 * The window forwards its key events to [onKey]; the pads of the visible bank register themselves here. A phone has no registry.
 */
class PadKeyRegistry {
    class Pad(val deck: Int, val index: Int, val down: () -> Unit, val up: () -> Unit)

    private val pads = HashMap<Int, Pad>()           // deck * 8 + index -> the pad on screen
    private val held = HashMap<Key, Pad>()           // keys that are down -> the pad they pressed (released on key up / pad removal)
    /** Pads currently held by a key (drawn pressed). */
    val keyDown = mutableStateListOf<Int>()
    /** Deck that was clicked last with the mouse: the one the SHIFT key acts on. */
    var activeDeck by mutableIntStateOf(0)
        private set
    /** The SHIFT key is held. */
    var shiftHeld by mutableStateOf(false)
        private set
    /** A panel / dialog with text fields is open: letters must reach it, not the pads. */
    @Volatile var blocked = false

    fun markActiveDeck(d: Int) { if (d in 0..1) activeDeck = d }
    fun isDown(deck: Int, index: Int) = (deck * 8 + index) in keyDown

    fun register(deck: Int, index: Int, down: () -> Unit, up: () -> Unit): () -> Unit {
        val pad = Pad(deck, index, down, up)
        pads[deck * 8 + index] = pad
        return {
            if (pads[deck * 8 + index] === pad) pads.remove(deck * 8 + index)
            // a key still holding this pad when it leaves the screen (bank changed): release it, so nothing stays on (REV, a hold effect)
            held.entries.filter { it.value === pad }.forEach { held.remove(it.key); keyDown.remove(deck * 8 + index); pad.up() }
        }
    }

    /** Core (testable without a window): returns true when the key was consumed. */
    fun onKey(key: Key, isDown: Boolean, shift: Boolean, otherModifiers: Boolean): Boolean {
        if (key == Key.ShiftLeft || key == Key.ShiftRight) { shiftHeld = isDown; return false }
        shiftHeld = shift
        val target = KEYS[key] ?: return false
        if (!isDown) {
            val pad = held.remove(key) ?: return false  // always release what this key pressed, even if blocked meanwhile
            keyDown.remove(pad.deck * 8 + pad.index)
            pad.up()
            return true
        }
        if (blocked || otherModifiers) return false
        if (key in held) return true                     // OS auto-repeat of a held key
        val pad = pads[target.first * 8 + target.second] ?: return false
        held[key] = pad
        keyDown.add(pad.deck * 8 + pad.index)
        pad.down()
        return true
    }

    fun onKey(e: KeyEvent): Boolean {
        val down = e.type == KeyEventType.KeyDown
        if (!down && e.type != KeyEventType.KeyUp) return false
        return onKey(e.key, down, e.isShiftPressed, e.isCtrlPressed || e.isAltPressed || e.isMetaPressed)
    }

    companion object {
        /** key -> (deck, pad index 0..7: left to right, top to bottom). */
        val KEYS: Map<Key, Pair<Int, Int>> = mapOf(
            Key.A to (0 to 0), Key.S to (0 to 1), Key.D to (0 to 2), Key.F to (0 to 3),
            Key.Z to (0 to 4), Key.X to (0 to 5), Key.C to (0 to 6), Key.V to (0 to 7),
            Key.U to (1 to 0), Key.I to (1 to 1), Key.O to (1 to 2), Key.P to (1 to 3),
            Key.H to (1 to 4), Key.J to (1 to 5), Key.K to (1 to 6), Key.L to (1 to 7),
        )
        val HINT = listOf("A S D F · Z X C V", "U I O P · H J K L")
    }
}

/** Null on a phone (no keyboard shortcuts). */
val LocalPadKeys = staticCompositionLocalOf<PadKeyRegistry?> { null }

/** Registers a pad of the visible bank with the keyboard for as long as it is composed. */
@Composable
fun PadKeyBinding(keys: PadKeyRegistry?, deck: Int, index: Int, enabled: Boolean, down: () -> Unit, up: () -> Unit) {
    val downNow by rememberUpdatedState(down)
    val upNow by rememberUpdatedState(up)
    if (keys == null || !enabled) return
    DisposableEffect(keys, deck, index) {
        val remove = keys.register(deck, index, { downNow() }, { upNow() })
        onDispose { remove() }
    }
}
