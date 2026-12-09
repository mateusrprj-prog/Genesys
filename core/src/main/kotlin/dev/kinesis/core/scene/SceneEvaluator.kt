package dev.kinesis.core.scene

import dev.kinesis.core.knsfx.KnsfxScripts
import dev.kinesis.core.anim.at
import dev.kinesis.core.expr.ExprScope
import dev.kinesis.core.expr.ExpressionResolver
import dev.kinesis.core.expr.TextExpression
import dev.kinesis.core.math.Affine2D
import dev.kinesis.core.math.Color
import dev.kinesis.core.math.Mat4
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.math.Vec3
import dev.kinesis.core.math.clamp
import dev.kinesis.core.model.CameraAim
import dev.kinesis.core.model.CameraContent
import dev.kinesis.core.model.Composition
import dev.kinesis.core.model.Effect
import dev.kinesis.core.model.EffectRegistry
import dev.kinesis.core.model.ParamType
import dev.kinesis.core.model.KnsProject
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerType
import dev.kinesis.core.model.LightContent
import dev.kinesis.core.model.LightKind
import dev.kinesis.core.model.Mask
import dev.kinesis.core.model.MatteMode
import dev.kinesis.core.model.Material
import dev.kinesis.core.model.Primitive
import dev.kinesis.core.model.resolve
import dev.kinesis.core.model.ShapeContent
import dev.kinesis.core.model.TextContent
import dev.kinesis.core.model.Text3D
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * Resolves a project at a point in time into a [FrameScene]. Pure and deterministic: the same project and
 * time always produce the same scene, which is what makes preview and export identical.
 */
object SceneEvaluator {

    const val NEAR_PLANE = 10f
    const val FAR_PLANE = 200_000f

    fun evaluate(project: KnsProject, time: Double): FrameScene = ExprScope.with(project.composition) { evaluateScene(project, time) }

    private fun evaluateScene(project: KnsProject, time: Double): FrameScene {
        val comp = project.composition
        val camera = evaluateCamera(project, time)
        val (ambient, lights) = evaluateLights(project, time)
        val nodes = evaluateContainer(project.layers, time, Affine2D.IDENTITY, camera, comp, view2D = cameraView2D(camera, comp))
        return FrameScene(time, comp.width, comp.height, comp.background, camera, ambient, lights, nodes, comp.environment)
    }

    // ------------------------------------------------------------------ containers

    private fun evaluateContainer(
        layers: List<Layer>,
        containerTime: Double,
        containerMatrix: Affine2D,
        camera: CameraState,
        comp: Composition,
        /** Top level only: the camera's effect on 2D layers (3D layers already go through the camera). */
        view2D: Affine2D = Affine2D.IDENTITY,
    ): List<RenderNode> {
        val byId = layers.associateBy { it.id }
        // Layers used as track mattes are hidden; they are only drawn into the matte.
        val matteSources = layers.mapNotNullTo(HashSet()) { l -> l.matte?.layer?.takeIf { l.visible } }
        val result = ArrayList<RenderNode>()
        for (layer in layers) {
            if ((!layer.type.isVisual && layer.type != LayerType.NULL) || !layer.isActiveAt(containerTime) || layer.id in matteSources) continue
            var matte: MatteRef? = null
            val m = layer.matte
            if (m != null) {
                val source = byId[m.layer]
                val inverted = m.mode == MatteMode.ALPHA_INVERTED || m.mode == MatteMode.LUMA_INVERTED
                val node = if (source != null && containerTime >= source.start && containerTime < source.end) {
                    evaluateLayer(source, byId, containerTime, containerMatrix, camera, comp, null, view2D)
                } else {
                    null
                }
                // An absent matte hides the layer; an absent inverted matte reveals all of it.
                if (node == null && !inverted) continue
                if (node != null) matte = MatteRef(node, m.mode)
            }
            evaluateLayer(layer, byId, containerTime, containerMatrix, camera, comp, matte, view2D)?.let { result += it }
        }
        return result
    }

    private fun evaluateLayer(
        layer0: Layer,
        siblings: Map<String, Layer>,
        containerTime0: Double,
        /** Enclosing groups' 2D transform, without the camera's effect on the 2D plane (see [view2D]). */
        containerMatrix: Affine2D,
        camera: CameraState,
        comp: Composition,
        matte: MatteRef?,
        /** The active camera's effect on the 2D plane (identity inside groups and for cross-parented layers). */
        view2D: Affine2D = Affine2D.IDENTITY,
    ): RenderNode? {
        val containerTime = posterized(layer0, containerTime0)
        val t = layer0.localTime(containerTime)
        // Expressions first, then the scripts of custom (.knsfx) effects, which act on the resolved transform.
        val layer = KnsfxScripts.apply(ExpressionResolver.resolve(layer0, siblings, containerTime, comp), t, comp)
        val transition = Transitions.evaluate(layer, t, comp)
        fun effects(toComp: Affine2D) = resolveEffects(layer.effects, t, toComp, duration = layer.duration, timeSlice = { index ->
            val base = layer.copy(effects = layer.effects.take(index))
            TimeSliceSource(layer.id, Math.round(containerTime * comp.fps).toInt()) { back ->
                val ct = containerTime - back * comp.frameDuration
                if (back < 0 || !layer.isActiveAt(ct)) null else evaluateLayer(base, siblings, ct, containerMatrix, camera, comp, null, view2D)
            }
        }) { index, delay, count, decay ->
            // Echo copies: the layer at earlier times, with only the effects placed before the echo.
            val base = layer.copy(effects = layer.effects.take(index))
            (1..count).mapNotNull { k ->
                val ct = containerTime - k * delay
                if (!layer.isActiveAt(ct)) return@mapNotNull null
                evaluateLayer(base, siblings, ct, containerMatrix, camera, comp, null, view2D)?.let { EchoSample(it, decay.toDouble().pow(k).toFloat()) }
            }
        }
        return when {
            layer.type == LayerType.NULL -> evaluateNull(layer, siblings, containerTime, containerMatrix, camera, comp, view2D)
            layer.type.isRendered3D -> evaluate3D(layer, siblings, containerTime, containerMatrix, camera, comp, transition, ::effects)
            layer.type == LayerType.GROUP -> {
                // A group under a 3D parent is projected through the camera like a 2D layer; its children
                // then live in that projected space, so they must not get the camera's 2D effect again.
                val cross = isCrossParented(layer, siblings)
                val parent = if (cross) projectedParentMatrix(layer, siblings, containerTime, camera, comp) ?: return null
                    else parentMatrix2D(layer, siblings, containerTime)
                val world = containerMatrix * parent * localMatrix2D(layer, t)
                val pivot = world.apply(layer.transform.anchor.at(t))
                val transitionMatrix = transition.matrix(pivot)
                val matrix = transitionMatrix * (if (cross) world else view2D * world)
                // Children get the group's world with its transition but without the camera's 2D effect:
                // each 2D child applies view2D itself (pure) or skips it (cross-parented, already projected).
                val children = evaluateContainer(layer.layers, t, transitionMatrix * world, camera, comp, if (cross) Affine2D.IDENTITY else view2D)
                GroupNode(
                    layerId = layer.id,
                    matrix = matrix,
                    opacity = (layer.transform.opacity.at(t) * transition.opacity * wipeFallback(transition)).clamp(0f, 1f),
                    blendMode = layer.blendMode,
                    effects = effects(matrix),
                    motionBlur = layer.motionBlur,
                    transitionBlur = transition.blur,
                    masks = resolveMasks(layer.masks, t),
                    matte = matte,
                    children = children,
                )
            }
            layer.type.is2DVisual -> {
                val content = content2D(layer, t, siblings, containerTime, comp) ?: return null
                // A 2D layer under a 3D parent (or the camera) lives in 3D space: its parent space is the
                // parents' 3D world matrix projected through the camera, so it inherits the parent's
                // position, rotation and scale like a 3D layer (After Effects behaviour). The camera is
                // already in the projection, so its 2D effect must not be applied on top of it.
                val cross = isCrossParented(layer, siblings)
                val parent = if (cross) projectedParentMatrix(layer, siblings, containerTime, camera, comp) ?: return null
                    else parentMatrix2D(layer, siblings, containerTime)
                val world = (if (cross) containerMatrix else view2D * containerMatrix) * parent * localMatrix2D(layer, t)
                val pivot = world.apply(layer.transform.anchor.at(t))
                val matrix = transition.matrix(pivot) * world
                Node2D(
                    layerId = layer.id,
                    layerType = layer.type,
                    matrix = matrix,
                    opacity = (layer.transform.opacity.at(t) * transition.opacity).clamp(0f, 1f),
                    blendMode = layer.blendMode,
                    effects = effects(matrix),
                    motionBlur = layer.motionBlur,
                    transitionBlur = transition.blur,
                    masks = resolveMasks(layer.masks, t),
                    matte = matte,
                    wipe = transition.wipe,
                    content = content,
                    // Puppet / mesh warp: só deforma quando há deslocamento (resolve devolve null senão).
                    puppet = layer.puppet?.resolve(t),
                )
            }
            else -> null
        }
    }

    private fun evaluate3D(
        layer: Layer,
        siblings: Map<String, Layer>,
        containerTime: Double,
        containerMatrix: Affine2D,
        camera: CameraState,
        comp: Composition,
        transition: TransitionState,
        effects: (Affine2D) -> List<ResolvedEffect>,
    ): RenderNode? {
        val t = layer.localTime(containerTime)
        val world = parentMatrix3D(layer, siblings, containerTime, comp) * localMatrix3D(layer, t)
        val (primitive, assetId, size, material) = when (layer.type) {
            LayerType.OBJECT3D -> {
                val o = layer.object3d ?: return null
                if (o.primitive == Primitive.EMPTY) return null
                // Text meshes are built in pixels: no size scaling.
                val size = if (o.primitive == Primitive.TEXT) 1f else o.size.at(t)
                Quad(o.primitive, null, size, resolveMaterial(o.material, t))
            }
            LayerType.MODEL3D -> {
                val m = layer.model3d ?: return null
                Quad(null, m.asset, m.size.at(t), m.material?.let { resolveMaterial(it, t) })
            }
            else -> return null
        }
        val model = world * Mat4.scale(size, size, size)
        val text3d = if (primitive == Primitive.TEXT) layer.object3d?.text ?: Text3D() else null
        val pivot = camera.project(world.transformPoint(Vec3.ZERO)) ?: Vec2.ZERO
        return Node3D(
            layerId = layer.id,
            layerType = layer.type,
            model = model,
            primitive = primitive,
            modelAssetId = assetId,
            material = material,
            opacity = (layer.transform3d.opacity.at(t) * transition.opacity * wipeFallback(transition)).clamp(0f, 1f),
            blendMode = layer.blendMode,
            effects = effects(containerMatrix * Affine2D.translate(pivot)),
            motionBlur = layer.motionBlur,
            transitionBlur = transition.blur,
            post = containerMatrix * transition.matrix(pivot),
            text3d = text3d,
        )
    }

    /** Null objects draw nothing; the node only tells editors where the layer's transform is. */
    private fun evaluateNull(
        layer: Layer,
        siblings: Map<String, Layer>,
        containerTime: Double,
        containerMatrix: Affine2D,
        camera: CameraState,
        comp: Composition,
        view2D: Affine2D = Affine2D.IDENTITY,
    ): NullNode? {
        val t = layer.localTime(containerTime)
        return if (layer.is3DLayer) {
            NullNode(layer.id, true, Affine2D.IDENTITY, parentMatrix3D(layer, siblings, containerTime, comp) * localMatrix3D(layer, t), containerMatrix)
        } else {
            // A 2D null under a 3D parent is projected through the camera like any 2D layer.
            val cross = isCrossParented(layer, siblings)
            val parent = if (cross) projectedParentMatrix(layer, siblings, containerTime, camera, comp) ?: return null
                else parentMatrix2D(layer, siblings, containerTime)
            val matrix = (if (cross) containerMatrix else view2D * containerMatrix) * parent * localMatrix2D(layer, t)
            NullNode(layer.id, false, matrix, Mat4.identity(), Affine2D.IDENTITY)
        }
    }

    /** Wipes need content bounds; groups and 3D layers fade instead. */
    private fun wipeFallback(t: TransitionState): Float = t.wipe?.progress ?: 1f

    private data class Quad(val primitive: Primitive?, val asset: String?, val size: Float, val material: ResolvedMaterial?)

    // ------------------------------------------------------------------ transforms

    fun localMatrix2D(layer: Layer, t: Double): Affine2D {
        val tr = layer.transform
        return Affine2D.layer(tr.position.at(t), tr.anchor.at(t), tr.scale.at(t), tr.rotation.at(t), tr.skew.at(t))
    }

    fun localMatrix3D(layer: Layer, t: Double): Mat4 {
        val tr = layer.transform3d
        return Mat4.layer(tr.position.at(t), tr.anchor.at(t), tr.scale.at(t), tr.rotation.at(t))
    }

    /** Product of the parents' local matrices (outermost first). Parents are evaluated at their own local time. */
    fun parentMatrix2D(layer: Layer, siblings: Map<String, Layer>, containerTime: Double): Affine2D {
        var m = Affine2D.IDENTITY
        for (p in parentChain(layer, siblings)) {
            if (!p.hasTransform2D) break
            m = localMatrix2D(resolved(p, siblings, containerTime), p.localTime(containerTime)) * m
        }
        return m
    }

    /**
     * Product of the parents' local matrices (outermost first), crossing 2D/3D boundaries: a 2D parent contributes
     * its 2D transform embedded in the z = 0 plane, a camera parent its own world matrix, a 3D parent its 3D
     * transform. Parents are evaluated at their own local time. For a purely 3D chain this is exactly the old
     * result; for a mixed chain it is the parent space the child is evaluated in (projected to 2D for 2D children).
     */
    fun parentMatrix3D(layer: Layer, siblings: Map<String, Layer>, containerTime: Double, comp: Composition): Mat4 {
        var m = Mat4.identity()
        for (p in parentChain(layer, siblings).asReversed()) {
            val pl = resolved(p, siblings, containerTime)
            val lt = p.localTime(containerTime)
            m = when {
                p.hasTransform3D -> m * localMatrix3D(pl, lt)
                p.hasTransform2D -> m * localMatrix2D(pl, lt).toMat4()
                p.type == LayerType.CAMERA -> m * localMatrixCamera(pl, lt, comp)
                else -> break
            }
        }
        return m
    }

    /**
     * A camera's own local matrix (position + orientation): how a child of the camera is placed in the world.
     * It is the inverse of the camera's view matrix, so it matches [evaluateCamera] for a camera with no parent.
     */
    fun localMatrixCamera(layer: Layer, t: Double, comp: Composition): Mat4 {
        val cam = layer.camera ?: return Mat4.identity()
        val fov = cam.fov.at(t).clamp(1f, 170f)
        val pos = cam.position?.at(t) ?: Vec3(0f, 0f, -defaultCameraDistance(comp.height, fov))
        val view = if (cam.aim == CameraAim.ROTATION) {
            val r = Mat4.rotationXYZ(cam.rotation.at(t))
            Mat4.lookAt(pos, pos + r.transformVector(Vec3(0f, 0f, 1f)), r.transformVector(Vec3(0f, -1f, 0f)))
        } else {
            Mat4.lookAt(pos, cam.target.at(t), Vec3(0f, -1f, 0f))
        }
        return view.inverse() ?: Mat4.translation(pos)
    }

    /** True when the layer's parent chain includes a 3D (or camera) parent: the layer is evaluated in 3D space. */
    fun isCrossParented(layer: Layer, siblings: Map<String, Layer>): Boolean =
        parentChain(layer, siblings).any { it.hasTransform3D || it.type == LayerType.CAMERA }

    /**
     * The parent space of a 2D layer whose chain goes through 3D, as a 2D transform in composition pixels: the
     * parents' 3D world matrix projected through the camera (linearised at the parent origin, like [cameraView2D]).
     * Null when the parent plane is behind the camera.
     *
     * A 2D layer has no z, so parented straight to a camera it would sit on the camera itself and vanish. Its
     * plane is therefore the plane the camera looks at, at the target distance, so it stays glued to the view
     * (and does not jump when linked to a camera that looks at the composition centre).
     */
    fun projectedParentMatrix(
        layer: Layer,
        siblings: Map<String, Layer>,
        containerTime: Double,
        camera: CameraState,
        comp: Composition,
    ): Affine2D? {
        var world = parentMatrix3D(layer, siblings, containerTime, comp)
        val direct = layer.parent?.let { siblings[it] }
        if (direct?.type == LayerType.CAMERA) {
            val cam = resolved(direct, siblings, containerTime).camera ?: return null
            val t = direct.localTime(containerTime)
            val fov = cam.fov.at(t).clamp(1f, 170f)
            val pos = cam.position?.at(t) ?: Vec3(0f, 0f, -defaultCameraDistance(comp.height, fov))
            val dist = if (cam.aim == CameraAim.ROTATION) defaultCameraDistance(comp.height, fov)
                else (cam.target.at(t) - pos).length()
            world *= Mat4.translation(0f, 0f, -dist.coerceAtLeast(1f))
        }
        val k = comp.height / 4f
        val p0 = camera.project(world.transformPoint(Vec3.ZERO)) ?: return null
        val px = camera.project(world.transformPoint(Vec3(k, 0f, 0f))) ?: return null
        val py = camera.project(world.transformPoint(Vec3(0f, k, 0f))) ?: return null
        return Affine2D(a = (px.x - p0.x) / k, b = (px.y - p0.y) / k, c = (py.x - p0.x) / k, d = (py.y - p0.y) / k, tx = p0.x, ty = p0.y)
    }

    /** [layer] with its expressions evaluated at [containerTime] (unchanged outside an evaluation or without expressions). */
    private fun resolved(layer: Layer, siblings: Map<String, Layer>, containerTime: Double): Layer {
        val comp = ExprScope.comp ?: return layer
        return KnsfxScripts.apply(ExpressionResolver.resolve(layer, siblings, containerTime, comp), layer.localTime(containerTime), comp)
    }

    private fun parentChain(layer: Layer, siblings: Map<String, Layer>): List<Layer> {
        val chain = ArrayList<Layer>()
        val seen = hashSetOf(layer.id)
        var cur = layer.parent?.let { siblings[it] }
        while (cur != null && seen.add(cur.id)) {
            chain += cur
            cur = cur.parent?.let { siblings[it] }
        }
        return chain
    }

    // ------------------------------------------------------------------ content

    private fun content2D(layer: Layer, t: Double, siblings: Map<String, Layer>, containerTime: Double, comp: Composition): Content2D? = when (layer.type) {
        LayerType.TEXT -> textContent(layer.text ?: TextContent(), t, TextExpression.evaluate(layer, siblings, containerTime, comp))
        LayerType.SHAPE -> shapeContent(layer.shape ?: ShapeContent(), t)
        LayerType.IMAGE -> layer.image?.let { Content2D.Image(it.asset) }
        LayerType.VIDEO -> layer.video?.let { Content2D.Video(it.asset, it.sourceTime(t).coerceAtLeast(0.0), it.alphaPacked) }
        else -> null
    }

    private fun textContent(c: TextContent, t: Double, glyphStates: Array<GlyphState>?) = Content2D.Text(
        content = c.content,
        font = c.font,
        fontSize = c.fontSize.at(t).coerceAtLeast(1f),
        color = c.color.at(t),
        align = c.align,
        lineHeight = c.lineHeight,
        letterSpacing = c.letterSpacing.at(t),
        maxWidth = c.maxWidth,
        strokeColor = c.stroke?.takeIf { it.enabled }?.color?.at(t),
        strokeWidth = c.stroke?.takeIf { it.enabled }?.width?.at(t)?.coerceAtLeast(0f) ?: 0f,
        animators = c.animators,
        localTime = t,
        glyphStates = glyphStates,
    )

    private fun shapeContent(s: ShapeContent, t: Double) = Content2D.Shape(
        kind = s.kind,
        size = s.size.at(t).let { Vec2(it.x.coerceAtLeast(0f), it.y.coerceAtLeast(0f)) },
        roundness = s.roundness.at(t).coerceAtLeast(0f),
        sides = s.sides.at(t).roundToInt().coerceIn(3, 64),
        innerRatio = s.innerRatio.at(t).clamp(0f, 1f),
        path = s.path,
        fillEnabled = s.fill.enabled,
        fillColor = s.fill.color.at(t),
        gradient = s.fill.gradient,
        strokeEnabled = s.stroke.enabled,
        strokeColor = s.stroke.color.at(t),
        strokeWidth = s.stroke.width.at(t).coerceAtLeast(0f),
        cap = s.stroke.cap,
        join = s.stroke.join,
        trimStart = s.trim.start.at(t).clamp(0f, 1f),
        trimEnd = s.trim.end.at(t).clamp(0f, 1f),
        trimOffset = s.trim.offset.at(t),
    )

    private fun resolveMaterial(m: Material, t: Double) = ResolvedMaterial(
        color = m.color.at(t),
        metallic = m.metallic.at(t).clamp(0f, 1f),
        roughness = m.roughness.at(t).clamp(0.02f, 1f),
        emissive = m.emissive.at(t),
        textureAssetId = m.texture,
        shading = m.shading,
    )

    /**
     * Evaluates the enabled effects at layer-local time [t]. [toComp] maps layer-local pixels to composition pixels
     * (used for `point` parameters). [echoes] produces the copies of the `echo` effect at [index] in the list.
     */
    fun resolveEffects(
        effects: List<Effect>,
        t: Double,
        toComp: Affine2D = Affine2D.IDENTITY,
        /** Layer duration: gives custom shaders their `uProgress`. */
        duration: Double = 0.0,
        timeSlice: (index: Int) -> TimeSliceSource? = { null },
        echoes: (index: Int, delay: Double, count: Int, decay: Float) -> List<EchoSample> = { _, _, _, _ -> emptyList() },
    ): List<ResolvedEffect> {
        val origin = toComp.apply(Vec2.ZERO)
        val out = ArrayList<ResolvedEffect>()
        effects.forEachIndexed { index, e ->
            if (!e.enabled) return@forEachIndexed
            val spec = EffectRegistry.get(e.type) ?: return@forEachIndexed
            val values = HashMap<String, Any>()
            for (p in spec.params) {
                values[p.name] = when (p.type) {
                    ParamType.NUMBER -> p.clamp(e.number(p.name).at(t))
                    ParamType.INTEGER -> p.clamp(e.number(p.name).at(t).roundToInt().toFloat())
                    ParamType.COLOR -> e.color(p.name).at(t)
                    ParamType.POINT -> toComp.apply(e.point(p.name).at(t))
                    ParamType.BOOLEAN -> e.flag(p.name)
                    ParamType.CHOICE -> e.choice(p.name)
                    ParamType.STOPS -> e.stops(p.name).sortedBy { it.offset }
                }
            }
            val progress = if (duration > 0) (t / duration).coerceIn(0.0, 1.0).toFloat() else 0f
            var r = ResolvedEffect(e.type, values, t, origin, progress = progress)
            when (e.type) {
                "echo" -> r = ResolvedEffect(e.type, values, t, origin, echoes = echoes(index, r.f("delay").toDouble(), r.i("count"), r.f("decay")))
                "timeSlice" -> r = ResolvedEffect(e.type, values, t, origin, slices = timeSlice(index))
                else -> EffectMotion.transform(r)?.let { m -> r = ResolvedEffect(e.type, values, t, origin, transform = m) }
            }
            out += r
        }
        return out
    }

    /** `posterizeTime`: the whole layer is evaluated at the start of its current low-frame-rate frame. */
    private fun posterized(layer: Layer, containerTime: Double): Double {
        val e = layer.effects.firstOrNull { it.enabled && it.type == "posterizeTime" } ?: return containerTime
        val t = layer.localTime(containerTime)
        val fps = EffectRegistry.require("posterizeTime").param("fps").clamp(e.number("fps").at(t)).toDouble()
        val quantized = floor(t * fps + 1e-6) / fps
        return containerTime - (t - quantized)
    }

    private fun resolveMasks(masks: List<Mask>, t: Double): List<ResolvedMask> =
        masks.filter { it.enabled }.take(Mask.MAX_MASKS).map { m ->
            ResolvedMask(
                shape = m.shape,
                mode = m.mode,
                center = m.position.at(t),
                size = m.size.at(t).let { Vec2(it.x.coerceAtLeast(0f), it.y.coerceAtLeast(0f)) },
                roundness = m.roundness.at(t).coerceAtLeast(0f),
                feather = m.feather.at(t).coerceAtLeast(0f),
                opacity = m.opacity.at(t).clamp(0f, 1f),
                inverted = m.inverted,
            )
        }

    // ------------------------------------------------------------------ camera & lights

    /** Every camera/light layer active at [time], with its container time and siblings (for parenting). */
    private fun activeLayersOfType(project: KnsProject, time: Double, type: LayerType): List<Triple<Layer, Double, Map<String, Layer>>> {
        val out = ArrayList<Triple<Layer, Double, Map<String, Layer>>>()
        fun visit(layers: List<Layer>, containerTime: Double) {
            val byId by lazy { layers.associateBy { it.id } }
            for (l in layers) {
                if (!l.isActiveAt(containerTime)) continue
                if (l.type == type) out += Triple(l, containerTime, byId)
                if (l.type == LayerType.GROUP) visit(l.layers, l.localTime(containerTime))
            }
        }
        visit(project.layers, time)
        return out
    }

    fun defaultCameraDistance(height: Int, fov: Float): Float =
        (height / 2f) / tan(Math.toRadians(fov / 2.0)).toFloat()

    /** Id of the camera layer that is the active camera at [time] (the one drawn from), or null for the default camera. */
    fun activeCameraId(project: KnsProject, time: Double): String? =
        activeLayersOfType(project, time, LayerType.CAMERA).lastOrNull()?.first?.id

    fun evaluateCamera(project: KnsProject, time: Double): CameraState {
        val comp = project.composition
        val active = activeLayersOfType(project, time, LayerType.CAMERA).lastOrNull()
        var fov = CameraContent.DEFAULT_FOV
        var position = Vec3(0f, 0f, -defaultCameraDistance(comp.height, fov))
        var target = Vec3.ZERO
        var forward: Vec3? = null
        var up = Vec3(0f, -1f, 0f)
        var dof: ResolvedDof? = null
        var affects2D = false
        if (active != null) {
            val (layer0, containerTime, siblings) = active
            val layer = resolved(layer0, siblings, containerTime)
            val cam = layer.camera ?: CameraContent()
            affects2D = cam.affects2D
            val t = layer.localTime(containerTime)
            fov = cam.fov.at(t).clamp(1f, 170f)
            val parent = parentMatrix3D(layer, siblings, containerTime, comp)
            position = parent.transformPoint(cam.position?.at(t) ?: Vec3(0f, 0f, -defaultCameraDistance(comp.height, fov)))
            if (cam.aim == CameraAim.ROTATION) {
                // The camera's own axes: +z forward, +y down, turned by `rotation` and then by the parent's transform.
                val r = Mat4.rotationXYZ(cam.rotation.at(t))
                forward = parent.transformVector(r.transformVector(Vec3(0f, 0f, 1f))).normalized()
                up = parent.transformVector(r.transformVector(Vec3(0f, -1f, 0f))).normalized()
                target = position + forward * defaultCameraDistance(comp.height, fov)
            } else {
                target = parent.transformPoint(cam.target.at(t))
            }
            cam.dof?.takeIf { it.enabled }?.let { d ->
                val blur = d.blur.at(t).clamp(0f, 200f)
                if (blur > 0.01f) dof = ResolvedDof(d.focusDistance.at(t).coerceAtLeast(1f), d.range.at(t).coerceAtLeast(0f), blur)
            }
        }
        val view = Mat4.lookAt(position, forward?.let { position + it } ?: target, up)
        val projection = Mat4.perspective(fov, comp.aspect, NEAR_PLANE, FAR_PLANE)
        return CameraState(position, target, fov, view, projection, comp.width, comp.height, dof, up, affects2D)
    }

    /**
     * How the active camera moves the 2D plane (z = 0), as a 2D transform in composition pixels: the plane seen by the
     * camera compared with the plane seen by the default camera (which shows it 1:1). Pan, dolly, roll and field of view
     * are exact; tilts are linearised around the centre. Identity when the option is off or the plane is behind the camera.
     */
    fun cameraView2D(camera: CameraState, comp: Composition): Affine2D {
        if (!camera.affects2D) return Affine2D.IDENTITY
        val d = defaultCameraDistance(comp.height, CameraContent.DEFAULT_FOV)
        val defView = Mat4.lookAt(Vec3(0f, 0f, -d), Vec3.ZERO, Vec3(0f, -1f, 0f))
        val defProj = Mat4.perspective(CameraContent.DEFAULT_FOV, comp.aspect, NEAR_PLANE, FAR_PLANE)
        val k = comp.height / 4f
        fun fit(m: Mat4): Affine2D? {
            fun ndc(x: Float, y: Float): Vec2? {
                val h = m.transformHomogeneous(Vec3(x, y, 0f))
                if (h[3] <= 1e-3f) return null
                return Vec2(h[0] / h[3], h[1] / h[3])
            }
            val p0 = ndc(0f, 0f) ?: return null
            val px = ndc(k, 0f) ?: return null
            val py = ndc(0f, k) ?: return null
            return Affine2D(a = (px.x - p0.x) / k, b = (px.y - p0.y) / k, c = (py.x - p0.x) / k, d = (py.y - p0.y) / k, tx = p0.x, ty = p0.y)
        }
        val cam = fit(camera.projection * camera.view) ?: return Affine2D.IDENTITY
        val def = fit(defProj * defView)?.inverse() ?: return Affine2D.IDENTITY
        val center = Vec2(comp.width / 2f, comp.height / 2f)
        return Affine2D.translate(center) * def * cam * Affine2D.translate(-center.x, -center.y)
    }

    fun evaluateLights(project: KnsProject, time: Double): Pair<Color, List<LightState>> {
        val active = activeLayersOfType(project, time, LayerType.LIGHT)
        if (active.isEmpty()) return DEFAULT_AMBIENT to DEFAULT_LIGHTS
        var ar = 0f; var ag = 0f; var ab = 0f
        val lights = ArrayList<LightState>()
        for ((layer0, containerTime, siblings) in active) {
            val layer = resolved(layer0, siblings, containerTime)
            val light = layer.light ?: LightContent()
            val t = layer.localTime(containerTime)
            val c = light.color.at(t)
            val intensity = light.intensity.at(t).coerceAtLeast(0f)
            val parent = parentMatrix3D(layer, siblings, containerTime, project.composition)
            if (light.kind == LightKind.AMBIENT) {
                val lin = c.toLinear()
                ar += lin.r * intensity; ag += lin.g * intensity; ab += lin.b * intensity
                continue
            }
            if (lights.size >= LightContent.MAX_LIGHTS) continue
            val pos = parent.transformPoint(light.position.at(t))
            val target = parent.transformPoint(light.target.at(t))
            lights += LightState(
                kind = light.kind,
                color = c,
                intensity = intensity,
                position = pos,
                direction = (target - pos).normalized(),
                radius = light.radius.at(t).coerceAtLeast(1f),
                castShadows = light.castShadows,
                shadowDarkness = light.shadowDarkness.at(t).clamp(0f, 1f),
                shadowSoftness = light.shadowSoftness.clamp(0f, 8f),
            )
        }
        return Color(ar, ag, ab) to lights
    }

    /** Linear ambient used when the project has no light layers. */
    val DEFAULT_AMBIENT = Color(0.22f, 0.23f, 0.26f)
    val DEFAULT_LIGHTS = listOf(
        LightState(LightKind.DIRECTIONAL, Color(1.0f, 0.97f, 0.92f), 1.1f, Vec3(-800f, -1000f, -1200f), Vec3(800f, 1000f, 1200f).normalized(), 1f),
        LightState(LightKind.DIRECTIONAL, Color(0.6f, 0.7f, 0.85f), 0.45f, Vec3(1000f, 200f, -600f), Vec3(-1000f, -200f, 600f).normalized(), 1f),
    )

    // ------------------------------------------------------------------ queries for editors

    /**
     * Matrix mapping a 2D layer's parent space (where its `position` lives) to composition pixels. With [camera]
     * (the active camera at [time]) the parent space of a cross-parented layer — one whose chain goes through 3D —
     * is the projected 3D parent space, so the same matrix the renderer uses; without it, 3D parents are ignored
     * exactly like before.
     */
    fun parentSpace2D(project: KnsProject, layerId: String, time: Double, camera: CameraState? = null): Affine2D? {
        var containerMatrix = Affine2D.IDENTITY
        var containerTime = time
        var layers = project.layers
        val path = dev.kinesis.core.model.LayerTree.ancestors(project, layerId) + layerId
        for ((i, id) in path.withIndex()) {
            val byId = layers.associateBy { it.id }
            val layer = byId[id] ?: return null
            val parent = if (camera != null && isCrossParented(layer, byId)) {
                projectedParentMatrix(layer, byId, containerTime, camera, project.composition) ?: return null
            } else {
                parentMatrix2D(layer, byId, containerTime)
            }
            if (i == path.lastIndex) return containerMatrix * parent
            containerMatrix = containerMatrix * parent * localMatrix2D(layer, layer.localTime(containerTime))
            containerTime = layer.localTime(containerTime)
            layers = layer.layers
        }
        return null
    }

    /** World matrix of a 3D layer's parent space (where its `transform3d.position` lives). */
    fun parentSpace3D(project: KnsProject, layerId: String, time: Double): Mat4? {
        val loc = dev.kinesis.core.model.LayerTree.locate(project, layerId) ?: return null
        val siblings = dev.kinesis.core.model.LayerTree.container(project, loc.containerId)
        val layer = siblings.firstOrNull { it.id == layerId } ?: return null
        val containerTime = time - dev.kinesis.core.model.LayerTree.containerOffset(project, layerId)
        return parentMatrix3D(layer, siblings.associateBy { it.id }, containerTime, project.composition)
    }
}
