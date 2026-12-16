package com.jottix.app.domain.model

import com.jottix.app.data.BrushRepository
import com.jottix.app.domain.stroke.BrushStamp
import com.jottix.app.domain.stroke.StrokePoint
import com.jottix.app.domain.stroke.StrokeSmoother
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PressureCurveTest {

    @Test
    fun linearPresetIsExactIdentityAndClampsBounds() {
        val curve = PressureCurve.LINEAR
        assertEquals(0f, curve.evaluate(-0.5f), 1e-5f)
        assertEquals(0f, curve.evaluate(0f), 1e-5f)
        assertEquals(0.25f, curve.evaluate(0.25f), 1e-5f)
        assertEquals(0.5f, curve.evaluate(0.5f), 1e-5f)
        assertEquals(0.75f, curve.evaluate(0.75f), 1e-5f)
        assertEquals(1f, curve.evaluate(1f), 1e-5f)
        assertEquals(1f, curve.evaluate(1.5f), 1e-5f)
    }

    @Test
    fun softFirmAndSCurvePresetsHaveExpectedShapesAndMonotonicity() {
        val soft = PressureCurve.SOFT
        val firm = PressureCurve.FIRM
        val sCurve = PressureCurve.S_CURVE

        assertEquals(0f, soft.evaluate(0f), 1e-5f)
        assertEquals(1f, soft.evaluate(1f), 1e-5f)
        assertTrue("SOFT should boost light pressure", soft.evaluate(0.3f) > 0.5f)
        assertTrue("SOFT should boost mid pressure", soft.evaluate(0.5f) > 0.7f)

        assertEquals(0f, firm.evaluate(0f), 1e-5f)
        assertEquals(1f, firm.evaluate(1f), 1e-5f)
        assertTrue("FIRM should suppress mid pressure", firm.evaluate(0.5f) < 0.35f)
        assertTrue("SOFT should exceed FIRM at mid pressure", soft.evaluate(0.5f) > firm.evaluate(0.5f))

        assertEquals(0f, sCurve.evaluate(0f), 1e-5f)
        assertEquals(1f, sCurve.evaluate(1f), 1e-5f)
        assertTrue("S_CURVE should ease low pressure", sCurve.evaluate(0.25f) < 0.2f)
        assertEquals(0.5f, sCurve.evaluate(0.5f), 0.02f)
        assertTrue("S_CURVE should lift upper-mid pressure", sCurve.evaluate(0.75f) > 0.8f)

        // All built-in presets must be strictly non-decreasing without overshoot
        for (preset in listOf(PressureCurve.LINEAR, soft, firm, sCurve)) {
            var prev = -1f
            for (step in 0..100) {
                val t = step / 100f
                val y = preset.evaluate(t)
                assertTrue("Output out of [0,1] at t=$t: $y", y in 0f..1f)
                assertTrue("Curve dipped at t=$t: $y < $prev", y >= prev - 1e-5f)
                prev = y
            }
        }
    }

    @Test
    fun monotoneCubicPassesExactlyThroughControlPointsWithoutOvershoot() {
        val stepCurve = PressureCurve(
            listOf(
                CurvePoint(0f, 0.2f),
                CurvePoint(0.3f, 0.2f),
                CurvePoint(0.5f, 0.9f),
                CurvePoint(1f, 0.9f),
            )
        )

        for (pt in stepCurve.points) {
            assertEquals("Must hit control point (${pt.x}, ${pt.y})", pt.y, stepCurve.evaluate(pt.x), 1e-4f)
        }

        for (step in 0..200) {
            val t = step / 200f
            val y = stepCurve.evaluate(t)
            assertTrue("Monotone cubic must not overshoot below 0.2 or above 0.9: $y at t=$t", y in 0.1999f..0.9001f)
        }
    }

    @Test
    fun editingHelpersPinEndpointsAndClampNeighbors() {
        var curve = PressureCurve.LINEAR
        curve = curve.withAddedPoint(0.5f, 0.7f)
        assertEquals(3, curve.points.size)
        assertEquals(0.5f, curve.points[1].x, 1e-4f)
        assertEquals(0.7f, curve.points[1].y, 1e-4f)

        // Endpoints stay pinned horizontally while Y moves freely
        curve = curve.withUpdatedPoint(0, 0.4f, 0.15f)
        assertEquals(0f, curve.points[0].x, 1e-4f)
        assertEquals(0.15f, curve.points[0].y, 1e-4f)

        curve = curve.withUpdatedPoint(curve.points.lastIndex, 0.6f, 0.85f)
        assertEquals(1f, curve.points.last().x, 1e-4f)
        assertEquals(0.85f, curve.points.last().y, 1e-4f)

        // Endpoints cannot be removed, interior points can
        assertEquals(3, curve.withRemovedPoint(0).points.size)
        assertEquals(3, curve.withRemovedPoint(2).points.size)
        val removed = curve.withRemovedPoint(1)
        assertEquals(2, removed.points.size)
    }

    @Test
    fun emptyAndSinglePointCurvesEvaluateSafely() {
        assertEquals(0.4f, PressureCurve(emptyList()).evaluate(0.4f), 1e-5f)
        assertEquals(0.6f, PressureCurve(listOf(CurvePoint(0.5f, 0.6f))).evaluate(0.2f), 1e-5f)
        // Unsorted control points are sorted safely
        val unsorted = PressureCurve(listOf(CurvePoint(1f, 1f), CurvePoint(0.5f, 0.8f), CurvePoint(0f, 0f)))
        assertEquals(0.8f, unsorted.evaluate(0.5f), 1e-4f)
    }

    @Test
    fun strokeSmootherAppliesPressureCurvesToRadiusAndAlpha() {
        val base = DefaultBrushes.hardRoundPaint.copy(
            sizePx = 50f,
            pressureSizeSensitivity = 0.8f,
            pressureOpacitySensitivity = 0.8f,
        )
        val softBrush = base.copy(
            pressureSizeCurve = PressureCurve.SOFT,
            pressureOpacityCurve = PressureCurve.SOFT,
        )
        val firmBrush = base.copy(
            pressureSizeCurve = PressureCurve.FIRM,
            pressureOpacityCurve = PressureCurve.FIRM,
        )

        val softStamp = StrokeSmoother(softBrush).begin(StrokePoint(100f, 100f, pressure = 0.4f)).first()
        val firmStamp = StrokeSmoother(firmBrush).begin(StrokePoint(100f, 100f, pressure = 0.4f)).first()

        assertTrue("SOFT curve should yield larger radius than FIRM at mid pressure", softStamp.radiusPx > firmStamp.radiusPx)
        assertTrue("SOFT curve should yield higher alpha than FIRM at mid pressure", softStamp.alpha > firmStamp.alpha)
    }

    @Test
    fun strokeSmootherAppliesStartAndEndTaperGently() {
        val brush = DefaultBrushes.technicalPen.copy(
            sizePx = 40f,
            spacing = 0.2f,
            streamLine = 0f,
            pressureSizeSensitivity = 0f,
            taperStart = 0.8f,
            taperEnd = 0.8f,
        )
        val smoother = StrokeSmoother(brush)

        val all = mutableListOf<BrushStamp>()
        all += smoother.begin(StrokePoint(0f, 100f, pressure = 1f))
        for (i in 1..15) {
            all += smoother.addPoint(StrokePoint(i * 30f, 100f, pressure = 1f))
        }
        val endStamps = smoother.end(StrokePoint(480f, 100f, pressure = 1f))
        all += endStamps

        val midStamp = all[all.size / 2]
        assertTrue(
            "Start taper should start thinner (${all.first().radiusPx}) than mid stroke (${midStamp.radiusPx})",
            all.first().radiusPx < midStamp.radiusPx * 0.7f,
        )
        assertTrue("End flush should emit stamps", endStamps.isNotEmpty())
        assertTrue(
            "End taper should finish thinner (${endStamps.last().radiusPx}) than mid stroke (${midStamp.radiusPx})",
            endStamps.last().radiusPx < midStamp.radiusPx * 0.7f,
        )
    }

    @Test
    fun defaultBrushesContainsSmudgeBrushesAndPreservesLegacyIds() {
        assertEquals(4, DefaultBrushes.smudgeBrushes.size)
        val smudgeNames = DefaultBrushes.smudgeBrushes.map { it.name }.toSet()
        assertTrue("Soft Blender" in smudgeNames)
        assertTrue("Finger Smudge" in smudgeNames)
        assertTrue("Oil Smudge" in smudgeNames)
        assertTrue("Wet Rake" in smudgeNames)

        for (smudge in DefaultBrushes.smudgeBrushes) {
            assertTrue(smudge.isSmudge)
            assertFalse(smudge.isEraser)
            assertEquals(BrushCategory.SMUDGE, smudge.category)
            assertTrue(smudge in DefaultBrushes.all)
        }

        val allIds = DefaultBrushes.all.map { it.id }.toSet()
        for (legacyId in listOf(
            "sketch_hb_pencil",
            "sketch_6b_pencil",
            "ink_technical_pen",
            "ink_studio_pen",
            "calligraphy_chisel",
            "paint_hard_round",
            "paint_bristle_flat",
            "airbrush_soft",
            "eraser_hard",
            "eraser_soft",
        )) {
            assertTrue("Missing legacy default brush ID: $legacyId", legacyId in allIds)
        }
    }

    @Test
    fun brushRepositorySavesLoadsMergesAndDuplicatesCorrectly() {
        val tempFile = File.createTempFile("jottix_brushes_test_", ".json")
        tempFile.delete()
        try {
            val repo = BrushRepository(tempFile)
            assertEquals(DefaultBrushes.all, repo.load())

            val modifiedInk = DefaultBrushes.studioInk.copy(
                sizePx = 42f,
                grainScale = 2.25f,
                pressureSizeCurve = PressureCurve.SOFT,
                taperStart = 0.45f,
            )
            val customCopy = repo.duplicateBrush(DefaultBrushes.softBlender, copySuffix = "Copy")
            assertTrue(customCopy.isCustom)
            assertTrue(customCopy.isSmudge)
            assertNotEquals(DefaultBrushes.softBlender.id, customCopy.id)
            assertNull(repo.defaultFor(customCopy.id))
            assertNotNull(repo.defaultFor(DefaultBrushes.studioInk.id))

            val updatedList = DefaultBrushes.all.map {
                if (it.id == modifiedInk.id) modifiedInk else it
            } + customCopy
            repo.save(updatedList)

            val reloaded = repo.load()
            assertEquals(DefaultBrushes.all.size + 1, reloaded.size)

            val reloadedInk = reloaded.first { it.id == modifiedInk.id }
            assertEquals(42f, reloadedInk.sizePx, 1e-4f)
            assertEquals(2.25f, reloadedInk.grainScale, 1e-4f)
            assertEquals(PressureCurve.SOFT, reloadedInk.pressureSizeCurve)
            assertEquals(0.45f, reloadedInk.taperStart, 1e-4f)
            assertFalse(reloadedInk.isCustom)

            val reloadedCustom = reloaded.first { it.id == customCopy.id }
            assertTrue(reloadedCustom.isCustom)
            assertTrue(reloadedCustom.isSmudge)
            assertEquals("Soft Blender (Copy)", reloadedCustom.name)
        } finally {
            tempFile.delete()
        }
    }
}
