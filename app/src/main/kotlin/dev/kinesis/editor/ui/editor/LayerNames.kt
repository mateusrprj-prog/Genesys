package dev.kinesis.editor.ui.editor

import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerType

/**
 * Display names for layers. Every place that shows a layer name calls [layerDisplayName], so the
 * cleanup lives in exactly one place. (Moved here from Timeline.kt in V3; Timeline.kt keeps using it
 * through the same package — see Timeline.kt.diff.)
 *
 * Where the name comes from: imported media is named from the file the system picker reports
 * ([dev.kinesis.editor.data.ProjectStore.importMedia] keeps the provider's display name in
 * [dev.kinesis.core.model.Asset.name], "Original file name, for display", and the layer is built from
 * it). The app already stores that original name — it does not invent one. The problem is that the
 * name the provider reports is sometimes not a human name at all: files handed over by another app
 * can arrive as `file_<32 hex digits>.png`, a hashed cache name. No code in the repo generates that
 * string, and the app cannot recover a "more original" name than the provider gives, so the cleanup
 * happens here, at display time: the hash prefix is stripped, and a name that was only a hash falls
 * back to a friendly type name ("Image", "Video", ...).
 */
fun layerDisplayName(layer: Layer): String {
    val raw = layer.name.trim()
    if (raw.isNotEmpty()) {
        val cleaned = stripHashedFilePrefix(raw)
        // A name that was only a hash ("file_<32 hex>.png") leaves nothing readable behind
        // (just an extension, or nothing): fall through to the type name.
        if (cleaned.substringBeforeLast('.', cleaned).isNotBlank()) return midTruncate(cleaned)
    }
    if (layer.type == LayerType.TEXT) {
        val text = layer.text?.content?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        if (text.isNotEmpty()) return text.take(24)
    }
    return friendlyTypeName(layer.type)
}

/** Friendly name of a layer type, used when a layer has no readable name. */
fun friendlyTypeName(type: LayerType): String = when (type) {
    LayerType.TEXT -> "Text"
    LayerType.SHAPE -> "Shape"
    LayerType.IMAGE -> "Image"
    LayerType.VIDEO -> "Video"
    LayerType.AUDIO -> "Audio"
    LayerType.GROUP -> "Group"
    LayerType.OBJECT3D -> "3D Object"
    LayerType.MODEL3D -> "3D Model"
    LayerType.CAMERA -> "Camera"
    LayerType.LIGHT -> "Light"
    LayerType.NULL -> "Null"
}

/** `file_` + a long hex run, e.g. `file_000000000958820eacf3c43b8a469c59.png` (hashed cache name). */
private val HASHED_FILE_PREFIX = Regex("^file_[0-9a-f]{16,}", RegexOption.IGNORE_CASE)

/** A bare long hex run at the start of the name. */
private val BARE_HASH_PREFIX = Regex("^[0-9a-f]{24,}", RegexOption.IGNORE_CASE)

/** Removes a hashed-file prefix (`file_<hex…>` or a bare long hex run) from a file name, if any. */
private fun stripHashedFilePrefix(name: String): String {
    val stripped = HASHED_FILE_PREFIX.replace(name, "")
    val out = if (stripped == name) BARE_HASH_PREFIX.replace(name, "") else stripped
    return out.trimStart('_', '-', ' ')
}

/** Longest name shown whole; longer names are shortened from the middle (start and end kept). */
private const val MAX_DISPLAY_NAME_LENGTH = 48

/** Shortens [name] from the middle, keeping the start and the end (usually the extension) visible. */
private fun midTruncate(name: String, maxLength: Int = MAX_DISPLAY_NAME_LENGTH): String {
    if (name.length <= maxLength) return name
    val head = (maxLength - 1) / 2
    val tail = maxLength - 1 - head
    return name.take(head) + "…" + name.takeLast(tail)
}
