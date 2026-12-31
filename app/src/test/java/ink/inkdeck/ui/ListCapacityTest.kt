package ink.inkdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListCapacityTest {
    @Test
    fun capacityNeverExceedsDesignCapAndShrinksOnShortWindows() {
        assertEquals(6, measuredListCapacity(windowHeightDp = 1200, scale = 1f, chromeDp = 196f, cap = 6))
        assertEquals(4, measuredListCapacity(windowHeightDp = 480, scale = 1f, chromeDp = 196f, cap = 6))
        assertTrue(measuredListCapacity(windowHeightDp = 480, scale = 1.44f, chromeDp = 196f, cap = 5) >= 1)
    }
}
