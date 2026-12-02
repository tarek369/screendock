package com.cressu.screendock.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DacpIdsTest {
    @Test fun `valid ids are hex up to 16 digits`() {
        assertTrue(DacpIds.isValid("63A9D0BA68F71333"))
        assertTrue(DacpIds.isValid("a92ccdc2f8e6f051"))
        assertTrue(DacpIds.isValid("1"))
        assertFalse(DacpIds.isValid(""))
        assertFalse(DacpIds.isValid("63A9D0BA68F713331"))
        assertFalse(DacpIds.isValid("63A9-0BA"))
        assertFalse(DacpIds.isValid("../../x"))
    }

    @Test fun `service name is upper-case iTunes_Ctrl`() {
        assertEquals("iTunes_Ctrl_A92CCDC2F8E6F051", DacpIds.serviceName("a92ccdc2f8e6f051"))
    }

    @Test fun `request carries Active-Remote and Host`() {
        val r = DacpHttp.request("192.168.1.5", 3689, "/ctrl-int/1/playpause", "1986535575")
        assertTrue(r.startsWith("GET /ctrl-int/1/playpause HTTP/1.1\r\n"))
        assertTrue(r.contains("Host: 192.168.1.5:3689\r\n"))
        assertTrue(r.contains("Active-Remote: 1986535575\r\n"))
        assertTrue(r.endsWith("\r\n\r\n"))
        assertTrue(DacpHttp.request("fe80::1", 80, "/x", "1").contains("Host: [fe80::1]:80"))
    }

    @Test fun `status line parsing`() {
        assertEquals(204, DacpHttp.parseStatus("HTTP/1.1 204 No Content"))
        assertEquals(200, DacpHttp.parseStatus("HTTP/1.0 200 OK\r"))
        assertEquals(null, DacpHttp.parseStatus("garbage"))
        assertEquals(null, DacpHttp.parseStatus("HTTP/1.1 abc"))
    }
}
