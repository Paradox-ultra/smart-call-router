package com.paradox.smartcallrouter

import com.paradox.smartcallrouter.domain.model.BtNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BtNamesTest {
    private val buds = "AA:00"
    private val watch = "BB:00"
    private val index = mapOf(
        BtNames.normalize("Redmi Buds 5") to buds,
        BtNames.normalize("Chinmay's Redmi Buds 5") to buds,
        BtNames.normalize("DISCOVERYNEO_E58F") to watch,
    )

    @Test fun systemNameMatches() = assertEquals(buds, BtNames.match("Redmi Buds 5", index))
    @Test fun aliasMatches() = assertEquals(buds, BtNames.match("Chinmay’s Redmi Buds 5", index))
    @Test fun caseAndSpaces() = assertEquals(watch, BtNames.match("  discoveryneo_e58f ", index))

    @Test fun aliasOnlyIndex_partialMatch() {
        val aliasOnly = mapOf(BtNames.normalize("Chinmay's Redmi Buds 5") to buds, BtNames.normalize("DISCOVERYNEO_E58F") to watch)
        assertEquals(buds, BtNames.match("Redmi Buds 5", aliasOnly))
    }

    @Test fun ambiguousPartial_isNull() {
        val two = mapOf("redmi buds 5 (left)" to "X", "redmi buds 5 pro" to "Y")
        assertNull(BtNames.match("Redmi Buds 5", two))
    }

    @Test fun unknown_isNull() = assertNull(BtNames.match("Car Kit", index))
}
