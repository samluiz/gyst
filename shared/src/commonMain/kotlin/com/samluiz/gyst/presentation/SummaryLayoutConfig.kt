package com.samluiz.gyst.presentation

enum class SummaryBlock(val key: String) {
    OPEN_FINANCE("open_finance"),
    HERO_BALANCE("hero_balance"),
    PATRIMONY("patrimony"),
    SPENDING_PACE("spending_pace"),
    CARD_BILLS("card_bills"),
    CATEGORY_DISTRIBUTION("category_distribution"),
    UPCOMING_BILLS("upcoming_bills"),
    MONTH_COMPARISON("month_comparison"),
    ;

    companion object {
        fun fromKey(key: String): SummaryBlock? = entries.firstOrNull { it.key == key }
    }
}

data class SummaryLayoutConfig(
    val order: List<SummaryBlock> = SummaryBlock.entries,
    val hidden: Set<SummaryBlock> = emptySet(),
) {
    fun normalized(): SummaryLayoutConfig {
        val unique = order.distinct()
        val missing = SummaryBlock.entries.filter { it !in unique }
        return SummaryLayoutConfig(
            order = unique + missing,
            hidden = hidden - SummaryBlock.HERO_BALANCE,
        )
    }

    fun moveUp(
        block: SummaryBlock,
        visibleBlocks: List<SummaryBlock> = order,
    ): SummaryLayoutConfig {
        val norm = normalized()
        val list = norm.order.toMutableList()
        val idx = list.indexOf(block)
        if (idx <= 0) return norm
        // Find the closest preceding block that is currently present in visibleBlocks
        var target = idx - 1
        while (target > 0 && list[target] !in visibleBlocks) {
            target--
        }
        val item = list.removeAt(idx)
        list.add(target, item)
        return norm.copy(order = list)
    }

    fun moveDown(
        block: SummaryBlock,
        visibleBlocks: List<SummaryBlock> = order,
    ): SummaryLayoutConfig {
        val norm = normalized()
        val list = norm.order.toMutableList()
        val idx = list.indexOf(block)
        if (idx < 0 || idx >= list.lastIndex) return norm
        var target = idx + 1
        while (target < list.lastIndex && list[target] !in visibleBlocks) {
            target++
        }
        val item = list.removeAt(idx)
        list.add(target, item)
        return norm.copy(order = list)
    }

    fun toggleHidden(block: SummaryBlock): SummaryLayoutConfig {
        if (block == SummaryBlock.HERO_BALANCE) return normalized()
        val norm = normalized()
        val nextHidden =
            if (block in norm.hidden) {
                norm.hidden - block
            } else {
                norm.hidden + block
            }
        return norm.copy(hidden = nextHidden)
    }

    fun serialize(): String {
        val norm = normalized()
        val orderPart = norm.order.joinToString(",") { it.key }
        val hiddenPart = norm.hidden.joinToString(",") { it.key }
        return "$orderPart|$hiddenPart"
    }

    companion object {
        const val SETTINGS_KEY = "ui.summary_layout"
        val DEFAULT = SummaryLayoutConfig()

        fun parse(raw: String?): SummaryLayoutConfig {
            if (raw.isNullOrBlank()) return DEFAULT
            val parts = raw.split('|', limit = 2)
            val parsedOrder =
                parts.getOrNull(0)
                    .orEmpty()
                    .split(',')
                    .mapNotNull { SummaryBlock.fromKey(it.trim()) }
            val parsedHidden =
                parts.getOrNull(1)
                    .orEmpty()
                    .split(',')
                    .mapNotNull { SummaryBlock.fromKey(it.trim()) }
                    .toSet()
            return SummaryLayoutConfig(
                order = parsedOrder,
                hidden = parsedHidden,
            ).normalized()
        }
    }
}
