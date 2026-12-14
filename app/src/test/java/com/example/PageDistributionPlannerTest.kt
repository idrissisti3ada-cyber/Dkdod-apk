package com.example

import com.example.domain.PageDistributionPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageDistributionPlannerTest {

    @Test
    fun `more codes than opened pages processes each page once until pages end and stops`() {
        val pages = listOf(1 to "P1", 2 to "P2", 3 to "P3")
        val codes = listOf("code1", "code2", "code3", "code4", "code5")

        val result = PageDistributionPlanner.distribute(
            codes = codes,
            eligiblePages = pages,
            lastProcessedPageId = null
        )

        assertEquals(3, result.allocations.size)
        assertEquals(1 to "code1", result.allocations[0].pageId to result.allocations[0].code)
        assertEquals(2 to "code2", result.allocations[1].pageId to result.allocations[1].code)
        assertEquals(3 to "code3", result.allocations[2].pageId to result.allocations[2].code)
        assertEquals(3, result.nextLastProcessedPageId)
    }

    @Test
    fun `fewer codes than opened pages processes only the number of codes and stops`() {
        val pages = listOf(1 to "P1", 2 to "P2", 3 to "P3", 4 to "P4")
        val codes = listOf("codeA", "codeB")

        val result = PageDistributionPlanner.distribute(
            codes = codes,
            eligiblePages = pages,
            lastProcessedPageId = null
        )

        assertEquals(2, result.allocations.size)
        assertEquals(1 to "codeA", result.allocations[0].pageId to result.allocations[0].code)
        assertEquals(2 to "codeB", result.allocations[1].pageId to result.allocations[1].code)
        assertEquals(2, result.nextLastProcessedPageId)

        // Next code after partial batch continues on page 3 (different page)
        val nextSingle = PageDistributionPlanner.distribute(
            codes = listOf("codeC"),
            eligiblePages = pages,
            lastProcessedPageId = result.nextLastProcessedPageId
        )
        assertEquals(1, nextSingle.allocations.size)
        assertEquals(3 to "codeC", nextSingle.allocations[0].pageId to nextSingle.allocations[0].code)
        assertEquals(3, nextSingle.nextLastProcessedPageId)
    }

    @Test
    fun `codes copied one by one process each next code in a different page round-robin`() {
        val pages = listOf(1 to "P1", 2 to "P2", 3 to "P3")

        val r1 = PageDistributionPlanner.distribute(listOf("c1"), pages, null)
        val r2 = PageDistributionPlanner.distribute(listOf("c2"), pages, r1.nextLastProcessedPageId)
        val r3 = PageDistributionPlanner.distribute(listOf("c3"), pages, r2.nextLastProcessedPageId)
        val r4 = PageDistributionPlanner.distribute(listOf("c4"), pages, r3.nextLastProcessedPageId)

        assertEquals(1, r1.allocations.single().pageId)
        assertEquals(2, r2.allocations.single().pageId)
        assertEquals(3, r3.allocations.single().pageId)
        assertEquals(1, r4.allocations.single().pageId)
    }

    @Test
    fun `handles closed middle page cleanly without skipping next available page`() {
        val pagesAfterClose = listOf(1 to "P1", 3 to "P3")

        val result = PageDistributionPlanner.distribute(
            codes = listOf("c_next"),
            eligiblePages = pagesAfterClose,
            lastProcessedPageId = 2
        )

        assertEquals(3, result.allocations.single().pageId)
        assertEquals(3, result.nextLastProcessedPageId)
    }

    @Test
    fun `empty pages or empty codes returns no allocations`() {
        val emptyPages = PageDistributionPlanner.distribute<String>(
            codes = listOf("c1"),
            eligiblePages = emptyList(),
            lastProcessedPageId = 1
        )
        assertEquals(0, emptyPages.allocations.size)
        assertEquals(1, emptyPages.nextLastProcessedPageId)

        val emptyCodes = PageDistributionPlanner.distribute(
            codes = emptyList(),
            eligiblePages = listOf(1 to "P1"),
            lastProcessedPageId = null
        )
        assertEquals(0, emptyCodes.allocations.size)
        assertNull(emptyCodes.nextLastProcessedPageId)
    }

    @Test
    fun `custom priority order reorders codes before allocating one per page`() {
        val codes = listOf("C1", "C2", "C3", "C4", "C5")
        val pages = listOf(1 to "P1", 2 to "P2", 3 to "P3")

        val reordered = PageDistributionPlanner.reorderCodes(codes, listOf(3, 1, 5))
        assertEquals(listOf("C3", "C1", "C5", "C2", "C4"), reordered)

        val result = PageDistributionPlanner.distribute(
            codes = codes,
            eligiblePages = pages,
            lastProcessedPageId = null,
            customOrder = listOf(3, 1, 5)
        )
        assertEquals(3, result.allocations.size)
        assertEquals(1 to "C3", result.allocations[0].pageId to result.allocations[0].code)
        assertEquals(2 to "C1", result.allocations[1].pageId to result.allocations[1].code)
        assertEquals(3 to "C5", result.allocations[2].pageId to result.allocations[2].code)

        // Single open page still strictly runs only 1 code (highest priority first)
        val singlePageResult = PageDistributionPlanner.distribute(
            codes = codes,
            eligiblePages = listOf(1 to "P1"),
            lastProcessedPageId = null,
            customOrder = listOf(4, 2)
        )
        assertEquals(1, singlePageResult.allocations.size)
        assertEquals("C4", singlePageResult.allocations.single().code)
    }

    @Test
    fun `fill all no repeat distributes all remaining unique codes across waves without repeating`() {
        val pages = listOf(1 to "P1", 2 to "P2")
        val codes = listOf("C1", "C2", "C3", "C4", "C5")

        val result = PageDistributionPlanner.distribute(
            codes = codes,
            eligiblePages = pages,
            lastProcessedPageId = 2,
            customOrder = listOf(3, 1),
            distributionMode = com.example.domain.CodeDistributionMode.FILL_ALL_NO_REPEAT,
            alreadyProcessedCodes = setOf("C2"),
            preferFirstPageForMultiCodeBatch = true
        )

        // C2 excluded, remaining reordered by [3,1] -> C3, C1, C4, C5 allocated in 2 waves starting at P1
        assertEquals(4, result.allocations.size)
        assertEquals(listOf(1 to "C3", 2 to "C1", 1 to "C4", 2 to "C5"), result.allocations.map { it.pageId to it.code })
        assertEquals(listOf(0, 0, 1, 1), result.allocations.map { it.waveIndex })
    }

    @Test
    fun `multi-code priority batch starts on Page 1 even after previous single-code round robin`() {
        val pages = listOf(1 to "P1", 2 to "P2", 3 to "P3")
        val batch = listOf("FIRST", "SECOND")

        val result = PageDistributionPlanner.distribute(
            codes = batch,
            eligiblePages = pages,
            lastProcessedPageId = 1,
            customOrder = emptyList(),
            preferFirstPageForMultiCodeBatch = true
        )

        assertEquals(1 to "FIRST", result.allocations[0].pageId to result.allocations[0].code)
        assertEquals(2 to "SECOND", result.allocations[1].pageId to result.allocations[1].code)
    }
}
