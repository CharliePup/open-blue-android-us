package io.github.alamo3.openblue

import io.github.alamo3.openblue.ui.Parts
import io.github.alamo3.openblue.ui.withoutLeaders
import org.junit.Assert.assertEquals
import org.junit.Test

class PartsTest {
    @Test fun dotLeadersBecomeAPageNumber() {
        assertEquals("(2) Horn · p. 263", withoutLeaders("(2) Horn.............. .....263"))
        assertEquals("Wait... 5 minutes", withoutLeaders("Wait... 5 minutes"))
    }

    @Test fun partsFollowTheirSection() {
        assertEquals("Cabin air filter", Parts.forSection("Cabin Air Filter").single().title)
        assertEquals(emptyList<Any>(), Parts.forSection("Seats"))
    }
}
