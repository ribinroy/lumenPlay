package com.ribin.lumenplay.mobile

import com.ribin.lumenplay.mobile.signin.Addresses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressesTest {
    @Test fun barHostGetsDefaultPort() = assertEquals("http://192.168.0.20:8096", Addresses.normalize("192.168.0.20"))
    @Test fun explicitPortKept() = assertEquals("http://192.168.0.20:8920", Addresses.normalize(" 192.168.0.20:8920/ "))
    @Test fun schemeKept() = assertEquals("https://media.example.com", Addresses.normalize("https://media.example.com"))
    @Test fun junkRefused() {
        assertNull(Addresses.normalize(""))
        assertNull(Addresses.normalize("not an address"))
        assertNull(Addresses.normalize("ftp://host"))
    }
}
