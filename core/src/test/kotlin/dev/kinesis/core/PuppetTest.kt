package dev.kinesis.core

import dev.kinesis.core.anim.KeyframeOps
import dev.kinesis.core.anim.anim
import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.Factory
import dev.kinesis.core.edit.PuppetOps
import dev.kinesis.core.format.KnsprojJson
import dev.kinesis.core.math.Color
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.model.Asset
import dev.kinesis.core.model.AssetType
import dev.kinesis.core.model.FORMAT_VERSION
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.Puppet
import dev.kinesis.core.model.PuppetDeform
import dev.kinesis.core.model.PuppetPin
import dev.kinesis.core.model.PuppetPinKind
import dev.kinesis.core.model.ResolvedPin
import dev.kinesis.core.model.ResolvedPuppet
import dev.kinesis.core.model.resolve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Puppet / mesh warp (V7): pins, stiffness, warp grid, keyframes and .knsproj persistence. */
class PuppetTest {

    private fun imageLayer(): Layer {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        return Factory.image(project, 0.0, asset, "img")
    }

    private fun puppetWithPin(offset: Vec2 = Vec2(60f, 0f), radius: Float = 200f): ResolvedPuppet =
        ResolvedPuppet(4, 4, listOf(ResolvedPin(0f, 0f, offset.x, offset.y, radius, false)), List(25) { Vec2.ZERO })

    @Test
    fun noMotionResolvesToNull() {
        assertNull(Puppet().resolve(0.0))
        assertNull(Puppet(enabled = false, pins = listOf(PuppetPin("pin1", 0f, 0f, anim(Vec2(10f, 0f))))).resolve(0.0))
        assertNull(Puppet(pins = listOf(PuppetPin("pin1", 0f, 0f))).resolve(0.0))
    }

    @Test
    fun pinMovesItsOwnVertexFully() {
        val out = PuppetDeform.deform(-200f, -200f, 200f, 200f, puppetWithPin())
        // Grid 4x4 over [-200, 200]: vertex (2, 2) is the centre (0, 0), where the pin sits.
        val i = (2 * 5 + 2) * 2
        assertEquals(60f, out[i], 1e-4f)
        assertEquals(0f, out[i + 1], 1e-4f)
    }

    @Test
    fun pinInfluenceFallsOffSmoothlyAndStopsAtRadius() {
        val out = PuppetDeform.deform(-200f, -200f, 200f, 200f, puppetWithPin())
        // Vertices on the centre row, x = -200, -100, 0, 100, 200 (pin at 0, radius 200).
        val row = 2
        val dx = listOf(0, 1, 2, 3, 4).map { c -> out[(row * 5 + c) * 2] - (-200f + c * 100f) }
        assertEquals(0f, dx[0], 1e-4f) // outside the radius: untouched
        assertTrue(dx[1] > 0f && dx[1] < dx[2]) // closer to the pin: more displacement
        assertEquals(60f, dx[2], 1e-4f) // at the pin: the full offset
        assertEquals(dx[1], dx[3], 1e-4f) // symmetric
        assertEquals(0f, dx[4], 1e-4f) // outside the radius: untouched
    }

    @Test
    fun stiffnessPinAnchorsItsArea() {
        val moving = ResolvedPin(0f, 0f, 60f, 0f, 300f, false)
        val stiff = ResolvedPin(150f, 0f, 0f, 0f, 150f, true)
        val puppet = ResolvedPuppet(4, 4, listOf(moving, stiff), List(25) { Vec2.ZERO })
        val out = PuppetDeform.deform(-200f, -200f, 200f, 200f, puppet)
        // Vertex (4, 2) is (200, 0): 50 px from the stiffness pin, 200 px from the moving pin.
        val i = (2 * 5 + 4) * 2
        val alone = PuppetDeform.pinDisplacement(200f, 0f, listOf(moving)).x
        val anchored = out[i] - 200f
        assertTrue("stiffness must hold the area back: $anchored vs $alone", anchored < alone * 0.5f)
        // At the stiffness pin itself the displacement is small (a residual of the elastic
        // pull — stiffness anchors, it is not a hard constraint).
        assertTrue(PuppetDeform.pinDisplacement(150f, 0f, listOf(moving, stiff)).x < 5f)
    }

    @Test
    fun gridOffsetsMoveControlPoints() {
        val grid = List(25) { Vec2.ZERO }.toMutableList()
        grid[12] = Vec2(0f, -40f) // centre point of a 4x4 grid
        val puppet = ResolvedPuppet(4, 4, emptyList(), grid)
        val out = PuppetDeform.deform(-200f, -200f, 200f, 200f, puppet)
        val i = (2 * 5 + 2) * 2
        assertEquals(0f, out[i], 1e-4f)
        assertEquals(-40f, out[i + 1], 1e-4f)
        // Corners stay put.
        assertEquals(-200f, out[0], 1e-4f)
        assertEquals(200f, out[(4 * 5 + 4) * 2], 1e-4f)
    }

    @Test
    fun meshIndicesCoverEveryCell() {
        val idx = PuppetDeform.indices(4, 4)
        assertEquals(4 * 4 * 6, idx.size)
        assertTrue(idx.all { it in 0 until 25 })
        val uvs = PuppetDeform.uvs(4, 4)
        assertEquals(0f, uvs[0], 1e-4f)
        assertEquals(1f, uvs[uvs.size - 2], 1e-4f)
        assertEquals(1f, uvs[uvs.size - 1], 1e-4f)
    }

    @Test
    fun pinOffsetIsKeyframeable() {
        var layer = PuppetOps.addPin(imageLayer(), Vec2(10f, 20f), 200f)
        layer = PuppetOps.setPinOffset(layer, "pin1", 0.0, Vec2(30f, 0f))
        assertEquals(Vec2(30f, 0f), layer.puppet!!.pins[0].offset.at(0.0))
        assertFalse(layer.puppet!!.pins[0].offset.isAnimated)
        // Turning it into an animation upserts a keyframe instead of changing the static value.
        layer = PuppetOps.togglePinKeyframe(layer, "pin1", 0.0)
        assertTrue(layer.puppet!!.pins[0].offset.isAnimated)
        layer = PuppetOps.setPinOffset(layer, "pin1", 1.0, Vec2(60f, 0f))
        assertEquals(Vec2(30f, 0f), layer.puppet!!.pins[0].offset.at(0.0))
        assertEquals(Vec2(60f, 0f), layer.puppet!!.pins[0].offset.at(1.0))
        assertEquals(2, layer.puppet!!.pins[0].offset.keyframes.size)
        // A stiffness pin never moves, even with an offset stored.
        layer = PuppetOps.updatePin(layer, "pin1") { it.copy(kind = PuppetPinKind.STIFFNESS) }
        assertNull(layer.puppet!!.resolve(1.0))
    }

    @Test
    fun gridResizeKeepsSurvivingPoints() {
        var layer = PuppetOps.enable(imageLayer())
        layer = PuppetOps.setGridOffset(layer, 12, 0.0, Vec2(10f, 20f)) // centre of 4x4
        layer = PuppetOps.setGridSize(layer, 2, 2)
        assertEquals(2, layer.puppet!!.cols)
        assertEquals(3 * 3, layer.puppet!!.grid.size)
        // The centre of a 2x2 grid inherits the old centre offset.
        assertEquals(Vec2(10f, 20f), layer.puppet!!.grid[4].at(0.0))
        layer = PuppetOps.resetGrid(layer)
        assertTrue(layer.puppet!!.grid.isEmpty())
        assertNull(layer.puppet!!.resolve(0.0))
    }

    @Test
    fun keyframeOpsOnMissingGridStayInBounds() {
        val layer = PuppetOps.enable(imageLayer())
        assertEquals(layer, PuppetOps.setGridOffset(layer, 99, 0.0, Vec2(1f, 1f)))
        assertEquals(layer, PuppetOps.toggleGridKeyframe(layer, -1, 0.0))
    }

    @Test
    fun puppetRoundTripsThroughKnsprojJson() {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        var layer = Factory.image(project, 0.0, asset, "img")
        layer = PuppetOps.addPin(layer, Vec2(0f, -100f), 300f)
        layer = PuppetOps.setPinOffset(layer, "pin1", 0.0, Vec2(30f, 20f))
        layer = PuppetOps.togglePinKeyframe(layer, "pin1", 0.0)
        layer = PuppetOps.setPinOffset(layer, "pin1", 1.0, Vec2(60f, 0f))
        layer = PuppetOps.setGridSize(layer, 6, 3)
        val withPuppet = project.copy(layers = listOf(layer))
        val text = KnsprojJson.encode(withPuppet)
        val back = KnsprojJson.decode(text)
        assertEquals(FORMAT_VERSION, back.formatVersion)
        assertEquals(15, back.formatVersion)
        val restored = back.layers[0].puppet
        assertNotNull(restored)
        restored!!
        assertEquals(6, restored.cols)
        assertEquals(3, restored.rows)
        assertEquals(1, restored.pins.size)
        assertEquals("pin1", restored.pins[0].id)
        assertEquals(Vec2(30f, 20f), restored.pins[0].offset.at(0.0))
        assertEquals(Vec2(60f, 0f), restored.pins[0].offset.at(1.0))
        assertTrue(restored.pins[0].offset.isAnimated)
        assertEquals(layer.puppet, restored)
    }

    @Test
    fun oldProjectWithoutPuppetOpensClean() {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        val layer = Factory.image(project, 0.0, asset, "img")
        val text = KnsprojJson.encode(project.copy(layers = listOf(layer)))
        assertFalse(text.contains("puppet"))
        val back = KnsprojJson.decode(text)
        assertNull(back.layers[0].puppet)
        // And a v13 document migrates to v15 untouched.
        val v13 = text.replace("\"formatVersion\": $FORMAT_VERSION", "\"formatVersion\": 13")
        assertEquals(15, KnsprojJson.decode(v13).formatVersion)
        assertNull(KnsprojJson.decode(v13).layers[0].puppet)
    }

    @Test
    fun setValueOnStaticPinKeepsItStatic() {
        val pin = PuppetPin("pin1", 0f, 0f)
        val moved = KeyframeOps.setValue(pin.offset, 0.5, Vec2(5f, 5f))
        assertFalse(moved.isAnimated)
        assertEquals(Vec2(5f, 5f), moved.value)
    }
}
