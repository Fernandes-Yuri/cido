package br.com.jotta.core.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ExactMoneyMathTest {
    @Test
    fun `lineTotalCents computes exact integer rounding for weight-based items`() {
        // R$ 12,99 * 0.450 kg = 584.55 cents -> HALF_UP = 585 cents (R$ 5,85)
        assertEquals(585L, ExactMoneyMath.lineTotalCents(unitPriceCents = 1_299L, quantityMilli = 450L))
    }

    @Test
    fun `lineTotalCents preserves exact value for unit items`() {
        // R$ 9,99 * 3 units = R$ 29,97
        assertEquals(2_997L, ExactMoneyMath.lineTotalCents(unitPriceCents = 999L, quantityMilli = 3_000L))
    }

    @Test
    fun `lineTotalCents handles half-cent boundary with half up`() {
        // R$ 0,01 * 0.500 = 0.5 cents -> 1 cent
        assertEquals(1L, ExactMoneyMath.lineTotalCents(unitPriceCents = 1L, quantityMilli = 500L))
    }

    @Test
    fun `default biometric grace period matches OPEN-06`() {
        assertEquals(60, SecurityDefaults.DEFAULT_BIOMETRIC_GRACE_SECONDS)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `lineTotalCents rejects negative unit price`() {
        ExactMoneyMath.lineTotalCents(unitPriceCents = -1L, quantityMilli = 1_000L)
    }
}
