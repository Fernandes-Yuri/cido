package br.com.cido.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStateFormatterTest {
    @Test
    fun `biometric lock always masks balance and routes toggle to app auth`() {
        val state = WidgetStateFormatter.format(
            WidgetSnapshot(
                monthLabelPtBr = "Dez 2026",
                netBalanceCents = 250_000L,
                hideBalancesDefault = false,
                biometricLockEnabled = true,
                userRevealedOnWidget = true,
            ),
        )
        assertTrue(state.isMasked)
        assertTrue(state.toggleOpensAppForAuth)
        assertEquals("R$ •••,••", state.balanceText)
        assertEquals("Abrir app", state.toggleLabel)
    }

    @Test
    fun `default state masks balance until user explicitly reveals when unlocked`() {
        val hidden = WidgetStateFormatter.format(
            WidgetSnapshot("Dez 2026", 250_000L, hideBalancesDefault = false, biometricLockEnabled = false, userRevealedOnWidget = false),
        )
        assertTrue(hidden.isMasked)
        assertFalse(hidden.toggleOpensAppForAuth)
        assertEquals("Mostrar", hidden.toggleLabel)

        val revealed = WidgetStateFormatter.format(
            WidgetSnapshot("Dez 2026", 250_000L, hideBalancesDefault = false, biometricLockEnabled = false, userRevealedOnWidget = true),
        )
        assertFalse(revealed.isMasked)
        assertEquals("R$ 2.500,00", revealed.balanceText)
        assertEquals("Ocultar", revealed.toggleLabel)
    }

    @Test
    fun `app hideBalancesDefault keeps widget masked even if local flag was revealed`() {
        val state = WidgetStateFormatter.format(
            WidgetSnapshot("Dez 2026", 99_900L, hideBalancesDefault = true, biometricLockEnabled = false, userRevealedOnWidget = true),
        )
        assertTrue(state.isMasked)
        assertEquals("R$ •••,••", state.balanceText)
    }
}
