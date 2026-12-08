package dev.kinesis.core

import dev.kinesis.core.anim.LoopMode
import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.Factory
import dev.kinesis.core.math.Color
import dev.kinesis.core.model.Primitive
import dev.kinesis.core.model.ShapeKind
import dev.kinesis.core.plugin.LivingMangaPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Living Manga presets (V6): breathing, blink and wind as plain keyframes + loop. */
class LivingMangaTest {

    private fun shapeLayer() = Factory.shape(
        Factory.newProject("t", 1080, 1080, 30.0, 10.0, Color.BLACK, null, "test"),
        0.0, ShapeKind.RECTANGLE, "a",
    )

    @Test
    fun breathingAnimatesScaleAndPositionWithCycleLoop() {
        val layer = LivingMangaPresets.apply(LivingMangaPresets.BREATHING, shapeLayer(), at = 0.0)
        assertEquals(2.0, LivingMangaPresets.BREATHING.duration, 0.0)
        // Scale.y rises 1 -> 1.03 -> 1 over 2 s; scale.x is untouched.
        assertEquals(1f, layer.transform.scale.at(0.0).y, 1e-4f)
        assertEquals(1.03f, layer.transform.scale.at(1.0).y, 1e-4f)
        assertEquals(1f, layer.transform.scale.at(2.0).y, 1e-4f)
        assertEquals(1f, layer.transform.scale.at(1.0).x, 1e-4f)
        // The chest rises 4 px (+y is down) and falls back.
        assertEquals(0f, layer.transform.position.at(0.0).y, 1e-4f)
        assertEquals(-4f, layer.transform.position.at(1.0).y, 1e-4f)
        assertEquals(0f, layer.transform.position.at(2.0).y, 1e-4f)
        assertEquals(LoopMode.CYCLE, layer.transform.scale.loop)
        assertEquals(LoopMode.CYCLE, layer.transform.position.loop)
        // The cycle repeats seamlessly: 3 s is 1 s into the second breath.
        assertEquals(1.03f, layer.transform.scale.at(3.0).y, 1e-4f)
        assertEquals(-4f, layer.transform.position.at(3.0).y, 1e-4f)
    }

    @Test
    fun blinkSquashesVerticallyOnce() {
        val layer = LivingMangaPresets.apply(LivingMangaPresets.BLINK, shapeLayer(), at = 0.0)
        assertEquals(0.15, LivingMangaPresets.BLINK.duration, 1e-9)
        assertEquals(1f, layer.transform.scale.at(0.0).y, 1e-4f)
        assertEquals(0.08f, layer.transform.scale.at(0.075).y, 1e-4f)
        assertEquals(1f, layer.transform.scale.at(0.15).y, 1e-4f)
        assertEquals(1f, layer.transform.scale.at(0.075).x, 1e-4f)
        assertEquals(LoopMode.NONE, layer.transform.scale.loop)
    }

    @Test
    fun windSwaysWithPingPongLoop() {
        val layer = LivingMangaPresets.apply(LivingMangaPresets.WIND, shapeLayer(), at = 0.0)
        assertEquals(1.6, LivingMangaPresets.WIND.duration, 1e-9)
        assertEquals(0f, layer.transform.rotation.at(0.0), 1e-4f)
        assertEquals(5f, layer.transform.rotation.at(0.8), 1e-4f)
        assertEquals(-5f, layer.transform.rotation.at(1.6), 1e-4f)
        assertEquals(8f, layer.transform.position.at(0.8).x, 1e-4f)
        assertEquals(-8f, layer.transform.position.at(1.6).x, 1e-4f)
        assertEquals(LoopMode.PINGPONG, layer.transform.rotation.loop)
        assertEquals(LoopMode.PINGPONG, layer.transform.position.loop)
        // Ping-pong plays the range backward: 2.4 s mirrors back to the +5 deg / +8 px pose.
        assertEquals(5f, layer.transform.rotation.at(2.4), 1e-4f)
        assertEquals(8f, layer.transform.position.at(2.4).x, 1e-4f)
    }

    @Test
    fun blinkOnBreathingKeepsBreathingLoopAndKeysOutsideSpan() {
        val breathing = LivingMangaPresets.apply(LivingMangaPresets.BREATHING, shapeLayer(), at = 0.0)
        val both = LivingMangaPresets.apply(LivingMangaPresets.BLINK, breathing, at = 1.0)
        // The blink keys land inside the breathing span; the breathing keys outside it survive.
        assertEquals(1f, both.transform.scale.at(0.0).y, 1e-4f)
        // Preset scale keys are factors of the sampled base, so the blink bottom is the breathing
        // scale at that instant squashed to 8% (not a flat 0.08).
        assertEquals(breathing.transform.scale.at(1.075).y * 0.08f, both.transform.scale.at(1.075).y, 1e-4f)
        assertEquals(1f, both.transform.scale.at(2.0).y, 1e-4f)
        // The breathing loop survives: the blink repeats once per breath cycle instead of killing it.
        assertEquals(LoopMode.CYCLE, both.transform.scale.loop)
        // The blink only touches scale; the breathing lift is intact.
        assertEquals(-4f, both.transform.position.at(1.0).y, 1e-4f)
    }

    @Test
    fun doesNotApplyTo3DLayers() {
        val p = Factory.newProject("t", 1080, 1080, 30.0, 10.0, Color.BLACK, null, "test")
        val obj = Factory.object3d(p, 0.0, Primitive.CUBE, "cubo")
        assertFalse(LivingMangaPresets.appliesTo(LivingMangaPresets.BREATHING, obj))
        assertFalse(LivingMangaPresets.appliesTo(LivingMangaPresets.BLINK, obj))
        assertFalse(LivingMangaPresets.appliesTo(LivingMangaPresets.WIND, obj))
        assertTrue(LivingMangaPresets.appliesTo(LivingMangaPresets.BREATHING, shapeLayer()))
        assertEquals(3, LivingMangaPresets.ALL.size)
    }
}
