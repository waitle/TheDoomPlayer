package com.magicconch.survival.tools

import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.mesh.FamilyAssignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyDrillTest {
    private val near = Waypoint("near", "School", 37.5, 127.1, 0.0, "기본", 0L)
    private val alternate = Waypoint("other", "Library", 37.6, 127.1, 0.0, "기본", 0L)

    @Test fun familyPlanKeepsSavedPointReferencesAndDropsObsoleteRouteLink() {
        val plan = FamilyPlan(near.id, alternate.id, "Bring the paper map", "walking.csv")
        assertEquals(plan, FamilyPlan.decode(plan.encode()))
        val assigned = plan.copy(assignments = listOf(FamilyAssignment("민호", "인솔", "지도")), source = "f".repeat(32))
        assertEquals(assigned, FamilyPlan.decode(assigned.encode()))
        assertEquals(plan, FamilyPlan.decode("""{"near":"near","alternate":"other","notes":"Bring the paper map","track":"walking.csv"}"""))
        assertEquals(near to alternate, plan.points(listOf(near, alternate)))
        assertEquals(near to null, plan.points(listOf(near)))
        val duplicate = near.copy(id = "also-near")
        assertEquals(plan, plan.select(true, duplicate, near))
        val newPlan = plan.select(true, alternate.copy(id = "later"), near)
        assertEquals("later", newPlan.alternateId)
        assertEquals("", newPlan.trackName)
        assertEquals(FamilyPlan(), FamilyPlan.decode("invalid"))
    }

    @Test fun drillCountsOnlyCompletedStepsAndValidatesStoredResult() {
        val mask = (1 shl DrillStep.CONTACT.ordinal) or (1 shl DrillStep.ROUTE.ordinal)
        val result = DrillResult(mask, 86)
        assertEquals(2, result.count)
        assertTrue(result.did(DrillStep.CONTACT))
        assertFalse(result.did(DrillStep.SUPPLIES))
        assertEquals(result, DrillResult.decode(result.encode()))
        assertNull(DrillResult.decode("-1,86"))
        assertNull(DrillResult.decode("64,86"))
        assertNull(DrillResult.decode("3,-1"))
    }
}
