package com.dronesurvey.app.ui.mission

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.ReviewCopies
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.OrbitView
import com.dronesurvey.core.ReviewBounds
import com.dronesurvey.core.ReviewChoices
import com.dronesurvey.core.ReviewLayerKind
import com.dronesurvey.core.ReviewPackage
import com.dronesurvey.core.ReviewRender
import com.dronesurvey.core.ReviewScale
import com.dronesurvey.core.ReviewTab
import com.dronesurvey.core.ReviewWords
import com.dronesurvey.core.Splats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Models on the phone (Astra pack 08 part 4, A01-A04 and A07): open a review copy made on the PC and look at it. A centre
 * sheet like every other, so Return home, Stop, Land, Confirm landing, the warnings and the battery stay in sight; the
 * screen that shows it opens it on the ground only and closes it the moment the drone is not on the ground. Looking only:
 * nothing here plans, flies or talks to the drone. Display only: reading and drawing are in core (ReviewPackage,
 * ReviewRender) and [ReviewCopies].
 */
@Composable
fun ReviewSheet(modifier: Modifier, state: ReviewCopies.State, onChoose: () -> Unit, onCloseCopy: () -> Unit, onClose: () -> Unit) {
    when (state) {
        is ReviewCopies.State.Open -> OpenCopy(modifier, state, onChoose, onCloseCopy, onClose)
        else -> MSheet("Models", onClose, modifier.testTag("review-panel"), icon = MIcons.Cube, tag = "ON THE GROUND") {
            when (state) {
                is ReviewCopies.State.Opening -> { MNote("Reading ${state.name}…", "Big copies take a few seconds; the points are thinned for the phone.", Modifier.testTag("review-opening")); Gap(8.dp) }
                is ReviewCopies.State.Failed -> { MNote(state.message, tone = MTone.CAUTION, modifier = Modifier.testTag("review-message")); Gap(8.dp) }
                else -> {}
            }
            MTile(MIcons.Import, "Open review copy", "A .dsreview file from the planner's Models › Phone review copy",
                Modifier.fillMaxWidth().testTag("review-pick"), accent = true, chevron = true, onClick = onChoose)
            Gap(8.dp)
            Text("Looking only: a review copy has no mission or flight controls, and nothing in it changes the drone.",
                color = LocalPalette.current.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OpenCopy(modifier: Modifier, open: ReviewCopies.State.Open, onChoose: () -> Unit, onCloseCopy: () -> Unit, onClose: () -> Unit) {
    val copy = open.copy
    // A01 first: what this copy is and what it holds, then the viewer
    var viewing by remember(open) { mutableStateOf(false) }
    var tab by remember(open) { mutableStateOf(ReviewChoices.firstTab(copy)) }
    // the angle, colours and swipe choices outlive a tab switch, so turning back to Points keeps the view
    val looks = remember(open) { Looks() }
    if (!viewing) {
        Summary(modifier, open, onOpen = { viewing = true }, onChoose = onChoose, onCloseCopy = onCloseCopy, onClose = onClose)
        return
    }
    MSheet(copy.info.name, onClose, modifier.testTag("review-panel"), icon = MIcons.Cube, tag = "ON THE GROUND") {
        Row(Modifier.fillMaxWidth().height(176.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1.35f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(LocalPalette.current.base)) {
                when (tab) {
                    ReviewTab.POINTS -> PointsView(copy, looks.points)
                    ReviewTab.GROUND -> GroundView(copy, open.overheads, looks.ground)
                    ReviewTab.COMPARE -> CompareView(copy, open.overheads, looks.compare)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TabRow(ReviewChoices.tabs(copy), tab) { tab = it }
                Gap(6.dp)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    when (tab) {
                        ReviewTab.POINTS -> PointsSide(copy, looks.points)
                        ReviewTab.GROUND -> GroundSide(copy, looks.ground) { tab = if (copy.pointLayer != null) ReviewTab.POINTS else ReviewTab.COMPARE }
                        ReviewTab.COMPARE -> CompareSide(copy, looks.compare)
                    }
                    Gap(6.dp)
                    MButton("Back to copy", Modifier.fillMaxWidth().testTag("review-back"), icon = MIcons.Left) { viewing = false }
                }
            }
        }
    }
}

// ---------------- A01: the copy before opening ----------------

@Composable
private fun Summary(modifier: Modifier, open: ReviewCopies.State.Open, onOpen: () -> Unit, onChoose: () -> Unit, onCloseCopy: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val copy = open.copy; val info = copy.info
    MSheet("Open review copy", onClose, modifier.testTag("review-panel"), icon = MIcons.Cube, tag = "ON THE GROUND",
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton("Close copy", Modifier.weight(1f).testTag("review-close-copy"), onClick = onCloseCopy)
                MButton("Other file", Modifier.weight(1f).testTag("review-other"), icon = MIcons.Import, onClick = onChoose)
                MButton("Open", Modifier.weight(1.3f).testTag("review-open"), kind = MKind.PRIMARY, icon = MIcons.Cube, onClick = onOpen)
            }
        }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // a flat preview from straight above: the first picture, or the points
            val preview = copy.layers.firstOrNull { it.kind == ReviewLayerKind.IMAGE && it.id in open.overheads }
                ?: copy.layers.firstOrNull { it.id in open.overheads }
            Box(Modifier.width(200.dp).height(130.dp).clip(RoundedCornerShape(8.dp)).background(p.base)) {
                preview?.let { l -> open.overheads[l.id]?.let { FittedPicture(it, Modifier.fillMaxSize()) } }
                Chip("Preview", Modifier.align(Alignment.TopStart).padding(6.dp))
            }
            Column(Modifier.weight(1f)) {
                com.dronesurvey.app.ui.CutText(info.name, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("review-name"))
                com.dronesurvey.app.ui.CutText(listOfNotNull(info.createdBy.takeIf { it.isNotBlank() }, info.createdAt.take(10).takeIf { it.isNotBlank() }, "Read-only").joinToString(" / "),
                    color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Gap(4.dp)
                com.dronesurvey.app.ui.CutText(copy.layers.joinToString(", ") { ReviewChoices.label(it) }, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("review-layers"))
                Text("No mission or flight controls", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(ReviewWords.scaleLine(info.scale), color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("review-scale"))
                ReviewWords.sizeLine(info)?.let { Text(it, color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("review-size")) }
            }
        }
        if (info.hasLocation) { Gap(8.dp); MNote("Location included", "Keep this copy private.", tone = MTone.CAUTION, icon = MIcons.Lock, modifier = Modifier.testTag("review-location")) }
        if (copy.problems.isNotEmpty()) { Gap(8.dp); MNote("Some layers couldn't be read", copy.problems.joinToString("\n"), tone = MTone.CAUTION, modifier = Modifier.testTag("review-problems")) }
        if (info.findingsCount > 0) { Gap(8.dp); MNote("Notes left out", "This copy has notes this version of the app doesn't show yet.") }
    }
}

// ---------------- A02/A03: the points ----------------

private class PointsLook { var byHeight by mutableStateOf(false); var size by mutableIntStateOf(2); var view by mutableStateOf(OrbitView.DEFAULT) }
private class GroundLook { var view by mutableStateOf(OrbitView.DEFAULT) }
private class CompareLook { var left by mutableStateOf<String?>(null); var right by mutableStateOf<String?>(null); var single by mutableStateOf<String?>(null); var divider by mutableFloatStateOf(0.5f) }

private class Looks { val points = PointsLook(); val ground = GroundLook(); val compare = CompareLook() }

@Composable
private fun BoxScope.PointsView(copy: ReviewPackage, l: PointsLook) {
    val pts = copy.pointLayer?.let { copy.points[it.id] } ?: return
    val splats = remember(pts, l.byHeight) { ReviewRender.pointSplats(pts, l.byHeight) }
    OrbitViewer(splats, copy.info.bounds, l.size, l.view, { l.view = it }, Modifier.fillMaxSize().testTag("review-points-view"))
    Chip(if (l.byHeight) "Color by height" else "Photo colors", Modifier.padding(6.dp))
}

@Composable
private fun PointsSide(copy: ReviewPackage, l: PointsLook) {
    val p = LocalPalette.current
    val pts = copy.pointLayer?.let { copy.points[it.id] } ?: return
    Text(if (l.byHeight) "Color by height" else "Photo colors", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Text(if (l.byHeight) "Blue is low. Pink is high." else "Drag to turn, pinch to zoom, two fingers to move.", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Gap(6.dp)
    MNote("Reduced sample", ReviewWords.pointsLine(pts) + ". Visible surfaces only.", tone = MTone.OK, modifier = Modifier.testTag("review-sample"))
    Gap(6.dp)
    MButton(if (l.byHeight) "Photo colors" else "Color by height", Modifier.fillMaxWidth().testTag("review-colors")) { l.byHeight = !l.byHeight }
    Gap(6.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MButton("Dots: ${listOf("", "Small", "Medium", "Large")[l.size]}", Modifier.weight(1f).testTag("review-dots")) { l.size = l.size % 3 + 1 }
        MButton("Reset view", Modifier.weight(1f).testTag("review-reset")) { l.view = OrbitView.DEFAULT }
    }
}

// ---------------- ground, or A07 when there is none ----------------

@Composable
private fun BoxScope.GroundView(copy: ReviewPackage, overheads: Map<String, Bitmap>, l: GroundLook) {
    val gl = copy.groundLayer
    if (gl == null) {
        // A07: photos only; the ground under the trees isn't in the copy, so nothing stands in for it
        val photo = copy.layers.firstOrNull { it.kind == ReviewLayerKind.IMAGE && it.id in overheads } ?: copy.layers.firstOrNull { it.kind == ReviewLayerKind.POINTS && it.id in overheads }
        photo?.let { overheads[it.id]?.let { b -> FittedPicture(b, Modifier.fillMaxSize()) } }
        Chip("Photos only" + (photo?.date?.take(4)?.let { " · $it" } ?: ""), Modifier.padding(6.dp))
        return
    }
    val g = copy.ground[gl.id] ?: return
    val splats = remember(g) { ReviewRender.groundSplats(g) }
    OrbitViewer(splats, copy.info.bounds, 1, l.view, { l.view = it }, Modifier.fillMaxSize().testTag("review-ground-view"))
    Chip(ReviewChoices.label(gl), Modifier.padding(6.dp))
}

@Composable
private fun GroundSide(copy: ReviewPackage, l: GroundLook, onKeepViewing: () -> Unit) {
    val p = LocalPalette.current
    val gl = copy.groundLayer
    if (gl == null) {
        Text("No ground layer", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("review-no-ground"))
        Text("Treetops or roofs hide the ground here. The photo model can't show what is below them.", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        Text("Add lidar or a terrain grid on the PC, then copy the updated file here.", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Gap(6.dp)
        MButton(if (copy.pointLayer != null) "Keep viewing points" else "Keep viewing photos", Modifier.fillMaxWidth().testTag("review-keep-viewing"), kind = MKind.PRIMARY, onClick = onKeepViewing)
        return
    }
    val g = copy.ground[gl.id] ?: return
    Text("Bare ground", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Text(listOfNotNull(gl.source.takeIf { it.isNotBlank() }, gl.date).joinToString(" · ").ifBlank { ReviewChoices.label(gl) },
        color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    ReviewWords.gapLine(g)?.let { Gap(6.dp); MNote("Gaps stay empty", it, tone = MTone.CAUTION, modifier = Modifier.testTag("review-gaps")) }
    if (!gl.aligned) { Gap(6.dp); MNote("Not lined up", "This ground wasn't lined up with the photos on the PC, so it is only shown alone.", tone = MTone.CAUTION) }
    Gap(6.dp)
    MButton("Reset view", Modifier.fillMaxWidth().testTag("review-ground-reset")) { l.view = OrbitView.DEFAULT }
}

// ---------------- A04: swipe between lined-up layers ----------------

@Composable
private fun BoxScope.CompareView(copy: ReviewPackage, overheads: Map<String, Bitmap>, c: CompareLook) {
    val pair = ReviewChoices.swipePair(copy)
    val scale = copy.info.scale
    if (pair == null) {
        val id = c.single ?: copy.layers.firstOrNull { it.id in overheads }?.id ?: return
        overheads[id]?.let { FittedPicture(it, Modifier.fillMaxSize().testTag("review-single")) }
        copy.layer(id)?.let { Chip(ReviewChoices.label(it), Modifier.padding(6.dp)) }
        ScaleBar(copy.info.bounds, scale)
        return
    }
    val left = c.left ?: pair.first; val right = c.right ?: pair.second
    val lb = overheads[left]; val rb = overheads[right]
    if (lb == null || rb == null) return
    SwipePictures(lb, rb, c.divider, { c.divider = it }, Modifier.fillMaxSize().testTag("review-swipe"))
    copy.layer(left)?.let { Chip(ReviewChoices.label(it), Modifier.padding(6.dp)) }
    copy.layer(right)?.let { Chip(ReviewChoices.label(it), Modifier.align(Alignment.TopEnd).padding(6.dp)) }
    ScaleBar(copy.info.bounds, scale)
}

@Composable
private fun CompareSide(copy: ReviewPackage, c: CompareLook) {
    val p = LocalPalette.current
    val pair = ReviewChoices.swipePair(copy)
    if (pair == null) {
        val id = c.single ?: copy.layers.firstOrNull()?.id ?: return
        Text("One layer at a time", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("Swiping needs two layers lined up on the PC. Layers that aren't lined up are only shown alone.", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("review-no-swipe"))
        Gap(6.dp)
        MButton("Show: ${copy.layer(id)?.let { ReviewChoices.label(it) }}", Modifier.fillMaxWidth().testTag("review-show-next")) { c.single = ReviewChoices.nextAny(copy, id) }
        return
    }
    val left = c.left ?: pair.first; val right = c.right ?: pair.second
    Text("Drag the divider", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Text("Both layers are lined up, seen from straight above, north up.", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    if (ReviewChoices.differentYears(copy, left, right)) {
        Gap(6.dp); MNote("Different years", "Check for changes over time.", tone = MTone.CAUTION, icon = MIcons.Clock, modifier = Modifier.testTag("review-years"))
    }
    Gap(6.dp)
    MButton("Left: ${copy.layer(left)?.let { ReviewChoices.label(it) }}", Modifier.fillMaxWidth().testTag("review-left")) { c.left = ReviewChoices.nextAligned(copy, left, right) }
    Gap(6.dp)
    MButton("Right: ${copy.layer(right)?.let { ReviewChoices.label(it) }}", Modifier.fillMaxWidth().testTag("review-right")) { c.right = ReviewChoices.nextAligned(copy, right, left) }
}

// ---------------- pieces ----------------

@Composable
private fun TabRow(tabs: List<ReviewTab>, on: ReviewTab, onPick: (ReviewTab) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, p.border, RoundedCornerShape(8.dp)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (t in tabs) {
            val sel = t == on
            Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(6.dp)).background(if (sel) p.accent else Color.Transparent)
                .clickable { onPick(t) }.testTag("review-tab-${t.name.lowercase()}"), contentAlignment = Alignment.Center) {
                Text(t.label, color = if (sel) p.onLight else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Chip(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.85f)).border(1.dp, p.accent, RoundedCornerShape(6.dp))
        .padding(horizontal = 8.dp, vertical = 3.dp)) {
        com.dronesurvey.app.ui.CutText(text, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A scale bar in feet under the fitted picture, only when the copy has a real-world scale ("local" copies get none, and no
 * distances anywhere).
 */
@Composable
private fun BoxScope.ScaleBar(b: ReviewBounds, scale: ReviewScale) {
    val p = LocalPalette.current
    val ft = ReviewWords.scaleBarFt(b.width, scale) ?: return
    var box by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.matchParentSize().onSizeChanged { box = it })
    if (box.width == 0) return
    // the picture fills the box's width or its height, whichever comes first
    val fitW = min(box.width.toFloat(), box.height * (b.width / b.depth).toFloat())
    val barPx = (ft / 3.28084 / b.width * fitW).toFloat()
    val density = LocalDensity.current
    Column(Modifier.align(Alignment.BottomStart).padding(6.dp).testTag("review-scale-bar").clip(RoundedCornerShape(6.dp))
        .background(p.base.copy(alpha = 0.85f)).padding(horizontal = 6.dp, vertical = 3.dp)) {
        Text(if (scale == ReviewScale.APPROXIMATE) "about $ft ft" else "$ft ft", color = p.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.width(with(density) { barPx.toDp() }).height(3.dp).background(p.text))
    }
}

/** A bitmap fitted inside the box, keeping its shape, smooth enough to read. */
@Composable
private fun FittedPicture(b: Bitmap, modifier: Modifier) {
    val img = remember(b) { b.asImageBitmap() }
    Image(img, null, modifier, contentScale = ContentScale.Fit, filterQuality = FilterQuality.Low)
}

/** Two pictures of the same bounds in the same place; left of the divider shows [left], right shows [right]. */
@Composable
private fun SwipePictures(left: Bitmap, right: Bitmap, divider: Float, onDivider: (Float) -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val li = remember(left) { left.asImageBitmap() }; val ri = remember(right) { right.asImageBitmap() }
    val move by androidx.compose.runtime.rememberUpdatedState(onDivider)
    Canvas(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            move((down.position.x / size.width).coerceIn(0f, 1f))
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.pressed } ?: break
                move((c.position.x / size.width).coerceIn(0f, 1f))
                e.changes.forEach { it.consume() }
            }
        }
    }) {
        val rect = fit(li.width, li.height, size)
        drawFitted(ri, rect)
        val x = size.width * divider
        clipRect(right = x) { drawFitted(li, rect) }
        drawLine(p.text, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
        drawCircle(p.base, 15.dp.toPx(), Offset(x, size.height / 2))
        drawCircle(p.text, 15.dp.toPx(), Offset(x, size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        drawLine(p.accent, Offset(x - 8.dp.toPx(), size.height / 2), Offset(x + 8.dp.toPx(), size.height / 2), strokeWidth = 2.dp.toPx())
    }
}

private fun fit(w: Int, h: Int, box: Size): Pair<Offset, Size> {
    val s = min(box.width / w, box.height / h)
    val sz = Size(w * s, h * s)
    return Offset((box.width - sz.width) / 2, (box.height - sz.height) / 2) to sz
}

private fun DrawScope.drawFitted(img: ImageBitmap, rect: Pair<Offset, Size>) =
    drawImage(img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
        dstOffset = IntOffset(rect.first.x.roundToInt(), rect.first.y.roundToInt()),
        dstSize = IntSize(rect.second.width.roundToInt(), rect.second.height.roundToInt()), filterQuality = FilterQuality.Low)

/**
 * The turnable view (A02/A03): one finger turns round and tilts, two fingers pinch to zoom and move. Drawn in core by a
 * small point renderer at about 1.5 pixels per dp, off the main thread.
 */
@Composable
private fun OrbitViewer(splats: Splats, bounds: ReviewBounds, pointPx: Int, view: OrbitView, onView: (OrbitView) -> Unit, modifier: Modifier) {
    val bg = LocalPalette.current.base.toArgb()
    val density = LocalDensity.current.density
    var box by remember { mutableStateOf(IntSize.Zero) }
    val k = min(1f, 1.5f / density)              // render pixels per screen pixel
    val img by produceState<ImageBitmap?>(null, splats, view, box, pointPx, bg) {
        if (box.width <= 0 || box.height <= 0) return@produceState
        val w = (box.width * k).toInt().coerceAtLeast(16); val h = (box.height * k).toInt().coerceAtLeast(16)
        value = withContext(Dispatchers.Default) {
            val px = ReviewRender.render(splats, bounds, view, w, h, pointPx, bg)
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    val current by androidx.compose.runtime.rememberUpdatedState(view)
    val change by androidx.compose.runtime.rememberUpdatedState(onView)
    Box(modifier.onSizeChanged { box = it }.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var v = current
            while (true) {
                val e = awaitPointerEvent()
                val pressed = e.changes.count { it.pressed }
                if (pressed == 0) break
                v = if (pressed >= 2) { val pan = e.calculatePan(); v.zoomBy(e.calculateZoom()).panBy(pan.x * k, pan.y * k) }
                else { val d = e.changes.first { it.pressed }.positionChange(); v.orbit(d.x / density, d.y / density) }
                change(v)
                e.changes.forEach { it.consume() }
            }
        }
    }) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None) }
    }
}
