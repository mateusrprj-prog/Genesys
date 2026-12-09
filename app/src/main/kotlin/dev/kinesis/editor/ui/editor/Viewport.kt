package dev.kinesis.editor.ui.editor

import androidx.compose.material3.TextButton
import androidx.compose.foundation.gestures.detectTapGestures
import android.opengl.GLSurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import dev.kinesis.editor.ui.common.Lucide
import dev.kinesis.editor.ui.theme.KDims
import dev.kinesis.editor.ui.theme.KShapes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.LayerProps
import dev.kinesis.core.math.Affine2D
import dev.kinesis.core.math.Mat4
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.math.Vec3
import dev.kinesis.core.model.CameraAim
import dev.kinesis.core.model.EditorView
import dev.kinesis.core.model.EditorViewMode
import dev.kinesis.core.scene.EditorCamera
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import dev.kinesis.editor.R
import dev.kinesis.core.model.KnsProject
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerTree
import dev.kinesis.core.model.LayerType
import dev.kinesis.core.model.LightKind
import dev.kinesis.core.model.updateShape
import dev.kinesis.core.scene.FrameScene
import dev.kinesis.core.scene.NullNode
import dev.kinesis.core.scene.SceneEvaluator
import dev.kinesis.editor.render.PreviewRenderer
import dev.kinesis.editor.render.VideoProxy
import dev.kinesis.editor.ui.settings.AppSettings
import dev.kinesis.editor.render.PreviewState
import dev.kinesis.editor.render.TypefaceProvider
import dev.kinesis.editor.render.ViewportRect
import dev.kinesis.editor.ui.theme.KColors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** How one-finger drags affect a selected 3D object. */
enum class Tool3D { MOVE, ROTATE }

private const val AXIS_LENGTH = 0.75f

@Composable
fun Viewport(
    vm: EditorViewModel,
    project: KnsProject,
    time: Double,
    playing: Boolean,
    selection: String?,
    mediaRevision: Int,
    tool3D: Tool3D,
    onRenderError: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Zoom and pan of the canvas (preview only); a pinch away from the selected layer changes them. */
    canvasZoom: Float = 1f,
    canvasPan: Offset = Offset.Zero,
    onCanvasView: (Float, Offset) -> Unit = { _, _ -> },
    /** Rule-of-thirds guides over the composition frame. */
    showGrid: Boolean = false,
    /** Selection outlines, handles, null outlines and light bulbs. */
    showOverlays: Boolean = true,
    /** While set, touches draw a path instead of editing: one stroke by hand, or points tapped one by one. */
    drawMode: DrawMode? = null,
    /** The drawn points in composition pixels (origin at the centre) and whether the path closes. */
    onDrawn: (List<Vec2>, Boolean) -> Unit = { _, _ -> },
    onDrawCancel: () -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val paddingPx = with(density) { 12f * this.density }
    val errorCallback by rememberUpdatedState(onRenderError)
    val renderer = remember {
        val lowMemory = (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
        PreviewRenderer(context.assets, vm.files, paddingPx, proxies = { id ->
            if (id == PreviewRenderer.TIMELINE_PROXY_ID) vm.activeTimelineProxy()?.let { VideoProxy(it.file, it.width, it.height) }
            else if (AppSettings.useProxies) vm.proxies.get(id) else null
        }, lowMemory = lowMemory) { msg -> errorCallback(msg) }
    }
    val glView = remember {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
    }
    SideEffect { renderer.onRefine = { glView.requestRender() } }
    val screen = KColors.Background
    SideEffect {
        val rgb = floatArrayOf(screen.red, screen.green, screen.blue)
        if (!rgb.contentEquals(renderer.background)) {
            renderer.background = rgb
            glView.requestRender()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> glView.onPause()
                Lifecycle.Event.ON_RESUME -> glView.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            glView.queueEvent { renderer.release() }
        }
    }

    val view by vm.editorView.collectAsState()
    val editorCamera = remember(view.mode, view.target, view.yaw, view.pitch, view.distance, view.fov, project.composition.width, project.composition.height) {
        if (view.mode == EditorViewMode.EDITOR) EditorCamera.state(view, project.composition) else null
    }

    val livePose by vm.realCamera.pose.collectAsState()

    // Timeline pre-render (V5): the active proxy (null when never rendered, cleared or stale after an edit).
    val timelineProxy by vm.timelineProxy.collectAsState()
    val projectRevision by vm.projectRevision.collectAsState()
    val activeProxy = timelineProxy?.takeIf { it.revision == projectRevision && it.file.isFile }

    // Push state to the GL thread after every successful composition.
    SideEffect {
        renderer.state = PreviewState(
            project, time, playing, mediaRevision, AppSettings.previewQuality3D, AppSettings.previewScale, editorCamera, livePose,
            viewZoom = canvasZoom, viewPanX = canvasPan.x, viewPanY = canvasPan.y, proxy = activeProxy,
        )
        glView.requestRender()
    }

    // Refresh the home-screen thumbnail a moment after edits settle.
    LaunchedEffect(project) {
        delay(1500)
        renderer.requestThumbnail(480) { bmp -> vm.saveThumbnail(bmp) }
        glView.requestRender()
    }
    LaunchedEffect(project, mediaRevision) { renderer.retry() }

    val typefaces = remember { TypefaceProvider { vm.files.file(it) } }
    val geometry = remember { SceneGeometry(typefaces) { vm.current } }
    val sceneOfCamera = remember(project, time) { SceneEvaluator.evaluate(project, time) }
    // In the editor view everything (outlines, handles, taps) follows the free camera.
    val scene = remember(sceneOfCamera, editorCamera) { editorCamera?.let(sceneOfCamera::withCamera) ?: sceneOfCamera }

    var sizeW by remember { mutableIntStateOf(1) }
    var sizeH by remember { mutableIntStateOf(1) }
    val vp = ViewportRect.fit(sizeW, sizeH, project.composition.width, project.composition.height, paddingPx).zoomed(canvasZoom, canvasPan.x, canvasPan.y)
    val scale = vp.width / project.composition.width

    fun toView(p: Vec2) = Offset(vp.left + (p.x + project.composition.width / 2f) * scale, vp.top + (p.y + project.composition.height / 2f) * scale)
    fun toComp(o: Offset) = Vec2((o.x - vp.left) / scale - project.composition.width / 2f, (o.y - vp.top) / scale - project.composition.height / 2f)

    val currentScene by rememberUpdatedState(scene)
    val currentMode by rememberUpdatedState(view.mode)
    val currentVp by rememberUpdatedState(vp)
    val currentTool by rememberUpdatedState(tool3D)
    val currentZoom by rememberUpdatedState(canvasZoom)
    val currentPan by rememberUpdatedState(canvasPan)
    val canvasView by rememberUpdatedState(onCanvasView)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val handleRadius = with(density) { 28.dp.toPx() }
    val lightMargin = with(density) { 22.dp.toPx() }
    val bulb = rememberVectorPainter(Icons.Filled.Lightbulb)

    Box(modifier.onSizeChanged { sizeW = it.width; sizeH = it.height }) {
        AndroidView(factory = { glView }, modifier = Modifier.fillMaxSize())
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    var lastTapAt = 0L
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // Puppet editing owns every touch while it is on (the overlay above
                        // handles pins and grid points); a viewport gesture here would also
                        // move the layer under the finger.
                        if (vm.puppetEditingId.value != null) return@awaitEachGesture
                        val v = currentVp
                        val p0 = vm.current
                        val s = v.width / p0.composition.width
                        fun toComp(o: Offset) = Vec2((o.x - v.left) / s - p0.composition.width / 2f, (o.y - v.top) / s - p0.composition.height / 2f)
                        val lightHit = lightHandles(p0, currentScene)
                            .map { it to compToViewClamped(it.comp, v, p0.composition.width, p0.composition.height, size.width, size.height, lightMargin) }
                            .minByOrNull { (_, o) -> hypot(o.x - down.position.x, o.y - down.position.y) }
                            ?.takeIf { (_, o) -> hypot(o.x - down.position.x, o.y - down.position.y) <= handleRadius }
                            ?.first
                        var gesture: Gesture? = null
                        var nav: NavGesture? = null
                        var canvas = false
                        val zoom0 = currentZoom
                        val pan0 = currentPan
                        var moved = false
                        var pan = Offset.Zero
                        var zoom = 1f
                        var rotation = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                            pan += event.calculatePan()
                            zoom *= event.calculateZoom()
                            rotation += event.calculateRotation()
                            if (!moved && (pan.getDistance() > touchSlop || abs(zoom - 1f) > 0.02f || abs(rotation) > 2f || event.changes.size > 1)) {
                                moved = true
                                when (currentMode) {
                                    EditorViewMode.EDITOR -> nav = NavGesture(vm, s, p0.composition.height)
                                    EditorViewMode.INSIDE -> gesture = startGesture(vm, currentScene, toComp(down.position), s, handleRadius, currentTool, geometry, inside = true)
                                    EditorViewMode.CAMERA -> if (
                                        event.changes.count { it.pressed } > 1 && lightHit == null &&
                                        vm.selection.value.let { sel -> sel == null || geometry.hitTest(currentScene, toComp(down.position), sel) != sel }
                                    ) {
                                        // A pinch away from the selected layer zooms and pans the canvas.
                                        canvas = true
                                    } else {
                                        if (lightHit != null) {
                                            vm.select(lightHit.layerId)
                                        } else if (vm.selection.value == null) {
                                            geometry.hitTest(currentScene, toComp(down.position), null)?.let { vm.select(it) }
                                        }
                                        gesture = startGesture(vm, currentScene, toComp(down.position), s, handleRadius, currentTool, geometry)
                                    }
                                }
                            }
                            if (moved) {
                                nav?.update(pan, zoom, event.changes.count { it.pressed })
                                gesture?.update(Vec2(pan.x / s, pan.y / s), zoom, rotation)
                                if (canvas) canvasView((zoom0 * zoom).coerceIn(0.25f, 8f), pan0 + pan)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                        if (moved) {
                            if (gesture != null) vm.endGesture()
                        } else if (currentMode == EditorViewMode.EDITOR && down.uptimeMillis - lastTapAt < DOUBLE_TAP_MS) {
                            // A double tap on the editor view puts the free camera back where it started.
                            lastTapAt = 0L
                            vm.resetEditorView()
                        } else {
                            lastTapAt = down.uptimeMillis
                            vm.select(lightHit?.layerId ?: geometry.hitTest(currentScene, toComp(down.position), vm.selection.value))
                        }
                    }
                },
        ) {
            // Composition frame
            drawRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(vp.left, vp.top),
                size = androidx.compose.ui.geometry.Size(vp.width, vp.height),
                style = Stroke(1f),
            )
            if (showGrid) {
                // Thirds and the centre cross of the composition.
                val g = Color.White.copy(alpha = 0.22f)
                for (k in 1..2) {
                    val gx = vp.left + vp.width * k / 3f
                    val gy = vp.top + vp.height * k / 3f
                    drawLine(g, Offset(gx, vp.top), Offset(gx, vp.top + vp.height), strokeWidth = 1f)
                    drawLine(g, Offset(vp.left, gy), Offset(vp.left + vp.width, gy), strokeWidth = 1f)
                }
                val c = Offset(vp.left + vp.width / 2f, vp.top + vp.height / 2f)
                val arm = 10.dp.toPx()
                drawLine(g, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), strokeWidth = 1f)
                drawLine(g, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), strokeWidth = 1f)
            }
            if (!showOverlays) return@Canvas
            if (view.mode == EditorViewMode.EDITOR) drawEditorGizmos(scene, sceneOfCamera, project, ::toView, density.density)
            // Null objects are not in the video: show them as outlines so they can be seen and tapped.
            geometry.topDown(scene).forEach { n ->
                if (n !is NullNode || n.layerId == selection) return@forEach
                val nullColor = KColors.Keyframe.copy(alpha = 0.6f)
                when (val o = geometry.outline(n, scene.camera)) {
                    is Outline.Quad -> {
                        val c = o.corners.map { toView(it) }
                        val nullPath = Path().apply {
                            moveTo(c[0].x, c[0].y)
                            for (i in 1 until 4) lineTo(c[i].x, c[i].y)
                            close()
                        }
                        drawPath(nullPath, nullColor, style = Stroke(1.5f * density.density))
                        drawCircle(nullColor, 3f * density.density, toView(o.pivot))
                    }
                    is Outline.Box3D -> {
                        val a = toView(o.min)
                        val b = toView(o.max)
                        drawRect(nullColor, a, androidx.compose.ui.geometry.Size(b.x - a.x, b.y - a.y), style = Stroke(1.5f * density.density))
                        drawCircle(nullColor, 3f * density.density, toView(o.center))
                    }
                    null -> Unit
                }
            }
            // Light indicators: a bulb you can drag with a finger (kept inside the view when the light is far away).
            lightHandles(vm.current, scene).forEach { h ->
                val c = compToViewClamped(h.comp, vp, project.composition.width, project.composition.height, size.width.toInt(), size.height.toInt(), lightMargin)
                val picked = h.layerId == selection
                if (picked && h.kind == LightKind.DIRECTIONAL && h.target != null) {
                    drawLine(KColors.Keyframe.copy(alpha = 0.6f), c, toView(h.target), strokeWidth = 2f * density.density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                }
                val r = 17.dp.toPx()
                drawCircle(KColors.Bar.copy(alpha = 0.9f), r, c)
                drawCircle(if (picked) KColors.Accent else KColors.Keyframe, r, c, style = Stroke(2.dp.toPx()))
                translate(c.x - r * 0.62f, c.y - r * 0.62f) {
                    with(bulb) { draw(androidx.compose.ui.geometry.Size(r * 1.24f, r * 1.24f), colorFilter = ColorFilter.tint(KColors.Keyframe)) }
                }
            }
            val sel = selection ?: return@Canvas
            val node = geometry.findNode(scene, sel)
            val outline = node?.let { geometry.outline(it, scene.camera) }
            val accent = KColors.Accent
            when (outline) {
                is Outline.Quad -> {
                    pathHandles(vm.current, sel, scene, geometry)?.forEach { pt ->
                        val v = toView(pt)
                        drawRect(Color.White, Offset(v.x - 6f * density.density, v.y - 6f * density.density), androidx.compose.ui.geometry.Size(12f * density.density, 12f * density.density))
                        drawRect(accent, Offset(v.x - 6f * density.density, v.y - 6f * density.density), androidx.compose.ui.geometry.Size(12f * density.density, 12f * density.density), style = Stroke(2f))
                    }
                    val path = Path().apply {
                        val c = outline.corners.map { toView(it) }
                        moveTo(c[0].x, c[0].y)
                        for (i in 1 until 4) lineTo(c[i].x, c[i].y)
                        close()
                    }
                    drawPath(path, accent, style = Stroke(2f * density.density))
                    outline.corners.forEach { drawCircle(Color.White, 4f * density.density, toView(it)) }
                    drawCircle(accent, 5f * density.density, toView(outline.pivot))
                }
                is Outline.Box3D -> {
                    val a = toView(outline.min)
                    val b = toView(outline.max)
                    drawRect(accent.copy(alpha = 0.7f), a, androidx.compose.ui.geometry.Size(b.x - a.x, b.y - a.y), style = Stroke(1.5f * density.density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
                    axisHandles(vm.current, sel, scene)?.forEach { (axis, from, to) ->
                        val color = when (axis) { 0 -> KColors.AxisX; 1 -> KColors.AxisY; else -> KColors.AxisZ }
                        drawLine(color, toView(from), toView(to), strokeWidth = 3f * density.density)
                        drawCircle(color, 9f * density.density, toView(to))
                    }
                }
                null -> Unit
            }
        }
        PuppetOverlay(vm, project, scene, geometry, ::toView, ::toComp, scale)
        if (drawMode != null) DrawOverlay(drawMode, vp, project.composition.width, project.composition.height, onDrawn, onDrawCancel)
    }
}

/** Ways of drawing a path on the preview. */
enum class DrawMode { FREEHAND, VECTOR }

/**
 * Captures touches while drawing. By hand: one stroke, thinned to points a few pixels apart. Vector: each tap adds a
 * point; a tap on the first point closes the path, Done keeps it open.
 */
@Composable
private fun DrawOverlay(mode: DrawMode, vp: ViewportRect, compW: Int, compH: Int, onDrawn: (List<Vec2>, Boolean) -> Unit, onCancel: () -> Unit) {
    val density = LocalDensity.current
    val points = remember(mode) { androidx.compose.runtime.mutableStateListOf<Offset>() }
    val drawn by rememberUpdatedState(onDrawn)
    val currentVp by rememberUpdatedState(vp)
    val minStep = with(density) { 4.dp.toPx() }
    val closeRadius = with(density) { 24.dp.toPx() }
    fun toComp(o: Offset): Vec2 {
        val v = currentVp
        val s = v.width / compW
        return Vec2((o.x - v.left) / s - compW / 2f, (o.y - v.top) / s - compH / 2f)
    }
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(mode) {
                if (mode == DrawMode.FREEHAND) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        points.clear()
                        points += down.position
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull() ?: break
                            if (!c.pressed) break
                            if ((c.position - points.last()).getDistance() >= minStep) points += c.position
                            c.consume()
                        }
                        if (points.size >= 2) drawn(points.take(400).map(::toComp), false)
                        points.clear()
                    }
                } else {
                    detectTapGestures { pos ->
                        if (points.size >= 3 && (pos - points.first()).getDistance() <= closeRadius) {
                            drawn(points.map(::toComp), true)
                            points.clear()
                        } else {
                            points += pos
                        }
                    }
                }
            },
        ) {
            if (points.size >= 2) {
                val path = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                }
                drawPath(path, KColors.Accent, style = Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            if (mode == DrawMode.VECTOR) {
                points.forEachIndexed { i, p ->
                    drawCircle(Color.White, (if (i == 0) 7 else 5).dp.toPx(), p)
                    drawCircle(KColors.Accent, (if (i == 0) 5 else 3).dp.toPx(), p)
                }
            }
        }
        Row(
            Modifier.align(Alignment.TopCenter).padding(8.dp).clip(KShapes.Pill).background(KColors.Bar.copy(alpha = 0.92f)).padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (mode == DrawMode.FREEHAND) R.string.draw_freehand_hint else R.string.draw_vector_hint),
                color = KColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false),
            )
            if (mode == DrawMode.VECTOR) {
                TextButton(onClick = { if (points.size >= 2) drawn(points.map(::toComp), false); points.clear() }, enabled = points.size >= 2) {
                    Text(stringResource(R.string.draw_done), color = KColors.Accent)
                }
            }
            TextButton(onClick = { points.clear(); onCancel() }) { Text(stringResource(R.string.draw_cancel), color = KColors.TextSecondary) }
        }
    }
}

/** The camera pyramid, the composition frame and the world axes, seen from the editor camera (the scene's own is [of]). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEditorGizmos(
    seen: FrameScene, of: FrameScene, project: KnsProject, toView: (Vec2) -> Offset, density: Float,
) {
    val cam = seen.camera
    fun at(w: Vec3): Offset? = cam.project(w)?.let(toView)
    fun line(a: Vec3, b: Vec3, color: Color, width: Float, dash: Boolean = false) {
        val p = at(a) ?: return
        val q = at(b) ?: return
        drawLine(color, p, q, strokeWidth = width * density, pathEffect = if (dash) PathEffect.dashPathEffect(floatArrayOf(14f, 10f)) else null)
    }
    // Composition frame on z = 0
    val frame = EditorCamera.compositionFrame(project.composition)
    for (i in 0 until 4) line(frame[i], frame[(i + 1) % 4], Color.White.copy(alpha = 0.55f), 1.5f, dash = true)
    // World axes at the origin
    val len = project.composition.height * 0.12f
    line(Vec3.ZERO, Vec3(len, 0f, 0f), KColors.AxisX, 2.5f)
    line(Vec3.ZERO, Vec3(0f, -len, 0f), KColors.AxisY, 2.5f)
    line(Vec3.ZERO, Vec3(0f, 0f, -len), KColors.AxisZ, 2.5f)
    // The scene camera as a pyramid: apex = the camera, base = the picture it frames
    val f = EditorCamera.frustum(of.camera, project.composition.aspect, EditorCamera.gizmoDepth(of.camera, project.composition))
    val color = KColors.Accent
    for (c in f.corners) line(f.apex, c, color.copy(alpha = 0.8f), 1.5f)
    for (i in 0 until 4) line(f.corners[i], f.corners[(i + 1) % 4], color, 2.5f)
    line(f.corners[0], f.upTip, color, 2f)
    line(f.corners[1], f.upTip, color, 2f)
    at(f.apex)?.let { drawCircle(color, 5f * density, it) }
}

private const val DOUBLE_TAP_MS = 300L

/**
 * The vertical pill beside the preview: the camera (what is exported), the editor view (free camera, double tap the
 * preview to centre it again) and a third slot: "enter the camera" so gestures move the real camera, or, once inside,
 * the auto keyframe switch.
 */
@Composable
fun ViewModePill(vm: EditorViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view by vm.editorView.collectAsState()
    Column(
        modifier.clip(KShapes.Pill).background(KColors.SurfaceAlt).padding(4.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PillItem(Lucide.Video, stringResource(R.string.view_camera), view.mode != EditorViewMode.EDITOR) { vm.setViewMode(EditorViewMode.CAMERA) }
        PillItem(Lucide.Eye, stringResource(R.string.view_editor), view.mode == EditorViewMode.EDITOR) { vm.setViewMode(EditorViewMode.EDITOR) }
        if (view.mode == EditorViewMode.INSIDE) {
            PillItem(Lucide.Diamond, stringResource(R.string.auto_keyframe), AppSettings.autoKeyframe) { AppSettings.setAutoKeyframe(context, !AppSettings.autoKeyframe) }
        } else {
            PillItem(Lucide.Move3d, stringResource(R.string.enter_camera), false) { vm.enterCamera() }
        }
    }
}

@Composable
private fun PillItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(KDims.MinTouch).clip(CircleShape).background(if (selected) KColors.Primary else Color.Transparent)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (selected) KColors.White else KColors.TextPrimary, modifier = Modifier.size(22.dp))
    }
}

/** Distance a camera moves along its view direction for a pinch that doubles the zoom. */
private const val CAMERA_DOLLY = 1000f

/** A point or directional light on screen. [comp] is in composition pixels (may lie outside the frame). */
private class LightHandle(val layerId: String, val comp: Vec2, val target: Vec2?, val kind: LightKind)

private fun lightHandles(project: KnsProject, scene: FrameScene): List<LightHandle> {
    val out = ArrayList<LightHandle>()
    LayerTree.walk(project.layers) { l, _ ->
        val light = l.light
        if (l.type != LayerType.LIGHT || light == null || light.kind == LightKind.AMBIENT || !l.visible) return@walk
        val local = scene.time - LayerTree.containerOffset(project, l.id) - l.start
        if (local < 0.0 || local >= l.duration) return@walk
        val parent = SceneEvaluator.parentSpace3D(project, l.id, scene.time) ?: return@walk
        val comp = scene.camera.project(parent.transformPoint(light.position.at(local))) ?: return@walk
        out += LightHandle(l.id, comp, scene.camera.project(parent.transformPoint(light.target.at(local))), light.kind)
    }
    return out
}

private fun compToViewClamped(c: Vec2, v: ViewportRect, compW: Int, compH: Int, w: Int, h: Int, margin: Float): Offset {
    val s = v.width / compW
    val o = Offset(v.left + (c.x + compW / 2f) * s, v.top + (c.y + compH / 2f) * s)
    return Offset(o.x.coerceIn(margin, w - margin), o.y.coerceIn(margin, h - margin))
}

/** One drag/pinch interaction on the viewport. */
private fun interface Gesture {
    /** [pan] in composition pixels since the gesture started; [zoom]/[rotation] accumulated. */
    fun update(pan: Vec2, zoom: Float, rotation: Float)
}

/** Vertices of a selected `path` shape in composition pixels. */
private fun pathHandles(project: KnsProject, id: String, scene: FrameScene, geometry: SceneGeometry): List<Vec2>? {
    val layer = LayerTree.find(project, id) ?: return null
    val pts = layer.shape?.takeIf { it.kind == dev.kinesis.core.model.ShapeKind.PATH }?.path?.points ?: return null
    val node = geometry.findNode(scene, id) as? dev.kinesis.core.scene.Node2D ?: return null
    return pts.map { node.matrix.apply(it.point) }
}

/** Screen-space handles of the selected 3D layer's local axes: (axis index, origin, tip) in composition pixels. */
private fun axisHandles(project: KnsProject, id: String, scene: FrameScene): List<Triple<Int, Vec2, Vec2>>? {
    val layer = LayerTree.find(project, id) ?: return null
    if (!layer.hasTransform3D) return null
    val parent = SceneEvaluator.parentSpace3D(project, id, scene.time) ?: return null
    val local = scene.time - LayerTree.containerOffset(project, id) - layer.start
    val pos = layer.transform3d.position.at(local)
    val size = (layer.object3d?.size ?: layer.model3d?.size)?.at(local) ?: 200f
    val len = size * AXIS_LENGTH
    val origin = scene.camera.project(parent.transformPoint(pos)) ?: return null
    val axes = listOf(Vec3(len, 0f, 0f), Vec3(0f, -len, 0f), Vec3(0f, 0f, -len))
    return axes.mapIndexedNotNull { i, a -> scene.camera.project(parent.transformPoint(pos + a))?.let { Triple(i, origin, it) } }
}

/**
 * Navigation of the editor view: one finger orbits, two fingers slide and pinch. Works on the increments of the
 * accumulated pan/zoom the pointer loop reports, so lifting or adding a finger never makes the view jump.
 */
private class NavGesture(private val vm: EditorViewModel, private val viewScale: Float, private val compHeight: Int) {
    private var lastPan = Offset.Zero
    private var lastZoom = 1f
    private var lastPointers = 1

    fun update(pan: Offset, zoom: Float, pointers: Int) {
        if (pointers != lastPointers) {
            lastPointers = pointers
            lastPan = pan
            lastZoom = zoom
            return
        }
        val d = pan - lastPan
        val z = if (lastZoom > 1e-4f) zoom / lastZoom else 1f
        lastPan = pan
        lastZoom = zoom
        var v = vm.editorView.value
        v = if (pointers >= 2) {
            EditorCamera.zoom(EditorCamera.pan(v, d.x / viewScale, d.y / viewScale, compHeight), z)
        } else {
            EditorCamera.orbit(v, d.x, d.y)
        }
        vm.updateEditorView(v)
    }
}

/** Writes a camera value, as a keyframe when [keyed] (auto-keyframe while inside the camera). */
private fun <T> dev.kinesis.core.edit.AnimProp<T>.put(layer: Layer, local: Double, value: T, keyed: Boolean): Layer =
    if (keyed) setKeyed(layer, local, value) else setValue(layer, local, value)

private fun startGesture(
    vm: EditorViewModel,
    scene: FrameScene,
    downComp: Vec2,
    viewScale: Float,
    handleRadiusPx: Float,
    tool: Tool3D,
    geometry: SceneGeometry,
    /** Inside the camera: the drag moves the active camera whatever is selected, recording keyframes with auto-keyframe on. */
    inside: Boolean = false,
): Gesture? {
    val id = (if (inside) vm.activeCameraId() else null) ?: vm.selection.value ?: return null
    val keyed = inside && AppSettings.autoKeyframe
    val project = vm.current
    var layer = LayerTree.find(project, id) ?: return null
    if (layer.locked) return null
    val key = "viewport:$id:${System.nanoTime()}"
    val local = vm.localTime(layer)

    when {
        layer.type == LayerType.CAMERA -> {
            if (layer.camera?.position == null) {
                vm.updateLayer(id, key) { LayerProps.withExplicitCameraPosition(it, project.composition.height) }
                layer = LayerTree.find(vm.current, id) ?: return null
            }
            val prop = LayerProps.typed<Vec3>(LayerProps.find(layer, "camera.position") ?: return null)
            if (layer.camera!!.aim == CameraAim.ROTATION) {
                // Position and rotation are independent: a drag turns the camera in place, a pinch dollies along the view direction.
                val rotProp = LayerProps.typed<Vec3>(LayerProps.find(layer, "camera.rotation") ?: return null)
                val pos0 = prop.valueAt(layer, local)
                val rot0 = rotProp.valueAt(layer, local)
                val forward = Mat4.rotationXYZ(rot0).transformVector(Vec3(0f, 0f, 1f))
                return Gesture { pan, zoom, rotation ->
                    vm.updateLayer(id, key) { l ->
                        var x = rotProp.put(l, local, Vec3(rot0.x + pan.y * 0.2f, rot0.y - pan.x * 0.2f, rot0.z + rotation), keyed)
                        if (abs(zoom - 1f) > 0.001f) x = prop.put(x, local, pos0 + forward * ((zoom - 1f) * CAMERA_DOLLY), keyed)
                        x
                    }
                }
            }
            val target = layer.camera!!.target.at(local)
            val start = prop.valueAt(layer, local) - target
            val r0 = start.length().coerceAtLeast(1f)
            val yaw0 = atan2(start.x, -start.z)
            val pitch0 = asin((-start.y / r0).coerceIn(-1f, 1f))
            return Gesture { pan, zoom, _ ->
                val yaw = yaw0 + Math.toRadians(pan.x * 0.3).toFloat()
                val pitch = (pitch0 + Math.toRadians(pan.y * 0.3).toFloat()).coerceIn(-1.48f, 1.48f)
                val r = r0 / zoom.coerceAtLeast(0.05f)
                val offset = Vec3(r * cos(pitch) * sin(yaw), -r * sin(pitch), -r * cos(pitch) * cos(yaw))
                vm.updateLayer(id, key) { l -> prop.put(l, local, target + offset, keyed) }
            }
        }
        layer.type == LayerType.LIGHT -> {
            val prop = LayerProps.typed<Vec3>(LayerProps.find(layer, "light.position") ?: return null)
            val start = prop.valueAt(layer, local)
            val parent = SceneEvaluator.parentSpace3D(project, id, vm.time.value) ?: Mat4.identity()
            val cam = scene.camera
            val unit = 100f
            val o = cam.project(parent.transformPoint(start))
            val ax = cam.project(parent.transformPoint(start + Vec3(unit, 0f, 0f)))
            val ay = cam.project(parent.transformPoint(start + Vec3(0f, unit, 0f)))
            return Gesture { pan, _, _ ->
                var dx = pan.x
                var dy = pan.y
                if (o != null && ax != null && ay != null) {
                    val a = ax - o
                    val b = ay - o
                    val det = a.x * b.y - a.y * b.x
                    if (abs(det) > 1e-3f) {
                        dx = (pan.x * b.y - pan.y * b.x) / det * unit
                        dy = (a.x * pan.y - a.y * pan.x) / det * unit
                    }
                }
                vm.setProperty(id, prop, Vec3(start.x + dx, start.y + dy, start.z), key)
            }
        }
        layer.hasTransform3D -> return start3D(vm, layer, scene, downComp, viewScale, handleRadiusPx, tool, key, local)
        layer.type.is2DVisual && pathVertexAt(project, id, scene, geometry, downComp, handleRadiusPx / viewScale) != null -> {
            val index = pathVertexAt(project, id, scene, geometry, downComp, handleRadiusPx / viewScale)!!
            val node = geometry.findNode(scene, id) as? dev.kinesis.core.scene.Node2D ?: return null
            val inv = node.matrix.inverse() ?: return null
            val start = layer.shape?.path?.points?.getOrNull(index)?.point ?: return null
            val startComp = node.matrix.apply(start)
            return Gesture { pan, _, _ ->
                val local = inv.apply(startComp + pan)
                vm.updateLayer(id, key) { l ->
                    l.updateShape { sh -> sh.path?.let { pth -> sh.copy(path = dev.kinesis.core.edit.PathOps.movePoint(pth, index, local)) } ?: sh }
                }
            }
        }
        layer.hasTransform2D -> {
            // The active camera: a 2D layer under a 3D parent is dragged in its projected parent space.
            val parent = SceneEvaluator.parentSpace2D(project, id, vm.time.value, scene.camera) ?: Affine2D.IDENTITY
            val inv = parent.inverse() ?: Affine2D.IDENTITY
            val posProp = LayerProps.typed<Vec2>(LayerProps.find(layer, "transform.position")!!)
            val scaleProp = LayerProps.typed<Vec2>(LayerProps.find(layer, "transform.scale")!!)
            val rotProp = LayerProps.typed<Float>(LayerProps.find(layer, "transform.rotation")!!)
            val pos0 = posProp.valueAt(layer, local)
            val scale0 = scaleProp.valueAt(layer, local)
            val rot0 = rotProp.valueAt(layer, local)
            return Gesture { pan, zoom, rotation ->
                vm.updateLayer(id, key) { l ->
                    var x = posProp.setValue(l, local, pos0 + inv.applyVector(pan))
                    if (abs(zoom - 1f) > 0.001f) x = scaleProp.setValue(x, local, Vec2(scale0.x * zoom, scale0.y * zoom))
                    if (abs(rotation) > 0.01f) x = rotProp.setValue(x, local, rot0 + rotation)
                    x
                }
            }
        }
    }
    return null
}

private fun pathVertexAt(project: KnsProject, id: String, scene: FrameScene, geometry: SceneGeometry, p: Vec2, radius: Float): Int? {
    val handles = pathHandles(project, id, scene, geometry) ?: return null
    val best = handles.withIndex().minByOrNull { (_, h) -> hypot(h.x - p.x, h.y - p.y) } ?: return null
    return best.index.takeIf { hypot(best.value.x - p.x, best.value.y - p.y) <= radius }
}

private fun start3D(
    vm: EditorViewModel,
    layer: Layer,
    scene: FrameScene,
    downComp: Vec2,
    viewScale: Float,
    handleRadiusPx: Float,
    tool: Tool3D,
    key: String,
    local: Double,
): Gesture? {
    val id = layer.id
    val project = vm.current
    val parent = SceneEvaluator.parentSpace3D(project, id, vm.time.value) ?: Mat4.identity()
    val posProp = LayerProps.typed<Vec3>(LayerProps.find(layer, "transform3d.position")!!)
    val rotProp = LayerProps.typed<Vec3>(LayerProps.find(layer, "transform3d.rotation")!!)
    val scaleProp = LayerProps.typed<Vec3>(LayerProps.find(layer, "transform3d.scale")!!)
    val pos0 = posProp.valueAt(layer, local)
    val rot0 = rotProp.valueAt(layer, local)
    val scale0 = scaleProp.valueAt(layer, local)
    val cam = scene.camera

    // Constrained move along an axis handle?
    val handles = axisHandles(project, id, scene)
    val hit = handles?.minByOrNull { (_, _, tip) -> hypot(tip.x - downComp.x, tip.y - downComp.y) }
    if (tool == Tool3D.MOVE && hit != null && hypot(hit.third.x - downComp.x, hit.third.y - downComp.y) * viewScale < handleRadiusPx) {
        val (axisIndex, from, to) = hit
        val screenAxis = to - from
        val len2 = screenAxis.x * screenAxis.x + screenAxis.y * screenAxis.y
        val size = (layer.object3d?.size ?: layer.model3d?.size)?.at(local) ?: 200f
        val worldLen = size * AXIS_LENGTH
        val axis = when (axisIndex) { 0 -> Vec3(1f, 0f, 0f); 1 -> Vec3(0f, -1f, 0f); else -> Vec3(0f, 0f, -1f) }
        return Gesture { pan, _, _ ->
            if (len2 < 1f) return@Gesture
            val k = (pan.x * screenAxis.x + pan.y * screenAxis.y) / len2 * worldLen
            vm.setProperty(id, posProp, pos0 + axis * k, key)
        }
    }

    if (tool == Tool3D.ROTATE) {
        return Gesture { pan, _, rotation ->
            vm.setProperty(id, rotProp, Vec3(rot0.x - pan.y * 0.4f, rot0.y + pan.x * 0.4f, rot0.z + rotation), key)
        }
    }

    // Free move in the parent's XY plane, solved through the projected X and Y axes.
    val unit = 100f
    val o = cam.project(parent.transformPoint(pos0))
    val ax = cam.project(parent.transformPoint(pos0 + Vec3(unit, 0f, 0f)))
    val ay = cam.project(parent.transformPoint(pos0 + Vec3(0f, unit, 0f)))
    return Gesture { pan, zoom, rotation ->
        var dx = pan.x
        var dy = pan.y
        if (o != null && ax != null && ay != null) {
            val a = ax - o
            val b = ay - o
            val det = a.x * b.y - a.y * b.x
            if (abs(det) > 1e-3f) {
                dx = (pan.x * b.y - pan.y * b.x) / det * unit
                dy = (a.x * pan.y - a.y * pan.x) / det * unit
            }
        }
        vm.updateLayer(id, key) { l ->
            var x = posProp.setValue(l, local, Vec3(pos0.x + dx, pos0.y + dy, pos0.z))
            if (abs(zoom - 1f) > 0.001f) x = scaleProp.setValue(x, local, scale0 * zoom)
            if (abs(rotation) > 0.01f) x = rotProp.setValue(x, local, Vec3(rot0.x, rot0.y, rot0.z + rotation))
            x
        }
    }
}
