package dev.kinesis.core.plugin

import dev.kinesis.core.anim.Easing
import dev.kinesis.core.anim.EasingPreset
import dev.kinesis.core.anim.LoopMode
import dev.kinesis.core.model.Layer

/**
 * Living Manga: presets that make a still manga panel breathe, blink or sway in the wind.
 *
 * Path A — recipes of plain keyframes, no expression bake: each preset is a [Preset] of kind ANIMATION
 * (the same data [Presets.apply] merges into the layer: only the keys inside the preset's span are
 * replaced, the rest is kept) plus a loop per track, so a couple of keys move forever. The result is
 * ordinary keyframes the user can edit afterwards in the curve editor, exactly like any other preset.
 *
 * The loop is per property ([Animatable.loop][dev.kinesis.core.anim.Animatable.loop]), so it spans the
 * property's whole keyframed range: a blink applied on top of breathing keeps the breathing loop, and
 * the blink then repeats once per cycle — which is the behaviour a living panel wants. A preset that
 * does not name a loop for a track keeps the loop the property already had.
 */
data class LivingMangaPreset(
    val id: String,
    /** English default name; the UI shows the localized `living_manga_<id>` string instead. */
    val name: String,
    val preset: Preset,
    /** Loop per track ("scale", "position", "rotation"); tracks missing here keep their loop. */
    val loops: Map<String, LoopMode> = emptyMap(),
) {
    val duration: Double get() = preset.duration
}

object LivingMangaPresets {
    private const val PLUGIN_ID = "living-manga"

    /**
     * Breathing: a slow 2 s inhale/exhale. The chest rises a little (scale.y 1 → 1.03, position.y −4 px,
     * +y is down) and falls back; [LoopMode.CYCLE] repeats it forever, seamlessly because the first and
     * last keys hold the same values.
     */
    val BREATHING = LivingMangaPreset(
        id = "breathing",
        name = "Breathing",
        preset = Preset(
            pluginId = PLUGIN_ID,
            id = "breathing",
            name = "Breathing",
            kind = PresetKind.ANIMATION,
            tracks = mapOf(
                "scale" to listOf(
                    PresetKey(0.0, listOf(1f, 1f), Easing.EASE_IN_OUT),
                    PresetKey(1.0, listOf(1f, 1.03f), Easing.EASE_IN_OUT),
                    PresetKey(2.0, listOf(1f, 1f), Easing.EASE_IN_OUT),
                ),
                "position" to listOf(
                    PresetKey(0.0, listOf(0f, 0f), Easing.EASE_IN_OUT),
                    PresetKey(1.0, listOf(0f, -4f), Easing.EASE_IN_OUT),
                    PresetKey(2.0, listOf(0f, 0f), Easing.EASE_IN_OUT),
                ),
            ),
        ),
        loops = mapOf("scale" to LoopMode.CYCLE, "position" to LoopMode.CYCLE),
    )

    /**
     * Blink: the eyelid shuts and opens in ~0.15 s (scale.y 1 → 0.08 → 1, x untouched). One shot, no
     * loop of its own — on a breathing layer it repeats once per breath cycle via the kept loop.
     */
    val BLINK = LivingMangaPreset(
        id = "blink",
        name = "Blink",
        preset = Preset(
            pluginId = PLUGIN_ID,
            id = "blink",
            name = "Blink",
            kind = PresetKind.ANIMATION,
            tracks = mapOf(
                "scale" to listOf(
                    PresetKey(0.0, listOf(1f, 1f), Easing.Preset(EasingPreset.EASE_IN)),
                    PresetKey(0.075, listOf(1f, 0.08f), Easing.Preset(EasingPreset.EASE_OUT)),
                    PresetKey(0.15, listOf(1f, 1f), Easing.LINEAR),
                ),
            ),
        ),
    )

    /**
     * Wind: a slow sway, ±5° of rotation and ±8 px sideways, over 1.6 s. [LoopMode.PINGPONG] plays the
     * range forward and then backward, so the panel rocks side to side forever without a jump (the
     * first key is the neutral pose, so applying it does not snap the layer).
     */
    val WIND = LivingMangaPreset(
        id = "wind",
        name = "Wind",
        preset = Preset(
            pluginId = PLUGIN_ID,
            id = "wind",
            name = "Wind",
            kind = PresetKind.ANIMATION,
            tracks = mapOf(
                "rotation" to listOf(
                    PresetKey(0.0, listOf(0f), Easing.EASE_IN_OUT),
                    PresetKey(0.8, listOf(5f), Easing.EASE_IN_OUT),
                    PresetKey(1.6, listOf(-5f), Easing.EASE_IN_OUT),
                ),
                "position" to listOf(
                    PresetKey(0.0, listOf(0f, 0f), Easing.EASE_IN_OUT),
                    PresetKey(0.8, listOf(8f, 0f), Easing.EASE_IN_OUT),
                    PresetKey(1.6, listOf(-8f, 0f), Easing.EASE_IN_OUT),
                ),
            ),
        ),
        loops = mapOf("rotation" to LoopMode.PINGPONG, "position" to LoopMode.PINGPONG),
    )

    val ALL = listOf(BREATHING, BLINK, WIND)

    fun byId(id: String): LivingMangaPreset? = ALL.firstOrNull { it.id == id }

    /** True when [preset] can be applied to [layer] (same rule as any animation preset). */
    fun appliesTo(preset: LivingMangaPreset, layer: Layer): Boolean =
        Presets.appliesTo(preset.preset, layer)

    /**
     * Applies [preset] to [layer]. For animations, [at] is the layer time of the first keyframe.
     * [Presets.apply] rebuilds the touched animatables and drops their loop, so the loop is set back
     * here: the preset's own loop where it names one, the property's previous loop otherwise.
     */
    fun apply(preset: LivingMangaPreset, layer: Layer, at: Double = 0.0): Layer {
        val before = layer.transform
        var out = Presets.apply(preset.preset, layer, at)
        preset.preset.tracks.keys.forEach { prop ->
            val mode = preset.loops[prop] ?: when (prop) {
                "scale" -> before.scale.loop
                "position" -> before.position.loop
                "rotation" -> before.rotation.loop
                "opacity" -> before.opacity.loop
                else -> null
            } ?: return@forEach
            out = when (prop) {
                "scale" -> out.copy(transform = out.transform.copy(scale = out.transform.scale.copy(loop = mode)))
                "position" -> out.copy(transform = out.transform.copy(position = out.transform.position.copy(loop = mode)))
                "rotation" -> out.copy(transform = out.transform.copy(rotation = out.transform.rotation.copy(loop = mode)))
                "opacity" -> out.copy(transform = out.transform.copy(opacity = out.transform.opacity.copy(loop = mode)))
                else -> out
            }
        }
        return out
    }
}
