package com.markduenas.homesteader.core.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class VCardParserTest {

    @Test
    fun `parses name phone email and address from a basic card`() {
        val vcard = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Jane Rancher
            TEL;TYPE=CELL:+1 555 0100
            EMAIL;TYPE=INTERNET:jane@example.com
            ADR;TYPE=HOME:;;100 Ranch Rd;Springfield;ID;83600;USA
            END:VCARD
        """.trimIndent()

        val result = VCardParser.parse(vcard)

        assertNotNull(result)
        assertEquals("Jane Rancher", result.name)
        assertEquals("+1 555 0100", result.phone)
        assertEquals("jane@example.com", result.email)
        assertEquals("100 Ranch Rd, Springfield, ID, 83600, USA", result.address)
    }

    @Test
    fun `only the first phone and email are kept`() {
        val vcard = """
            BEGIN:VCARD
            FN:Sam Farmer
            TEL;TYPE=CELL:111
            TEL;TYPE=WORK:222
            EMAIL:first@example.com
            EMAIL:second@example.com
            END:VCARD
        """.trimIndent()

        val result = VCardParser.parse(vcard)

        assertNotNull(result)
        assertEquals("111", result.phone)
        assertEquals("first@example.com", result.email)
    }

    @Test
    fun `optional fields are null when missing`() {
        val result = VCardParser.parse("BEGIN:VCARD\nFN:Only Name\nEND:VCARD")

        assertNotNull(result)
        assertNull(result.phone)
        assertNull(result.email)
        assertNull(result.address)
    }

    @Test
    fun `handles CRLF line endings and folded lines`() {
        val vcard = "BEGIN:VCARD\r\nFN:Long\r\n  Name\r\nTEL:555\r\nEND:VCARD\r\n"

        val result = VCardParser.parse(vcard)

        assertNotNull(result)
        assertEquals("Long Name", result.name)
        assertEquals("555", result.phone)
    }

    @Test
    fun `name with parameters is read`() {
        val result = VCardParser.parse("BEGIN:VCARD\nFN;CHARSET=UTF-8:José Pérez\nEND:VCARD")

        assertNotNull(result)
        assertEquals("José Pérez", result.name)
    }

    @Test
    fun `begin marker is case insensitive`() {
        val result = VCardParser.parse("begin:vcard\nfn:Lower Case\nend:vcard")

        assertNotNull(result)
        assertEquals("Lower Case", result.name)
    }

    @Test
    fun `address with only blank components is treated as missing`() {
        val result = VCardParser.parse("BEGIN:VCARD\nFN:No Address\nADR:;;;;;;\nEND:VCARD")

        assertNotNull(result)
        assertNull(result.address)
    }

    @Test
    fun `returns null when the text is not a vCard`() {
        assertNull(VCardParser.parse("FN:Not a card"))
        assertNull(VCardParser.parse(""))
    }

    @Test
    fun `returns null when the card has no usable name`() {
        assertNull(VCardParser.parse("BEGIN:VCARD\nTEL:555\nEND:VCARD"))
        assertNull(VCardParser.parse("BEGIN:VCARD\nFN:   \nEND:VCARD"))
    }
}
