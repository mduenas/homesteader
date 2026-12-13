package com.markduenas.homesteader.core.util

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DateTimeUtilTest {

    @Test
    fun `parseIsoDate parses a valid ISO date`() {
        assertEquals(LocalDate(2024, 2, 29), DateTimeUtil.parseIsoDate("2024-02-29"))
    }

    @Test
    fun `parseIsoDate returns null for null or blank input`() {
        assertNull(DateTimeUtil.parseIsoDate(null))
        assertNull(DateTimeUtil.parseIsoDate(""))
        assertNull(DateTimeUtil.parseIsoDate("   "))
    }

    @Test
    fun `parseIsoDate returns null for malformed or impossible dates`() {
        assertNull(DateTimeUtil.parseIsoDate("03/15/2024"))
        assertNull(DateTimeUtil.parseIsoDate("2024-13-01"))
        assertNull(DateTimeUtil.parseIsoDate("2023-02-29"))
    }

    @Test
    fun `parseIsoInstant parses a valid ISO instant`() {
        val parsed = DateTimeUtil.parseIsoInstant("2024-06-01T12:30:00Z")
        assertEquals(Instant.parse("2024-06-01T12:30:00Z"), parsed)
    }

    @Test
    fun `parseIsoInstant returns null for null, blank or malformed input`() {
        assertNull(DateTimeUtil.parseIsoInstant(null))
        assertNull(DateTimeUtil.parseIsoInstant(""))
        assertNull(DateTimeUtil.parseIsoInstant("2024-06-01"))
    }

    @Test
    fun `formatDate uses abbreviated month day and year`() {
        assertEquals("Mar 5, 2024", DateTimeUtil.formatDate(LocalDate(2024, 3, 5)))
        assertEquals("Dec 31, 2023", DateTimeUtil.formatDate(LocalDate(2023, 12, 31)))
    }

    @Test
    fun `formatDate returns empty string for null`() {
        assertEquals("", DateTimeUtil.formatDate(null))
    }

    @Test
    fun `formatShortDate uses unpadded month and day`() {
        assertEquals("3/5/2024", DateTimeUtil.formatShortDate(LocalDate(2024, 3, 5)))
        assertEquals("11/22/2025", DateTimeUtil.formatShortDate(LocalDate(2025, 11, 22)))
    }

    @Test
    fun `formatShortDate returns empty string for null`() {
        assertEquals("", DateTimeUtil.formatShortDate(null))
    }
}
