package dev.kinesis.core

import dev.kinesis.core.anim.anim
import dev.kinesis.core.edit.TimelineOps
import dev.kinesis.core.format.ProjectValidator
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.math.Vec3
import dev.kinesis.core.model.CameraContent
import dev.kinesis.core.model.Composition
import dev.kinesis.core.model.KnsProject
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerTree
import dev.kinesis.core.model.LayerType
import dev.kinesis.core.model.LightContent
import dev.kinesis.core.model.MediaContent
import dev.kinesis.core.model.NullContent
import dev.kinesis.core.model.Object3DContent
import dev.kinesis.core.model.ShapeContent
import dev.kinesis.core.model.Transform2D
import dev.kinesis.core.model.Transform3D
import dev.kinesis.core.scene.Node2D
import dev.kinesis.core.scene.Node3D
import dev.kinesis.core.scene.SceneEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cross-dimensional parenting (V7): 2D layers under 3D parents, 3D layers under 2D parents, cameras as parents. */
class CrossParentTest {

    private fun project(vararg layers: Layer) = KnsProject(composition = Composition(1000, 2000, 30.0, 10.0), layers = layers.toList())

    private fun shape(id: String, parent: String? = null, transform: Transform2D = Transform2D()) =
        Layer(id, LayerType.SHAPE, duration = 10.0, parent = parent, transform = transform, shape = ShapeContent())

    private fun nul2(id: String, transform: Transform2D = Transform2D(), parent: String? = null) =
        Layer(id, LayerType.NULL, duration = 10.0, parent = parent, transform = transform, nullObject = NullContent())

    private fun nul3(id: String, transform: Transform3D = Transform3D(), parent: String? = null) =
        Layer(id, LayerType.NULL, duration = 10.0, parent = parent, transform3d = transform, nullObject = NullContent(threeD = true))

    private fun cube(id: String, parent: String? = null, transform: Transform3D = Transform3D()) =
        Layer(id, LayerType.OBJECT3D, duration = 10.0, parent = parent, transform3d = transform, object3d = Object3DContent(size = anim(100f)))

    private fun flat(n: dev.kinesis.core.scene.RenderNode): List<dev.kinesis.core.scene.RenderNode> =
        if (n is dev.kinesis.core.scene.GroupNode) n.children.flatMap(::flat) else listOf(n)

    private fun node2D(p: KnsProject, id: String, t: Double = 0.0) = SceneEvaluator.evaluate(p, t).nodes.flatMap(::flat).first { it.layerId == id } as Node2D
    private fun node3D(p: KnsProject, id: String, t: Double = 0.0) = SceneEvaluator.evaluate(p, t).nodes.flatMap(::flat).first { it.layerId == id } as Node3D

    private fun assertVec2(expected: Vec2, actual: Vec2, eps: Float = 0.05f) {
        assertEquals(expected.x, actual.x, eps); assertEquals(expected.y, actual.y, eps)
    }

    private fun assertVec3(expected: Vec3, actual: Vec3, eps: Float = 0.05f) {
        assertEquals(expected.x, actual.x, eps); assertEquals(expected.y, actual.y, eps); assertEquals(expected.z, actual.z, eps)
    }

    // ------------------------------------------------------------------ canParent

    @Test
    fun canParentAllowsCrossDimensionAndCamera() {
        val s = shape("s")
        val c = cube("c")
        val cam = Layer("cam", LayerType.CAMERA, duration = 10.0, camera = CameraContent())
        val lamp = Layer("lamp", LayerType.LIGHT, duration = 10.0, light = LightContent())
        val snd = Layer("snd", LayerType.AUDIO, duration = 10.0, audio = MediaContent("nope"))
        assertTrue(TimelineOps.canParent(s, nul3("n")))
        assertTrue(TimelineOps.canParent(c, nul2("n")))
        assertTrue(TimelineOps.canParent(s, c))
        assertTrue(TimelineOps.canParent(c, s))
        assertTrue(TimelineOps.canParent(s, cam))
        assertTrue(TimelineOps.canParent(c, cam))
        assertTrue(TimelineOps.canParent(cam, nul3("n")))
        assertFalse(TimelineOps.canParent(s, lamp))
        assertFalse(TimelineOps.canParent(s, snd))
        assertFalse(TimelineOps.canParent(s, s))
    }

    // ------------------------------------------------------------------ evaluation

    @Test
    fun a2DLayerUnderA3DNullMovesAndTurnsWithIt() {
        val nul = nul3("n", Transform3D(position = anim(Vec3(100f, 50f, 0f))))
        val child = shape("c", "n", Transform2D(position = anim(Vec2(30f, 20f))))
        assertVec2(Vec2(130f, 70f), node2D(project(nul, child), "c").matrix.apply(Vec2.ZERO))
        // A 90° turn around Z rotates the child's offset in the plane.
        val turned = nul3("n", Transform3D(position = anim(Vec3(100f, 50f, 0f)), rotation = anim(Vec3(0f, 0f, 90f))))
        val child2 = shape("c", "n", Transform2D(position = anim(Vec2(50f, 0f))))
        assertVec2(Vec2(100f, 100f), node2D(project(turned, child2), "c").matrix.apply(Vec2.ZERO))
        // The same holds for a 3D object as parent, not just a null.
        val parentCube = cube("o", transform = Transform3D(position = anim(Vec3(50f, 0f, 0f))))
        assertVec2(Vec2(50f, 0f), node2D(project(parentCube, shape("c", "o")), "c").matrix.apply(Vec2.ZERO))
    }

    @Test
    fun a2DLayerUnderA3DNullIsForeshortened() {
        val nul = nul3("n", Transform3D(rotation = anim(Vec3(0f, 45f, 0f))))
        val m = node2D(project(nul, shape("c", "n")), "c").matrix
        // Turned 45° around Y: the x axis foreshortens (perspective lifts it above cos 45°), y is untouched.
        assertEquals(0.81f, m.a, 0.03f)
        assertEquals(0f, m.b, 0.01f)
        assertEquals(0f, m.c, 0.01f)
        assertEquals(1f, m.d, 0.01f)
        // Turned 90° the plane is edge-on: the x axis collapses.
        val edge = nul3("n", Transform3D(rotation = anim(Vec3(0f, 90f, 0f))))
        val em = node2D(project(edge, shape("c", "n")), "c").matrix
        assertEquals(0f, em.a, 0.001f)
        assertEquals(1f, em.d, 0.01f)
    }

    @Test
    fun a3DLayerUnderA2DNullInheritsThe2DTransform() {
        val nul = nul2("n", Transform2D(position = anim(Vec2(100f, 50f)), rotation = anim(30f)))
        val c = cube("c", "n", Transform3D(position = anim(Vec3(50f, 0f, 0f))))
        val model = node3D(project(nul, c), "c").model
        // The 2D null's 30° turn (clockwise on screen) carries the cube's +x offset to (43.3, 25).
        assertVec3(Vec3(143.3f, 75f, 0f), model.transformPoint(Vec3.ZERO))
        // A 3D null under a 2D null also works: its marker follows the 2D parent.
        val marker = SceneEvaluator.evaluate(project(nul, nul3("m", parent = "n")), 0.0).nodes
            .first { it.layerId == "m" } as dev.kinesis.core.scene.NullNode
        assertTrue(marker.threeD)
        assertVec3(Vec3(100f, 50f, 0f), marker.model.transformPoint(Vec3.ZERO))
    }

    @Test
    fun aGroupUnderA3DNullCarriesIts2DChildren() {
        val nul = nul3("n", Transform3D(position = anim(Vec3(100f, 0f, 0f))))
        val group = Layer("g", LayerType.GROUP, duration = 10.0, parent = "n", layers = listOf(shape("c", transform = Transform2D(position = anim(Vec2(10f, 20f))))))
        assertVec2(Vec2(110f, 20f), node2D(project(nul, group), "c").matrix.apply(Vec2.ZERO))
    }

    @Test
    fun a2DLayerUnderACameraIsGluedToTheView() {
        val d = SceneEvaluator.defaultCameraDistance(2000, CameraContent.DEFAULT_FOV)
        val cam = Layer(
            "cam", LayerType.CAMERA, duration = 10.0,
            camera = CameraContent(position = anim(Vec3(0f, 0f, -d)), target = anim(Vec3.ZERO)),
        )
        val p = project(cam, shape("c", transform = Transform2D(position = anim(Vec2(100f, 0f)))))
        // Linking to the camera does not move the layer.
        val parented = TimelineOps.setParent(p, "c", "cam", 0.0)
        assertEquals("cam", LayerTree.find(parented, "c")!!.parent)
        for (pt in listOf(Vec2.ZERO, Vec2(50f, 0f), Vec2(0f, 50f))) {
            assertVec2(node2D(p, "c").matrix.apply(pt), node2D(parented, "c").matrix.apply(pt))
        }
        // Panning the camera (position and target together) leaves the child exactly where it was on screen.
        val child = LayerTree.find(parented, "c")!!
        val cam2 = cam.copy(camera = cam.camera!!.copy(position = anim(Vec3(200f, 0f, -d)), target = anim(Vec3(200f, 0f, 0f))))
        val moved = project(cam2, child)
        for (pt in listOf(Vec2.ZERO, Vec2(50f, 0f), Vec2(0f, 50f))) {
            assertVec2(node2D(parented, "c").matrix.apply(pt), node2D(moved, "c").matrix.apply(pt))
        }
    }

    // ------------------------------------------------------------------ setParent keeps the layer in place

    @Test
    fun parentingA2DLayerToA3DNullDoesNotMoveItEvenWhenTurned() {
        val nul = nul3("n", Transform3D(position = anim(Vec3(200f, 50f, 0f)), rotation = anim(Vec3(0f, 45f, 0f))))
        val c = shape("c", transform = Transform2D(position = anim(Vec2(300f, 100f)), rotation = anim(20f), scale = anim(Vec2(1.5f, 0.8f))))
        val p = project(nul, c)
        val before = node2D(p, "c").matrix
        val parented = TimelineOps.setParent(p, "c", "n", 0.0)
        assertEquals("n", LayerTree.find(parented, "c")!!.parent)
        val after = node2D(parented, "c").matrix
        for (pt in listOf(Vec2.ZERO, Vec2(100f, 0f), Vec2(0f, 100f), Vec2(-40f, 60f))) {
            assertVec2(before.apply(pt), after.apply(pt), 0.1f)
        }
        // Unlinking keeps it in place as well.
        val freed = TimelineOps.setParent(parented, "c", null, 0.0)
        for (pt in listOf(Vec2.ZERO, Vec2(100f, 0f), Vec2(0f, 100f))) {
            assertVec2(before.apply(pt), node2D(freed, "c").matrix.apply(pt), 0.1f)
        }
    }

    @Test
    fun parentingA3DLayerToA2DNullDoesNotMoveIt() {
        // Keep-world is exact when the combined matrix has no shear (Transform3D is T · R · S and cannot
        // hold one). A 2D parent's scale embeds as (sx, sy, 1) in 3D, so a scaled 2D parent under a child
        // rotated in X/Y shears the matrix; both exactly-solvable halves are covered here, and the
        // shearing case is covered by parentingA3DLayerToScaled2DNullKeepsItsOrigin below.
        // Scaled parent + Z-only rotation: no shear, exact.
        assertKeepWorld3D(
            nul2("n", Transform2D(position = anim(Vec2(200f, 100f)), rotation = anim(45f), scale = anim(Vec2(2f, 2f)))),
            cube("c", transform = Transform3D(position = anim(Vec3(-50f, 80f, 10f)), rotation = anim(Vec3(0f, 0f, 25f)))),
        )
        // Unscaled parent + full 3D rotation: no shear, exact.
        assertKeepWorld3D(
            nul2("n", Transform2D(position = anim(Vec2(200f, 100f)), rotation = anim(45f))),
            cube("c", transform = Transform3D(position = anim(Vec3(-50f, 80f, 10f)), rotation = anim(Vec3(5f, 15f, 25f)))),
        )
    }

    private fun assertKeepWorld3D(nul: Layer, c: Layer) {
        val p = project(nul, c)
        val before = node3D(p, "c").model
        val parented = TimelineOps.setParent(p, "c", "n", 0.0)
        assertEquals("n", LayerTree.find(parented, "c")!!.parent)
        val after = node3D(parented, "c").model
        for (pt in listOf(Vec3.ZERO, Vec3(0.5f, 0f, 0f), Vec3(0f, 0.5f, 0f), Vec3(0f, 0f, 0.5f))) {
            assertVec3(before.transformPoint(pt), after.transformPoint(pt))
        }
    }

    @Test
    fun parentingA3DLayerToScaled2DNullKeepsItsOrigin() {
        // The shearing case: scaled 2D parent + child rotated in X/Y. The shear is dropped by the
        // T · R · S decomposition, so off-origin points move (best effort, ~34 px at the cube's edge
        // in this setup); the origin — the layer's position — stays exact, because the translation
        // is carried over untouched.
        val nul = nul2("n", Transform2D(position = anim(Vec2(200f, 100f)), rotation = anim(45f), scale = anim(Vec2(2f, 2f))))
        val c = cube("c", transform = Transform3D(position = anim(Vec3(-50f, 80f, 10f)), rotation = anim(Vec3(5f, 15f, 25f))))
        val p = project(nul, c)
        val before = node3D(p, "c").model
        val parented = TimelineOps.setParent(p, "c", "n", 0.0)
        assertEquals("n", LayerTree.find(parented, "c")!!.parent)
        val after = node3D(parented, "c").model
        assertVec3(before.transformPoint(Vec3.ZERO), after.transformPoint(Vec3.ZERO))
    }

    @Test
    fun setParentRefusesCyclesLightsAndAudio() {
        val p = project(
            nul3("n"),
            shape("c"),
            Layer("lamp", LayerType.LIGHT, duration = 10.0, light = LightContent()),
            Layer("snd", LayerType.AUDIO, duration = 10.0, audio = MediaContent("nope")),
        )
        assertEquals(p, TimelineOps.setParent(p, "c", "lamp", 0.0))
        assertEquals(p, TimelineOps.setParent(p, "c", "snd", 0.0))
        val linked = TimelineOps.setParent(p, "c", "n", 0.0)
        assertEquals(linked, TimelineOps.setParent(linked, "n", "c", 0.0))
    }

    // ------------------------------------------------------------------ validation

    @Test
    fun validatorAcceptsCrossLinksAndCameraParents() {
        fun codes(vararg layers: Layer) = ProjectValidator.validate(project(*layers)).errors.map { it.code }
        assertTrue(codes(shape("c", "n"), nul3("n")).isEmpty())
        assertTrue(codes(cube("c", "n"), nul2("n")).isEmpty())
        assertTrue(codes(shape("c", "cam"), Layer("cam", LayerType.CAMERA, duration = 10.0, camera = CameraContent())).isEmpty())
        assertEquals(listOf("layer.parentKind"), codes(shape("c", "lamp"), Layer("lamp", LayerType.LIGHT, duration = 10.0, light = LightContent())))
    }
}
