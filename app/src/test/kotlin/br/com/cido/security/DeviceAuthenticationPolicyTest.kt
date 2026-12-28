package br.com.cido.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAuthenticationPolicyTest {
    @Test
    fun `legacy Android never uses the unsupported strong plus credential combination`() {
        for (sdk in 26..29) {
            assertEquals(AuthenticationRoute.BIOMETRIC, DeviceAuthenticationPolicy.route(sdk, true, true))
            assertEquals(AuthenticationRoute.CREDENTIAL, DeviceAuthenticationPolicy.route(sdk, false, true))
            assertEquals(AuthenticationRoute.UNAVAILABLE, DeviceAuthenticationPolicy.route(sdk, false, false))
        }
    }

    @Test
    fun `modern devices offer native device credential when biometrics are unavailable or removed`() {
        for (sdk in 30..36) {
            assertEquals(AuthenticationRoute.BIOMETRIC_OR_CREDENTIAL, DeviceAuthenticationPolicy.route(sdk, false, true))
            assertEquals(AuthenticationRoute.BIOMETRIC_OR_CREDENTIAL, DeviceAuthenticationPolicy.route(sdk, true, true))
            assertEquals(AuthenticationRoute.UNAVAILABLE, DeviceAuthenticationPolicy.route(sdk, false, false))
        }
    }

    @Test
    fun `unknown profile and cold process cannot inherit an access grant`() {
        val gate = SessionAccessGate()
        assertTrue(gate.isLocked)
        gate.foreground(0)
        gate.configure(true, 60)
        assertTrue(gate.isLocked)
        gate.authenticated()
        assertFalse(gate.isLocked)
        gate.configure(true, 60) // Rotation/profile recollection preserves this process's grant.
        gate.foreground(20)
        assertFalse(gate.isLocked)
        val newProcess = SessionAccessGate()
        newProcess.configure(true, 60)
        assertTrue(newProcess.isLocked)
    }

    @Test
    fun `return locks at grace boundary and cancellation cannot renew the grant`() {
        val gate = SessionAccessGate()
        gate.configure(true, 60)
        gate.authenticated()
        gate.background(1_000)
        gate.foreground(60_999)
        assertFalse(gate.isLocked)
        gate.background(100_000)
        gate.foreground(160_000)
        assertTrue(gate.isLocked)
        gate.foreground(160_001) // No native success, including after cancel/error.
        assertTrue(gate.isLocked)
        gate.authenticated()
        assertFalse(gate.isLocked)
    }

    @Test
    fun `enabling protection without authentication and zero grace both lock`() {
        val gate = SessionAccessGate()
        gate.configure(false, 0)
        assertFalse(gate.isLocked)
        gate.configure(true, 0)
        assertTrue(gate.isLocked)
        gate.authenticated()
        gate.background(100)
        gate.foreground(100)
        assertTrue(gate.isLocked)
    }
}
