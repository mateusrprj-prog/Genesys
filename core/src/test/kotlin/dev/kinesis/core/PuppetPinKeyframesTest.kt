package dev.kinesis.core

import dev.kinesis.core.anim.Animatable
import dev.kinesis.core.anim.Easing
import dev.kinesis.core.anim.EasingPreset
import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.AnimMapper
import dev.kinesis.core.edit.Factory
import dev.kinesis.core.edit.KeyframeNav
import dev.kinesis.core.edit.LayerProps
import dev.kinesis.core.edit.PuppetOps
import dev.kinesis.core.edit.keyframeTimes
import dev.kinesis.core.edit.mapAnimatables
import dev.kinesis.core.math.Color
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.model.Asset
import dev.kinesis.core.model.AssetType
import dev.kinesis.core.model.Layer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Puppet pin keyframes, visible and editable (V9): timeline markers, the panel list
 * (remove / duplicate / move), easing on the pin displacement, and the AnimProp lenses that
 * expose pin / bone / grid channels to the curve and graph editors.
 */
class PuppetPinKeyframesTest {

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

    /** Two keyframes on the pin: one toggled in, one dragged in (the two ways the UI creates them). */
    private fun layerWithTwoPinKeyframes(): Layer {
        var l = layerWithPin()
        l = PuppetOps.togglePinKeyframe(l, "pin1", 0.0)
        l = PuppetOps.setPinOffset(l, "pin1", 1.0, Vec2(10f, 5f))
        return l
    }

    @Test
    fun pinKeyframesAppearOnTheTimeline() {
        var l = layerWithPin()
        l = PuppetOps.togglePinKeyframe(l, "pin1", 0.5)
        l = PuppetOps.setPinOffset(l, "pin1", 1.5, Vec2(40f, -20f))
        // Before V9 keyframeTimes() only saw transform/effects/masks: pin times were invisible.
        assertEquals(listOf(0.5, 1.5), l.keyframeTimes())
    }

    @Test
    fun gridAndBoneKeyframesAppearOnTheTimeline() {
        var l = layerWithPin()
        l = PuppetOps.toggleGridKeyframe(l, 12, 0.25)
        l = PuppetOps.setGridOffset(l, 12, 0.75, Vec2(5f, 5f))
        l = PuppetOps.addBone(l, Vec2(0f, 0f), Vec2(100f, 0f))
        l = PuppetOps.toggleBoneKeyframe(l, "bone1", 1.25)
        l = PuppetOps.setBoneAngle(l, "bone1", 1.75, 30f)
        assertEquals(listOf(0.25, 0.75, 1.25, 1.75), l.keyframeTimes())
        assertNotNull(LayerProps.find(l, "puppet.grid.12.offset"))
        assertNotNull(LayerProps.find(l, "puppet.bone.bone1.angle"))
        // 1 pin + 1 bone + 25 grid points (4x4 grid).
        assertEquals(27, LayerProps.puppetProps(l).size)
    }

    @Test
    fun keyframeNavStopsIncludePinTimes() {
        var l = layerWithPin()
        l = PuppetOps.togglePinKeyframe(l, "pin1", 0.5)
        l = PuppetOps.setPinOffset(l, "pin1", 1.5, Vec2(10f, 0f))
        assertEquals(listOf(0.5, 1.5), KeyframeNav.stops(l))
        assertTrue(KeyframeNav.hasKeyframeNear(l, 0.5, 0.01))
    }

    @Test
    fun mapAnimatablesShiftsPinKeyframes() {
        // What trim/split (shiftContent) and the timeline diamond drag do to pin keyframes.
        var l = layerWithPin()
        l = PuppetOps.togglePinKeyframe(l, "pin1", 0.5)
        l = PuppetOps.setPinOffset(l, "pin1", 1.5, Vec2(10f, 0f))
        val shifted = l.mapAnimatables(object : AnimMapper {
            override fun <T> map(anim: Animatable<T>, interpolate: (T, T, Float) -> T) = anim.mapTimes { it + 1.0 }
        })
        assertEquals(listOf(1.5, 2.5), shifted.keyframeTimes())
        assertEquals(Vec2(10f, 0f), shifted.puppet!!.pins[0].offset.keyframes[1].value)
    }

    @Test
    fun removePinKeyframeKeepsTheOthers() {
        var l = layerWithTwoPinKeyframes()
        l = PuppetOps.setPinOffset(l, "pin1", 2.0, Vec2(20f, 0f))
        l = PuppetOps.removePinKeyframe(l, "pin1", 1, 1.0)
        val pin = l.puppet!!.pins[0]
        assertEquals(listOf(0.0, 2.0), pin.offset.keyframes.map { it.time })
        assertEquals(Vec2(20f, 0f), pin.offset.keyframes[1].value)
    }

    @Test
    fun removingTheLastPinKeyframeKeepsTheSampledValue() {
        var l = layerWithPin()
        l = PuppetOps.togglePinKeyframe(l, "pin1", 0.0)
        l = PuppetOps.setPinOffset(l, "pin1", 0.0, Vec2(30f, 0f))
        l = PuppetOps.removePinKeyframe(l, "pin1", 0, 5.0)
        val pin = l.puppet!!.pins[0]
        assertFalse(pin.offset.isAnimated)
        assertEquals(Vec2(30f, 0f), pin.offset.value)
    }

    @Test
    fun duplicatePinKeyframeCopiesValueAndEasing() {
        var l = layerWithTwoPinKeyframes()
        val prop = LayerProps.typed<Vec2>(LayerProps.find(l, "puppet.pin.pin1.offset")!!)
        l = prop.setEasing(l, 0, Easing.Preset(EasingPreset.EASE_IN))
        l = PuppetOps.duplicatePinKeyframe(l, "pin1", 0, 2.0)
        val keys = l.puppet!!.pins[0].offset.keyframes
        assertEquals(listOf(0.0, 1.0, 2.0), keys.map { it.time })
        assertEquals(Vec2.ZERO, keys[2].value)
        assertEquals(Easing.Preset(EasingPreset.EASE_IN), keys[2].easing)
    }

    @Test
    fun movePinKeyframe() {
        var l = layerWithTwoPinKeyframes()
        l = PuppetOps.setPinOffset(l, "pin1", 2.0, Vec2(20f, 0f))
        l = PuppetOps.movePinKeyframe(l, "pin1", 1, 1.5)
        assertEquals(listOf(0.0, 1.5, 2.0), l.puppet!!.pins[0].offset.keyframes.map { it.time })
        // Moving onto an existing keyframe replaces it.
        l = PuppetOps.movePinKeyframe(l, "pin1", 1, 2.0)
        val keys = l.puppet!!.pins[0].offset.keyframes
        assertEquals(listOf(0.0, 2.0), keys.map { it.time })
        assertEquals(Vec2(10f, 5f), keys[1].value)
    }

    @Test
    fun easingShapesPinInterpolation() {
        var l = layerWithPin()
        l = PuppetOps.togglePinKeyframe(l, "pin1", 0.0)
        l = PuppetOps.setPinOffset(l, "pin1", 2.0, Vec2(100f, 0f))
        val prop = LayerProps.typed<Vec2>(LayerProps.find(l, "puppet.pin.pin1.offset")!!)
        // Linear: the midpoint is the midpoint.
        var eased = prop.setEasing(l, 0, Easing.LINEAR)
        assertEquals(50f, eased.puppet!!.pins[0].offset.at(1.0).x, 1e-3f)
        // Ease-in starts slow: less than halfway at the midpoint.
        eased = prop.setEasing(l, 0, Easing.Preset(EasingPreset.EASE_IN))
        val x = eased.puppet!!.pins[0].offset.at(1.0).x
        assertTrue("ease-in at midpoint should be < 50, was $x", x > 0f && x < 50f)
        // Hold stays on the first value until the next keyframe.
        eased = prop.setEasing(l, 0, Easing.HOLD)
        assertEquals(0f, eased.puppet!!.pins[0].offset.at(1.0).x, 1e-3f)
    }

    @Test
    fun setPinEasingKeepsValueAndTime() {
        var l = layerWithTwoPinKeyframes()
        l = PuppetOps.setPinEasing(l, "pin1", 0, Easing.Preset(EasingPreset.EASE_OUT))
        val kf = l.puppet!!.pins[0].offset.keyframes[0]
        assertEquals(Easing.Preset(EasingPreset.EASE_OUT), kf.easing)
        assertEquals(0.0, kf.time, 0.0)
        assertEquals(Vec2.ZERO, kf.value)
    }

    @Test
    fun pinPropLensRoundTrip() {
        var l = layerWithPin()
        val prop = LayerProps.typed<Vec2>(LayerProps.find(l, "puppet.pin.pin1.offset")!!)
        // Static pin: setValue changes the static value, no keyframes.
        l = prop.setValue(l, 0.0, Vec2(5f, 6f))
        assertEquals(Vec2(5f, 6f), l.puppet!!.pins[0].offset.value)
        assertFalse(l.puppet!!.pins[0].offset.isAnimated)
        // setKeyed turns it into an animated property.
        l = prop.setKeyed(l, 1.0, Vec2(7f, 8f))
        assertTrue(l.puppet!!.pins[0].offset.isAnimated)
        assertEquals(Vec2(7f, 8f), prop.valueAt(l, 1.0))
        // A missing pin reads as static zero instead of crashing (e.g. pin removed while an
        // editor is open on it), and its prop id stops resolving.
        l = PuppetOps.removePin(l, "pin1")
        assertEquals(Vec2.ZERO, prop.get(l).value)
        assertNull(LayerProps.find(l, "puppet.pin.pin1.offset"))
    }

    @Test
    fun puppetPropsEmptyWithoutPuppet() {
        assertTrue(LayerProps.puppetProps(imageLayer()).isEmpty())
        assertTrue(LayerProps.all(imageLayer()).none { it.id.startsWith("puppet.") })
    }
}
