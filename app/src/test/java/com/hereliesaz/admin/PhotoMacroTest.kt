package com.hereliesaz.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMacroTest {
    @Test fun macroActionsAreExplicitAndCoordinatesAreStored() {
        val macro = PhotoMacro(
            name = "Archive reviewed photos",
            steps = listOf(
                MacroStep(MacroAction.TapDescription, "More options"),
                MacroStep(MacroAction.Wait, delayMs = 1200),
                MacroStep(MacroAction.TapCoordinates, x = 120f, y = 640f),
            ),
        )
        assertEquals(3, macro.steps.size)
        assertEquals(MacroAction.TapCoordinates, macro.steps.last().action)
        assertEquals(120f, macro.steps.last().x)
        assertEquals("com.google.android.apps.photos", macro.targetPackage)
    }

    @Test fun destructiveActionsAreNotImplicitMacroActions() {
        assertTrue(MacroAction.entries.none { it.name.contains("DELETE") || it.name.contains("TRASH") })
    }

    @Test fun exactDuplicateGroupsRequireMatchingHashes() {
        val hash = "a".repeat(64)
        val a = LocalMedia(1, android.net.Uri.parse("content://media/1"), "a.jpg", PhotoKind.Image, "image/jpeg", 10, 1, 1, 10, 10, hash)
        val b = a.copy(id = 2, name = "b.jpg")
        val c = a.copy(id = 3, name = "c.jpg", sha256 = "b".repeat(64))
        val groups = listOf(a, b, c).filter { it.sha256 != null }
            .groupBy { it.sha256!! }.filterValues { it.size > 1 }
        assertEquals(1, groups.size)
        assertEquals(2, groups.values.single().size)
    }
}
