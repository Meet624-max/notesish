package dev.notes.core

import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.BrushSpec
import dev.notes.core.ink.BrushSpecCodec
import dev.notes.core.ink.BrushCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrushSpecCodecTest {
    @Test fun roundTripsEveryBrush() {
        for (p in BrushCatalog.all) {
            val s = BrushSpec.default(p.kind, 0xFF83AFC8.toInt())
            assertEquals(s, BrushSpecCodec.decode(BrushSpecCodec.encode(s)))
        }
    }

    @Test fun rejectsGarbageAndOutOfRange() {
        assertNull(BrushSpecCodec.decode(""))
        assertNull(BrushSpecCodec.decode("1|2|3"))
        assertNull(BrushSpecCodec.decode("0|-1|abc|1|1|1|1|1"))
        assertNull(BrushSpecCodec.decode("0|-1|4|2|1|1|1|1"))
        assertNull(BrushSpecCodec.decode("0|-1|NaN|1|1|1|1|1"))
        assertNull(BrushSpecCodec.decode("0|-1|9999|1|1|1|1|1"))
    }

    @Test fun everyRequiredBrushExists() {
        assertEquals(15, BrushCatalog.all.size)
        assertEquals(BrushKind.entries.toSet(), BrushCatalog.all.map { it.kind }.toSet())
        assertTrue(BrushCatalog.profile(BrushKind.HIGHLIGHTER).multiplyBlend)
    }
}
