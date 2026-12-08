package dev.kinesis.editor.ui.editor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kinesis.editor.R
import dev.kinesis.editor.ui.common.Lucide
import dev.kinesis.editor.ui.common.formatTime
import dev.kinesis.editor.ui.theme.KColors
import dev.kinesis.editor.ui.theme.KDims
import dev.kinesis.editor.ui.theme.KShapes
import dev.kinesis.editor.ui.theme.KSkew
import dev.kinesis.editor.ui.theme.KType
import java.util.Locale

/** A round lavender button. The touch target is 48 dp; the circle is 40 dp. */
@Composable
fun CircleButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.size(KDims.MinTouch).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(KColors.SurfaceAlt), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = if (enabled) KColors.TextPrimary else KColors.Disabled, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Back, the project name (edited in place), project settings and export.
 *
 * While a layer is selected the title shows that layer's full name instead of the project's: tapping it opens the
 * layer panel, and the X clears the selection. The Export button is always visible, selected layer or not.
 */
@Composable
fun EditorTopBar(
    title: String,
    onClose: () -> Unit,
    onRename: (String) -> Unit,
    onSettings: () -> Unit,
    onExport: () -> Unit,
    /** Full display name of the selected layer ([layerDisplayName]), or null when nothing is selected. */
    selectedLayerName: String? = null,
    /** Opens the layer panel for the selected layer. */
    onLayerNameClick: (() -> Unit)? = null,
    /** Clears the selection (back to the project name). */
    onDeselectLayer: (() -> Unit)? = null,
    /** Opens the parent picker for the selected layer (the link icon); null hides the icon. */
    onParentClick: (() -> Unit)? = null,
    /** Whether the selected layer already has a parent (the icon shows a closed link then). */
    hasParent: Boolean = false,
) {
    var text by remember(title) { mutableStateOf(title) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().height(KDims.TopBar).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleButton(Lucide.ArrowLeft, stringResource(R.string.close), onClose)
        if (selectedLayerName != null) {
            // The selected layer, named in full: a tap opens its panel (the sliders mark it as the way in), the X
            // drops the selection. The pill already takes all the width the back button, the settings and Export
            // leave it, so a long name fits by using the smaller label style and tighter chrome, and is cut in the
            // middle ([middleEllipsize]) — never at the start — when it still does not fit; Export is never pushed out.
            Row(
                Modifier.weight(1f).padding(horizontal = 8.dp).height(40.dp).clip(KShapes.Pill).background(KColors.SurfaceAlt)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.tab_properties)) { onLayerNameClick?.invoke() }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Tune, null, tint = KColors.Accent, modifier = Modifier.size(18.dp))
                Text(
                    middleEllipsize(selectedLayerName, 16), style = MaterialTheme.typography.labelLarge, color = KColors.TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                if (onDeselectLayer != null) {
                    val deselect = stringResource(R.string.deselect)
                    Box(
                        Modifier.size(28.dp).clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = deselect, onClick = onDeselectLayer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Close, deselect, tint = KColors.TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        } else {
            val label = stringResource(R.string.edit_title)
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(80) },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleMedium.copy(color = KColors.TextPrimary),
                cursorBrush = SolidColor(KColors.Primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    .semantics { contentDescription = label }
                    .onFocusChanged { f ->
                        // Saved when the field loses focus (done, back or a tap elsewhere).
                        if (focused && !f.isFocused && text != title) onRename(text)
                        focused = f.isFocused
                    },
                decorationBox = { inner ->
                    Column {
                        inner()
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(if (focused) KColors.Primary else KColors.Line))
                    }
                },
            )
        }
        // V4: the link icon, one tap to the parent picker — the Parent chips in the layer panel were
        // buried in the "Camada" section. Shown only with a layer selected; a closed link means the
        // layer already follows a parent.
        if (onParentClick != null) {
            CircleButton(
                if (hasParent) Icons.Filled.Link else Icons.Filled.LinkOff,
                stringResource(R.string.link_parent), onParentClick,
            )
        }
        CircleButton(Lucide.Settings, stringResource(R.string.settings), onSettings)
        Box(
            Modifier.heightIn(min = KDims.MinTouch).clickable(role = Role.Button, onClick = onExport),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.height(40.dp).clip(KShapes.Pill).background(KColors.Primary).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.export), color = KColors.OnPrimary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

/** Height of [TransportBar]. */
val TRANSPORT_BAR_HEIGHT = 48.dp

/** Height of [ShortcutBar]: the add shortcuts and the round "+". */
val SHORTCUT_BAR_HEIGHT = 68.dp

/** What the snackbar keeps clear of at the bottom. */
val EDITOR_BOTTOM_HEIGHT = SHORTCUT_BAR_HEIGHT

@Composable
private fun TransportIcon(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, tint: Color = KColors.TextPrimary) {
    Box(
        Modifier.size(width = 40.dp, height = TRANSPORT_BAR_HEIGHT)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) tint else KColors.Disabled, modifier = Modifier.size(22.dp))
    }
}

/** State of the timeline pre-render button in [TransportBar] (V5). */
enum class TimelinePrerenderState { NONE, RENDERING, READY, STALE }

/** Undo, redo · go to the start, play, go to the end · marker, duplicate, pre-render, full screen. */
@Composable
fun TransportBar(
    playing: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    hasSelection: Boolean,
    fullscreen: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onStart: () -> Unit,
    onPlay: () -> Unit,
    onEnd: () -> Unit,
    onMarker: () -> Unit,
    onDuplicate: () -> Unit,
    onFullscreen: () -> Unit,
    /** Timeline pre-render (V5): the cache state; tap renders, or opens the menu when ready. */
    prerenderState: TimelinePrerenderState = TimelinePrerenderState.NONE,
    onPrerender: () -> Unit = {},
    onPrerenderAgain: () -> Unit = {},
    onClearPrerender: () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().height(TRANSPORT_BAR_HEIGHT).background(KColors.Bar).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransportIcon(Lucide.Undo2, stringResource(R.string.undo), onUndo, enabled = canUndo)
        TransportIcon(Lucide.Redo2, stringResource(R.string.redo), onRedo, enabled = canRedo)
        Spacer(Modifier.weight(1f))
        TransportIcon(Lucide.SkipBack, stringResource(R.string.go_to_start), onStart)
        Box(
            Modifier.size(TRANSPORT_BAR_HEIGHT).clickable(
                role = Role.Button, onClickLabel = stringResource(if (playing) R.string.pause else R.string.play), onClick = onPlay,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(KColors.Primary), contentAlignment = Alignment.Center) {
                Icon(
                    if (playing) Lucide.Pause else Lucide.Play, stringResource(if (playing) R.string.pause else R.string.play),
                    tint = KColors.OnPrimary, modifier = Modifier.size(22.dp),
                )
            }
        }
        TransportIcon(Lucide.SkipForward, stringResource(R.string.go_to_end), onEnd)
        Spacer(Modifier.weight(1f))
        TransportIcon(Lucide.Bookmark, stringResource(R.string.add_marker), onMarker)
        TransportIcon(Lucide.Copy, stringResource(R.string.duplicate), onDuplicate, enabled = hasSelection)
        // Timeline pre-render (V5): an icon button — the bar has no room for a text chip next to the
        // seven icons. Purple while the preview uses the cache; a pink dot while the cache is stale.
        var prerenderMenu by remember { mutableStateOf(false) }
        val prerenderLabel = stringResource(when (prerenderState) {
            TimelinePrerenderState.RENDERING -> R.string.prerendering_timeline
            TimelinePrerenderState.READY -> R.string.prerender_timeline_done
            TimelinePrerenderState.STALE -> R.string.prerender_timeline_stale
            else -> R.string.prerender_timeline
        })
        Box(
            Modifier.size(width = 40.dp, height = TRANSPORT_BAR_HEIGHT)
                .clickable(
                    enabled = prerenderState != TimelinePrerenderState.RENDERING,
                    role = Role.Button, onClickLabel = prerenderLabel,
                    onClick = {
                        when (prerenderState) {
                            TimelinePrerenderState.READY -> prerenderMenu = true
                            TimelinePrerenderState.RENDERING -> Unit
                            else -> onPrerender()
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Lucide.Video, prerenderLabel,
                tint = if (prerenderState == TimelinePrerenderState.READY) KColors.Primary else KColors.TextPrimary,
                modifier = Modifier.size(22.dp),
            )
            if (prerenderState == TimelinePrerenderState.STALE) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 6.dp).size(8.dp)
                        .clip(CircleShape).background(KColors.Danger),
                )
            }
            DropdownMenu(expanded = prerenderMenu, onDismissRequest = { prerenderMenu = false }, containerColor = KColors.Field) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prerender_timeline_again)) },
                    onClick = { prerenderMenu = false; onPrerenderAgain() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.prerender_timeline_clear)) },
                    onClick = { prerenderMenu = false; onClearPrerender() },
                )
            }
        }
        TransportIcon(
            if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
            stringResource(if (fullscreen) R.string.exit_fullscreen else R.string.fullscreen), onFullscreen,
        )
    }
}

/**
 * The one bottom bar: shortcuts to add a shape, media, sound, text, an element, captions or a preset, and the round
 * "+" that opens the whole add menu. It never changes with the selection (the layer's own actions live in the layer
 * panel instead), and every item is visible at once: the cells size to their labels and share the leftover space
 * instead of splitting the bar equally, so nothing scrolls away. Measured on the 1220 px Poco: the seven labels need
 * about 300 dp of the ~359 dp the pill has next to the "+" (48 dp minimum touch width each), so all seven fit.
 */
@Composable
fun ShortcutBar(
    onShape: () -> Unit,
    onMedia: () -> Unit,
    onAudio: () -> Unit,
    onText: () -> Unit,
    onElement: () -> Unit,
    onCaptions: () -> Unit,
    onPresets: () -> Unit,
    onAdd: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(SHORTCUT_BAR_HEIGHT).background(KColors.Bar).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clip(KShapes.Pill).background(KColors.SurfaceAlt).testTag("tool-bar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ShortcutItem(Lucide.Shapes, R.string.shortcut_shape, onShape)
            ShortcutItem(Lucide.Image, R.string.tool_media, onMedia)
            ShortcutItem(Lucide.Music, R.string.tool_audio, onAudio)
            ShortcutItem(Lucide.Type, R.string.tool_text, onText)
            ShortcutItem(Lucide.Component, R.string.shortcut_element, onElement)
            ShortcutItem(Lucide.Captions, R.string.captions_short, onCaptions)
            ShortcutItem(Lucide.Sparkles, R.string.nav_presets, onPresets)
        }
        Spacer(Modifier.width(8.dp))
        val add = stringResource(R.string.add)
        Box(
            Modifier.size(54.dp).clip(CircleShape).background(KColors.Primary)
                .clickable(role = Role.Button, onClickLabel = add, onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, add, tint = KColors.OnPrimary, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
private fun ShortcutItem(icon: ImageVector, label: Int, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 44.dp).fillMaxHeight().clip(KShapes.Pill).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = KColors.TextPrimary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(2.dp))
        Text(stringResource(label), color = KColors.TextPrimary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Actions on the selected layer (shown only while a layer is selected): one row of icons with a small label, all of the
 * same weight. Properties is purple while they are open.
 */
@Composable
fun SelectionActions(
    onProperties: () -> Unit,
    /** Whether the properties are docked under this row. */
    propertiesOpen: Boolean = false,
    /** Opens the effect picker for the selected layer (visual layers only). */
    onEffects: (() -> Unit)? = null,
    /** Whether the selected layer has a keyframe at the playhead (the keyframe item then removes it). */
    hasKeyframeHere: Boolean,
    onAddKeyframe: () -> Unit,
    onSplit: () -> Unit,
    onGroup: () -> Unit,
    onDelete: () -> Unit,
    loop: Boolean,
    onLoop: () -> Unit,
    /** Shown only for layers with sound (video, audio): the equalizer and volume panel. */
    onAudio: (() -> Unit)? = null,
    /** Shown only for video layers that have a sound track. */
    onExtractAudio: (() -> Unit)? = null,
    /** Shown for image and video layers: cuts the person out of the background. */
    onRemoveBackground: (() -> Unit)? = null,
    /** Shown for video layers: stabilizes the shake. */
    onStabilize: (() -> Unit)? = null,
    /** Shown for camera layers on phones with a motion sensor: the phone drives the camera. */
    onRealCamera: (() -> Unit)? = null,
    /** Shown for video layers: cut out any object by painting over it. */
    onCutoutBrush: (() -> Unit)? = null,
    /** Clears the selection (back to the shortcut bar). */
    onClose: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().background(KColors.Bar).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionItem(Icons.Outlined.Tune, R.string.tab_properties, onProperties, active = propertiesOpen)
        if (onEffects != null) ActionItem(Icons.Outlined.AutoAwesome, R.string.effects, onEffects)
        ActionItem(
            if (hasKeyframeHere) Icons.Outlined.RemoveCircleOutline else Icons.Outlined.AddCircleOutline,
            if (hasKeyframeHere) R.string.remove_keyframe else R.string.add_keyframe, onAddKeyframe, active = hasKeyframeHere,
        )
        ActionItem(Icons.Outlined.ContentCut, R.string.split, onSplit)
        ActionItem(Icons.Outlined.CreateNewFolder, R.string.group, onGroup)
        if (onAudio != null) ActionItem(Icons.Outlined.GraphicEq, R.string.audio_panel, onAudio)
        if (onExtractAudio != null) ActionItem(Icons.Outlined.MusicNote, R.string.extract_audio, onExtractAudio)
        if (onRemoveBackground != null) ActionItem(Icons.Outlined.PersonOff, R.string.remove_background, onRemoveBackground)
        if (onCutoutBrush != null) ActionItem(Icons.Outlined.Brush, R.string.cutout_brush, onCutoutBrush)
        if (onStabilize != null) ActionItem(Icons.Outlined.CenterFocusStrong, R.string.stabilize, onStabilize)
        if (onRealCamera != null) ActionItem(Icons.Outlined.CameraAlt, R.string.real_camera, onRealCamera)
        ActionItem(Icons.Outlined.Repeat, R.string.loop, onLoop, active = loop)
        ActionItem(Icons.Outlined.Delete, R.string.delete, onDelete)
        if (onClose != null) ActionItem(Icons.Outlined.Close, R.string.deselect, onClose)
    }
}

/** An icon over a short label; purple while [active]. */
@Composable
private fun ActionItem(icon: ImageVector, label: Int, onClick: () -> Unit, active: Boolean = false) {
    val fg = if (active) KColors.Accent else KColors.TextSoft
    Column(
        Modifier.width(68.dp).heightIn(min = 56.dp).clip(KShapes.Tile)
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(label), color = fg, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
