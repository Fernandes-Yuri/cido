package br.com.cido.core.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarcodeClassifierTest {

    private fun withGs1CheckDigit(body: String): String {
        var sum = 0
        for (i in body.indices) {
            val digit = body[i] - '0'
            val posFromRight = body.length - i
            val weight = if (posFromRight % 2 == 1) 3 else 1
            sum += digit * weight
        }
        val check = (10 - (sum % 10)) % 10
        return "$body$check"
    }

    @Test
    fun `valid Brazilian EAN-13 789 and 790 classify as GlobalGtin`() {
        val ean789 = "7891000100103"
        val res789 = BarcodeClassifier.classify(ean789)
        assertTrue(res789 is BarcodeClassification.GlobalGtin)
        res789 as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.EAN_13, res789.format)
        assertEquals(ean789, res789.storageCode)
        assertEquals("0$ean789", res789.canonicalGtin14)
        assertEquals(7891000100103L, res789.gtinLong)

        val ean790 = withGs1CheckDigit("790801234567")
        val res790 = BarcodeClassifier.classify(ean790)
        assertTrue(res790 is BarcodeClassification.GlobalGtin)
        assertEquals(GtinFormat.EAN_13, (res790 as BarcodeClassification.GlobalGtin).format)
        assertEquals(ean790, res790.storageCode)
    }

    @Test
    fun `valid EAN-8 UPC-A and GTIN-14 normalize consistently`() {
        val ean8 = "78912343"
        val res8 = BarcodeClassifier.classify(ean8) as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.EAN_8, res8.format)
        assertEquals("78912343", res8.storageCode)
        assertEquals("00000078912343", res8.canonicalGtin14)
        assertEquals(78912343L, res8.gtinLong)

        val upcA = "036000291452"
        val resUpc = BarcodeClassifier.classify(upcA) as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.UPC_A, resUpc.format)
        assertEquals("0036000291452", resUpc.storageCode)
        assertEquals("00036000291452", resUpc.canonicalGtin14)
        assertEquals(36000291452L, resUpc.gtinLong)

        // SEFAZ 0-prefixed GTIN-14 collapses to its 13-digit EAN-13 storage code.
        val sefazGtin14 = "07891000100103"
        val res14Zero = BarcodeClassifier.classify(sefazGtin14) as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.GTIN_14, res14Zero.format)
        assertEquals("7891000100103", res14Zero.storageCode)
        assertEquals("07891000100103", res14Zero.canonicalGtin14)
        assertEquals(7891000100103L, res14Zero.gtinLong)

        // Outer-box GTIN-14 with packaging indicator 1..9 retains 14 digits.
        val boxGtin14 = withGs1CheckDigit("1789100010010")
        val res14Box = BarcodeClassifier.classify(boxGtin14) as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.GTIN_14, res14Box.format)
        assertEquals(boxGtin14, res14Box.storageCode)
        assertEquals(boxGtin14.toLong(), res14Box.gtinLong)
    }

    @Test
    fun `corrupting any single digit fails GS1 Mod-10 check`() {
        val valid = "7891000100103"
        assertTrue(BarcodeClassifier.validateGs1Mod10(valid))
        for (i in valid.indices) {
            val replacement = if (valid[i] == '9') '0' else (valid[i] + 1)
            val mutated = valid.substring(0, i) + replacement + valid.substring(i + 1)
            assertFalse("Expected Mod-10 failure at index $i for $mutated", BarcodeClassifier.validateGs1Mod10(mutated))
            val res = BarcodeClassifier.classify(mutated)
            assertEquals(
                BarcodeClassification.Invalid(mutated, InvalidBarcodeReason.CHECK_DIGIT_MISMATCH),
                res,
            )
        }
    }

    @Test
    fun `scale variable-measure prefixes 20 to 29 and 02 never become GlobalGtin`() {
        for (prefix in listOf("02", "20", "21", "22", "25", "28", "29")) {
            val code = withGs1CheckDigit("${prefix}1234001490")
            val res = BarcodeClassifier.classify(code)
            assertTrue("Expected ScaleVariableBarcode for $code, got $res", res is BarcodeClassification.ScaleVariableBarcode)
            res as BarcodeClassification.ScaleVariableBarcode
            assertEquals(prefix, res.prefix2)
            assertEquals("1234", res.itemCode4)
            assertEquals(1490L, res.rawPayload6)
            assertEquals("12340", res.itemCode5)
            assertEquals(1490L, res.rawPayload5)
        }

        // UPC-A starting with 2 also maps to ScaleVariableBarcode (02...).
        val upcScale = withGs1CheckDigit("20123400599")
        val resUpcScale = BarcodeClassifier.classify(upcScale)
        assertTrue(resUpcScale is BarcodeClassification.ScaleVariableBarcode)
        assertEquals("02", (resUpcScale as BarcodeClassification.ScaleVariableBarcode).prefix2)

        // Zero-padded GTIN-14 wrapping 20..29 stays ScaleVariableBarcode.
        val gtin14Scale = withGs1CheckDigit("0201234001490")
        assertTrue(BarcodeClassifier.classify(gtin14Scale) is BarcodeClassification.ScaleVariableBarcode)
    }

    @Test
    fun `restricted prefixes 04 and EAN-8 0 or 2 classify as StoreInternalCode`() {
        val restricted04 = withGs1CheckDigit("041234567890")
        assertTrue(BarcodeClassifier.classify(restricted04) is BarcodeClassification.StoreInternalCode)

        val ean8Vel2 = withGs1CheckDigit("2012345")
        assertTrue(BarcodeClassifier.classify(ean8Vel2) is BarcodeClassification.StoreInternalCode)

        val ean8Vel0 = withGs1CheckDigit("0123456")
        assertTrue(BarcodeClassifier.classify(ean8Vel0) is BarcodeClassification.StoreInternalCode)

        val upc4 = withGs1CheckDigit("40123456789")
        assertTrue(BarcodeClassifier.classify(upc4) is BarcodeClassification.StoreInternalCode)
    }

    @Test
    fun `short numeric codes 1 to 7 digits classify as StoreInternalCode`() {
        val plu = BarcodeClassifier.classify("4011") as BarcodeClassification.StoreInternalCode
        assertEquals("4011", plu.rawDigits)
        assertEquals("4011", plu.normalizedCode)

        val padded = BarcodeClassifier.classify("000401") as BarcodeClassification.StoreInternalCode
        assertEquals("000401", padded.rawDigits)
        assertEquals("401", padded.normalizedCode)
    }

    @Test
    fun `zero-padded EAN-8 wrapped in EAN-13 or GTIN-14 collapses to 8-digit EAN-8`() {
        val wrapped13 = "0000078912343"
        val res13 = BarcodeClassifier.classify(wrapped13) as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.EAN_8, res13.format)
        assertEquals("78912343", res13.storageCode)
        assertEquals(78912343L, res13.gtinLong)

        val wrapped14 = "00000078912343"
        val res14 = BarcodeClassifier.classify(wrapped14) as BarcodeClassification.GlobalGtin
        assertEquals(GtinFormat.EAN_8, res14.format)
        assertEquals("78912343", res14.storageCode)
    }

    @Test
    fun `rejects blanks non-numeric all-zeros unsupported lengths and 44-digit NFC-e keys`() {
        assertEquals(InvalidBarcodeReason.BLANK_OR_NON_NUMERIC, (BarcodeClassifier.classify("  ") as BarcodeClassification.Invalid).reason)
        assertEquals(InvalidBarcodeReason.BLANK_OR_NON_NUMERIC, (BarcodeClassifier.classify("789100010010A") as BarcodeClassification.Invalid).reason)
        assertEquals(InvalidBarcodeReason.ALL_ZEROS, (BarcodeClassifier.classify("0000000000000") as BarcodeClassification.Invalid).reason)
        assertEquals(InvalidBarcodeReason.ALL_ZEROS, (BarcodeClassifier.classify("0000") as BarcodeClassification.Invalid).reason)
        assertEquals(InvalidBarcodeReason.UNSUPPORTED_LENGTH, (BarcodeClassifier.classify("1234567890") as BarcodeClassification.Invalid).reason)
        val nfceKey = "35261211222333000181650010000001231000001234"
        assertEquals(44, nfceKey.length)
        assertEquals(InvalidBarcodeReason.UNSUPPORTED_LENGTH, (BarcodeClassifier.classify(nfceKey) as BarcodeClassification.Invalid).reason)
    }

    @Test
    fun `extractGs1BarcodesFromText extracts valid barcodes and ignores prices dates and access keys`() {
        val scale = withGs1CheckDigit("201234001490")
        val text = """
            Café 3 Corações 500g R$ 18,90 7896005800027
            Data 28/12/2026 CNPJ 11.222.333/0001-81
            Chave 35261211222333000181650010000001231000001234
            Balança: $scale
            Inválido: 7896005800028
            Repetido: 7896005800027
        """.trimIndent()
        val hits = BarcodeClassifier.extractGs1BarcodesFromText(text)
        assertEquals(2, hits.size)
        val first = hits[0] as BarcodeClassification.GlobalGtin
        assertEquals("7896005800027", first.storageCode)
        val second = hits[1] as BarcodeClassification.ScaleVariableBarcode
        assertEquals(scale, second.rawDigits)
    }
}
