package dev.kinesis.core

import dev.kinesis.core.anim.Animatable
import dev.kinesis.core.anim.Keyframe
import dev.kinesis.core.anim.anim
import dev.kinesis.core.edit.keyframeTimes
import dev.kinesis.core.math.Vec3
import dev.kinesis.core.model.CameraAim
import dev.kinesis.core.model.CameraContent
import dev.kinesis.core.model.Composition
import dev.kinesis.core.model.DepthOfField
import dev.kinesis.core.model.KnsProject
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerType
import dev.kinesis.core.model.ShapeContent
import dev.kinesis.core.plugin.CameraRig
import dev.kinesis.core.plugin.CameraRigs
import dev.kinesis.core.scene.SceneEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** Camera rigs: the keyframes each rig writes, and the AnimTraversal gap they rely on. */
class CameraRigsTest {

    private val compHeight = 2000
    private val d0 = SceneEvaluator.defaultCameraDistance(compHeight, CameraContent.DEFAULT_FOV)

    private fun project(vararg layers: Layer) = KnsProject(composition = Composition(1000, 2000, 30.0, 10.0), layers = layers.toList())

    private fun camera(aim: CameraAim = CameraAim.TARGET, position: Vec3 = Vec3(0f, 0f, -d0)) =
        Layer("cam", LayerType.CAMERA, duration = 10.0, camera = CameraContent(position = anim(position), target = anim(Vec3.ZERO), rotation = anim(Vec3.ZERO), aim = aim))

    private fun assertVec(expected: Vec3, actual: Vec3, eps: Float = 0.05f) {
        assertEquals("x", expected.x, actual.x, eps); assertEquals("y", expected.y, actual.y, eps); assertEquals("z", expected.z, actual.z, eps)
    }

    private fun assertTimes(expected: List<Double>, actual: List<Double>) {
        assertEquals("keyframe count", expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 1e-9) }
    }

    @Test
    fun dollyZoomKeepsProjectedSize() {
        val rigged = CameraRigs.apply(CameraRig.DOLLY_ZOOM, camera(), at = 0.0, compHeight = compHeight)
        val pos = rigged.camera!!.position!!
        val fov = rigged.camera!!.fov
        assertTimes(listOf(0.0, 2.0), pos.keyframes.map { it.time })
        assertTimes(listOf(0.0, 2.0), fov.keyframes.map { it.time })
        // The camera dollies closer (z less negative) while the field of view widens.
        assertTrue(pos.keyframes[1].value.z > pos.keyframes[0].value.z)
        assertTrue(fov.keyframes[1].value > fov.keyframes[0].value)
        val p = project(rigged)
        val a = SceneEvaluator.evaluateCamera(p, 0.0).project(Vec3(100f, 50f, 0f))!!
        val b = SceneEvaluator.evaluateCamera(p, 2.0).project(Vec3(100f, 50f, 0f))!!
        assertEquals("projected x", a.x, b.x, 1.0f)
        assertEquals("projected y", a.y, b.y, 1.0f)
    }

    @Test
    fun whipPanYawsTheCamera() {
        val rigged = CameraRigs.apply(CameraRig.WHIP_PAN, camera(aim = CameraAim.ROTATION), at = 1.0, compHeight = compHeight)
        val rot = rigged.camera!!.rotation
        assertTimes(listOf(1.0, 1.4), rot.keyframes.map { it.time })
        assertEquals(0f, rot.keyframes[0].value.y, 1e-3f)
        assertEquals(75f, rot.keyframes[1].value.y, 1e-3f)
    }

    @Test
    fun impactShakeDecaysToRest() {
        val rigged = CameraRigs.apply(CameraRig.IMPACT_SHAKE, camera(), at = 0.0, compHeight = compHeight)
        val pos = rigged.camera!!.position!!
        assertTimes(listOf(0.0, 0.15, 0.3, 0.45, 0.6), pos.keyframes.map { it.time })
        assertEquals(listOf(0f, 18f, -10f, 5f, 0f), pos.keyframes.map { it.value.x })
        assertEquals(listOf(0f, -12f, 8f, -4f, 0f), pos.keyframes.map { it.value.y })
        assertVec(Vec3(0f, 0f, -d0), pos.keyframes.last().value)
    }

    @Test
    fun vertigoIsDollyZoomPlusRoll() {
        val rigged = CameraRigs.apply(CameraRig.VERTIGO, camera(), at = 0.0, compHeight = compHeight)
        assertEquals(CameraAim.ROTATION, rigged.camera!!.aim)
        assertTrue(rigged.camera!!.fov.keyframes.last().value > rigged.camera!!.fov.keyframes.first().value)
        assertEquals(4f, rigged.camera!!.rotation.keyframes.last().value.z, 1e-3f)
    }

    @Test
    fun tunnelZoomOpensTheFieldOfView() {
        val rigged = CameraRigs.apply(CameraRig.TUNNEL_ZOOM, camera(), at = 0.0, compHeight = compHeight)
        assertEquals(110f, rigged.camera!!.fov.keyframes.last().value, 1e-3f)
        assertTrue(rigged.camera!!.position!!.keyframes.last().value.z > -d0)
    }

    @Test
    fun orbitCirclesTheTargetAtConstantRadius() {
        val rigged = CameraRigs.apply(CameraRig.ORBIT, camera(), at = 0.0, compHeight = compHeight)
        val pos = rigged.camera!!.position!!
        assertEquals(9, pos.keyframes.size)
        assertTimes((0..8).map { it * 0.5 }, pos.keyframes.map { it.time })
        for (k in pos.keyframes) {
            val dx = k.value.x - 0f
            val dz = k.value.z - 0f
            assertEquals("radius", d0, sqrt(dx * dx + dz * dz), 0.5f)
            assertEquals("height", 0f, k.value.y, 1e-3f)
        }
        // One full turn: the last key is back where the first one was, and the target never moves.
        assertVec(pos.keyframes.first().value, pos.keyframes.last().value)
        assertTrue(rigged.camera!!.target.keyframes.isEmpty())
    }

    @Test
    fun barrelRollTurns360Degrees() {
        val rigged = CameraRigs.apply(CameraRig.BARREL_ROLL, camera(aim = CameraAim.ROTATION), at = 0.0, compHeight = compHeight)
        val rot = rigged.camera!!.rotation
        assertTimes(listOf(0.0, 0.75, 1.5), rot.keyframes.map { it.time })
        assertEquals(listOf(0f, 180f, 360f), rot.keyframes.map { it.value.z })
    }

    @Test
    fun rackFocusCreatesDepthOfFieldAndPullsFocusFar() {
        val rigged = CameraRigs.apply(CameraRig.RACK_FOCUS, camera(), at = 0.0, compHeight = compHeight)
        val dof = rigged.camera!!.dof!!
        assertTrue(dof.enabled)
        assertTimes(listOf(0.0, 1.5), dof.focusDistance.keyframes.map { it.time })
        assertEquals(2600f, dof.focusDistance.keyframes[0].value, 1e-3f)
        assertEquals(7800f, dof.focusDistance.keyframes[1].value, 1e-3f)
    }

    @Test
    fun pushInAndPullOutMoveAlongZ() {
        val pushed = CameraRigs.apply(CameraRig.PUSH_IN, camera(), at = 0.0, compHeight = compHeight)
        assertEquals(-d0 * 0.7f, pushed.camera!!.position!!.keyframes.last().value.z, 0.01f)
        val pulled = CameraRigs.apply(CameraRig.PULL_OUT, camera(), at = 0.0, compHeight = compHeight)
        assertEquals(-d0 * 1.4f, pulled.camera!!.position!!.keyframes.last().value.z, 0.01f)
    }

    @Test
    fun rigsReplaceOnlyKeysInsideTheSpan() {
        val pos = Animatable(Vec3(0f, 0f, -d0), listOf(Keyframe(0.0, Vec3(0f, 0f, -d0)), Keyframe(5.0, Vec3(100f, 0f, -d0))))
        val cam = camera().copy(camera = camera().camera!!.copy(position = pos))
        val rigged = CameraRigs.apply(CameraRig.PUSH_IN, cam, at = 1.0, duration = 1.5, compHeight = compHeight)
        val keys = rigged.camera!!.position!!.keyframes
        assertTimes(listOf(0.0, 1.0, 2.5, 5.0), keys.map { it.time })
        assertEquals(100f, keys.last().value.x, 1e-3f)
    }

    @Test
    fun rigsClampToTheLayerDuration() {
        val rigged = CameraRigs.apply(CameraRig.DOLLY_ZOOM, camera(), at = 9.0, duration = 2.0, compHeight = compHeight)
        val pos = rigged.camera!!.position!!
        assertTimes(listOf(9.0, 10.0), pos.keyframes.map { it.time })
    }

    @Test
    fun rigsWorkOnAutomaticCameras() {
        val auto = Layer("cam", LayerType.CAMERA, duration = 10.0, camera = CameraContent())
        val rigged = CameraRigs.apply(CameraRig.PUSH_IN, auto, at = 0.0, compHeight = compHeight)
        assertTrue(rigged.camera!!.position!!.isAnimated)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rigsRejectNonCameraLayers() {
        val shape = Layer("s", LayerType.SHAPE, duration = 10.0, shape = ShapeContent())
        CameraRigs.apply(CameraRig.PUSH_IN, shape, at = 0.0, compHeight = compHeight)
    }

    // ------------------------------------------------------------------ the AnimTraversal gap

    @Test
    fun keyframeTimesIncludeCameraRotationAndDof() {
        val cam = Layer(
            "cam", LayerType.CAMERA, duration = 10.0,
            camera = CameraContent(
                position = anim(Vec3(0f, 0f, -d0)),
                rotation = Animatable(Vec3.ZERO, listOf(Keyframe(3.0, Vec3(0f, 30f, 0f)))),
                aim = CameraAim.ROTATION,
                dof = DepthOfField(focusDistance = Animatable(2600f, listOf(Keyframe(4.0, 2000f)))),
            ),
        )
        assertEquals(listOf(3.0, 4.0), cam.keyframeTimes())
    }
}
