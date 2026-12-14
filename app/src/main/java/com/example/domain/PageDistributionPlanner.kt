package com.example.domain

data class PageAllocation<T>(
    val pageId: Int,
    val page: T,
    val code: String,
    val waveIndex: Int = 0
)

data class PageDistributionResult<T>(
    val allocations: List<PageAllocation<T>>,
    val nextLastProcessedPageId: Int?
)

object PageDistributionPlanner {

    /**
     * Reorders [codes] using a 1-based priority list [customOrder] (e.g. [3, 1, 2] puts 3rd code first,
     * 1st code second, 2nd code third, and appends any remaining codes in arrival order).
     */
    fun reorderCodes(
        codes: List<String>,
        customOrder: List<Int>
    ): List<String> {
        if (codes.size <= 1 || customOrder.isEmpty()) return codes

        val usedIndices = LinkedHashSet<Int>()
        val reordered = ArrayList<String>(codes.size)

        for (oneBasedIndex in customOrder) {
            val idx = oneBasedIndex - 1
            if (idx in codes.indices && usedIndices.add(idx)) {
                reordered.add(codes[idx])
            }
        }
        for (i in codes.indices) {
            if (usedIndices.add(i)) {
                reordered.add(codes[i])
            }
        }
        return reordered
    }

    /**
     * Distributes [codes] across [eligiblePages] (sorted by pageId ascending):
     * - Applies [customOrder] (1-based code priority) ONLY if passed non-empty.
     * - In [CodeDistributionMode.ONE_PER_PAGE]: strictly processes at most 1 code per open page.
     * - In [CodeDistributionMode.FILL_ALL_NO_REPEAT]: filters out [alreadyProcessedCodes] and
     *   allocates every remaining unique code across open pages in waves (wave 0 fills all open
     *   pages simultaneously; overflow codes queue into subsequent waves without repeating any code).
     * - When [preferFirstPageForMultiCodeBatch] is true and multiple codes are dispatched together,
     *   allocation starts cleanly at Page 1 so priority #1 always executes on Page #1.
     */
    fun <T> distribute(
        codes: List<String>,
        eligiblePages: List<Pair<Int, T>>,
        lastProcessedPageId: Int?,
        customOrder: List<Int> = emptyList(),
        distributionMode: CodeDistributionMode = CodeDistributionMode.ONE_PER_PAGE,
        alreadyProcessedCodes: Set<String> = emptySet(),
        preferFirstPageForMultiCodeBatch: Boolean = true
    ): PageDistributionResult<T> {
        if (codes.isEmpty() || eligiblePages.isEmpty()) {
            return PageDistributionResult(
                allocations = emptyList(),
                nextLastProcessedPageId = lastProcessedPageId
            )
        }

        val orderedAll = reorderCodes(codes, customOrder)
        val filteredCodes = if (distributionMode == CodeDistributionMode.FILL_ALL_NO_REPEAT) {
            orderedAll.distinct().filter { it !in alreadyProcessedCodes }
        } else {
            orderedAll.distinct()
        }

        if (filteredCodes.isEmpty()) {
            return PageDistributionResult(
                allocations = emptyList(),
                nextLastProcessedPageId = lastProcessedPageId
            )
        }

        val sortedPages = eligiblePages.sortedBy { it.first }
        val startIndex = when {
            preferFirstPageForMultiCodeBatch && filteredCodes.size > 1 -> 0
            lastProcessedPageId == null -> 0
            else -> {
                val nextIdx = sortedPages.indexOfFirst { it.first > lastProcessedPageId }
                if (nextIdx == -1) 0 else nextIdx
            }
        }

        val countToAllocate = when (distributionMode) {
            CodeDistributionMode.ONE_PER_PAGE -> minOf(filteredCodes.size, sortedPages.size)
            CodeDistributionMode.FILL_ALL_NO_REPEAT -> filteredCodes.size
        }

        val allocations = ArrayList<PageAllocation<T>>(countToAllocate)
        var updatedLastId = lastProcessedPageId

        for (i in 0 until countToAllocate) {
            val pageSlot = (startIndex + i) % sortedPages.size
            val (pageId, page) = sortedPages[pageSlot]
            val waveIndex = i / sortedPages.size
            allocations.add(
                PageAllocation(
                    pageId = pageId,
                    page = page,
                    code = filteredCodes[i],
                    waveIndex = waveIndex
                )
            )
            updatedLastId = pageId
        }

        return PageDistributionResult(
            allocations = allocations,
            nextLastProcessedPageId = updatedLastId
        )
    }
}
