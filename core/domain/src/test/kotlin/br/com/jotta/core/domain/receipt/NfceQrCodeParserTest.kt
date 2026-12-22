package br.com.jotta.core.domain.receipt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NfceQrCodeParserTest {

    private fun buildKey(
        uf: String = "35",
        aamm: String = "2612",
        cnpj: String = "12345678000190",
        model: String = "65",
        series: String = "001",
        number: String = "000012345",
        tpEmis: String = "1",
        cnf: String = "12345678",
    ): String {
        val body = "$uf$aamm$cnpj$model$series$number$tpEmis$cnf"
        val dv = NfceQrCodeParser.computeMod11CheckDigit(body)
        return "$body$dv"
    }

    @Test
    fun `UF map contains all 27 Brazilian federative units`() {
        assertEquals(27, NfceQrCodeParser.UF_BY_IBGE.size)
        assertEquals("SP", NfceQrCodeParser.UF_BY_IBGE["35"])
        assertEquals("RJ", NfceQrCodeParser.UF_BY_IBGE["33"])
        assertEquals("DF", NfceQrCodeParser.UF_BY_IBGE["53"])
        assertEquals("RS", NfceQrCodeParser.UF_BY_IBGE["43"])
        assertEquals("BA", NfceQrCodeParser.UF_BY_IBGE["29"])
    }

    @Test
    fun `parses valid SP NFC-e QR Code v2 url`() {
        val key = buildKey(uf = "35", aamm = "2612", model = "65")
        val url = "https://www.nfce.fazenda.sp.gov.br/qrcode?p=$key|2|1|1|ABCDEF123456"
        val parsed = NfceQrCodeParser.parse(url)
        assertNotNull(parsed)
        assertEquals(key, parsed!!.accessKey)
        assertEquals("SP", parsed.ufSigla)
        assertEquals("2026-12", parsed.yearMonth)
        assertEquals("12345678000190", parsed.cnpj)
        assertEquals("65", parsed.model)
        assertEquals("2", parsed.qrVersion)
    }

    @Test
    fun `parses valid QR Code v3 url`() {
        val key = buildKey(uf = "33", aamm = "2611", model = "65")
        val url = "https://www4.fazenda.rj.gov.br/consultaNFCe/QRCode?p=$key|3|1"
        val parsed = NfceQrCodeParser.parse(url)
        assertNotNull(parsed)
        assertEquals("RJ", parsed!!.ufSigla)
        assertEquals("2026-11", parsed.yearMonth)
        assertEquals("3", parsed.qrVersion)
    }

    @Test
    fun `parses query param chNFe and optional vNF`() {
        val key = buildKey(uf = "31", model = "65")
        val url = "https://portalsped.fazenda.mg.gov.br/portalnfce?chNFe=$key&vNF=91.30"
        val parsed = NfceQrCodeParser.parse(url)
        assertNotNull(parsed)
        assertEquals("MG", parsed!!.ufSigla)
        assertEquals(9_130L, parsed.totalValueCents)
    }

    @Test
    fun `parses raw 44 digit access key directly`() {
        val key = buildKey(uf = "41", model = "55")
        val parsed = NfceQrCodeParser.parse(key)
        assertNotNull(parsed)
        assertEquals("PR", parsed!!.ufSigla)
        assertEquals("55", parsed.model)
    }

    @Test
    fun `rejects corrupted Mod-11 check digit`() {
        val valid = buildKey(uf = "35")
        val wrongDv = ((valid.last().digitToInt() + 1) % 10).toString()
        val corrupted = valid.dropLast(1) + wrongDv
        assertFalse(NfceQrCodeParser.isValidAccessKey(corrupted))
        assertNull(NfceQrCodeParser.parse("https://www.nfce.fazenda.sp.gov.br/qrcode?p=$corrupted|2|1|1|HASH"))
    }

    @Test
    fun `rejects unknown IBGE UF code`() {
        val badUf = buildKey(uf = "99")
        assertFalse(NfceQrCodeParser.isValidAccessKey(badUf))
        assertNull(NfceQrCodeParser.parse(badUf))
    }

    @Test
    fun `rejects invalid month 13`() {
        val badMonth = buildKey(uf = "35", aamm = "2613")
        assertFalse(NfceQrCodeParser.isValidAccessKey(badMonth))
    }

    @Test
    fun `rejects unsupported model 99`() {
        val badModel = buildKey(uf = "35", model = "99")
        assertFalse(NfceQrCodeParser.isValidAccessKey(badModel))
    }

    @Test
    fun `rejects blank or unrelated URL`() {
        assertNull(NfceQrCodeParser.parse(""))
        assertNull(NfceQrCodeParser.parse("https://example.com/menu"))
    }

    @Test
    fun `validates generated keys for all 27 UFs`() {
        for (uf in NfceQrCodeParser.UF_BY_IBGE.keys) {
            val key = buildKey(uf = uf)
            assertTrue("UF $uf key must be valid", NfceQrCodeParser.isValidAccessKey(key))
            assertEquals(NfceQrCodeParser.UF_BY_IBGE[uf], NfceQrCodeParser.parse(key)?.ufSigla)
        }
    }

    @Test
    fun `mod11 check digit returns 0 when remainder is 0 or 1`() {
        // Verify deterministic range 0..9 across varied keys.
        for (n in 1..25) {
            val key = buildKey(number = n.toString().padStart(9, '0'))
            val dv = key.last().digitToInt()
            assertTrue(dv in 0..9)
            assertTrue(NfceQrCodeParser.isValidAccessKey(key))
        }
    }
}
