package dev.kinesis.editor.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kinesis.core.anim.Easing
import dev.kinesis.core.anim.Keyframe
import dev.kinesis.core.anim.KeyframeOps
import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.LayerProps
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerTree
import dev.kinesis.core.model.Puppet
import dev.kinesis.core.model.PuppetBone
import dev.kinesis.core.model.PuppetDeform
import dev.kinesis.core.model.PuppetKinematics
import dev.kinesis.core.model.PuppetMorph
import dev.kinesis.core.model.PuppetPin
import dev.kinesis.core.model.PuppetPinKind
import dev.kinesis.core.model.PuppetSpring
import dev.kinesis.core.model.defaultPinRadius
import dev.kinesis.core.model.resolveBones
import dev.kinesis.core.model.restGrid
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.scene.FrameScene
import dev.kinesis.core.scene.Node2D
import dev.kinesis.editor.R
import dev.kinesis.editor.ui.common.ChoiceChips
import dev.kinesis.editor.ui.common.KeyframeButton
import dev.kinesis.editor.ui.common.LabeledSlider
import dev.kinesis.editor.ui.theme.KColors
import dev.kinesis.editor.ui.theme.KShapes
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot

/** What the preview overlay edits: pins, grid control points, bones, weight paint, or morphs. */
enum class PuppetEditMode { PINS, GRID, BONES, WEIGHTS, MORPHS }

// ---------------------------------------------------------------------------------------- panel page

/**
 * The Puppet page of the layer editor (see [EditPage.PUPPET]): enable the deformation, pick pins
 * or grid, tune the selected pin, and start/stop editing on the preview. The actual dragging
 * happens in [PuppetOverlay], over the preview.
 */
@Composable
fun PuppetPage(vm: EditorViewModel, project: dev.kinesis.core.model.KnsProject, layer: Layer, local: Double, onEditCurve: (CurveTarget) -> Unit) {
    // The overlay lives only while this page is open: leaving the page (or the layer) ends the mode,
    // so the preview never gets stuck with pins and no way to turn them off.
    DisposableEffect(layer.id) { onDispose { if (vm.puppetEditingId.value == layer.id) vm.setPuppetEditing(null) } }
    val puppet = layer.puppet
    val editingId by vm.puppetEditingId.collectAsState()
    val editing = editingId == layer.id
    val mode by vm.puppetMode.collectAsState()
    val selectedPinId by vm.puppetSelectedPin.collectAsState()
    val selectedGrid by vm.puppetSelectedGrid.collectAsState()
    val selectedBoneId by vm.puppetSelectedBone.collectAsState()
    val selectedMorphId by vm.puppetSelectedMorph.collectAsState()
    val selectedPin = puppet?.pins?.firstOrNull { it.id == selectedPinId } ?: puppet?.pins?.lastOrNull()
    val selectedBone = puppet?.bones?.firstOrNull { it.id == selectedBoneId } ?: puppet?.bones?.lastOrNull()
    val selectedMorph = puppet?.morphs?.firstOrNull { it.id == selectedMorphId } ?: puppet?.morphs?.lastOrNull()
    // Composition time of the layer start: keyframe rows seek with it (tap a keyframe → playhead goes there).
    val absStart = LayerTree.containerOffset(project, layer.id) + layer.start
    // V8: scrollable like every other layer-editor page (ScrollPage in LayerEditor.kt): the
    // content in Pins mode with a pin selected is taller than the docked sheet, and the old
    // non-scrollable Column with a weight(1f) spacer squeezed/cut the bottom controls off.
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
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
            listOf(
                PuppetEditMode.PINS to stringResource(R.string.puppet_mode_pins),
                PuppetEditMode.GRID to stringResource(R.string.puppet_mode_grid),
                PuppetEditMode.BONES to stringResource(R.string.puppet_mode_bones),
                PuppetEditMode.WEIGHTS to stringResource(R.string.puppet_mode_weights),
                PuppetEditMode.MORPHS to stringResource(R.string.puppet_mode_morphs),
            ),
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
                    PinControls(vm, layer, local, absStart, pin, onEditCurve)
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
            PuppetEditMode.BONES -> {
                Text(stringResource(R.string.puppet_bones_hint), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                if (puppet.bones.isEmpty()) {
                    Text(stringResource(R.string.puppet_no_bone), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                } else {
                    ChoiceChips(
                        puppet.bones.mapIndexed { i, b -> b.id to stringResource(R.string.puppet_bone, i + 1) },
                        selectedBone?.id ?: "", { vm.setPuppetSelectedBone(it) },
                    )
                    selectedBone?.let { bone -> BoneControls(vm, layer, local, bone, selectedPin, onEditCurve) }
                }
                Text(stringResource(R.string.puppet_kinematics), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                ChoiceChips(
                    listOf(
                        PuppetKinematics.FK to stringResource(R.string.puppet_fk),
                        PuppetKinematics.IK to stringResource(R.string.puppet_ik),
                    ),
                    puppet.kinematics, { vm.puppetSetKinematics(layer.id, it) },
                )
                if (puppet.kinematics == PuppetKinematics.IK) {
                    Text(stringResource(R.string.puppet_ik_hint), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
                }
            }
            PuppetEditMode.WEIGHTS -> {
                Text(stringResource(R.string.puppet_weights_hint), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                if (puppet.bones.isEmpty()) {
                    Text(stringResource(R.string.puppet_no_bone), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                } else {
                    ChoiceChips(
                        puppet.bones.mapIndexed { i, b -> b.id to stringResource(R.string.puppet_bone, i + 1) },
                        selectedBone?.id ?: "", { vm.setPuppetSelectedBone(it) },
                    )
                    if (puppet.weights.isEmpty()) {
                        Text(stringResource(R.string.puppet_weights_auto_hint), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
                    }
                    val brushRadius by vm.puppetBrushRadius.collectAsState()
                    val brushStrength by vm.puppetBrushStrength.collectAsState()
                    LabeledSlider(
                        stringResource(R.string.puppet_brush_radius), brushRadius, 10f..600f,
                        { v -> vm.setPuppetBrushRadius(v) }, { },
                        suffix = " px", min = 10f, max = 1000f,
                    )
                    LabeledSlider(
                        stringResource(R.string.puppet_brush_strength), brushStrength, 0.05f..1f,
                        { v -> vm.setPuppetBrushStrength(v) }, { },
                        suffix = "", min = 0.05f, max = 1f,
                    )
                }
            }
            PuppetEditMode.MORPHS -> {
                Text(stringResource(R.string.puppet_morphs_hint), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                if (puppet.morphs.isEmpty()) {
                    Text(stringResource(R.string.puppet_no_morph), style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary)
                } else {
                    ChoiceChips(
                        puppet.morphs.mapIndexed { i, m -> m.id to m.name.ifBlank { stringResource(R.string.puppet_morph, i + 1) } },
                        selectedMorph?.id ?: "", { vm.setPuppetSelectedMorph(it) },
                    )
                    selectedMorph?.let { morph -> MorphControls(vm, layer, local, morph, onEditCurve) }
                }
                OutlinedButton(onClick = { vm.puppetCaptureMorph(layer.id) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.puppet_morph_capture))
                }
            }
        }
        // V8: no weight(1f) spacer — with the scrollable Column above, the "Remove" button sits
        // at the end of the content and is always reachable by scrolling, never cut off.
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { vm.setPuppetEditing(null); vm.setPuppetEnabled(layer.id, false) }) {
            Text(stringResource(R.string.puppet_remove), color = KColors.Keyframe)
        }
    }
}

@Composable
private fun PinControls(vm: EditorViewModel, layer: Layer, local: Double, absStart: Double, pin: PuppetPin, onEditCurve: (CurveTarget) -> Unit) {
    val id = layer.id
    val hasKey = pin.offset.keyframeIndexAt(local) >= 0
    // The segment the curve editor opens on (same rule as PropRow/SubPage): the keyframe at or
    // before the playhead, when it has a following keyframe to ease towards.
    val segment = KeyframeOps.segmentStartIndex(pin.offset, local)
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
        // Overlap (V9, parte 3): prioridade de sobreposição (maior domina onde os pins se
        // sobrepõem) e profundidade em Z (guardada para camadas 3D; o caminho 2D não a usa).
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.puppet_overlap),
                style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary, modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { vm.puppetMovePinPriority(id, pin.id, -1) },
                enabled = pin.priority > dev.kinesis.core.edit.PuppetOps.MIN_PRIORITY,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.puppet_overlap_down), tint = KColors.TextSecondary)
            }
            Text("${pin.priority}", fontSize = 16.sp, color = KColors.TextPrimary, modifier = Modifier.width(28.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(
                onClick = { vm.puppetMovePinPriority(id, pin.id, 1) },
                enabled = pin.priority < dev.kinesis.core.edit.PuppetOps.MAX_PRIORITY,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.puppet_overlap_up), tint = KColors.TextSecondary)
            }
        }
        LabeledSlider(
            stringResource(R.string.puppet_depth), pin.depth, -500f..500f,
            { v -> vm.puppetSetPinDepth(id, pin.id, v, "puppet-depth:$id:${pin.id}") }, { vm.endGesture() },
            suffix = " px", min = -2000f, max = 2000f,
        )
        Text(stringResource(R.string.puppet_overlap_hint), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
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
            // Curve (easing) of the segment at the playhead: the same curve editor every other
            // property uses (presets, Bézier handles, saved curves, copy/paste, graph). Live while
            // dragging, one drag = one undo step — see CurveEditors in EditorScreen.kt.
            IconButton(
                onClick = { onEditCurve(CurveTarget(id, LayerProps.pinOffsetPropId(pin.id), segment)) },
                enabled = pin.offset.isAnimated && segment >= 0 && segment < pin.offset.keyframes.size - 1,
            ) {
                Icon(Icons.Filled.ShowChart, stringResource(R.string.puppet_keyframe_curve), tint = if (pin.offset.isAnimated) KColors.TextPrimary else KColors.Disabled)
            }
            IconButton(onClick = { vm.setPuppetSelectedPin(null); vm.puppetRemovePin(id, pin.id) }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.puppet_remove_pin), tint = KColors.TextSecondary)
            }
        }
        PinKeyframeList(vm, layer, absStart, pin, onEditCurve)
    }
}

/**
 * Every keyframe of the pin's displacement (V9): time, displacement and easing of the segment
 * that starts there. Tap a row to move the playhead to it; the icons edit that keyframe's
 * curve, duplicate it at the playhead, or delete it. The button below moves the selected
 * keyframe to the playhead (same move the timeline diamond drag does).
 */
@Composable
private fun PinKeyframeList(vm: EditorViewModel, layer: Layer, absStart: Double, pin: PuppetPin, onEditCurve: (CurveTarget) -> Unit) {
    val keys = pin.offset.keyframes
    var selected by remember(layer.id, pin.id) { mutableIntStateOf(-1) }
    // The selection is a list index: it goes stale when a keyframe is deleted, so outside the
    // list range it reads as "none" instead of being stored.
    val sel = if (selected in keys.indices) selected else -1
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.puppet_keyframes),
                style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary, modifier = Modifier.weight(1f),
            )
            Text("${keys.size}", style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
        }
        if (keys.isEmpty()) {
            Text(stringResource(R.string.puppet_keyframe_none), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
        } else {
            keys.forEachIndexed { i, kf ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(KShapes.Tile)
                        .background(if (i == sel) KColors.ChipActive else Color.Transparent)
                        .clickable { selected = i; vm.seek(absStart + kf.time) }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        pinKeyframeLabel(kf),
                        style = MaterialTheme.typography.bodySmall, color = KColors.TextPrimary,
                        modifier = Modifier.weight(1f), maxLines = 1,
                    )
                    IconButton(
                        onClick = { selected = i; onEditCurve(CurveTarget(layer.id, LayerProps.pinOffsetPropId(pin.id), i)) },
                        enabled = i < keys.size - 1,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Filled.ShowChart, stringResource(R.string.puppet_keyframe_curve), tint = KColors.TextSecondary)
                    }
                    IconButton(
                        onClick = { vm.puppetDuplicatePinKeyframe(layer.id, pin.id, i) },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Filled.ContentCopy, stringResource(R.string.puppet_keyframe_duplicate), tint = KColors.TextSecondary)
                    }
                    IconButton(
                        onClick = { if (selected == i) selected = -1; vm.puppetRemovePinKeyframe(layer.id, pin.id, i) },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.puppet_keyframe_delete), tint = KColors.TextSecondary)
                    }
                }
            }
            OutlinedButton(
                onClick = { vm.puppetMovePinKeyframeToPlayhead(layer.id, pin.id, sel) },
                enabled = sel >= 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.puppet_keyframe_move_here))
            }
        }
    }
}

/** One line per keyframe: time, displacement and the easing of the segment that starts there. */
@Composable
private fun pinKeyframeLabel(kf: Keyframe<Vec2>): String {
    val time = String.format(Locale.US, "%.2f s", kf.time)
    val value = String.format(Locale.US, "x %.1f, y %.1f", kf.value.x, kf.value.y)
    return "$time · $value · ${easingShortLabel(kf.easing)}"
}

/** Short easing label for a keyframe row: preset name, or the curve kind when it is custom. */
@Composable
private fun easingShortLabel(e: Easing): String = when (e) {
    is Easing.Preset -> easingLabel(e.preset)
    is Easing.CubicBezier -> stringResource(R.string.puppet_easing_bezier)
    is Easing.Cyclic -> stringResource(R.string.easing_cyclic)
}

@Composable
private fun BoneControls(vm: EditorViewModel, layer: Layer, local: Double, bone: PuppetBone, selectedPin: PuppetPin?, onEditCurve: (CurveTarget) -> Unit) {
    val id = layer.id
    val hasKey = bone.angle.keyframeIndexAt(local) >= 0
    // Same rule as PinControls: the segment at or before the playhead, when it has a next keyframe.
    val segment = KeyframeOps.segmentStartIndex(bone.angle, local)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LabeledSlider(
            stringResource(R.string.puppet_bone_angle), bone.angle.at(local), -180f..180f,
            { v -> vm.puppetSetBoneAngle(id, bone.id, v, "puppet-bone-angle:$id:${bone.id}") }, { vm.endGesture() },
            suffix = "°", min = -360f, max = 360f,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyframeButton(
                hasKey = hasKey, animated = bone.angle.isAnimated,
                contentDescription = stringResource(if (hasKey) R.string.puppet_keyframe_remove else R.string.puppet_keyframe),
                onClick = { vm.puppetToggleBoneKeyframe(id, bone.id) },
                onLongClick = if (bone.angle.isAnimated) ({ vm.puppetClearBoneKeyframes(id, bone.id) }) else null,
            )
            Text(
                stringResource(if (bone.angle.isAnimated) R.string.puppet_animated else R.string.puppet_keyframe),
                style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary,
            )
            Spacer(Modifier.weight(1f))
            // Curve (easing) of the angle segment at the playhead — the bone's keyframes are
            // visible on the timeline and in the graph through the same AnimProp lens (V9).
            IconButton(
                onClick = { onEditCurve(CurveTarget(id, LayerProps.boneAnglePropId(bone.id), segment)) },
                enabled = bone.angle.isAnimated && segment >= 0 && segment < bone.angle.keyframes.size - 1,
            ) {
                Icon(Icons.Filled.ShowChart, stringResource(R.string.puppet_keyframe_curve), tint = if (bone.angle.isAnimated) KColors.TextPrimary else KColors.Disabled)
            }
            IconButton(onClick = { vm.setPuppetSelectedBone(null); vm.puppetRemoveBone(id, bone.id) }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.puppet_remove_bone), tint = KColors.TextSecondary)
            }
        }
        // Vincular o pin selecionado (na aba Pins) à ponta deste osso: o pin passa a seguir
        // a ponta, e em modo IK o offset dele vira o alvo da cadeia.
        selectedPin?.let { pin ->
            val bound = pin.boneId == bone.id
            OutlinedButton(
                onClick = { vm.puppetBindPinToBone(id, pin.id, if (bound) null else bone.id) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (bound) R.string.puppet_unbind_pin else R.string.puppet_bind_pin))
            }
        }
        // Spring bone (V9, parte 3): o ângulo do osso persegue o keyframado com elasticidade.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.puppet_spring),
                style = MaterialTheme.typography.bodyMedium, color = KColors.TextSecondary, modifier = Modifier.weight(1f),
            )
            Switch(
                checked = bone.spring != null,
                onCheckedChange = { on -> vm.puppetSetSpring(id, bone.id, on) },
                colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent),
            )
        }
        bone.spring?.let { spring ->
            LabeledSlider(
                stringResource(R.string.puppet_spring_stiffness), spring.stiffness,
                PuppetSpring.MIN_STIFFNESS..PuppetSpring.MAX_STIFFNESS,
                { v -> vm.puppetSetSpringStiffness(id, bone.id, v, "puppet-spring-stiff:$id:${bone.id}") }, { vm.endGesture() },
                suffix = "", min = PuppetSpring.MIN_STIFFNESS, max = PuppetSpring.MAX_STIFFNESS,
            )
            LabeledSlider(
                stringResource(R.string.puppet_spring_damping), spring.damping,
                PuppetSpring.MIN_DAMPING..PuppetSpring.MAX_DAMPING,
                { v -> vm.puppetSetSpringDamping(id, bone.id, v, "puppet-spring-damp:$id:${bone.id}") }, { vm.endGesture() },
                suffix = "", min = PuppetSpring.MIN_DAMPING, max = PuppetSpring.MAX_DAMPING,
            )
            OutlinedButton(onClick = { vm.puppetBakeSpring(id, bone.id) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.puppet_spring_bake))
            }
            Text(stringResource(R.string.puppet_spring_bake_hint), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
        }
    }
}

/**
 * Morph target selecionado (V9, parte 3): renomear, peso com keyframe e curva, excluir.
 * O nome só é gravado quando o campo perde o foco (mesmo padrão do título do projeto em
 * EditorChrome): cada tecla não vira um undo.
 */
@Composable
private fun MorphControls(vm: EditorViewModel, layer: Layer, local: Double, morph: PuppetMorph, onEditCurve: (CurveTarget) -> Unit) {
    val id = layer.id
    val hasKey = morph.weight.keyframeIndexAt(local) >= 0
    // Same rule as PinControls: the segment at or before the playhead, when it has a next keyframe.
    val segment = KeyframeOps.segmentStartIndex(morph.weight, local)
    var name by remember(layer.id, morph.id) { mutableStateOf(morph.name) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            singleLine = true,
            label = { Text(stringResource(R.string.puppet_morph_name)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().onFocusChanged { f ->
                if (focused && !f.isFocused && name != morph.name) vm.puppetRenameMorph(id, morph.id, name.ifBlank { morph.name })
                focused = f.isFocused
            },
        )
        LabeledSlider(
            stringResource(R.string.puppet_morph_weight), morph.weight.at(local), 0f..1f,
            { v -> vm.puppetSetMorphWeight(id, morph.id, v, "puppet-morph-weight:$id:${morph.id}") }, { vm.endGesture() },
            display = 100f, suffix = "%", min = 0f, max = 1f,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyframeButton(
                hasKey = hasKey, animated = morph.weight.isAnimated,
                contentDescription = stringResource(if (hasKey) R.string.puppet_keyframe_remove else R.string.puppet_keyframe),
                onClick = { vm.puppetToggleMorphKeyframe(id, morph.id) },
                onLongClick = if (morph.weight.isAnimated) ({ vm.puppetClearMorphKeyframes(id, morph.id) }) else null,
            )
            Text(
                stringResource(if (morph.weight.isAnimated) R.string.puppet_animated else R.string.puppet_keyframe),
                style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary,
            )
            Spacer(Modifier.weight(1f))
            // Curve (easing) of the weight segment at the playhead — the morph weight is an
            // AnimProp like any other property (V9), so the same curve editor opens on it.
            IconButton(
                onClick = { onEditCurve(CurveTarget(id, LayerProps.morphWeightPropId(morph.id), segment)) },
                enabled = morph.weight.isAnimated && segment >= 0 && segment < morph.weight.keyframes.size - 1,
            ) {
                Icon(Icons.Filled.ShowChart, stringResource(R.string.puppet_keyframe_curve), tint = if (morph.weight.isAnimated) KColors.TextPrimary else KColors.Disabled)
            }
            IconButton(onClick = { vm.setPuppetSelectedMorph(null); vm.puppetRemoveMorph(id, morph.id) }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.puppet_remove_morph), tint = KColors.TextSecondary)
            }
        }
        Text(stringResource(R.string.puppet_morph_weight_hint), style = MaterialTheme.typography.bodySmall, color = KColors.TextSecondary)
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
    val selectedBoneId by vm.puppetSelectedBone.collectAsState()
    // Two-tap bone creation in BONES mode: first tap sets the base, second tap sets the tip.
    var pendingBase by remember { mutableStateOf<Vec2?>(null) }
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
    // renderer forces their offset to zero, so the overlay does the same). A pin bound to a
    // bone rests at the bone's resolved tip instead of its stored x/y.
    fun pinOffset(pin: PuppetPin) = if (pin.isStiffness) Vec2.ZERO else pin.offset.at(local)
    val resolvedBones = puppet.resolveBones(local)
    val boneTips = resolvedBones.associate { it.id to it.tip }
    val pinNow = puppet.pins.map { pin ->
        val rest = if (pin.boneId != null) boneTips[pin.boneId] ?: Vec2(pin.x, pin.y) else Vec2(pin.x, pin.y)
        pin to rest + pinOffset(pin)
    }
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
                        val freshBones = freshPuppet.resolveBones(t)
                        val freshBoneTips = freshBones.associate { it.id to it.tip }
                        val freshPinNow = freshPuppet.pins.map { pin ->
                            val rest = if (pin.boneId != null) freshBoneTips[pin.boneId] ?: Vec2(pin.x, pin.y) else Vec2(pin.x, pin.y)
                            pin to rest + (if (pin.isStiffness) Vec2.ZERO else pin.offset.at(t))
                        }
                        val freshGridNow = restGrid.mapIndexed { i, rest -> rest + (freshPuppet.grid.getOrNull(i)?.at(t) ?: Vec2.ZERO) }
                        val downComp = toComp(down.position)
                        val downLocal = toLocal(downComp)
                        val hitR = handlePx / viewScale
                        // What the finger grabbed (pins mode: a pin; grid mode: a grid point;
                        // bones mode: a bone tip, then a bone body).
                        val pinHit = if (mode == PuppetEditMode.PINS) {
                            freshPinNow.withIndex().minByOrNull { (_, pair) -> hypot(pair.second.x - downLocal.x, pair.second.y - downLocal.y) }
                                ?.takeIf { (_, pair) -> hypot(pair.second.x - downLocal.x, pair.second.y - downLocal.y) <= hitR }
                        } else null
                        val gridHit = if (mode == PuppetEditMode.GRID) {
                            freshGridNow.withIndex().minByOrNull { (_, p) -> hypot(p.x - downLocal.x, p.y - downLocal.y) }
                                ?.takeIf { (_, p) -> hypot(p.x - downLocal.x, p.y - downLocal.y) <= hitR }
                        } else null
                        // Bone tip hit: the bone, its resolved base, its rest tip (IK target origin)
                        // and its parent's absolute angle at touch-down (to turn a pointer angle
                        // into a local bone angle).
                        val boneTipHit = if (mode == PuppetEditMode.BONES) {
                            freshBones.map { bone ->
                                bone to hypot(bone.tip.x - downLocal.x, bone.tip.y - downLocal.y)
                            }.minByOrNull { pair -> pair.second }
                                ?.takeIf { pair -> pair.second <= hitR }
                                ?.let { pair ->
                                    val bone = pair.first
                                    val parentAbs = freshPuppet.bones.firstOrNull { it.id == bone.id }?.parentId?.let { pid -> freshBones.firstOrNull { it.id == pid }?.angleDeg } ?: 0f
                                    BoneGrab(bone.id, bone.base, bone.restTip, parentAbs, isTip = true)
                                }
                        } else null
                        val boneBodyHit = if (mode == PuppetEditMode.BONES && boneTipHit == null) {
                            freshBones.map { bone ->
                                bone to pointSegmentDistance(downLocal, bone.base, bone.tip)
                            }.minByOrNull { pair -> pair.second }
                                ?.takeIf { pair -> pair.second <= hitR }
                                ?.let { pair ->
                                    val bone = pair.first
                                    val parentAbs = freshPuppet.bones.firstOrNull { it.id == bone.id }?.parentId?.let { pid -> freshBones.firstOrNull { it.id == pid }?.angleDeg } ?: 0f
                                    BoneGrab(bone.id, bone.base, bone.restTip, parentAbs, isTip = false)
                                }
                        } else null
                        val boneHit = boneTipHit ?: boneBodyHit
                        val key = "puppet:${layer.id}:${System.nanoTime()}"
                        var pan = Offset.Zero
                        var moved = false
                        // Weight paint starts on touch-down (a tap paints one dab).
                        if (mode == PuppetEditMode.WEIGHTS) {
                            val boneId = vm.puppetSelectedBone.value ?: freshPuppet.bones.lastOrNull()?.id
                            if (boneId != null) {
                                vm.puppetPaintWeight(layer.id, boneId, downLocal, vm.puppetBrushRadius.value, vm.puppetBrushStrength.value, restGrid, key)
                            }
                        }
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
                                boneHit?.let { vm.setPuppetSelectedBone(it.boneId) }
                            }
                            if (moved) {
                                val dLocal = inv.applyVector(Vec2(pan.x / viewScale, pan.y / viewScale))
                                pinHit?.let { (i, _) ->
                                    val pin = freshPuppet.pins[i]
                                    if (!pin.isStiffness) vm.puppetMovePin(layer.id, pin.id, (pinStart ?: Vec2.ZERO) + dLocal, key)
                                }
                                gridHit?.let { (i, _) -> vm.puppetMoveGridPoint(layer.id, i, (gridStart ?: Vec2.ZERO) + dLocal, key) }
                                boneHit?.let { grab ->
                                    val curLocal = downLocal + dLocal
                                    if (freshPuppet.kinematics == PuppetKinematics.IK && grab.isTip) {
                                        // IK: the tip follows the finger; the chain solves itself.
                                        vm.puppetApplyIk(layer.id, grab.boneId, grab.restTip + dLocal, key)
                                    } else {
                                        // FK (tip or body): point the bone at the finger.
                                        val absDeg = (atan2((curLocal.y - grab.base.y).toDouble(), (curLocal.x - grab.base.x).toDouble()) * 180.0 / Math.PI).toFloat()
                                        vm.puppetSetBoneAngle(layer.id, grab.boneId, absDeg - grab.parentAbs, key)
                                    }
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                            if (mode == PuppetEditMode.WEIGHTS) {
                                // Paint under the finger on every move event, same gesture = one undo.
                                val pos = event.changes.firstOrNull()?.position ?: down.position
                                val curLocal = toLocal(toComp(pos))
                                val boneId = vm.puppetSelectedBone.value ?: freshPuppet.bones.lastOrNull()?.id
                                if (boneId != null) {
                                    vm.puppetPaintWeight(layer.id, boneId, curLocal, vm.puppetBrushRadius.value, vm.puppetBrushStrength.value, restGrid, key)
                                }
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
                        } else if (mode == PuppetEditMode.BONES && boneHit == null) {
                            // Two taps make a bone: base, then tip (only inside the content rect).
                            if (downLocal.x in rect.left..rect.right && downLocal.y in rect.top..rect.bottom) {
                                val pending = pendingBase
                                if (pending == null) {
                                    pendingBase = downLocal
                                } else {
                                    vm.puppetAddBone(layer.id, pending, downLocal)
                                    pendingBase = null
                                    vm.setPuppetSelectedBone(LayerTree.find(vm.current, layer.id)?.puppet?.bones?.lastOrNull()?.id)
                                }
                            }
                        } else if (mode == PuppetEditMode.WEIGHTS) {
                            vm.endGesture()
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
            // Bones (V8): lines + joints in Bones/Weights mode, so the rig reads over the picture.
            if (mode == PuppetEditMode.BONES || mode == PuppetEditMode.WEIGHTS) {
                for (bone in resolvedBones) {
                    val b = toScreen(bone.base)
                    val tp = toScreen(bone.tip)
                    val on = bone.id == selectedBoneId
                    drawLine(
                        (if (on) accent else white).copy(alpha = if (on) 1f else 0.85f),
                        b, tp, strokeWidth = (if (on) 4f else 2.5f) * density.density,
                    )
                    drawCircle(white, 6f * density.density, b)
                    drawCircle(if (on) accent else Color.Black.copy(alpha = 0.45f), 4f * density.density, b)
                    drawCircle(if (on) accent else white, (if (on) 9f else 6.5f) * density.density, tp)
                    drawCircle(white, 3f * density.density, tp)
                }
                // Pending base of a bone being created (first tap in Bones mode).
                pendingBase?.let { pb ->
                    val p = toScreen(pb)
                    drawCircle(accent, 9f * density.density, p)
                    drawCircle(white, 3.5f * density.density, p)
                }
            }
            // Weight heat map (V8): each grid point coloured by the selected bone's weight
            // (blue = 0, red = 1). With nothing painted, the automatic weights show (1 for the
            // nearest bone, 0 for the others).
            if (mode == PuppetEditMode.WEIGHTS) {
                val boneId = selectedBoneId ?: puppet.bones.lastOrNull()?.id
                if (boneId != null) {
                    val painted = puppet.weights[boneId]
                    gridNow.forEachIndexed { i, _ ->
                        val w = painted?.getOrNull(i)
                            ?: if (puppet.weights.isEmpty()) {
                                if (PuppetDeform.nearestBone(restGrid[i], resolvedBones) == boneId) 1f else 0f
                            } else 0f
                        val wc = w.coerceIn(0f, 1f)
                        val heat = lerp(Color(0.25f, 0.45f, 1f), Color(1f, 0.15f, 0.1f), wc)
                        drawCircle(heat.copy(alpha = 0.35f + 0.55f * wc), (5f + 6f * wc) * density.density, pt(i))
                    }
                }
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

/** What the finger grabbed on a bone at touch-down (Bones mode): tip or body. */
private data class BoneGrab(
    val boneId: String,
    /** Resolved base at touch-down (the rotation pivot). */
    val base: Vec2,
    /** Rest tip at touch-down (the IK target origin). */
    val restTip: Vec2,
    /** Absolute angle of the parent at touch-down, to turn a pointer angle into a local one. */
    val parentAbs: Float,
    val isTip: Boolean,
)

/** Distance from [p] to the segment [a]–[b] (layer-local pixels). */
private fun pointSegmentDistance(p: Vec2, a: Vec2, b: Vec2): Float {
    val abx = b.x - a.x
    val aby = b.y - a.y
    val len2 = abx * abx + aby * aby
    if (len2 <= 0f) return hypot(p.x - a.x, p.y - a.y)
    val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / len2).coerceIn(0f, 1f)
    return hypot(p.x - (a.x + t * abx), p.y - (a.y + t * aby))
}
