package com.magicconch.survival.map

import com.magicconch.survival.SurvivalApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos

internal data class TerrainResult(val profile: TerrainAnalysis.Profile?, val area: TerrainAnalysis.Area?)

internal suspend fun analyzeTerrain(
    app: SurvivalApp,
    origin: TerrainAnalysis.Point,
    target: TerrainAnalysis.Point?,
    threshold: Double,
): TerrainResult = withContext(Dispatchers.IO) {
    // Only mmap cells that can intersect a 20 km profile or the 5 km raster.
    val lonLimit = if (abs(origin.lat) < 89.7) 0.21 / cos(Math.toRadians(abs(origin.lat) + 0.21)) else 180.0
    val files = app.maps.hills.files().filter {
        val c = HgtCell.corner(it.name) ?: return@filter false
        val dl = abs(((c.second + 0.5 - origin.lon + 540) % 360) - 180)
        abs(c.first + 0.5 - origin.lat) <= 0.71 && dl <= lonLimit + 0.5
    }
    HgtSet(files).use { dem ->
        if (dem.measured(origin.lat, origin.lon) == null) return@use TerrainResult(null, null)
        val checkActive = { coroutineContext.ensureActive() }
        val buildings = readTerrainBuildings(app.maps.installed.value, origin, target, dem::measured, checkActive)
        TerrainResult(
            target?.let { TerrainAnalysis.profile(origin, it, buildings, dem::measured) },
            TerrainAnalysis.area(origin, threshold, buildings, checkActive, dem::measured),
        )
    }
}
