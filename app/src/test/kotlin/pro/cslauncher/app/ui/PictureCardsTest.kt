package pro.cslauncher.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The picture cards (Saved Worlds, Mods & Packs, Play with friends, My skin, Shop) are WebP art that must carry
 * transparency: the flat dark field around each banner is keyed out and trimmed away, so the card is exactly the
 * picture and the launcher never paints a box behind it. A lossless WebP keeps its size and alpha bit in the VP8L
 * stream header, which is what this reads.
 */
class PictureCardsTest {
    private val res = listOf(File("src/main/res/drawable-nodpi"), File("app/src/main/res/drawable-nodpi")).first { it.exists() }
    private val src = listOf(File("src/main/kotlin"), File("app/src/main/kotlin")).first { it.exists() }
    private val names = listOf("card_worlds", "card_mods", "card_friends", "card_skin", "card_shop")

    /** Size and alpha flag of a simple-lossless (VP8L) WebP, read straight from its stream header. */
    private fun webpLosslessHeader(f: File): Triple<Int, Int, Boolean> {
        val b = f.readBytes()
        assertEquals("${f.name}: not RIFF/WEBP", "RIFFWEBP", String(b, 0, 4) + String(b, 8, 4))
        val off = 12
        assertEquals("${f.name}: expected lossless VP8L first", "VP8L", String(b, off, 4))
        val size = (b[off + 4].toInt() and 0xFF) or ((b[off + 5].toInt() and 0xFF) shl 8) or
            ((b[off + 6].toInt() and 0xFF) shl 16) or ((b[off + 7].toInt() and 0xFF) shl 24)
        assertTrue("${f.name}: VP8L chunk too short", size >= 5)
        val p = off + 9 // after the fourcc and the 32-bit size, the one-byte 0x2f signature comes first
        assertEquals("${f.name}: not a VP8L signature byte", 0x2f, b[p - 1].toInt() and 0xFF)
        val h = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or ((b[p + 3].toInt() and 0xFF) shl 24)
        val w = (h and 0x3FFF) + 1
        val hh = ((h ushr 14) and 0x3FFF) + 1
        return Triple(w, hh, ((h ushr 28) and 1) == 1)
    }

    @Test fun everyPictureIsATransparentCard() {
        for (n in names) {
            val f = File(res, "$n.webp")
            assertTrue("$n.webp is missing", f.isFile)
            assertTrue("$n.webp is too large for a card (${f.length()} B)", f.length() < 250_000)
            val (w, h, alpha) = webpLosslessHeader(f)
            assertTrue("$n.webp has no alpha: the dark field must be keyed out, not painted over", alpha)
            // the art is trimmed to itself, so its own shape is close to the slot the carousel gives it
            val ratio = w.toDouble() / h
            assertTrue("$n aspect ratio $ratio does not fit the card slot", ratio in 1.30..1.46)
        }
    }

    @Test fun noPictureGetsABoxBehindIt() {
        val card = File(src, "pro/cslauncher/app/ui/screens/PictureCards.kt").readText()
        assertTrue("the cards must not paint a dark panel", "background(Color(" !in card)
        assertTrue("the cards must not be rimmed", "androidx.compose.foundation.border" !in card)
        assertTrue("the artwork must be fitted, never cropped", "ContentScale.Fit" in card && "ContentScale.Crop" !in card)
        assertTrue("the artwork must not be clipped to a box", "androidx.compose.ui.draw.clip" !in card)
    }

    @Test fun everyPictureIsDeclared() {
        val all = src.walkTopDown().filter { it.extension == "kt" }.map { it.readText() }.toList()
        val enumSrc = all.first { "enum class Picture(" in it }
        for (n in names) assertTrue("R.drawable.$n not declared", "R.drawable.$n" in enumSrc)
        // The Free redesign replaced the legacy carousel with destination panels. The art remains
        // available to inherited screens, but does not have to appear on the redesigned Home.

    }
}
