package br.com.cido.core.domain.tax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrazilianTaxIdValidatorTest {
    @Test
    fun `validates and formats valid CPF and rejects repeated or bad check digits`() {
        assertTrue(BrazilianTaxIdValidator.isValidCpf("52998224725"))
        assertTrue(BrazilianTaxIdValidator.isValidCpf("529.982.247-25"))
        assertEquals("529.982.247-25", BrazilianTaxIdValidator.format("52998224725"))
        assertFalse(BrazilianTaxIdValidator.isValidCpf("11111111111"))
        assertFalse(BrazilianTaxIdValidator.isValidCpf("52998224724"))
    }

    @Test
    fun `validates and formats valid CNPJ and rejects bad check digits`() {
        assertTrue(BrazilianTaxIdValidator.isValidCnpj("11222333000181"))
        assertTrue(BrazilianTaxIdValidator.isValidCnpj("11.222.333/0001-81"))
        assertEquals("11.222.333/0001-81", BrazilianTaxIdValidator.format("11222333000181"))
        assertFalse(BrazilianTaxIdValidator.isValidCnpj("00000000000000"))
        assertFalse(BrazilianTaxIdValidator.isValidCnpj("11222333000180"))
    }

    @Test
    fun `extracts CNPJ before CPF from receipt OCR text`() {
        val text = "CLINICA EXEMPLO LTDA\nCNPJ: 11.222.333/0001-81\nPaciente CPF 529.982.247-25"
        assertEquals("11222333000181", BrazilianTaxIdValidator.extractFirstValidCnpjOrCpf(text))
        assertEquals("52998224725", BrazilianTaxIdValidator.extractFirstValidCnpjOrCpf("Recibo CPF 529.982.247-25"))
        assertNull(BrazilianTaxIdValidator.extractFirstValidCnpjOrCpf("Sem documento valido 123.456.789-00"))
    }
}
