package com.samluiz.gyst.presentation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SummaryLayoutConfigTest {
    @Test
    fun serializeAndParseRoundTripPreservesOrderAndHiddenBlocks() {
        val initial =
            SummaryLayoutConfig.DEFAULT
                .moveUp(SummaryBlock.CARD_BILLS)
                .moveUp(SummaryBlock.CARD_BILLS)
                .toggleHidden(SummaryBlock.MONTH_COMPARISON)
                .toggleHidden(SummaryBlock.PATRIMONY)

        val serialized = initial.serialize()
        val parsed = SummaryLayoutConfig.parse(serialized)

        assertEquals(initial.order, parsed.order)
        assertEquals(setOf(SummaryBlock.MONTH_COMPARISON, SummaryBlock.PATRIMONY), parsed.hidden)
    }

    @Test
    fun heroBalanceCanNeverBeHiddenAndMissingBlocksAreAppended() {
        val parsed = SummaryLayoutConfig.parse("card_bills,hero_balance|hero_balance,month_comparison")
        assertEquals(SummaryBlock.CARD_BILLS, parsed.order[0])
        assertEquals(SummaryBlock.HERO_BALANCE, parsed.order[1])
        assertEquals(SummaryBlock.entries.size, parsed.order.size)
        assertFalse(SummaryBlock.HERO_BALANCE in parsed.hidden)
        assertTrue(SummaryBlock.MONTH_COMPARISON in parsed.hidden)
    }

    @Test
    fun moveUpSkipsIneligibleBlocksSoSwapIsImmediateForUser() {
        val eligible = listOf(SummaryBlock.HERO_BALANCE, SummaryBlock.CARD_BILLS, SummaryBlock.MONTH_COMPARISON)
        val moved = SummaryLayoutConfig.DEFAULT.moveUp(SummaryBlock.CARD_BILLS, visibleBlocks = eligible)
        val visibleAfter = moved.order.filter { it in eligible }
        assertEquals(listOf(SummaryBlock.CARD_BILLS, SummaryBlock.HERO_BALANCE, SummaryBlock.MONTH_COMPARISON), visibleAfter)
    }
}
