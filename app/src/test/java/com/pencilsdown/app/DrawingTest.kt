package com.pencilsdown.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingTest {
    @Test fun firstCommittedStrokeStartsAutomaticRecordingOnlyWhenEnabled() {
        assertEquals(AUTOMATIC_RECORDING, recordingAfterStroke(NO_RECORDING, true))
        assertEquals(NO_RECORDING, recordingAfterStroke(NO_RECORDING, false))
        assertEquals(AUTOMATIC_RECORDING, recordingAfterStroke(AUTOMATIC_RECORDING, true))
        assertEquals(4, recordingAfterStroke(4, true))
    }

    @Test fun automaticRecordingReplaysVisibleInkWithUndoAndRedo() {
        val ink = Stroke(1, 0.02f, listOf(Dot(0.2f, 0.2f)))
        val fade = ink.copy(tool = BrushTool.FadeMarks, opacity = 0.35f)
        val hidden = InkLayer("hidden", "Hidden", visible = false)
        val hiddenInk = ink.copy(layerId = hidden.id)
        val draft = Draft(strokes = listOf(ink, hiddenInk, fade),
            layers = listOf(InkLayer(BASE_LAYER_ID, "Ink"), hidden))
        assertEquals(listOf(ink, fade), draft.recordingInk(AUTOMATIC_RECORDING))
        assertEquals(listOf(fade), draft.recordingInk(1))
        assertEquals(emptyList<Stroke>(), draft.recordingInk(NO_RECORDING))
        val (undone, removed) = requireNotNull(removeLastStroke(draft.strokes, BASE_LAYER_ID))
        assertEquals(listOf(ink), draft.copy(strokes = undone).recordingInk(AUTOMATIC_RECORDING))
        assertEquals(listOf(ink, fade), draft.copy(strokes = insertRedoStroke(undone, removed)).recordingInk(AUTOMATIC_RECORDING))
    }

    @Test fun fadeToolDoesNotReplaceFadeBrush() {
        assertTrue(BrushTool.FadeMarks.isTemporaryTool)
        assertTrue(!BrushTool.Fade.isTemporaryTool)
        assertEquals(0.35f, defaultBrushSetting(BrushTool.FadeMarks).opacity, 0f)
        val ink = Stroke(1, 0.02f, listOf(Dot(0.2f, 0.2f)))
        val fade = ink.copy(tool = BrushTool.FadeMarks, opacity = 0.4f)
        val (restored, removed) = requireNotNull(removeLastStroke(listOf(ink, fade), BASE_LAYER_ID))
        assertEquals(listOf(ink), restored)
        assertEquals(listOf(ink, fade), insertRedoStroke(restored, removed))
    }

    @Test fun resizingPaperFitsInkAndReferenceTogether() {
        val ink = Stroke(1, 0.02f, listOf(Dot(0f, 0f), Dot(1f, 1f)))
        val original = Draft(strokes = listOf(ink), hasPhoto = true)
        val resized = original.resizePaper(CanvasDimensions(1080, 1920))
        assertEquals(1080, resized.canvasWidth)
        assertEquals(1920, resized.canvasHeight)
        assertEquals(0.5625f, resized.referenceWidth, 0.00001f)
        assertEquals(0.5625f, resized.referenceHeight, 0.00001f)
        assertEquals(0.21875f, resized.strokes.single().points.first().x, 0.00001f)
        assertEquals(0.01125f, resized.strokes.single().width, 0.00001f)
        assertEquals(ink, original.strokes.single())
    }

    @Test fun referenceAndTraceVisibilityAreIndependent() {
        val draft = Draft(hasPhoto = true, traceLines = true)
        val hidden = draft.toggleReferenceVisibility()
        assertTrue(hidden.hasPhoto)
        assertTrue(hidden.traceLines)
        assertTrue(!hidden.referenceVisible)
        assertEquals(draft, hidden.toggleReferenceVisibility())
    }

    @Test fun penButtonReferenceTogglePreservesInkSketchAndOpacity() {
        val ink = Stroke(1, 0.02f, listOf(Dot(0.2f, 0.2f)))
        val draft = Draft(hasPhoto = true, sketch = true, traceLines = true,
            referenceOpacity = 0.4f, traceOpacity = 0.7f, strokes = listOf(ink))
        assertEquals(draft.copy(referenceVisible = false), draft.toggleReferenceVisibility())
        assertEquals(draft, draft.toggleReferenceVisibility().toggleReferenceVisibility())
        val blank = Draft()
        assertEquals(blank, blank.toggleReferenceVisibility())
    }

    @Test fun traceThicknessPreservesOriginalAlpha() {
        val alpha = intArrayOf(0, 0, 200, 0, 0)
        assertArrayEquals(alpha, thickenTrace(alpha, 5, 1, 0f))
        assertArrayEquals(intArrayOf(0, 200, 200, 200, 0), thickenTrace(alpha, 5, 1, 1f))
        assertArrayEquals(intArrayOf(0, 0, 200, 0, 0), alpha)
    }

    @Test fun traceThicknessGrowsInQuarterStepCoverage() {
        val alpha = intArrayOf(0, 0, 200, 0, 0)
        val neighbours = listOf(0.25f, 0.5f, 0.75f, 1f)
            .map { weight -> thickenTrace(alpha, 5, 1, weight)[1] }
        assertEquals(listOf(50, 100, 150, 200), neighbours)
    }

    @Test fun traceThicknessHasRoundAntiAliasedCorners() {
        val alpha = IntArray(9)
        alpha[4] = 200

        val thickened = thickenTrace(alpha, 3, 3, 1f)

        assertEquals(200, thickened[4])
        assertEquals(200, thickened[1])
        assertEquals(200, thickened[3])
        assertEquals(200, thickened[5])
        assertEquals(200, thickened[7])
        assertEquals(117, thickened[0])
        assertEquals(117, thickened[2])
        assertEquals(117, thickened[6])
        assertEquals(117, thickened[8])
    }

    @Test fun tattooPenIsACrispEvenLiner() {
        val pen = BrushTool.Tattoo
        assertEquals("Tattoo pen", pen.label)
        assertTrue(!pen.pressureSensitive)
        assertTrue(!pen.dragsInk)
        assertEquals(255, pen.opacity)
        assertEquals(BrushTool.Tattoo, BrushTool.entries.first { it.name == "Tattoo" })
    }

    @Test fun brushPickerCategoriesContainTheRequestedBrushes() {
        val requested = mapOf(
            BrushCategory.Pencils to listOf(
                "Mechanical Pencil", "Colored Pencil", "Colored Pencil 2",
                "4B Mechanical Pencil", "8B Mechanical Pencil", "H Mechanical Pencil"
            ),
            BrushCategory.Airbrushes to listOf(
                "Spray 3", "Soft", "Spray", "Solid", "Shadow", "Clouds", "Cloud 1"
            ),
            BrushCategory.Markers to listOf("Marker", "Highlighter"),
            BrushCategory.Crayons to listOf("Crayon", "Soft Crayon"),
            BrushCategory.Pens to listOf(
                "Fine nib Fountain Pen", "Fine nib Fountain Pen 2", "Oblique Nib Fountain Pen",
                "Horizontal Flat Nib Fountain Pen", "Vertical Flat Nib Fountain Pen",
                "Fine nib fountain pen", "Gel Pen"
            ),
            BrushCategory.Tools to listOf("Fade", "Fade Tool", "Eraser", "Smudge", "Smear")
        )
        for ((category, labels) in requested) {
            for (label in labels) {
                assertTrue(
                    "Missing $label in ${category.label}",
                    BrushTool.entries.any { it.category == category && it.label == label }
                )
            }
        }
    }

    @Test fun flatAndFineNibPensReportTheirFootprints() {
        val fine = brushFootprint(BrushTool.FineNibFountain, 0.01f, 1000f, 1f)
        assertEquals(12.5f, fine.width, 0.001f)
        assertEquals(12.5f * 0.18f, fine.height, 0.001f)
        assertEquals(-42f, fine.angle, 0f)
        assertTrue(fine.oval)

        val horizontal = brushFootprint(BrushTool.HorizontalFlatNibFountain, 0.01f, 1000f, 1f)
        assertEquals(15f, horizontal.width, 0.001f)
        assertEquals(15f * 0.38f, horizontal.height, 0.001f)
        assertEquals(0f, horizontal.angle, 0f)
        assertTrue(!horizontal.oval)

        val vertical = brushFootprint(BrushTool.VerticalFlatNibFountain, 0.01f, 1000f, 1f)
        assertEquals(90f, vertical.angle, 0f)
        assertTrue(!vertical.oval)
    }

    @Test fun updateVersionsCompareNumerically() {
        assertTrue(AppUpdates.newer("v0.1.20", "0.1.9"))
        assertTrue(!AppUpdates.newer("v0.1.19", "0.1.20"))
        assertTrue(!AppUpdates.newer("not-a-version", "0.1.20"))
    }

    private val first = Stroke(1, 0.01f, listOf(Dot(0f, 0f), Dot(0.5f, 0.5f)))
    private val second = Stroke(2, 0.02f, listOf(Dot(1f, 1f), Dot(0.8f, 0.8f)))

    @Test fun replayStartsOnBlankPaper() {
        assertEquals(emptyList<Stroke>(), inkFrame(listOf(first, second), 0))
    }

    @Test fun replayKeepsStrokeOrderAndPartialPoints() {
        assertEquals(listOf(first, second.copy(points = second.points.take(1))),
            inkFrame(listOf(first, second), 3))
    }

    @Test fun replayRetainsAllFinalInk() {
        assertEquals(listOf(first, second), inkFrame(listOf(first, second), 10))
    }

    @Test fun timeLapseSkipsStationarySamplesWithoutLosingPressure() {
        val start = Dot(0f, 0f, 0.3f)
        val end = Dot(0.5f, 0.5f)
        val heldStroke = first.copy(points = listOf(start, start.copy(pressure = 0.8f), end, end))
        val strokes = listOf(heldStroke, second)

        val frames = timeLapseFramePoints(strokes)

        assertArrayEquals(intArrayOf(2, 4, 5, 6), frames)
        assertEquals(listOf(heldStroke.copy(points = heldStroke.points.take(2))), inkFrame(strokes, frames.first()))
        assertEquals(strokes, inkFrame(strokes, frames.last()))
    }

    @Test fun timeLapseShowsTheFirstAndLastMarksAtTheFrameLimit() {
        val longStroke = first.copy(points = List(3601) { Dot(it / 3600f, 0.5f) })
        val frames = timeLapseFramePoints(listOf(longStroke))

        assertEquals(600, frames.size)
        assertEquals(1, frames.first())
        assertEquals(longStroke.points.size, frames.last())
        assertTrue((1 until frames.size).all { frames[it] > frames[it - 1] })
    }

    @Test fun timeLapseCanPlayASingleMark() {
        assertArrayEquals(intArrayOf(), timeLapseFramePoints(emptyList()))
        val dot = first.copy(points = first.points.take(1))
        assertArrayEquals(intArrayOf(1, 1), timeLapseFramePoints(listOf(dot)))
    }

    @Test fun sketchMakesUniformAreasLightAndEdgesDark() {
        assertEquals(255, pencilGray(180, 180))
        assertEquals(255, pencilGray(0, 0))
        assertEquals(51, pencilGray(20, 100))
        assertEquals(255, pencilGray(240, 200))
    }

    @Test fun sketchBringsOutFineLinesInsideLightAreas() {
        val edge = 25
        val photo = IntArray(edge * edge) { 212 }
        for (row in 4..20) photo[row * edge + 12] = 198

        val sketch = sketchLines(photo, edge, edge)

        assertTrue(sketch[12 * edge + 12] < pencilGray(198, 210) - 30)
        assertEquals(255, sketch[12 * edge + 8])
        assertArrayEquals(IntArray(edge * edge) { 255 }, sketchLines(IntArray(edge * edge) { 40 }, edge, edge))
    }

    @Test fun traceLinesKeepStrongBoundariesAndOmitFaintOnes() {
        val width = 36
        val height = 15
        val colors = IntArray(width * height) { index ->
            grayPixel(when (index % width) {
                in 0..11 -> 24
                in 12..23 -> 214
                else -> 222
            })
        }
        val original = colors.copyOf()

        val trace = traceLineAlpha(colors, width, height)

        for (row in 1 until height - 1) {
            val columns = (0 until width).filter { trace[row * width + it] > 0 }
            assertEquals("row $row columns $columns", 1, columns.size)
            assertTrue(columns.single() in 11..12)
        }
        assertArrayEquals(original, colors)
    }

    @Test fun traceLinesFindColorBoundariesAtTheSameBrightness() {
        val width = 21
        val height = 16
        val colors = IntArray(width * height) { index ->
            // Both colors convert to 61 with the sketch's grayscale weights.
            if (index / width < 8) 0xffcc0000.toInt() else 0xff006800.toInt()
        }

        val trace = traceLineAlpha(colors, width, height)

        for (column in 1 until width - 1) {
            val rows = (0 until height).filter { trace[it * width + column] > 0 }
            assertEquals("column $column rows $rows", 1, rows.size)
            assertTrue(rows.single() in 7..8)
        }
    }

    @Test fun traceLinesLeaveFlatAreasAndSmallToneVariationsTransparent() {
        val width = 21
        val height = 17
        val colors = IntArray(width * height) { grayPixel(100 + it % 5) }

        assertArrayEquals(IntArray(colors.size), traceLineAlpha(colors, width, height))
    }

    @Test fun mainFeatureTraceIgnoresTinyHighContrastMarksAndFineTexture() {
        val width = 240
        val height = 240
        val colors = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val base = if (x in 65..174 && y in 65..174) 45 else 205
            val texture = if ((x + y) % 2 == 0) 12 else -12
            grayPixel(if (x in 20..21 && y in 20..21) 0 else base + texture)
        }
        val trace = traceLineAlpha(colors, width, height)
        assertTrue((65..175).any { x -> trace[65 * width + x] > 0 })
        assertTrue(trace.count { it > 0 } in 300..650)
        assertTrue((12..30).all { y -> (12..30).all { x -> trace[y * width + x] == 0 } })
        assertTrue((85..150).all { y -> (85..150).all { x -> trace[y * width + x] == 0 } })
    }

    @Test fun mainFeatureTraceKeepsSeparateProminentInteriorFeatures() {
        val width = 240
        val height = 160
        val colors = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            grayPixel(when {
                x in 70..98 && y in 45..54 -> 50
                x in 142..170 && y in 45..54 -> 50
                x in 100..145 && y in 100..106 -> 80
                else -> 190
            })
        }
        val trace = traceLineAlpha(colors, width, height)
        for ((left, right, top) in listOf(Triple(70, 98, 45), Triple(142, 170, 45), Triple(100, 145, 100))) {
            assertTrue((top - 2..top + 2).any { y -> (left..right).count { x -> trace[y * width + x] > 0 } >= 15 })
        }
    }

    @Test fun brushFootprintMatchesMarkSizeAndNibShape() {
        val ballpoint = brushFootprint(BrushTool.Ballpoint, 0.009f, 1000f, 1f)
        assertEquals(9f, ballpoint.width, 0.001f)
        assertEquals(9f, ballpoint.height, 0.001f)
        assertEquals(0f, ballpoint.angle, 0f)

        val tattoo = brushFootprint(BrushTool.Tattoo, 0.01f, 1000f, 2f)
        assertEquals(18f, tattoo.width, 0.001f)

        val fountain = brushFootprint(BrushTool.Fountain, 0.01f, 1000f, 1f)
        assertEquals(14.5f, fountain.width, 0.001f)
        assertEquals(3.48f, fountain.height, 0.001f)
        assertEquals(-42f, fountain.angle, 0f)

        val marker = brushFootprint(BrushTool.Marker, 0.01f, 1000f, 1f)
        assertEquals(26.5f, marker.width, 0.001f)
        assertEquals(12.72f, marker.height, 0.001f)
        assertEquals(-58f, marker.angle, 0f)

        val highlighter = brushFootprint(BrushTool.Highlighter, 0.01f, 1000f, 1f)
        assertEquals(41f, highlighter.width, 0.001f)
        assertEquals(15.17f, highlighter.height, 0.001f)
        assertEquals(78f, highlighter.angle, 0f)
    }

    @Test fun undoStopsCleanlyWhenTheLayerHasNoInk() {
        assertNull(removeLastStroke(emptyList(), BASE_LAYER_ID))
        assertNull(removeLastStroke(listOf(first.copy(layerId = "guide")), BASE_LAYER_ID))
    }

    @Test fun undoRemovesOnlyTheNewestStrokeOnTheActiveLayer() {
        val older = first.copy(layerId = "ink")
        val other = second.copy(layerId = "guide")
        val newer = second.copy(layerId = "ink")

        val (remaining, entry) = requireNotNull(removeLastStroke(listOf(older, other, newer), "ink"))

        assertEquals(listOf(older, other), remaining)
        assertEquals(2, entry.index)
        assertEquals(newer, entry.value)

        val (stillInked, olderEntry) = requireNotNull(removeLastStroke(remaining, "ink"))
        assertEquals(listOf(other), stillInked)
        assertEquals(0, olderEntry.index)
        assertEquals(older, olderEntry.value)
        assertNull(removeLastStroke(stillInked, "ink"))
    }

    @Test fun redoKeepsTheStrokeInsideTheInkList() {
        assertEquals(listOf(first, second), insertRedoStroke(listOf(first), IndexedValue(1, second)))
        assertEquals(listOf(first, second), insertRedoStroke(listOf(first), IndexedValue(99, second)))
        assertEquals(listOf(second, first), insertRedoStroke(listOf(first), IndexedValue(-1, second)))
    }

    @Test fun newDraftsStartAtOriginalFullTraceDetail() {
        assertEquals(DEFAULT_TRACE_DETAIL, Draft().traceDetail, 0f)
        assertEquals(1f, traceDetailLevel(Draft().traceDetail), 0f)
        assertEquals(MAX_TRACE_DETAIL_LEVEL, traceDetailLevel(1f), 0.0001f)
    }

    @Test fun legacyFullTraceDetailMigratesToTheStartingSetting() {
        assertEquals(DEFAULT_TRACE_DETAIL, traceDetailFromStorage(1f, 0), 0f)
        assertEquals(0.5f, traceDetailFromStorage(0.5f, 0), 0f)
        assertEquals(DEFAULT_TRACE_DETAIL, traceDetailFromStorage(Float.NaN, 0), 0f)
        assertEquals(1f, traceDetailFromStorage(1f, TRACE_DETAIL_STORAGE_VERSION), 0f)
    }

    @Test fun raisingTraceDetailAboveStartAddsFinerLines() {
        val width = 200
        val height = 160
        val colors = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            grayPixel(if (x in 95..99 && y in 75..79) 30 else 205)
        }

        val atStart = traceLineAlpha(colors, width, height, detail = DEFAULT_TRACE_DETAIL)
        val detailed = traceLineAlpha(colors, width, height, detail = 1f)

        assertTrue((72..84).all { y -> (91..105).all { x -> atStart[y * width + x] == 0 } })
        assertTrue((72..84).any { y -> (91..105).count { x -> detailed[y * width + x] > 0 } >= 4 })
    }

    @Test fun lowerTraceDetailHidesSmallFeatures() {
        val width = 200
        val height = 160
        val colors = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            grayPixel(if (x in 95..104 && y in 75..84) 30 else 205)
        }

        val coarse = traceLineAlpha(colors, width, height, detail = 0f)
        val detailed = traceLineAlpha(colors, width, height, detail = 1f)

        assertArrayEquals(IntArray(colors.size), coarse)
        assertTrue(detailed.count { it > 0 } > 0)
    }

    @Test fun hidingTraceLinesRestoresThePreviousReference() {
        val photo = Draft(hasPhoto = true)
        val sketch = photo.copy(sketch = true, sketchWeight = 1.75f)

        assertEquals(ReferenceMode.Photo, photo.referenceMode)
        assertEquals(ReferenceMode.Sketch, sketch.referenceMode)
        for (draft in listOf(photo, sketch)) {
            val trace = draft.copy(traceLines = true)
            assertEquals(ReferenceMode.Trace, trace.referenceMode)
            assertEquals(draft, trace.copy(traceLines = false))
        }
    }

    private fun grayPixel(tone: Int): Int =
        0xff000000.toInt() or (tone shl 16) or (tone shl 8) or tone

    @Test fun sketchThicknessSnapsToQuarterSteps() {
        assertEquals(0.25f, quantizeSketchWeight(0.26f), 0f)
        assertEquals(0.50f, quantizeSketchWeight(0.6f), 0f)
        assertEquals(2f, quantizeSketchWeight(2f), 0f)
        assertEquals(4f, quantizeSketchWeight(8f), 0f)
    }

    @Test fun quarterStepsChangeTheRenderedEdgeOfALine() {
        val line = intArrayOf(255, 255, 0, 255, 255)
        val radii = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        val tones = radii.map { radius -> thickenSketch(line, 5, 1, radius)[1] }
        assertEquals(listOf(255, 191, 128, 64, 0), tones)
    }

    @Test fun thickerSketchExpandsDarkLinesWithClippedEdges() {
        val seed = intArrayOf(255, 12, 255, 255, 255, 255, 255, 255)
        assertArrayEquals(seed, thickenSketch(seed, 4, 2, 0))
        assertArrayEquals(intArrayOf(12, 12, 12, 255, 12, 12, 12, 255), thickenSketch(seed, 4, 2, 1))
    }

    @Test fun visibleInkHonorsLayerOrderAndOmitsHiddenInk() {
        val front = first.copy(layerId = "front")
        val hidden = second.copy(layerId = "hidden")
        val draft = Draft(strokes = listOf(front, hidden, second),
            layers = listOf(InkLayer(BASE_LAYER_ID, "Ink"), InkLayer("hidden", "Hidden", false), InkLayer("front", "Front")))
        val pending = first.copy(tool = BrushTool.Graphite)
        assertEquals(listOf(second, pending, front), draft.visibleInk(pending))
        assertEquals(listOf(front, second), draft.recordedInk(0))
        assertEquals(listOf(second), draft.recordedInk(1))
    }

    @Test fun replayRetainsBrushAndPressureOnPartialStroke() {
        val stroke = first.copy(tool = BrushTool.Fountain, points = listOf(Dot(0f, 0f, 0.25f), Dot(1f, 1f, 0.8f)))
        assertEquals(listOf(stroke.copy(points = stroke.points.take(1))), inkFrame(listOf(stroke), 1))
    }

    @Test fun appendingLivePointsKeepsEarlierPreviewsAtTheirOriginalLength() {
        val points = first.points.take(1).toMutableList()
        val preview = StrokePointPrefix(points)
        points.add(first.points.last())

        assertEquals(first.points.take(1), preview)
        assertEquals(first.points, StrokePointPrefix(points))
    }

    @Test fun smudgeMovesExistingPigmentAcrossTransparentPixels() {
        val edge = 12
        val pixels = IntArray(edge * edge)
        val blue = 0xff1265ee.toInt()
        pixels[5 * edge + 3] = blue
        pixels[0] = 0xffe03445.toInt()
        val path = listOf(Dot(3f / edge, 5f / edge), Dot(7f / edge, 5f / edge))

        dragInkPixels(pixels, edge, path, radius = 2.5f, strength = 1f, tool = BrushTool.Smudge)

        val draggedInk = pixels[5 * edge + 6]
        assertTrue(draggedInk ushr 24 > 0)
        assertEquals(blue and 0x00ffffff, draggedInk and 0x00ffffff)
        assertEquals(0xffe03445.toInt(), pixels[0])
        val blank = IntArray(pixels.size)
        dragInkPixels(blank, edge, path, radius = 2.5f, strength = 1f, tool = BrushTool.Smudge)
        assertArrayEquals(IntArray(blank.size), blank)
    }

    @Test fun smearCarriesInkFurtherAlongTheDragWithLessSideSpread() {
        val edge = 28
        val seed = IntArray(edge * edge)
        val blue = 0xff1265ee.toInt()
        for (row in 10..16) for (column in 4..7) seed[row * edge + column] = blue
        val path = listOf(Dot(5f / edge, 13f / edge), Dot(19f / edge, 13f / edge))
        val smudged = seed.copyOf()
        val smeared = seed.copyOf()
        val blank = IntArray(seed.size)

        dragInkPixels(smudged, edge, path, radius = 4f, strength = 1f, tool = BrushTool.Smudge)
        dragInkPixels(smeared, edge, path, radius = 4f, strength = 1f, tool = BrushTool.Smear)
        dragInkPixels(blank, edge, path, radius = 4f, strength = 1f, tool = BrushTool.Smear)

        val center = 13 * edge + 18
        val outsideStreak = 16 * edge + 9
        assertTrue(smeared[center] ushr 24 > smudged[center] ushr 24)
        assertTrue(smudged[outsideStreak] ushr 24 > 0)
        assertEquals(0, smeared[outsideStreak])
        assertArrayEquals(IntArray(seed.size), blank)
    }

    @Test fun extendingAnInkDragMatchesReplayingItInOnePass() {
        val edge = 12
        val seed = IntArray(edge * edge)
        seed[6 * edge + 2] = 0xff34a197.toInt()
        val points = listOf(Dot(2f / edge, 0.5f), Dot(5f / edge, 0.5f), Dot(8f / edge, 0.5f))

        for (tool in listOf(BrushTool.Smudge, BrushTool.Smear)) {
            val full = seed.copyOf()
            dragInkPixels(full, edge, points, radius = 2.5f, strength = 0.9f, tool = tool)
            val preview = seed.copyOf()
            dragInkPixels(preview, edge, points.take(2), radius = 2.5f, strength = 0.9f, tool = tool)
            dragInkPixels(preview, edge, points, radius = 2.5f, strength = 0.9f, tool = tool, firstSegment = 2)

            assertArrayEquals(full, preview)
        }
    }

    @Test fun croppedInkDragMatchesFullLayerAtTheCanvasEdge() {
        val edge = 48
        val seed = IntArray(edge * edge) { index -> if (index % 5 == 0) 0 else 0xff345600.toInt() or (index % 256) }
        val points = listOf(Dot(0.9f, 0.9f), Dot(0f, 0.10f), Dot(0.06f, 0.16f), Dot(0.04f, 0.22f))
        val bounds = inkDragBounds(points, edge, reach = 4, firstSegment = 2)
        assertEquals(0, bounds.left)
        assertTrue(bounds.width < edge)
        assertTrue(bounds.height < edge)

        for (tool in listOf(BrushTool.Smudge, BrushTool.Smear)) {
            val full = seed.copyOf()
            dragInkPixels(full, edge, points, radius = 4f, strength = 0.9f, tool = tool, firstSegment = 2)

            val crop = IntArray(bounds.width * bounds.height)
            for (row in 0 until bounds.height) {
                val offset = (bounds.top + row) * edge + bounds.left
                seed.copyInto(crop, row * bounds.width, offset, offset + bounds.width)
            }
            dragInkPixels(crop, edge, points, radius = 4f, strength = 0.9f, tool = tool, firstSegment = 2, bounds = bounds)

            val recombined = seed.copyOf()
            for (row in 0 until bounds.height) {
                val offset = row * bounds.width
                crop.copyInto(recombined, (bounds.top + row) * edge + bounds.left, offset, offset + bounds.width)
            }
            assertArrayEquals(full, recombined)
        }
    }

    @Test fun smallLiveInkDragTouchesOnlyTheLatestPartOfALargeLayer() {
        val edge = 1024
        val points = listOf(Dot(0f, 0f), Dot(500f / edge, 500f / edge), Dot(511f / edge, 505f / edge))

        val bounds = inkDragBounds(points, edge, reach = 15, firstSegment = 2)

        assertEquals(44 * 38, bounds.width * bounds.height)
    }
}
