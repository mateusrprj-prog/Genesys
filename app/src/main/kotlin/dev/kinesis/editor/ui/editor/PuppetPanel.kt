package dev.kinesis.editor.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kinesis.core.anim.at
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerTree
import dev.kinesis.core.model.Puppet
import dev.kinesis.core.model.PuppetPin
import dev.kinesis.core.model.PuppetPinKind
import dev.kinesis.core.model.defaultPinRadius
import dev.kinesis.core.model.restGrid
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.scene.FrameScene
import dev.kinesis.core.scene.Node2D
import dev.kinesis.editor.R
import dev.kinesis.editor.ui.common.ChoiceChips
import dev.kinesis.editor.ui.common.KeyframeButton
import dev.kinesis.editor.ui.common.LabeledSlider
import dev.kinesis.editor.ui.theme.KColors
import kotlin.math.hypot

/** What the preview overlay edits: pins or grid control points. */
enum class PuppetEditMode { PINS, GRID }

// ---------------------------------------------------------------------------------------- panel page

/**
 * The Puppet page of the layer editor (see [EditPage.PUPPET]): enable the deformation, pick pins
 * or grid, tune the selected pin, and start/stop editing on the preview. The actual dragging
 * happens in [PuppetOverlay], over the preview.
 */
@Composable
fun PuppetPage(vm: EditorViewModel, project: dev.kinesis.core.model.KnsProject, layer: Layer, local: Double) {
    // The overlay lives only while this page is open: leaving the page (or the layer) ends the mode,
    // so the preview never gets stuck with pins and no way to turn them off.
    DisposableEffect(layer.id) { onDispose { if (vm.puppetEditingId.value == layer.id) vm.setPuppetEditing(null) } }
    val puppet = layer.puppet
    val editingId by vm.puppetEditingId.collectAsState()
    val editing = editingId == layer.id
    val mode by vm.puppetMode.collectAsState()
    val selectedPinId by vm.puppetSelectedPin.collectAsState()
    val selectedGrid by vm.puppetSelectedGrid.collectAsState()
    val selectedPin = puppet?.pins?.firstOrNull { it.id == selectedPinId } ?: puppet?.pins?.lastOrNull()
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.puppet_title))
        if (puppet == null) {
            Text(stringResource(R.string.puppet_hint), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
            Button(onClick = { vm.setPuppetEnabled(layer.id, true) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.puppet_enable))
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (editing) R.string.puppet_editing else R.string.puppet_edit), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { vm.setPuppetEditing(if (editing) null else layer.id) }) {
                Text(stringResource(if (editing) R.string.puppet_done else R.string.puppet_edit))
            }
        }
        ChoiceChips(
            listOf(PuppetEditMode.PINS to stringResource(R.string.puppet_mode_pins), PuppetEditMode.GRID to stringResource(R.string.puppet_mode_grid)),
            mode, { vm.setPuppetMode(it) },
        )
        when (mode) {
            PuppetEditMode.PINS -> {
                if (puppet.pins.isEmpty()) {
                    Text(stringResource(R.string.puppet_no_pin), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                } else {
                    ChoiceChips(
                        puppet.pins.mapIndexed { i, p -> p.id to stringResource(R.string.puppet_pin, i + 1) },
                        selectedPin?.id ?: "", { vm.setPuppetSelectedPin(it) },
                    )
                }
                selectedPin?.let { pin ->
                    PinControls(vm, layer, local, pin)
                }
            }
            PuppetEditMode.GRID -> {
                Text(stringResource(R.string.puppet_grid_hint), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                GridSizeRow(stringResource(R.string.puppet_grid_cols), puppet.cols) { vm.puppetSetGridSize(layer.id, it, puppet.rows) }
                GridSizeRow(stringResource(R.string.puppet_grid_rows), puppet.rows) { vm.puppetSetGridSize(layer.id, puppet.cols, it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { vm.puppetResetGrid(layer.id) }) { Text(stringResource(R.string.puppet_reset_grid)) }
                    Spacer(Modifier.weight(1f))
                    selectedGrid?.let { index ->
                        val anim = puppet.grid.getOrNull(index)
                        val hasKey = (anim?.keyframeIndexAt(local) ?: -1) >= 0
                        KeyframeButton(
                            hasKey = hasKey, animated = anim?.isAnimated == true,
                            contentDescription = stringResource(if (hasKey) R.string.puppet_keyframe_remove else R.string.puppet_keyframe),
                            onClick = { vm.puppetToggleGridKeyframe(layer.id, index) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { vm.setPuppetEditing(null); vm.setPuppetEnabled(layer.id, false) }) {
            Text(stringResource(R.string.puppet_remove), color = KColors.Keyframe)
        }
    }
}

@Composable
private fun PinControls(vm: EditorViewModel, layer: Layer, local: Double, pin: PuppetPin) {
    val id = layer.id
    val hasKey = pin.offset.keyframeIndexAt(local) >= 0
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.puppet_pin_stiffness),
                style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary, modifier = Modifier.weight(1f),
            )
            Switch(
                checked = pin.isStiffness,
                onCheckedChange = { on -> vm.puppetSetPinKind(id, pin.id, if (on) PuppetPinKind.STIFFNESS else PuppetPinKind.DEFORM) },
                colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent),
            )
        }
        if (pin.isStiffness) Text(stringResource(R.string.puppet_pin_stiffness_hint), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
        LabeledSlider(
            stringResource(R.string.puppet_radius), pin.radius, 10f..2000f,
            { v -> vm.puppetSetPinRadius(id, pin.id, v, "puppet-radius:$id:${pin.id}") }, { vm.endGesture() },
            suffix = " px", min = 10f, max = 4000f,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyframeButton(
                hasKey = hasKey, animated = pin.offset.isAnimated,
                contentDescription = stringResource(if (hasKey) R.string.puppet_keyframe_remove else R.string.puppet_keyframe),
                onClick = { vm.puppetTogglePinKeyframe(id, pin.id) },
                onLongClick = if (pin.offset.isAnimated) ({ vm.puppetClearPinKeyframes(id, pin.id) }) else null,
            )
            Text(
                stringResource(if (pin.offset.isAnimated) R.string.puppet_animated else R.string.puppet_keyframe),
                style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { vm.setPuppetSelectedPin(null); vm.puppetRemovePin(id, pin.id) }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.puppet_remove_pin), tint = KColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun GridSizeRow(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary, modifier = Modifier.weight(1f))
        IconButton(onClick = { onChange(value - 1) }, enabled = value > 1, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.Remove, "-")
        }
        Text("$value", fontSize = 16.sp, color = KColors.TextPrimary, modifier = Modifier.width(28.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton(onClick = { onChange(value + 1) }, enabled = value < Puppet.MAX_CELLS, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.Add, "+")
        }
    }
}

// ---------------------------------------------------------------------------------------- preview overlay

/**
 * Pins and the warp grid over the preview, while puppet editing is on for a layer. Tap the layer
 * to add a pin, drag a pin (or a grid point) to deform it — the GL preview follows live, because
 * every drag writes the layer through the view model.
 *
 * The overlay sits above the viewport canvas; while it is active the viewport's own gestures are
 * suspended (see Viewport), so a pin drag never moves the layer itself.
 */
@Composable
fun PuppetOverlay(
    vm: EditorViewModel,
    project: dev.kinesis.core.model.KnsProject,
    scene: FrameScene,
    geometry: SceneGeometry,
    toView: (Vec2) -> Offset,
    toComp: (Offset) -> Vec2,
    viewScale: Float,
    modifier: Modifier = Modifier,
) {
    val editingId by vm.puppetEditingId.collectAsState()
    val mode by vm.puppetMode.collectAsState()
    val selectedPinId by vm.puppetSelectedPin.collectAsState()
    val selectedGrid by vm.puppetSelectedGrid.collectAsState()
    val layer = editingId?.let { LayerTree.find(project, it) }
    val puppet = layer?.puppet
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val handlePx = with(density) { 28.dp.toPx() }
    if (layer == null || puppet == null) return
    val node = geometry.findNode(scene, layer.id) as? Node2D ?: return
    val rect = geometry.localBounds(node) ?: return
    val local = scene.time - LayerTree.containerOffset(project, layer.id) - layer.start
    val inv = node.matrix.inverse() ?: return
    fun toLocal(comp: Vec2) = inv.apply(comp)
    fun toScreen(localPt: Vec2) = toView(node.matrix.apply(localPt))

    // Current (deformed) positions, in layer-local pixels (stiffness pins never move: the
    // renderer forces their offset to zero, so the overlay does the same).
    fun pinOffset(pin: PuppetPin) = if (pin.isStiffness) Vec2.ZERO else pin.offset.at(local)
    val pinNow = puppet.pins.map { it to Vec2(it.x, it.y) + pinOffset(it) }
    val restGrid = puppet.restGrid(rect.left, rect.top, rect.right, rect.bottom)
    val gridNow = restGrid.mapIndexed { i, rest -> rest + (puppet.grid.getOrNull(i)?.at(local) ?: Vec2.ZERO) }

    Box(modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(layer.id, mode) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        // Fresh layer and time at touch-down: the block keeps the values from when
                        // it was created, and the playhead may have moved since.
                        val fresh = LayerTree.find(vm.current, layer.id)
                        val freshPuppet = fresh?.puppet ?: return@awaitEachGesture
                        val t = vm.time.value - LayerTree.containerOffset(vm.current, layer.id) - layer.start
                        val freshPinNow = freshPuppet.pins.map { it to Vec2(it.x, it.y) + (if (it.isStiffness) Vec2.ZERO else it.offset.at(t)) }
                        val freshGridNow = restGrid.mapIndexed { i, rest -> rest + (freshPuppet.grid.getOrNull(i)?.at(t) ?: Vec2.ZERO) }
                        val downComp = toComp(down.position)
                        val downLocal = toLocal(downComp)
                        val hitR = handlePx / viewScale
                        // What the finger grabbed (pins mode: a pin; grid mode: a grid point).
                        val pinHit = if (mode == PuppetEditMode.PINS) {
                            freshPinNow.withIndex().minByOrNull { (_, pair) -> hypot(pair.second.x - downLocal.x, pair.second.y - downLocal.y) }
                                ?.takeIf { (_, pair) -> hypot(pair.second.x - downLocal.x, pair.second.y - downLocal.y) <= hitR }
                        } else null
                        val gridHit = if (mode == PuppetEditMode.GRID) {
                            freshGridNow.withIndex().minByOrNull { (_, p) -> hypot(p.x - downLocal.x, p.y - downLocal.y) }
                                ?.takeIf { (_, p) -> hypot(p.x - downLocal.x, p.y - downLocal.y) <= hitR }
                        } else null
                        val key = "puppet:${layer.id}:${System.nanoTime()}"
                        var pan = Offset.Zero
                        var moved = false
                        // Offsets at the start of the drag (the drag adds to them, it does not replace them).
                        val pinStart = pinHit?.let { freshPuppet.pins[it.index].offset.at(t) }
                        val gridStart = gridHit?.let { freshPuppet.grid.getOrNull(it.index)?.at(t) ?: Vec2.ZERO }
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                            pan += event.calculatePan()
                            if (!moved && pan.getDistance() > touchSlop) {
                                moved = true
                                pinHit?.let { vm.setPuppetSelectedPin(freshPuppet.pins[it.index].id) }
                                gridHit?.let { vm.setPuppetSelectedGrid(it.index) }
                            }
                            if (moved) {
                                val dLocal = inv.applyVector(Vec2(pan.x / viewScale, pan.y / viewScale))
                                pinHit?.let { (i, _) ->
                                    val pin = freshPuppet.pins[i]
                                    if (!pin.isStiffness) vm.puppetMovePin(layer.id, pin.id, (pinStart ?: Vec2.ZERO) + dLocal, key)
                                }
                                gridHit?.let { (i, _) -> vm.puppetMoveGridPoint(layer.id, i, (gridStart ?: Vec2.ZERO) + dLocal, key) }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                        if (moved) {
                            vm.endGesture()
                        } else if (mode == PuppetEditMode.PINS && pinHit == null) {
                            // Tap on empty space inside the layer: a new pin (only inside the content rect).
                            if (downLocal.x in rect.left..rect.right && downLocal.y in rect.top..rect.bottom) {
                                vm.puppetAddPin(layer.id, downLocal, defaultPinRadius(rect.width(), rect.height()))
                                vm.setPuppetSelectedPin(LayerTree.find(vm.current, layer.id)?.puppet?.pins?.lastOrNull()?.id)
                            }
                        }
                    }
                },
        ) {
            val accent = KColors.Accent
            val stiff = KColors.Keyframe
            val white = Color.White
            // Deformed grid (grid mode, or faintly in pins mode so the warp stays visible).
            val cols = puppet.cols
            val rows = puppet.rows
            val stride = cols + 1
            fun pt(i: Int) = toScreen(gridNow[i])
            for (r in 0..rows) for (c in 0 until cols) {
                drawLine(
                    (if (mode == PuppetEditMode.GRID) accent else white).copy(alpha = if (mode == PuppetEditMode.GRID) 0.8f else 0.25f),
                    pt(r * stride + c), pt(r * stride + c + 1), strokeWidth = 1.5f * density.density,
                )
            }
            for (c in 0..cols) for (r in 0 until rows) {
                drawLine(
                    (if (mode == PuppetEditMode.GRID) accent else white).copy(alpha = if (mode == PuppetEditMode.GRID) 0.8f else 0.25f),
                    pt(r * stride + c), pt((r + 1) * stride + c), strokeWidth = 1.5f * density.density,
                )
            }
            if (mode == PuppetEditMode.GRID) {
                gridNow.forEachIndexed { i, _ ->
                    val p = pt(i)
                    val on = i == selectedGrid
                    drawCircle(white, (if (on) 8f else 5f) * density.density, p)
                    drawCircle(if (on) accent else Color.Black.copy(alpha = 0.45f), (if (on) 6f else 3.5f) * density.density, p)
                }
            }
            // Pins: a line from the rest position to the current one, the influence circle, the dot.
            pinNow.forEach { (pin, now) ->
                val rest = toScreen(Vec2(pin.x, pin.y))
                val cur = toScreen(now)
                val color = if (pin.isStiffness) stiff else accent
                val on = pin.id == selectedPinId
                if (now.x != pin.x || now.y != pin.y) {
                    drawLine(color.copy(alpha = 0.9f), rest, cur, strokeWidth = 2f * density.density)
                    drawCircle(white.copy(alpha = 0.6f), 4f * density.density, rest)
                }
                // Influence circle (through the local axes, so it follows rotation/scale).
                val edge = toScreen(Vec2(pin.x + pin.radius, pin.y))
                val rPx = hypot(edge.x - rest.x, edge.y - rest.y)
                if (rPx > 2f) {
                    drawCircle(color.copy(alpha = 0.35f), rPx, rest, style = Stroke(1.5f * density.density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))))
                }
                if (pin.isStiffness) {
                    // Diamond for stiffness pins.
                    val s = (if (on) 11f else 8f) * density.density
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(cur.x, cur.y - s); lineTo(cur.x + s, cur.y); lineTo(cur.x, cur.y + s); lineTo(cur.x - s, cur.y); close()
                    }
                    drawPath(path, color)
                    drawPath(path, white, style = Stroke(2f))
                } else {
                    drawCircle(color, (if (on) 10f else 7f) * density.density, cur)
                    drawCircle(white, (if (on) 4f else 3f) * density.density, cur)
                }
                if (on) drawCircle(white, 14f * density.density, cur, style = Stroke(2f))
            }
            // Layer frame, so the editable area reads as a frame even over a busy picture.
            val corners = listOf(
                Vec2(rect.left, rect.top), Vec2(rect.right, rect.top),
                Vec2(rect.right, rect.bottom), Vec2(rect.left, rect.bottom),
            ).map { toScreen(it) }
            val frame = androidx.compose.ui.graphics.Path().apply {
                moveTo(corners[0].x, corners[0].y)
                for (i in 1 until 4) lineTo(corners[i].x, corners[i].y)
                close()
            }
            drawPath(frame, KColors.Accent.copy(alpha = 0.7f), style = Stroke(2f * density.density))
        }
    }
}
