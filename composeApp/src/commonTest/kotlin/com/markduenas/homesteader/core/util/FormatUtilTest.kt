package com.markduenas.homesteader.core.util

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatUtilTest {

    @Test
    fun `whole number is padded to two decimals by default`() {
        assertEquals("1250.00", 1250.0.formatDecimal())
    }

    @Test
    fun `single decimal place is zero padded`() {
        assertEquals("4.50", 4.5.formatDecimal())
    }

    @Test
    fun `value is rounded to the nearest cent`() {
        // 2.678 * 100 = 267.8 -> 268 -> "2.68"
        assertEquals("2.68", 2.678.formatDecimal())
        // 2.674 * 100 = 267.4 -> 267 -> "2.67"
        assertEquals("2.67", 2.674.formatDecimal())
    }

    @Test
    fun `rounding carries into the integer part`() {
        // 9.996 * 100 = 999.6 -> 1000 -> "10.00"
        assertEquals("10.00", 9.996.formatDecimal())
    }

    @Test
    fun `small fractions keep leading zeros`() {
        assertEquals("0.05", 0.05.formatDecimal())
        assertEquals("0.007", 0.007.formatDecimal(3))
    }

    @Test
    fun `zero formats as zero with decimals`() {
        assertEquals("0.00", 0.0.formatDecimal())
    }

    @Test
    fun `negative values keep their sign`() {
        assertEquals("-3.46", (-3.456).formatDecimal())
        assertEquals("-120.00", (-120.0).formatDecimal())
    }

    @Test
    fun `one decimal place rounds to tenths`() {
        // 1.96 * 10 = 19.6 -> 20 -> "2.0"
        assertEquals("2.0", 1.96.formatDecimal(1))
        assertEquals("2.3", 2.34.formatDecimal(1))
    }

    @Test
    fun `NaN and infinity format as zero instead of crashing`() {
        assertEquals("0.00", Double.NaN.formatDecimal())
        assertEquals("0.00", Double.POSITIVE_INFINITY.formatDecimal())
        assertEquals("0.0", Double.NEGATIVE_INFINITY.formatDecimal(1))
    }
}
