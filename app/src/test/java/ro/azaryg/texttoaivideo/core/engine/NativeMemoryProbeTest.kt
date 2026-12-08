package ro.azaryg.texttoaivideo.core.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeMemoryProbeTest {
    @Test fun refusesProbeWhenAndroidReportsLowMemory() {
        assertEquals(0, NativeMemoryProbe.safeBudgetMb(2_500, true))
    }

    @Test fun refusesProbeWithoutSystemReserve() {
        assertEquals(0, NativeMemoryProbe.safeBudgetMb(1_536, false))
    }

    @Test fun capsProbeAtSixteenMegabytes() {
        assertEquals(16, NativeMemoryProbe.safeBudgetMb(7_000, false))
    }

    @Test fun limitsProbeToMemoryAboveReserve() {
        assertEquals(4, NativeMemoryProbe.safeBudgetMb(1_540, false))
    }
}
