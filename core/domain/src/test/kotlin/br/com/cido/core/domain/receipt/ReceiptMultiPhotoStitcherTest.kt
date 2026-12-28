package br.com.cido.core.domain.receipt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptMultiPhotoStitcherTest {
    private fun loadFixture(name: String): String {
        val candidates = listOf(
            File("fixtures/receipts/$name"),
            File("../fixtures/receipts/$name"),
            File("../../fixtures/receipts/$name"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun stitchesOverlappingPartsIntoExactTwentyItemsWithZeroWarnings() {
        val part1 = FullReceiptItemParser.parse(loadFixture("long_supermarket_part1_001_010.txt"))
        val part2 = FullReceiptItemParser.parse(loadFixture("long_supermarket_part2_009_020.txt"))

        val result = ReceiptMultiPhotoStitcher.stitchReceipts(listOf(part1, part2))

        assertEquals(2, result.segmentCount)
        assertEquals(20, result.receipt.items.size)
        assertEquals((1..20).toList(), result.receipt.items.map { it.index })
        assertEquals("SUPERMERCADO LONGO EXEMPLO LTDA", result.receipt.storeName)
        assertEquals("12.345.678/0001-90", result.receipt.cnpj)
        assertEquals(19417L, result.receipt.declaredTotalCents)
        assertEquals(19417L, result.receipt.computedTotalCents)
        assertEquals(0L, result.receipt.totalDeltaCents)
        assertTrue(result.receipt.isTotalReconciled)
        assertTrue(result.missingIndices.isEmpty())
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun flagsMissingFooterTotalWhenOnlyFirstSegmentCaptured() {
        val part1 = FullReceiptItemParser.parse(loadFixture("long_supermarket_part1_001_010.txt"))

        val result = ReceiptMultiPhotoStitcher.stitchReceipts(listOf(part1))

        assertEquals(10, result.receipt.items.size)
        assertNull(result.receipt.declaredTotalCents)
        assertEquals(11787L, result.receipt.computedTotalCents)
        assertFalse(result.receipt.isTotalReconciled)
        assertTrue(result.warnings.any { it.kind == StitchWarningKind.MISSING_FOOTER_TOTAL })
    }

    @Test
    fun flagsSequenceGapsAndTotalMismatchWhenIntermediateItemsAreMissing() {
        val part1 = FullReceiptItemParser.parse(loadFixture("long_supermarket_part1_001_010.txt"))
        val gapPart2 = FullReceiptItemParser.parse(loadFixture("long_supermarket_part2_gap_013_020.txt"))

        val result = ReceiptMultiPhotoStitcher.stitchReceipts(listOf(part1, gapPart2))

        assertEquals(18, result.receipt.items.size)
        assertEquals(listOf(11, 12), result.missingIndices)
        assertEquals(19417L, result.receipt.declaredTotalCents)
        assertEquals(18667L, result.receipt.computedTotalCents)
        assertEquals(750L, result.receipt.totalDeltaCents)
        assertFalse(result.receipt.isTotalReconciled)
        assertTrue(result.warnings.any { it.kind == StitchWarningKind.SEQUENCE_GAPS && it.missingIndices == listOf(11, 12) })
        assertTrue(result.warnings.any { it.kind == StitchWarningKind.TOTAL_MISMATCH && it.deltaCents == 750L })
    }

    @Test
    fun deduplicatesUnnumberedBoundaryOverlapBetweenConsecutiveSegments() {
        val seg1 = FullReceiptItemParser.parse(
            """
            MERCADO BAIRRO
            ARROZ TIPO 1 5KG
            1 UN X 27,90 27,90
            FEIJAO CARIOCA 1KG
            1 UN X 8,40 8,40
            """.trimIndent(),
        )
        val seg2 = FullReceiptItemParser.parse(
            """
            FEIJAO CARIOCA 1KG
            1 UN X 8,40 8,40
            ACUCAR REFINADO 1KG
            1 UN X 4,80 4,80
            Valor a pagar R$ 41,10
            """.trimIndent(),
        )

        val result = ReceiptMultiPhotoStitcher.stitchReceipts(listOf(seg1, seg2))

        assertEquals(3, result.receipt.items.size)
        assertEquals(4110L, result.receipt.computedTotalCents)
        assertTrue(result.receipt.isTotalReconciled)
        assertTrue(result.warnings.isEmpty())
    }
}
