package dev.kinesis.core

import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.AnimMapper
import dev.kinesis.core.edit.Factory
import dev.kinesis.core.edit.LayerProps
import dev.kinesis.core.edit.PuppetOps
import dev.kinesis.core.edit.keyframeTimes
import dev.kinesis.core.edit.mapAnimatables
import dev.kinesis.core.anim.Animatable
import dev.kinesis.core.math.Color
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.model.Asset
import dev.kinesis.core.model.AssetType
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.PuppetDeform
import dev.kinesis.core.model.PuppetSpring
import dev.kinesis.core.model.ResolvedPin
import dev.kinesis.core.model.resolve
import dev.kinesis.core.model.springAngle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Puppet Pro parte 3 (V9): morph targets, spring bones (com bake em keyframes) e overlap
 * control (prioridade de pin + profundidade).
 */
class PuppetPart3Test {

    private fun imageLayer(): Layer {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        return Factory.image(project, 0.0, asset, "img")
    }

    private fun layerWithPin(): Layer {
        var l = imageLayer()
        l = PuppetOps.enable(l)
        l = PuppetOps.addPin(l, Vec2(0f, 0f), 200f)
        return l
    }

    /** Bone with a two-keyframe swing: 0° at t=0, 90° at t=1 (toggle first, then drag in). */
    private fun layerWithBoneSwing(): Layer {
        var l = layerWithPin()
        l = PuppetOps.addBone(l, Vec2(0f, 0f), Vec2(100f, 0f))
        l = PuppetOps.toggleBoneKeyframe(l, "bone1", 0.0)
        l = PuppetOps.setBoneAngle(l, "bone1", 1.0, 90f)
        return l
    }

    // ------------------------------------------------------------------ morph targets

    @Test
    fun captureStoresPinAndGridPose() {
        var l = layerWithPin()
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(30f, 0f))
        l = PuppetOps.setGridOffset(l, 12, 0.0, Vec2(0f, 20f))
        l = PuppetOps.captureMorph(l, 0.0)
        val morph = l.puppet!!.morphs.single()
        assertEquals("morph1", morph.id)
        assertEquals("Morph 1", morph.name)
        assertEquals(Vec2(30f, 0f), morph.pinOffsets["pin1"])
        assertEquals(Vec2(0f, 20f), morph.gridOffsets[12])
        assertEquals(25, morph.gridOffsets.size)
        assertFalse(morph.weight.isAnimated)
        assertEquals(0f, morph.weight.at(0.0), 1e-6f)
    }

    @Test
    fun morphWeightBlendsTheCapturedPose() {
        var l = layerWithPin()
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(30f, 0f))
        l = PuppetOps.setGridOffset(l, 12, 0.0, Vec2(0f, 20f))
        l = PuppetOps.captureMorph(l, 0.0)
        // Clear the base pose: the morph alone must drive the deformation now.
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2.ZERO)
        l = PuppetOps.resetGrid(l)
        l = PuppetOps.setMorphWeight(l, "morph1", 0.0, 0.5f)
        val half = l.puppet!!.resolve(0.0)
        assertNotNull(half)
        assertEquals(15f, half!!.pins[0].dx, 1e-4f)
        assertEquals(Vec2(0f, 10f), half.gridOffsets[12])
        l = PuppetOps.setMorphWeight(l, "morph1", 0.0, 1f)
        val full = l.puppet!!.resolve(0.0)
        assertEquals(30f, full!!.pins[0].dx, 1e-4f)
        assertEquals(Vec2(0f, 20f), full.gridOffsets[12])
        // Weight 0 = pose off: nothing deforms, resolve takes the fast path.
        l = PuppetOps.setMorphWeight(l, "morph1", 0.0, 0f)
        assertNull(l.puppet!!.resolve(0.0))
    }

    @Test
    fun twoMorphsAddUp() {
        var l = layerWithPin()
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(30f, 0f))
        l = PuppetOps.captureMorph(l, 0.0)
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(0f, 40f))
        l = PuppetOps.captureMorph(l, 0.0)
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2.ZERO)
        l = PuppetOps.setMorphWeight(l, "morph1", 0.0, 1f)
        l = PuppetOps.setMorphWeight(l, "morph2", 0.0, 0.5f)
        val resolved = l.puppet!!.resolve(0.0)
        assertNotNull(resolved)
        assertEquals(30f, resolved!!.pins[0].dx, 1e-4f)
        assertEquals(20f, resolved.pins[0].dy, 1e-4f)
    }

    @Test
    fun morphWeightIsAnAnimProp() {
        var l = layerWithPin()
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(30f, 0f))
        l = PuppetOps.captureMorph(l, 0.0)
        assertNotNull(LayerProps.find(l, "puppet.morph.morph1.weight"))
        // 1 pin + 25 grid points + 1 morph weight (no bones).
        assertEquals(27, LayerProps.puppetProps(l).size)
        l = PuppetOps.toggleMorphKeyframe(l, "morph1", 0.5)
        l = PuppetOps.setMorphWeight(l, "morph1", 1.5, 1f)
        assertEquals(listOf(0.5, 1.5), l.keyframeTimes())
        val shifted = l.mapAnimatables(object : AnimMapper {
            override fun <T> map(anim: Animatable<T>, interpolate: (T, T, Float) -> T) = anim.mapTimes { it + 1.0 }
        })
        assertEquals(listOf(1.5, 2.5), shifted.keyframeTimes())
    }

    @Test
    fun morphRenameRemoveAndPinRemovalDrop() {
        var l = layerWithPin()
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(30f, 0f))
        l = PuppetOps.captureMorph(l, 0.0)
        l = PuppetOps.renameMorph(l, "morph1", "Sorriso")
        assertEquals("Sorriso", l.puppet!!.morphs[0].name)
        l = PuppetOps.removePin(l, "pin1")
        assertTrue(l.puppet!!.morphs[0].pinOffsets.isEmpty())
        l = PuppetOps.removeMorph(l, "morph1")
        assertTrue(l.puppet!!.morphs.isEmpty())
    }

    @Test
    fun morphSurvivesGridResize() {
        var l = layerWithPin()
        l = PuppetOps.setGridOffset(l, 12, 0.0, Vec2(0f, 20f))
        l = PuppetOps.captureMorph(l, 0.0)
        l = PuppetOps.setGridSize(l, 2, 2)
        val morph = l.puppet!!.morphs[0]
        assertEquals(9, morph.gridOffsets.size)
        // Old point (row 2, col 2) of the 4x4 grid lands on (row 1, col 1) of the 2x2 grid.
        assertEquals(Vec2(0f, 20f), morph.gridOffsets[4])
        l = PuppetOps.setMorphWeight(l, "morph1", 0.0, 1f)
        assertEquals(Vec2(0f, 20f), l.puppet!!.resolve(0.0)!!.gridOffsets[4])
    }

    // ------------------------------------------------------------------ spring bones

    @Test
    fun springLagsBehindTheKeyframeAndSettles() {
        val l = layerWithBoneSwing()
        val puppet = l.puppet!!
        val bone = puppet.bones[0]
        // No spring: the effective angle is the keyframed one.
        assertEquals(45f, puppet.springAngle(bone, 0.5), 1e-4f)
        val withSpring = PuppetOps.setSpring(l, "bone1", PuppetSpring())
        val sp = withSpring.puppet!!
        val sb = sp.bones[0]
        // Deterministic: the same time always gives the same angle.
        assertEquals(sp.springAngle(sb, 0.5), sp.springAngle(sb, 0.5), 0f)
        // The spring chases the target: at 0.5 s it has not caught the 45° the keyframes say.
        val lagging = sp.springAngle(sb, 0.5)
        assertTrue("spring lags: $lagging", lagging < 45f && lagging > 0f)
        // After the target stops moving (90° from t=1), the spring settles on it.
        assertEquals(90f, sp.springAngle(sb, 3.0), 5f)
        // At rest (t=0) the spring sits on the keyframed angle: no phantom motion.
        assertEquals(0f, sp.springAngle(sb, 0.0), 1e-4f)
    }

    @Test
    fun bakeSpringWritesKeyframesAndTurnsTheSpringOff() {
        var l = layerWithBoneSwing()
        l = PuppetOps.setSpring(l, "bone1", PuppetSpring())
        val expectedMid = l.puppet!!.springAngle(l.puppet!!.bones[0], 0.5)
        l = PuppetOps.bakeSpring(l, "bone1", 0.0, 1.0, 30.0)
        val bone = l.puppet!!.bones[0]
        assertNull(bone.spring)
        assertEquals(31, bone.angle.keyframes.size)
        assertEquals(0f, bone.angle.at(0.0), 1e-4f)
        assertEquals(90f, bone.angle.at(1.0), 1e-4f)
        // The baked curve reproduces the simulation (linear between frame samples).
        assertEquals(expectedMid, bone.angle.at(0.5), 2f)
        // And the baked keyframes are the truth now: no spring left to double-apply.
        assertEquals(bone.angle.at(0.5), l.puppet!!.springAngle(bone, 0.5), 1e-4f)
    }

    @Test
    fun bakeWithoutSpringDoesNothing() {
        val l = layerWithBoneSwing()
        val baked = PuppetOps.bakeSpring(l, "bone1", 0.0, 1.0, 30.0)
        assertEquals(l.puppet, baked.puppet)
    }

    // ------------------------------------------------------------------ overlap control

    @Test
    fun priorityZeroKeepsTheOldAverage() {
        val pins = listOf(
            ResolvedPin(0f, 0f, 10f, 0f, 200f, false, 0),
            ResolvedPin(0f, 0f, 0f, 20f, 200f, false, 0),
        )
        assertEquals(Vec2(5f, 10f), PuppetDeform.pinDisplacement(0f, 0f, pins))
    }

    @Test
    fun higherPriorityDominatesTheBlend() {
        val pins = listOf(
            ResolvedPin(0f, 0f, 10f, 0f, 200f, false, 0),
            ResolvedPin(0f, 0f, 0f, 20f, 200f, false, 5),
        )
        val d = PuppetDeform.pinDisplacement(0f, 0f, pins)
        // Weights 1 vs 32: the second pin owns the blend.
        assertTrue("dx ${d.x} should be near 0", d.x < 1f)
        assertTrue("dy ${d.y} should be near 20", d.y > 19f)
    }

    @Test
    fun pinPriorityAndDepthOps() {
        var l = layerWithPin()
        l = PuppetOps.movePinPriority(l, "pin1", 1)
        l = PuppetOps.movePinPriority(l, "pin1", 1)
        assertEquals(2, l.puppet!!.pins[0].priority)
        l = PuppetOps.movePinPriority(l, "pin1", -1)
        assertEquals(1, l.puppet!!.pins[0].priority)
        l = PuppetOps.setPinPriority(l, "pin1", 99)
        assertEquals(PuppetOps.MAX_PRIORITY, l.puppet!!.pins[0].priority)
        l = PuppetOps.setPinDepth(l, "pin1", 120f)
        assertEquals(120f, l.puppet!!.pins[0].depth, 1e-6f)
    }

    // ------------------------------------------------------------------ round-trip v15

    @Test
    fun part3RoundTripsThroughKnsprojJson() {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        var layer = Factory.image(project, 0.0, asset, "img")
        layer = PuppetOps.enable(layer)
        layer = PuppetOps.addPin(layer, Vec2(0f, 0f), 200f)
        layer = PuppetOps.setPinOffset(layer, "pin1", 0.0, Vec2(30f, 0f))
        layer = PuppetOps.movePinPriority(layer, "pin1", 2)
        layer = PuppetOps.setPinDepth(layer, "pin1", 50f)
        layer = PuppetOps.captureMorph(layer, 0.0)
        layer = PuppetOps.addBone(layer, Vec2(0f, 0f), Vec2(100f, 0f))
        layer = PuppetOps.setSpring(layer, "bone1", PuppetSpring(stiffness = 50f, damping = 8f))
        val text = dev.kinesis.core.format.KnsprojJson.encode(project.copy(layers = listOf(layer)))
        val back = dev.kinesis.core.format.KnsprojJson.decode(text)
        assertEquals(dev.kinesis.core.model.FORMAT_VERSION, back.formatVersion)
        assertEquals(15, back.formatVersion)
        val restored = back.layers[0].puppet
        assertNotNull(restored)
        assertEquals(layer.puppet, restored)
        restored!!
        assertEquals(2, restored.pins[0].priority)
        assertEquals(50f, restored.pins[0].depth, 1e-6f)
        assertEquals(Vec2(30f, 0f), restored.morphs[0].pinOffsets["pin1"])
        assertEquals(50f, restored.bones[0].spring!!.stiffness, 1e-6f)
        assertEquals(8f, restored.bones[0].spring!!.damping, 1e-6f)
        // A v14 document (no part-3 fields) migrates to v15 untouched.
        val v14 = text.replace("\"formatVersion\": ${dev.kinesis.core.model.FORMAT_VERSION}", "\"formatVersion\": 14")
        val migrated = dev.kinesis.core.format.KnsprojJson.decode(v14)
        assertEquals(dev.kinesis.core.model.FORMAT_VERSION, migrated.formatVersion)
        assertEquals(layer.puppet, migrated.layers[0].puppet)
    }
}
