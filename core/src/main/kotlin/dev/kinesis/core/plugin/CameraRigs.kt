package dev.kinesis.core.plugin

import dev.kinesis.core.anim.Animatable
import dev.kinesis.core.anim.Easing
import dev.kinesis.core.anim.EasingPreset
import dev.kinesis.core.anim.Keyframe
import dev.kinesis.core.edit.LayerProps
import dev.kinesis.core.math.Vec3
import dev.kinesis.core.model.CameraAim
import dev.kinesis.core.model.CameraContent
import dev.kinesis.core.model.DepthOfField
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerType
import dev.kinesis.core.scene.SceneEvaluator
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A camera move that writes keyframes onto a camera layer, starting at the playhead. Rigs only write the properties
 * they animate and merge like [Presets.apply]: keyframes the rig covers replace the layer's own keyframes in that
 * span, everything outside the span is kept. There is no focal length in millimetres here, only the field of view,
 * so dolly-zoom rigs pair a change of camera distance with the matching field of view.
 */
enum class CameraRig(val id: String, val defaultDuration: Double) {
    DOLLY_ZOOM("dollyZoom", 2.0),
    WHIP_PAN("whipPan", 0.4),
    IMPACT_SHAKE("impactShake", 0.6),
    VERTIGO("vertigo", 2.0),
    TUNNEL_ZOOM("tunnelZoom", 0.8),
    ORBIT("orbit", 4.0),
    BARREL_ROLL("barrelRoll", 1.5),
    RACK_FOCUS("rackFocus", 1.5),
    PUSH_IN("pushIn", 1.5),
    PULL_OUT("pullOut", 1.5);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

object CameraRigs {

    /**
     * Applies [rig] to [layer]. [at] is the layer-local time of the first keyframe and [duration] the length of the
     * move; both are clamped to the layer. [compHeight] is the composition height in pixels, used for the default
     * camera distance and the dolly-zoom field of view.
     */
    fun apply(rig: CameraRig, layer: Layer, at: Double = 0.0, duration: Double = rig.defaultDuration, compHeight: Int): Layer {
        require(layer.type == LayerType.CAMERA) { "camera rigs only apply to camera layers" }
        val (start, end) = span(layer, at, duration)
        return when (rig) {
            CameraRig.DOLLY_ZOOM -> dollyZoom(layer, start, end, compHeight, rollTo = null)
            CameraRig.WHIP_PAN -> whipPan(layer, start, end, compHeight)
            CameraRig.IMPACT_SHAKE -> impactShake(layer, start, end, compHeight)
            CameraRig.VERTIGO -> dollyZoom(layer, start, end, compHeight, rollTo = 4f)
            CameraRig.TUNNEL_ZOOM -> tunnelZoom(layer, start, end, compHeight)
            CameraRig.ORBIT -> orbit(layer, start, end, compHeight)
            CameraRig.BARREL_ROLL -> barrelRoll(layer, start, end, compHeight)
            CameraRig.RACK_FOCUS -> rackFocus(layer, start, end, compHeight)
            CameraRig.PUSH_IN -> dolly(layer, start, end, compHeight, factor = 0.7f)
            CameraRig.PULL_OUT -> dolly(layer, start, end, compHeight, factor = 1.4f)
        }
    }

    /** Layer-local span of the rig, clamped to the layer. */
    private fun span(layer: Layer, at: Double, duration: Double): Pair<Double, Double> {
        val start = at.coerceIn(0.0, layer.duration)
        return start to (start + duration).coerceAtMost(layer.duration)
    }

    /** Keyframes at fractions of the span; a zero-length span keeps only the first key. */
    private fun <T> timed(start: Double, end: Double, easing: Easing, vararg keys: Pair<Double, T>): List<Keyframe<T>> {
        val span = end - start
        val all = keys.map { (f, v) -> Keyframe(start + f * span, v, easing) }
        return if (span <= 0.0) all.take(1) else all
    }

    /**
     * Merges [keys] into [a] the way [Presets.apply] does: keyframes inside [start]..[end] are replaced, the rest
     * are kept.
     */
    private fun <T> merge(a: Animatable<T>, start: Double, end: Double, keys: List<Keyframe<T>>): Animatable<T> {
        val kept = a.keyframes.filter { it.time < start - 1e-6 || it.time > end + 1e-6 }
        val all = (kept + keys).sortedBy { it.time }
        return Animatable(all.first().value, all)
    }

    /** Merges [keys] into the property [propId] of [layer]; a no-op when the property does not exist. */
    private fun <T> write(layer: Layer, propId: String, start: Double, end: Double, keys: List<Keyframe<T>>): Layer {
        if (keys.isEmpty()) return layer
        val prop = LayerProps.find(layer, propId)?.let { LayerProps.typed<T>(it) } ?: return layer
        return prop.set(layer, merge(prop.get(layer), start, end, keys))
    }

    /** Current value of the property [propId] at [at] (interpolated), or null when the property does not exist. */
    private fun <T> base(layer: Layer, propId: String, at: Double): T? {
        val prop = LayerProps.find(layer, propId)?.let { LayerProps.typed<T>(it) } ?: return null
        return prop.valueAt(layer, at)
    }

    /**
     * Normalises the camera so the rig can write: an explicit (animatable) position, the aim the rig needs, and a
     * depth of field when the rig animates focus. Switching the aim keeps the view at [at].
     */
    private fun normalized(layer: Layer, aim: CameraAim?, needsDof: Boolean, at: Double, compHeight: Int): Layer {
        var l = LayerProps.withExplicitCameraPosition(layer, compHeight)
        if (aim != null) l = LayerProps.withCameraAim(l, aim, at, compHeight)
        if (needsDof) {
            val cam = l.camera!!
            l = when {
                cam.dof == null -> l.copy(camera = cam.copy(dof = DepthOfField()))
                !cam.dof.enabled -> l.copy(camera = cam.copy(dof = cam.dof.copy(enabled = true)))
                else -> l
            }
        }
        return l
    }

    /** Distance from the camera to the z = 0 plane along its position, falling back to the default distance. */
    private fun distance(pos: Vec3, fov: Float, compHeight: Int): Float =
        (-pos.z).takeIf { it > 1f } ?: SceneEvaluator.defaultCameraDistance(compHeight, fov)

    /** Vertical field of view (degrees) that keeps a subject at distance [d] the same projected size. */
    fun fovForDistance(compHeight: Int, d: Float): Float =
        Math.toDegrees(2.0 * atan((compHeight / 2.0) / d.toDouble())).toFloat()

    /** Dolly towards the subject while widening the field of view so the framing stays put; [rollTo] adds a roll. */
    private fun dollyZoom(layer: Layer, start: Double, end: Double, compHeight: Int, rollTo: Float?): Layer {
        var l = normalized(layer, aim = if (rollTo != null) CameraAim.ROTATION else null, needsDof = false, at = start, compHeight)
        val pos0 = base<Vec3>(l, "camera.position", start) ?: return l
        val fov0 = base<Float>(l, "camera.fov", start) ?: CameraContent.DEFAULT_FOV
        val d0 = distance(pos0, fov0, compHeight)
        val d1 = d0 * 0.6f
        l = write(l, "camera.position", start, end, timed(start, end, Easing.EASE_IN_OUT, 0.0 to pos0, 1.0 to pos0.copy(z = -d1)))
        l = write(l, "camera.fov", start, end, timed(start, end, Easing.EASE_IN_OUT, 0.0 to fovForDistance(compHeight, d0), 1.0 to fovForDistance(compHeight, d1)))
        if (rollTo != null) {
            val rot0 = base<Vec3>(l, "camera.rotation", start) ?: Vec3.ZERO
            l = write(l, "camera.rotation", start, end, timed(start, end, Easing.EASE_IN_OUT, 0.0 to rot0, 1.0 to rot0.copy(z = rot0.z + rollTo)))
        }
        return l
    }

    /** A fast pan: the camera yaws 75° in place. */
    private fun whipPan(layer: Layer, start: Double, end: Double, compHeight: Int): Layer {
        var l = normalized(layer, CameraAim.ROTATION, needsDof = false, at = start, compHeight)
        val rot0 = base<Vec3>(l, "camera.rotation", start) ?: return l
        return write(l, "camera.rotation", start, end, timed(start, end, Easing.EASE_IN_OUT, 0.0 to rot0, 1.0 to rot0.copy(y = rot0.y + 75f)))
    }

    /** A shake that decays to rest: position offsets ±18, ±10, ±5, 0 pixels, plus a roll when aimed by rotation. */
    private fun impactShake(layer: Layer, start: Double, end: Double, compHeight: Int): Layer {
        var l = normalized(layer, aim = null, needsDof = false, at = start, compHeight)
        val pos0 = base<Vec3>(l, "camera.position", start) ?: return l
        val fractions = listOf(0.0, 0.25, 0.5, 0.75, 1.0)
        val offsetsX = listOf(0f, 18f, -10f, 5f, 0f)
        val offsetsY = listOf(0f, -12f, 8f, -4f, 0f)
        val posKeys = fractions.indices.map { i -> fractions[i] to pos0.copy(x = pos0.x + offsetsX[i], y = pos0.y + offsetsY[i]) }
        l = write(l, "camera.position", start, end, timed(start, end, Easing.LINEAR, *posKeys.toTypedArray()))
        if (l.camera?.aim == CameraAim.ROTATION) {
            val rot0 = base<Vec3>(l, "camera.rotation", start)
            if (rot0 != null) {
                val offsetsZ = listOf(0f, 2f, -1.2f, 0.6f, 0f)
                val rotKeys = fractions.indices.map { i -> fractions[i] to rot0.copy(z = rot0.z + offsetsZ[i]) }
                l = write(l, "camera.rotation", start, end, timed(start, end, Easing.LINEAR, *rotKeys.toTypedArray()))
            }
        }
        return l
    }

    /** A fast zoom-out: the field of view opens to 110° with a small push towards the subject. */
    private fun tunnelZoom(layer: Layer, start: Double, end: Double, compHeight: Int): Layer {
        var l = normalized(layer, aim = null, needsDof = false, at = start, compHeight)
        val pos0 = base<Vec3>(l, "camera.position", start) ?: return l
        val fov0 = base<Float>(l, "camera.fov", start) ?: CameraContent.DEFAULT_FOV
        val d0 = distance(pos0, fov0, compHeight)
        val ease = Easing.Preset(EasingPreset.EASE_OUT)
        l = write(l, "camera.fov", start, end, timed(start, end, ease, 0.0 to fov0, 1.0 to 110f))
        return write(l, "camera.position", start, end, timed(start, end, ease, 0.0 to pos0, 1.0 to pos0.copy(z = -d0 * 0.9f)))
    }

    /** One full turn around a fixed target: 9 keys, one every 45°, at a constant height and radius. */
    private fun orbit(layer: Layer, start: Double, end: Double, compHeight: Int): Layer {
        var l = normalized(layer, CameraAim.TARGET, needsDof = false, at = start, compHeight)
        val pos0 = base<Vec3>(l, "camera.position", start) ?: return l
        val target0 = base<Vec3>(l, "camera.target", start) ?: Vec3.ZERO
        val dx = (pos0.x - target0.x).toDouble()
        val dz = (pos0.z - target0.z).toDouble()
        var r = sqrt(dx * dx + dz * dz)
        val theta0 = if (r > 1.0) atan2(dz, dx) else 0.0
        if (r <= 1.0) r = SceneEvaluator.defaultCameraDistance(compHeight, base<Float>(l, "camera.fov", start) ?: CameraContent.DEFAULT_FOV).toDouble()
        val keys = (0..8).map { i ->
            val theta = theta0 + 2.0 * PI * i / 8.0
            i / 8.0 to Vec3((target0.x + r * cos(theta)).toFloat(), pos0.y, (target0.z + r * sin(theta)).toFloat())
        }
        return write(l, "camera.position", start, end, timed(start, end, Easing.LINEAR, *keys.toTypedArray()))
    }

    /** A full 360° roll around the lens axis. */
    private fun barrelRoll(layer: Layer, start: Double, end: Double, compHeight: Int): Layer {
        var l = normalized(layer, CameraAim.ROTATION, needsDof = false, at = start, compHeight)
        val rot0 = base<Vec3>(l, "camera.rotation", start) ?: return l
        return write(
            l, "camera.rotation", start, end,
            timed(start, end, Easing.LINEAR, 0.0 to rot0, 0.5 to rot0.copy(z = rot0.z + 180f), 1.0 to rot0.copy(z = rot0.z + 360f)),
        )
    }

    /** Focus pull: the focus distance moves from near (the current focus) to three times as far. */
    private fun rackFocus(layer: Layer, start: Double, end: Double, compHeight: Int): Layer {
        var l = normalized(layer, aim = null, needsDof = true, at = start, compHeight)
        val near = base<Float>(l, "camera.dof.focusDistance", start) ?: return l
        val far = (near * 3f).coerceAtMost(8000f).let { if (it <= near) near + 1000f else it }
        return write(l, "camera.dof.focusDistance", start, end, timed(start, end, Easing.EASE_IN_OUT, 0.0 to near, 1.0 to far))
    }

    /** A straight dolly: the camera distance is multiplied by [factor] (< 1 pushes in, > 1 pulls out). */
    private fun dolly(layer: Layer, start: Double, end: Double, compHeight: Int, factor: Float): Layer {
        var l = normalized(layer, aim = null, needsDof = false, at = start, compHeight)
        val pos0 = base<Vec3>(l, "camera.position", start) ?: return l
        val fov0 = base<Float>(l, "camera.fov", start) ?: CameraContent.DEFAULT_FOV
        val d0 = distance(pos0, fov0, compHeight)
        return write(l, "camera.position", start, end, timed(start, end, Easing.EASE_IN_OUT, 0.0 to pos0, 1.0 to pos0.copy(z = -d0 * factor)))
    }
}
