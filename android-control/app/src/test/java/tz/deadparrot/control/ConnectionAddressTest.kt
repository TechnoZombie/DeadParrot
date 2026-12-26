package tz.deadparrot.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionAddressTest {
    @Test
    fun savedAddressesAreSplitAndRecombined() {
        listOf(
            "192.168.1.88:8765" to ConnectionAddress("192.168.1.88", "8765"),
            "https://example.com:8443/path" to ConnectionAddress("https://example.com/path", "8443"),
            "http://[::1]:8765" to ConnectionAddress("http://[::1]", "8765"),
        ).forEach { (stored, fields) ->
            assertEquals(fields, ConnectionAddress.fromStored(stored))
            assertEquals(stored, fields.combined())
        }
    }

    @Test
    fun savedAddressesWithoutPortsUseSchemeDefaults() {
        assertEquals(ConnectionAddress("example.com", "80"), ConnectionAddress.fromStored("example.com"))
        assertEquals(ConnectionAddress("https://example.com", "443"), ConnectionAddress.fromStored("https://example.com"))
        assertEquals(ConnectionAddress("", ""), ConnectionAddress.fromStored(""))
    }

    @Test
    fun invalidFieldsCannotBeCombined() {
        listOf(
            ConnectionAddress("", "8765"),
            ConnectionAddress("host", ""),
            ConnectionAddress("host", "0"),
            ConnectionAddress("host", "65536"),
            ConnectionAddress("host", "12a"),
            ConnectionAddress("host:8765", "8765"),
            ConnectionAddress("http://", "8765"),
        ).forEach { assertNull(it.combined()) }
        assertEquals("192.168.1.88:8765", ConnectionAddress(" 192.168.1.88 ", " 8765 ").combined())
    }
}
