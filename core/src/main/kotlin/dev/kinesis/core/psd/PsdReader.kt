package dev.kinesis.core.psd

/**
 * Minimal PSD reader (Adobe Photoshop, version 1) for importing a layered file as image layers.
 *
 * Pure Kotlin, no Android dependency and no external library: only the header, the Layer and Mask
 * Information section and the per-channel image data are read. The composite image at the end of
 * the file is never touched.
 *
 * Supported: 8-bit RGB/RGBA (3 or 4 channels), channel compression 0 (raw) and 1 (PackBits RLE),
 * layer opacity and visibility, blend mode keys (anything other than normal/multiply/screen/add
 * is the importer's job to fall back to normal), `lsct` section dividers (groups) and `luni`
 * unicode layer names. Everything else is rejected with a readable [PsdFormatException]:
 * 16/32-bit, CMYK and other colour modes, PSB (version 2), ZIP compression (2/3) and truncated
 * files.
 *
 * Record order in the file is bottom-to-top, which is also the painter's order of a Genesys
 * project (index 0 is drawn first). Inside a group the records run close-divider, children
 * (bottom first), open-divider; the open divider carries the group name.
 *
 * The Python mirror of this reader is `tools/psd_mirror.py`: it was validated against the real
 * Hiyori Momose PSD (87 records, 57 layers, 15 groups; 8 sampled layers byte-identical to
 * psd-tools) and against the synthetic fixture in `core/src/test/resources/psd/sample.psd`.
 * Keep the two in step when changing the format handling here.
 */
object PsdReader {

    /** Canvas pixels above this are refused: a decoded layer is a full-canvas ARGB buffer. */
    const val MAX_CANVAS_PIXELS = 32 * 1024 * 1024

    /** Channel ids of the colour planes (0 = R, 1 = G, 2 = B) and of the alpha plane (-1). */
    const val CHANNEL_RED = 0
    const val CHANNEL_GREEN = 1
    const val CHANNEL_BLUE = 2
    const val CHANNEL_ALPHA = -1

    /** Compression of a channel block: 0 = raw, 1 = PackBits RLE. */
    const val COMPRESSION_RAW = 0
    const val COMPRESSION_RLE = 1

    /** `lsct` divider kinds. */
    const val DIVIDER_OPEN = 1
    const val DIVIDER_CLOSED = 2
    const val DIVIDER_BOUNDING = 3

    /** Parses [bytes] into a [PsdDocument]. Throws [PsdFormatException] when unsupported. */
    fun read(bytes: ByteArray): PsdDocument {
        val r = Reader(bytes)
        if (r.ascii(4) != "8BPS") throw PsdFormatException("Não é um arquivo PSD (assinatura 8BPS ausente)")
        val version = r.u16()
        if (version != 1) throw PsdFormatException("Versão PSD $version não suportada (só PSD, não PSB)")
        r.skip(6) // reserved
        val channelCount = r.u16()
        val height = r.u32()
        val width = r.u32()
        val depth = r.u16()
        val colorMode = r.u16()
        if (depth != 8) throw PsdFormatException("Profundidade $depth-bit não suportada (só 8-bit)")
        if (colorMode != 3) throw PsdFormatException("Modo de cor $colorMode não suportado (só RGB)")
        if (channelCount < 3 || channelCount > 4) {
            throw PsdFormatException("Número de canais $channelCount não suportado (3 ou 4)")
        }
        if (width <= 0 || height <= 0 || width > 30000 || height > 30000) {
            throw PsdFormatException("Dimensões inválidas: ${width}x$height")
        }
        if (width.toLong() * height > MAX_CANVAS_PIXELS) {
            throw PsdFormatException("Canvas ${width}x$height grande demais para importar no celular")
        }
        r.lengthBlock() // color mode data
        r.lengthBlock() // image resources
        // Note: there is no "reserved" section here (the 6 reserved bytes live in the header);
        // the Layer and Mask Information section follows the image resources directly.
        val layerMaskLength = r.u32()
        if (layerMaskLength == 0) return PsdDocument(bytes, width, height, channelCount, emptyList(), emptyList())
        val rawRecords = readLayerInfo(r)
        val flat = buildList {
            for (rec in rawRecords) {
                add(
                    PsdLayer(
                        name = rec.name, top = rec.top, left = rec.left, bottom = rec.bottom,
                        right = rec.right, opacity = rec.opacity, visible = rec.visible,
                        blendMode = rec.blendMode, divider = rec.divider, channels = rec.channels,
                        isGroup = rec.divider == DIVIDER_OPEN || rec.divider == DIVIDER_CLOSED,
                    ),
                )
            }
        }
        val roots = buildTree(flat)
        return PsdDocument(bytes, width, height, channelCount, flat, roots)
    }

    private fun readLayerInfo(r: Reader): List<RawRecord> {
        val layerInfoLength = r.u32()
        if (layerInfoLength == 0) return emptyList()
        val count = r.i16()
        val total = if (count < 0) -count else count // negative: first alpha is the merged-image transparency
        val records = ArrayList<RawRecord>(total)
        repeat(total) { records.add(readRecord(r)) }
        // Channel image data, in record order, channel order: a 2-byte compression
        // short followed by (length - 2) data bytes per channel.
        for (rec in records) {
            val channels = ArrayList<PsdChannelData>(rec.channelInfo.size)
            for (info in rec.channelInfo) {
                val id = info.first
                val length = info.second
                if (length == 0) {
                    channels.add(PsdChannelData(id, COMPRESSION_RAW, r.pos, 0))
                } else if (length == 1) {
                    // Malformed (the spec wants 0 or >= 2): consume the stray byte and treat as empty.
                    r.skip(1)
                    channels.add(PsdChannelData(id, COMPRESSION_RAW, r.pos, 0))
                } else {
                    val compression = r.u16()
                    channels.add(PsdChannelData(id, compression, r.pos, length - 2))
                    r.skip(length - 2)
                }
            }
            rec.channels = channels
        }
        return records
    }

    private fun readRecord(r: Reader): RawRecord {
        val top = r.i32()
        val left = r.i32()
        val bottom = r.i32()
        val right = r.i32()
        val channelCount = r.u16()
        val channelInfo = ArrayList<Pair<Int, Int>>(channelCount)
        repeat(channelCount) { channelInfo.add(r.i16() to r.u32()) }
        val signature = r.ascii(4)
        if (signature != "8BIM") throw PsdFormatException("Assinatura de camada inválida: '$signature'")
        val blendMode = r.ascii(4)
        val opacity = r.u8()
        r.u8() // clipping
        val flags = r.u8()
        r.u8() // filler
        // psd-tools LayerFlags: bit 1 SET means the layer is hidden.
        val visible = flags and 0x02 == 0
        val extraLength = r.u32()
        if (extraLength < 0 || r.pos + extraLength > r.bytes.size) {
            throw PsdFormatException("Dados extras de uma camada inválidos")
        }
        val extraEnd = r.pos + extraLength
        r.lengthBlock() // layer mask data
        r.lengthBlock() // blending ranges
        val pascalName = r.pascalString()
        var unicodeName: String? = null
        var divider: Int? = null
        while (r.pos + 8 <= extraEnd) {
            val blockSignature = r.ascii(4)
            if (blockSignature != "8BIM" && blockSignature != "8B64") {
                throw PsdFormatException("Assinatura de bloco inválida: '$blockSignature'")
            }
            val key = r.ascii(4)
            val blockLength = r.u32()
            if (blockLength < 0 || blockLength > extraEnd - r.pos) {
                throw PsdFormatException("Bloco de camada \"$key\" inválido")
            }
            val blockStart = r.pos
            when (key) {
                "lsct" -> divider = r.u32()
                "luni" -> {
                    val charCount = r.u32()
                    val raw = r.bytes(2 * charCount)
                    unicodeName = String(raw, Charsets.UTF_16BE)
                }
            }
            r.pos = blockStart + blockLength
            // No padding here: psd-tools reads these blocks with padding=1, i.e. the next block
            // starts right after the data. (The 4-byte padding applies only to the top-level
            // additional layer info, which this reader skips.)
        }
        r.pos = extraEnd
        return RawRecord(
            name = unicodeName ?: pascalName, top = top, left = left, bottom = bottom, right = right,
            opacity = opacity, visible = visible, blendMode = blendMode, divider = divider,
            channelInfo = channelInfo,
        )
    }

    /**
     * Builds the group tree from the flat records. The file runs bottom-to-top: a group is
     * bounded by its CLOSE divider first, then its children (bottom first), then its OPEN
     * divider, which carries the group name. (Same construction as psd-tools PSDImage._init.)
     */
    private fun buildTree(flat: List<PsdLayer>): List<PsdLayer> {
        val roots = ArrayList<PsdLayer>()
        val stack = ArrayList<MutableList<PsdLayer>>()
        stack.add(roots)
        val openGroups = ArrayList<PsdLayer>()
        for (rec in flat) {
            when (rec.divider) {
                DIVIDER_BOUNDING -> {
                    // Open a group node; its name comes from the OPEN record read later.
                    val group = PsdLayer(
                        name = "</Layer group>", top = 0, left = 0, bottom = 0, right = 0,
                        opacity = 255, visible = true, blendMode = "pass", divider = DIVIDER_BOUNDING,
                        channels = emptyList(), isGroup = true,
                    )
                    stack.last().add(group)
                    stack.add(group.children)
                    openGroups.add(group)
                }
                DIVIDER_OPEN, DIVIDER_CLOSED -> {
                    val group = openGroups.removeLastOrNull()
                    if (group != null) {
                        group.name = rec.name
                        group.opacity = rec.opacity
                        group.visible = rec.visible
                        group.blendMode = rec.blendMode
                        group.divider = rec.divider
                        if (stack.size > 1) stack.removeLast()
                    }
                    // An unbalanced OPEN divider (no group open) is ignored.
                }
                else -> stack.last().add(rec)
            }
        }
        // Group names are only known when the OPEN record is read, so fill in the
        // group paths from the finished tree (outermost first).
        fun fixPaths(nodes: List<PsdLayer>, path: List<String>) {
            for (node in nodes) {
                node.groupPath = path
                if (node.isGroup) fixPaths(node.children, path + node.name)
            }
        }
        fixPaths(roots, emptyList())
        return roots
    }

    /** One PackBits row decoded to exactly [rowSize] bytes (zero-padded when short). */
    fun decodePackBitsRow(bytes: ByteArray, offset: Int, length: Int, rowSize: Int): ByteArray {
        val out = ByteArray(rowSize)
        var i = 0
        var j = 0
        while (i < length && j < rowSize) {
            val header = bytes[offset + i].toInt() and 0xFF
            i++
            if (header > 128) {
                val count = 257 - header
                if (i >= length) break
                val value = bytes[offset + i]
                i++
                val take = minOf(count, rowSize - j)
                java.util.Arrays.fill(out, j, j + take, value)
                j += take
            } else if (header < 128) {
                val count = header + 1
                val take = minOf(count, length - i, rowSize - j)
                bytes.copyInto(out, j, offset + i, offset + i + take)
                j += take
                i += minOf(count, length - i)
            }
            // header == 128: no-op
        }
        return out
    }

    /** Big-endian reader over the file bytes; every read is bounds-checked. */
    private class Reader(val bytes: ByteArray) {
        var pos = 0

        private fun need(n: Int) {
            if (n < 0 || pos + n > bytes.size) throw PsdFormatException("PSD truncado: fim do arquivo inesperado")
        }

        fun bytes(n: Int): ByteArray {
            need(n)
            val out = bytes.copyOfRange(pos, pos + n)
            pos += n
            return out
        }

        fun u8(): Int = bytes(1)[0].toInt() and 0xFF

        fun u16(): Int {
            val b = bytes(2)
            return ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
        }

        fun i16(): Int {
            val v = u16()
            return if (v >= 0x8000) v - 0x10000 else v
        }

        fun u32(): Int {
            val b = bytes(4)
            return ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
        }

        fun i32(): Int = u32()

        fun ascii(n: Int): String = String(bytes(n), Charsets.US_ASCII)

        fun skip(n: Int) {
            need(n)
            pos += n
        }

        /** 4-byte length + data (no padding). */
        fun lengthBlock(): ByteArray = bytes(u32())

        /** Pascal string padded so the total size is a multiple of 4. */
        fun pascalString(): String {
            val n = u8()
            val raw = bytes(n)
            skip((4 - (1 + n) % 4) % 4)
            return String(raw, Charsets.UTF_8)
        }
    }

    private class RawRecord(
        val name: String, val top: Int, val left: Int, val bottom: Int, val right: Int,
        val opacity: Int, val visible: Boolean, val blendMode: String, val divider: Int?,
        val channelInfo: List<Pair<Int, Int>>,
    ) {
        var channels: List<PsdChannelData> = emptyList()
    }
}

/** The file is not a supported PSD. The message is shown to the user as-is. */
class PsdFormatException(message: String) : Exception(message)

/** One channel of a layer: its id (0 = R, 1 = G, 2 = B, -1 = alpha), compression and data range. */
data class PsdChannelData(val id: Int, val compression: Int, val offset: Int, val length: Int)

/**
 * One record of the Layer and Mask Information section. Groups are the records whose [divider]
 * is [PsdReader.DIVIDER_OPEN]/[PsdReader.DIVIDER_CLOSED]; their [children] hold the members in
 * file order (bottom first). The flat [PsdDocument.records] list also contains the close-divider
 * records (divider == [PsdReader.DIVIDER_BOUNDING], name "</Layer group>"), which carry no pixels.
 */
class PsdLayer(
    var name: String,
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    var opacity: Int,
    var visible: Boolean,
    var blendMode: String,
    var divider: Int?,
    val channels: List<PsdChannelData>,
    val isGroup: Boolean,
    val children: MutableList<PsdLayer> = ArrayList(),
    var groupPath: List<String> = emptyList(),
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    override fun toString(): String =
        "PsdLayer(name='$name', groups=$groupPath, rect=($top,$left,$bottom,$right), " +
            "opacity=$opacity, visible=$visible, blend='$blendMode', divider=$divider)"
}

/**
 * A parsed PSD. [records] is the flat record list in file order (bottom first, dividers
 * included); [roots] is the group tree in the same order. [bytes] is the source file, kept so
 * [decodeLayerPixels] can read channel data on demand, one layer at a time.
 */
class PsdDocument(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val channelCount: Int,
    val records: List<PsdLayer>,
    val roots: List<PsdLayer>,
) {
    /** Leaf (non-divider) layers, file order (bottom first). */
    val pixelLayers: List<PsdLayer> get() = records.filter { it.divider == null }

    /** Group-open records, file order. */
    val groups: List<PsdLayer> get() = records.filter { it.isGroup }

    /**
     * Decodes one layer to a full-canvas ARGB buffer ([width] * [height], 0 = transparent), so
     * the layer keeps its position. Layer opacity is NOT baked in: it stays a property of the
     * imported layer.
     */
    fun decodeLayerPixels(layer: PsdLayer): IntArray {
        val canvas = IntArray(width * height)
        decodeLayerRows(layer) { y, row -> row.copyInto(canvas, y * width) }
        return canvas
    }

    /**
     * Decodes one layer row by row, calling [emitRow] for every canvas row (top to bottom) with
     * a buffer of [width] ARGB pixels. Only one row is alive at a time, so importing a large
     * canvas does not hold a full ARGB buffer per layer; [emitRow] must copy the row if it keeps
     * it (the same buffer is reused for every row). Rows outside the layer rect are transparent.
     */
    fun decodeLayerRows(layer: PsdLayer, emitRow: (y: Int, row: IntArray) -> Unit) {
        val layerWidth = layer.width
        val layerHeight = layer.height
        val rowBuffer = IntArray(width)
        if (layerWidth == 0 || layerHeight == 0) {
            for (y in 0 until height) {
                java.util.Arrays.fill(rowBuffer, 0)
                emitRow(y, rowBuffer)
            }
            return
        }
        val readers = layer.channels.mapNotNull { channel ->
            when (channel.id) {
                PsdReader.CHANNEL_RED, PsdReader.CHANNEL_GREEN, PsdReader.CHANNEL_BLUE,
                PsdReader.CHANNEL_ALPHA -> ChannelRowReader(bytes, channel, layerWidth, layerHeight)
                else -> null // masks and other channels are ignored
            }
        }
        val hasAlpha = readers.any { it.channel.id == PsdReader.CHANNEL_ALPHA }
        val firstCol = layer.left.coerceAtLeast(0)
        val lastCol = layer.right.coerceAtMost(width)
        for (y in 0 until height) {
            java.util.Arrays.fill(rowBuffer, 0)
            val row = y - layer.top
            if (row in 0 until layerHeight) {
                for (reader in readers) {
                    val rowBytes = reader.rowBytes(row)
                    val shift = when (reader.channel.id) {
                        PsdReader.CHANNEL_RED -> 16
                        PsdReader.CHANNEL_GREEN -> 8
                        PsdReader.CHANNEL_BLUE -> 0
                        else -> 24
                    }
                    for (x in firstCol until lastCol) {
                        val value = rowBytes[x - layer.left].toInt() and 0xFF
                        rowBuffer[x] = if (shift == 24) {
                            (rowBuffer[x] and 0x00FFFFFF) or (value shl 24)
                        } else {
                            rowBuffer[x] or (value shl shift)
                        }
                    }
                }
                if (!hasAlpha) {
                    // No alpha plane: every pixel of the layer rect is opaque.
                    for (x in firstCol until lastCol) rowBuffer[x] = rowBuffer[x] or (0xFF shl 24)
                }
            }
            emitRow(y, rowBuffer)
        }
    }

    /** Random access to one channel's rows: raw rows are sliced, RLE rows are located by their counts. */
    private class ChannelRowReader(
        val bytes: ByteArray,
        val channel: PsdChannelData,
        val layerWidth: Int,
        val layerHeight: Int,
    ) {
        /** Start offset of each row's packed data (RLE only); entry [layerHeight] is the end. */
        val rowOffsets: IntArray? = if (channel.compression == PsdReader.COMPRESSION_RLE) {
            val offsets = IntArray(layerHeight + 1)
            var pos = channel.offset + 2 * layerHeight
            for (y in 0 until layerHeight) {
                val at = channel.offset + y * 2
                if (at + 2 > bytes.size) throw PsdFormatException("Dados RLE truncados")
                val count = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)
                if (pos.toLong() + count > channel.offset + channel.length) throw PsdFormatException("Dados RLE truncados")
                offsets[y] = pos
                pos += count
            }
            offsets[layerHeight] = pos
            offsets
        } else {
            null
        }

        fun rowBytes(row: Int): ByteArray = when (channel.compression) {
            PsdReader.COMPRESSION_RAW -> {
                val start = channel.offset + row * layerWidth
                val end = minOf(start + layerWidth, channel.offset + channel.length, bytes.size)
                val out = ByteArray(layerWidth)
                if (end > start) bytes.copyInto(out, 0, start, end)
                out
            }
            PsdReader.COMPRESSION_RLE -> {
                val start = rowOffsets!![row]
                if (start < 0 || start > bytes.size) throw PsdFormatException("Dados RLE truncados")
                val count = rowOffsets[row + 1] - start
                val available = (channel.offset + channel.length - start).coerceAtLeast(0)
                PsdReader.decodePackBitsRow(bytes, start, minOf(count, available), layerWidth)
            }
            else -> throw PsdFormatException(
                "Compressão de canal ${channel.compression} não suportada (só raw e RLE)",
            )
        }
    }
}
