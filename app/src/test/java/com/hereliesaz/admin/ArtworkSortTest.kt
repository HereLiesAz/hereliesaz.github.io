package com.hereliesaz.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkSortTest {
    private val photos = listOf(ArtworkItem("square"), ArtworkItem("wide"), ArtworkItem("unknown"), ArtworkItem("tall"), ArtworkItem("portrait"))
    private val facts = mapOf(
        "square" to ArtworkFacts(100, 100),
        "wide" to ArtworkFacts(400, 100),
        "tall" to ArtworkFacts(100, 500),
        "portrait" to ArtworkFacts(100, 150),
    )

    @Test fun ratioMovesThroughSquareInBothDirections() {
        assertEquals(listOf("tall", "portrait", "square", "wide", "unknown"), sortArtwork(photos, facts, ArtworkSort.Ratio, false).map { it.id })
        assertEquals(listOf("wide", "square", "portrait", "tall", "unknown"), sortArtwork(photos, facts, ArtworkSort.Ratio, true).map { it.id })
    }

    @Test fun unknownAndInvalidDimensionsNeverPretendToBeSquare() {
        assertTrue(facts["square"].matchesShape(ArtworkShape.Square))
        assertTrue(facts["tall"].matchesShape(ArtworkShape.Portrait))
        assertTrue(facts["wide"].matchesShape(ArtworkShape.Landscape))
        assertFalse(facts["unknown"].matchesShape(ArtworkShape.Square))
        assertFalse(ArtworkFacts(0, 100).matchesShape(ArtworkShape.Portrait))
    }

    @Test fun bytesAndDateUseActualValuesAndKeepUnknownLast() {
        val items = listOf(ArtworkItem("a", sourceBytes = 50), ArtworkItem("b", sourceBytes = 2), ArtworkItem("c"))
        assertEquals(listOf("b", "a", "c"), sortArtwork(items, emptyMap(), ArtworkSort.Bytes, false).map { it.id })
        val dates = mapOf("a" to ArtworkFacts(date = "2020-01-01 00:00:00"), "b" to ArtworkFacts(date = "2025-01-01 00:00:00"))
        assertEquals(listOf("b", "a", "c"), sortArtwork(items, dates, ArtworkSort.Date, true).map { it.id })
    }

    @Test fun localReplacementCannotBeBakedBeforeSubmit() {
        val staged = ArtworkItem("staged", sourceFilename = "staged.jpg", localPath = "/draft/replacement")
        assertEquals(emptyList<String>(), eligibleBakeIds(listOf(staged), setOf("staged")))
    }
}
