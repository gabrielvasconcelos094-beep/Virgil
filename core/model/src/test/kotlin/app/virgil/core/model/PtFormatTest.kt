package app.virgil.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class PtFormatTest {
    @Test fun formataComoNoBrasilMesmoComOAparelhoEmIngles() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("0 B", PtFormat.bytes(0))
            assertEquals("512 KB", PtFormat.bytes(512_400))
            assertEquals("4,3 MB", PtFormat.bytes(4_300_000))
            assertEquals("1,13 GB", PtFormat.bytes(1_130_000_000))
            assertEquals("0,9", PtFormat.decimal(0.9, 2))
            assertEquals("1,25", PtFormat.decimal(1.25, 2))
            assertEquals("1", PtFormat.decimal(1.0, 2))
            assertEquals("92.233", PtFormat.thousands(92_233))
        } finally {
            Locale.setDefault(before)
        }
    }
}
