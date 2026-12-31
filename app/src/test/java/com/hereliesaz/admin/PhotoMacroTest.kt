package com.hereliesaz.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test fun nestedLoopAndConditionalMacroStepsValidate() {
        assertNull(
            validateMacroSteps(
                listOf(
                    MacroStep(MacroAction.LoopStart, repeatCount = 3),
                    MacroStep(MacroAction.IfTextExists, "Done", skipCount = 1),
                    MacroStep(MacroAction.TapText, "Next"),
                    MacroStep(MacroAction.LoopEnd),
                ),
            ),
        )
        assertNotNull(validateMacroSteps(listOf(MacroStep(MacroAction.LoopStart), MacroStep(MacroAction.TapText, "Next"))))
        assertNotNull(validateMacroSteps(listOf(MacroStep(MacroAction.IfTextExists, "Done", skipCount = 1), MacroStep(MacroAction.LoopStart), MacroStep(MacroAction.LoopEnd))))
    }

    @Test fun perceptualDistanceCountsChangedBits() {
        assertEquals(0, perceptualDistance(0L, 0L))
        assertEquals(3, perceptualDistance(0b1011L, 0b0100L))
    }

    @Test fun exactDuplicateGroupsRequireMatchingHashes() {
        val groups = groupExactHashes(
            listOf("a.jpg" to "same", "b.jpg" to "same", "different.jpg" to "other", "unknown.jpg" to null),
        )
        assertEquals(listOf(listOf("a.jpg", "b.jpg")), groups)
    }
}
