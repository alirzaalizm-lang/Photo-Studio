package com.graphix.studio

import com.graphix.studio.ui.editor.hex
import com.graphix.studio.ui.editor.parseHex
import com.graphix.studio.util.Fmt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test
    fun persianDigitsRoundTrip() {
        assertEquals("۱۲۳٬۴۵۶٫۷", Fmt.toPersianDigits("123,456.7"))
        assertEquals("123,456.7", Fmt.toLatinDigits("۱۲۳٬۴۵۶٫۷"))
        assertEquals("0123", Fmt.toLatinDigits("٠۱٢۳"))
    }

    @Test
    fun parsesNumbersTypedInEitherDigitSet() {
        assertEquals(1080, Fmt.parseInt("۱۰۸۰"))
        assertEquals(1920, Fmt.parseInt("1920"))
        assertEquals(12.5, Fmt.parseDouble("۱۲٫۵")!!, 1e-9)
        assertNull(Fmt.parseInt("abc"))
    }

    @Test
    fun hexColours() {
        assertEquals("#ff8000", hex(0xFFFF8000.toInt()))
        assertEquals(0xFF00FF00.toInt(), parseHex("#00ff00"))
        assertEquals(0x8000FF00.toInt(), parseHex("8000ff00"))
        assertNull(parseHex("#12"))
    }

    @Test
    fun ltrIsolatesMixedText() {
        assertEquals("\u2066file.psd\u2069", Fmt.ltr("file.psd"))
    }
}
