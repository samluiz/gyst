package com.samluiz.gyst.android.widget

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class GystWidgetSnapshotFormatterTest {
    @Test
    fun formatCycleLabelUsesPortugueseShortMonths() {
        val label =
            GystWidgetSnapshotStore.formatCycleLabel(
                start = LocalDate(2026, 11, 27),
                end = LocalDate(2026, 12, 29),
                isPortuguese = true,
            )
        assertEquals("27 nov – 29 dez", label)
    }

    @Test
    fun formatCycleLabelUsesEnglishShortMonths() {
        val label =
            GystWidgetSnapshotStore.formatCycleLabel(
                start = LocalDate(2026, 11, 27),
                end = LocalDate(2026, 12, 29),
                isPortuguese = false,
            )
        assertEquals("27 Nov – 29 Dec", label)
    }

    @Test
    fun formatShortDatePadsDayAndMonth() {
        assertEquals("05/03", GystWidgetSnapshotStore.formatShortDate(LocalDate(2026, 3, 5)))
        assertEquals("29/12", GystWidgetSnapshotStore.formatShortDate(LocalDate(2026, 12, 29)))
    }

    @Test
    fun formatBrlFormatsPositiveAndZeroAmounts() {
        assertEquals("R$ 0,00", GystWidgetSnapshotStore.formatBrl(0L))
        assertEquals("R$ 125,40", GystWidgetSnapshotStore.formatBrl(12_540L))
        assertEquals("R$ 1.234,56", GystWidgetSnapshotStore.formatBrl(123_456L))
    }
}
