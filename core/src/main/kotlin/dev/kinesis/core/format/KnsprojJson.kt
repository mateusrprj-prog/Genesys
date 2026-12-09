package dev.kinesis.core.format

import dev.kinesis.core.model.FORMAT_ID
import dev.kinesis.core.model.FORMAT_VERSION
import dev.kinesis.core.model.KnsProject
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Thrown when a document cannot be read as a Kinesis project. The message is meant for users. */
class KnsprojFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** JSON encoding of `project.json`. */
object KnsprojJson {

    val json: Json = Json {
        // Forward compatibility: fields added by newer minor revisions are ignored.
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
        prettyPrint = true
        prettyPrintIndent = "  "
        classDiscriminator = "type"
    }

    /** Pretty-printed `project.json` (2-space indent, short numeric arrays on one line, trailing newline). */
    fun encode(project: KnsProject): String = JsonPretty.print(encodeToElement(project)) + "\n"

    fun encodeToElement(project: KnsProject): JsonElement = json.encodeToJsonElement(KnsProject.serializer(), project)

    /** Parses, checks the header, migrates older versions and decodes a project. */
    fun decode(text: String): KnsProject {
        val element = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw KnsprojFormatException("project.json is not valid JSON: ${e.message}", e)
        }
        return decodeElement(element)
    }

    fun decodeElement(element: JsonElement): KnsProject {
        val root = element as? JsonObject ?: throw KnsprojFormatException("project.json must contain a JSON object")
        val format = (root["format"] as? JsonPrimitive)?.content
        if (format != FORMAT_ID) {
            throw KnsprojFormatException("Not a Genesys project: \"format\" must be \"$FORMAT_ID\" (found ${format ?: "nothing"})")
        }
        val version = (root["formatVersion"] as? JsonPrimitive)?.intOrNull
            ?: throw KnsprojFormatException("\"formatVersion\" is missing or not an integer")
        if (version > FORMAT_VERSION) {
            throw KnsprojFormatException(
                "This project uses format version $version, but this version of Genesys reads up to $FORMAT_VERSION. Update Genesys to open it.",
            )
        }
        if (version < 1) throw KnsprojFormatException("Invalid formatVersion $version")
        val migrated = Migrations.migrate(root, version)
        return try {
            json.decodeFromJsonElement(KnsProject.serializer(), migrated)
        } catch (e: SerializationException) {
            throw KnsprojFormatException("Invalid project: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw KnsprojFormatException("Invalid project: ${e.message}", e)
        }
    }
}

/** Human-friendly JSON printer: arrays of numbers/strings stay on one line, integral numbers drop ".0". */
object JsonPretty {
    fun print(element: JsonElement): String = StringBuilder().also { write(it, element, 0) }.toString()

    private fun write(sb: StringBuilder, e: JsonElement, indent: Int) {
        when (e) {
            is JsonObject -> {
                if (e.isEmpty()) { sb.append("{}"); return }
                sb.append("{\n")
                val entries = e.entries.toList()
                entries.forEachIndexed { i, (k, v) ->
                    pad(sb, indent + 1)
                    sb.append(JsonPrimitive(k).toString()).append(": ")
                    write(sb, v, indent + 1)
                    if (i < entries.lastIndex) sb.append(',')
                    sb.append('\n')
                }
                pad(sb, indent)
                sb.append('}')
            }
            is kotlinx.serialization.json.JsonArray -> {
                if (e.isEmpty()) { sb.append("[]"); return }
                if (e.all { it is JsonPrimitive }) {
                    sb.append('[')
                    e.forEachIndexed { i, v -> if (i > 0) sb.append(", "); write(sb, v, indent) }
                    sb.append(']')
                    return
                }
                sb.append("[\n")
                e.forEachIndexed { i, v ->
                    pad(sb, indent + 1)
                    write(sb, v, indent + 1)
                    if (i < e.size - 1) sb.append(',')
                    sb.append('\n')
                }
                pad(sb, indent)
                sb.append(']')
            }
            is JsonPrimitive -> sb.append(number(e) ?: e.toString())
        }
    }

    private fun number(p: JsonPrimitive): String? {
        if (p.isString) return null
        val text = p.content
        if (text == "true" || text == "false" || text == "null") return null
        val d = text.toDoubleOrNull() ?: return null
        return if (d.isFinite() && d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else text
    }

    private fun pad(sb: StringBuilder, n: Int) {
        repeat(n) { sb.append("  ") }
    }
}

/**
 * Upgrades older documents to [FORMAT_VERSION], one version at a time. Each step receives a document of
 * version N and returns one of version N + 1.
 */
object Migrations {
    private val steps: Map<Int, (JsonObject) -> JsonObject> = mapOf(1 to ::v1ToV2, 2 to ::v2ToV3, 3 to ::v3ToV4, 4 to ::v4ToV5, 5 to ::v5ToV6, 6 to ::v6ToV7, 7 to ::v7ToV8, 8 to ::v8ToV9, 9 to ::v9ToV10, 10 to ::v10ToV11, 11 to ::v11ToV12, 12 to ::v12ToV13, 13 to ::v13ToV14, 14 to ::v14ToV15)

    fun migrate(root: JsonObject, fromVersion: Int): JsonObject {
        var doc = root
        var v = fromVersion
        while (v < FORMAT_VERSION) {
            val step = steps[v] ?: throw KnsprojFormatException("No migration from format version $v")
            doc = step(doc)
            v++
        }
        return JsonObject(doc + ("formatVersion" to JsonPrimitive(FORMAT_VERSION)))
    }

    /** Version 15 only adds optional fields (Puppet morph targets, spring bones, pin priority/depth), so version 14 documents are valid as they are. */
    fun v14ToV15(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(15)))

    /** Version 14 only adds optional fields (Puppet bones, kinematics, weights, pin boneId), so version 13 documents are valid as they are. */
    fun v13ToV14(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(14)))

    /** Version 13 only adds an optional field (the `puppet` of a layer: Puppet / mesh warp), so version 12 documents are valid as they are. */
    fun v12ToV13(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(13)))

    /** Version 3 only adds optional fields (expressions, text property animators), so version 2 documents are valid as they are. */
    fun v2ToV3(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(3)))

    /**
     * Version 12 renames the cut-out recipe of a packed-alpha clip from `roto` to `cutout` (a neutral name). The old key
     * is moved, so a v11 project keeps its strokes; the reader also still accepts `roto`.
     */
    fun v11ToV12(doc: JsonObject): JsonObject {
        fun walk(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> {
                val m = LinkedHashMap<String, JsonElement>()
                // Only media contents (they have an `asset`) carry the recipe.
                val isMedia = e.containsKey("asset") && e.containsKey("roto")
                for ((k, v) in e) {
                    if (isMedia && k == "roto") { if (!e.containsKey("cutout")) m["cutout"] = v } else m[k] = walk(v)
                }
                JsonObject(m)
            }
            is JsonArray -> JsonArray(e.map(::walk))
            else -> e
        }
        return JsonObject((walk(doc) as JsonObject) + ("formatVersion" to JsonPrimitive(12)))
    }

    /** Version 11 only adds an effect (Copy Background), so version 10 documents are valid as they are. */
    fun v10ToV11(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(11)))

    /** Version 10 only adds effects (8-bit, PixDither, Pixel Encoder, Kernel, Signal Analog, Glitchify, Dissolve Shake), so version 9 documents are valid as they are. */
    fun v9ToV10(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(10)))

    /** Version 9 only adds optional fields (`editorView`, the TimeSlice effect, Cut-out Brush strokes), so version 8 documents are valid as they are. */
    fun v8ToV9(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(9)))

    /** Version 8 only adds optional fields (`markers`, the `eq` of audio and video clips), so version 7 documents are valid as they are. */
    fun v7ToV8(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(8)))

    /**
     * Version 7 changes what `cyclic.offset` means: in v5/v6 it shifted the whole wave, now it skews each cycle (fast
     * rise / slow fall or the opposite). The old shift is kept as `cyclic.phase`, so v6 projects look the same.
     */
    fun v6ToV7(doc: JsonObject): JsonObject {
        fun walk(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> {
                val cyclic = e["cyclic"] as? JsonObject
                if (cyclic != null && e.size == 1) {
                    val shift = (cyclic["offset"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
                    val m = LinkedHashMap(cyclic)
                    m.remove("offset")
                    if (shift != 0.0) m["phase"] = JsonPrimitive(shift)
                    JsonObject(mapOf("cyclic" to JsonObject(m)))
                } else JsonObject(e.mapValues { walk(it.value) })
            }
            is JsonArray -> JsonArray(e.map(::walk))
            else -> e
        }
        return JsonObject((walk(doc) as JsonObject) + ("formatVersion" to JsonPrimitive(7)))
    }

    /**
     * Version 6 only adds optional fields (material shading, light shadows, camera depth of field, the composition
     * environment, 3D text and alpha-packed video), so version 5 documents are valid as they are.
     */
    fun v5ToV6(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(6)))

    /** Version 5 only adds the `{"cyclic": …}` easing, so version 4 documents are valid as they are. */
    fun v4ToV5(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(5)))

    /** Version 4 only adds `null` layers and `camera.rotation`/`camera.aim` (default `target`), so version 3 documents are valid as they are. */
    fun v3ToV4(doc: JsonObject): JsonObject = JsonObject(doc + ("formatVersion" to JsonPrimitive(4)))

    /**
     * Version 2 replaces the v1 `colorAdjust` effect by `hueShift`, `brightnessContrast` and `saturation` (in the
     * order v1 applied them), keeping static values and keyframes as they are. Every other effect is unchanged.
     */
    fun v1ToV2(doc: JsonObject): JsonObject {
        fun effects(list: JsonArray): JsonArray = JsonArray(list.flatMap { e ->
            val o = e as? JsonObject
            if (o == null || (o["type"] as? JsonPrimitive)?.content != "colorAdjust") return@flatMap listOf(e)
            val enabled = o["enabled"]
            fun part(type: String, vararg keys: String): JsonObject? {
                val present = keys.filter { it in o }
                if (present.isEmpty()) return null
                val m = LinkedHashMap<String, JsonElement>()
                m["type"] = JsonPrimitive(type)
                if (enabled != null) m["enabled"] = enabled
                for (k in present) m[k] = o.getValue(k)
                return JsonObject(m)
            }
            val parts = listOfNotNull(part("hueShift", "hue"), part("brightnessContrast", "brightness", "contrast"), part("saturation", "saturation"))
            parts.ifEmpty {
                // A colorAdjust with only defaults: keep a (neutral) entry so the effect list keeps its length.
                listOf(JsonObject(buildMap { put("type", JsonPrimitive("brightnessContrast")); if (enabled != null) put("enabled", enabled) }))
            }
        })

        fun layer(l: JsonElement): JsonElement {
            val o = l as? JsonObject ?: return l
            val m = LinkedHashMap(o)
            (o["effects"] as? JsonArray)?.let { m["effects"] = effects(it) }
            (o["layers"] as? JsonArray)?.let { children -> m["layers"] = JsonArray(children.map(::layer)) }
            return JsonObject(m)
        }

        val m = LinkedHashMap(doc)
        (doc["layers"] as? JsonArray)?.let { m["layers"] = JsonArray(it.map(::layer)) }
        m["formatVersion"] = JsonPrimitive(2)
        return JsonObject(m)
    }
}
