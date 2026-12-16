package com.jottix.app.domain.stroke

import com.jottix.app.domain.model.DefaultBrushes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class StrokeSmootherTest {

    @Test
    fun singleTapProducesInitialStampAtExactPosition() {
        val smoother = StrokeSmoother(DefaultBrushes.technicalPen)
        val beginStamps = smoother.begin(StrokePoint(x = 120f, y = 240f, pressure = 0.8f))
        assertEquals(1, beginStamps.size)
        assertEquals(120f, beginStamps.first().x, 0.01f)
        assertEquals(240f, beginStamps.first().y, 0.01f)
    }

    @Test
    fun strokeSpacingGeneratesContinuousStampsAlongLine() {
        val brush = DefaultBrushes.hardRoundPaint.copy(sizePx = 40f, spacing = 0.25f, streamLine = 0f)
        val smoother = StrokeSmoother(brush)

        val all = mutableListOf<BrushStamp>()
        all += smoother.begin(StrokePoint(0f, 100f, pressure = 1f))
        for (i in 1..10) {
            all += smoother.addPoint(StrokePoint(i * 40f, 100f, pressure = 1f))
        }
        all += smoother.end(StrokePoint(400f, 100f, pressure = 1f))

        // Distance = 400px, step = 40 * 0.25 = 10px -> roughly ~40 stamps
        assertTrue("Expected at least 30 stamps, got ${all.size}", all.size >= 30)
        assertEquals(100f, all.last().y, 0.5f)
        assertTrue("Stroke should reach close to x=400, got ${all.last().x}", all.last().x > 385f)
    }

    @Test
    fun pressureAndTiltModulateRadiusAndAlpha() {
        val brush = DefaultBrushes.soft6BPencil
        val light = StrokeSmoother(brush).begin(StrokePoint(50f, 50f, pressure = 0.1f, tilt = 0f)).first()
        val heavy = StrokeSmoother(brush).begin(StrokePoint(50f, 50f, pressure = 1.0f, tilt = 0f)).first()
        val tilted = StrokeSmoother(brush).begin(StrokePoint(50f, 50f, pressure = 1.0f, tilt = (PI / 3.0).toFloat())).first()

        assertTrue("Heavy pressure should produce larger radius", heavy.radiusPx > light.radiusPx)
        assertTrue("Heavy pressure should produce higher alpha", heavy.alpha > light.alpha)
        assertTrue("Tilted stylus should widen shading pencil radius", tilted.radiusPx > heavy.radiusPx)
        assertTrue("Tilted stylus should flatten tip aspect ratio", tilted.aspectRatio < heavy.aspectRatio)
    }
}
