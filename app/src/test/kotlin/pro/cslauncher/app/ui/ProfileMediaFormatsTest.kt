package pro.cslauncher.app.ui

import org.junit.Assert.*
import org.junit.Test
import pro.cslauncher.app.ui.media.ProfileMedia

class ProfileMediaFormatsTest {
    private fun ftyp(brand: String): ByteArray = byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray() + brand.toByteArray() + ByteArray(12)

    @Test fun mp4IsNotMisclassifiedAsHeic() {
        for (brand in listOf("isom", "iso2", "mp41", "mp42", "avc1")) assertEquals("mp4", ProfileMedia.sniff(ftyp(brand)))
    }
    @Test fun stillFormatsRemainRecognized() {
        assertEquals("heic", ProfileMedia.sniff(ftyp("heic")))
        assertEquals("heic", ProfileMedia.sniff(ftyp("mif1")))
        assertEquals("avif", ProfileMedia.sniff(ftyp("avif")))
        assertEquals("gif", ProfileMedia.sniff("GIF89a".toByteArray()))
        assertEquals("png", ProfileMedia.sniff(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47)))
    }
    @Test fun unknownAndTruncatedHeadersAreRejected() {
        assertNull(ProfileMedia.sniff(ftyp("zzzz")))
        assertNull(ProfileMedia.sniff(ByteArray(0)))
        assertNull(ProfileMedia.sniff("ftyp".toByteArray()))
    }
}
