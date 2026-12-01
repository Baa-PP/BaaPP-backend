package com.agrotech.oviapp.infrastructure.persistence

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SqlLikeUtilsTest {

    @Test
    fun `toContainsLikePattern trims input and escapes LIKE wildcards`() {
        assertNull(toContainsLikePattern(null))
        assertNull(toContainsLikePattern("   "))
        assertEquals("%100!%!_!!dorper%", toContainsLikePattern(" 100%_!dorper "))
    }
}
