"""Pure-Python mirror of the Kotlin PSD reader (core/.../psd/PsdReader.kt).

Same algorithm, step by step, so the Kotlin reader can be cross-checked
against real files without a JVM: parse the header, the layer records
(including `lsct` section dividers = groups, `luni` unicode names) and the
per-channel image data (RAW and PackBits RLE), then decode layers to
full-canvas RGBA.

Only 8-bit RGB/RGBA PSDs (version 1) are supported; anything else raises
PsdFormatError with a readable message, exactly like the Kotlin reader.
"""

import struct

__all__ = ["PsdFormatError", "PsdLayer", "PsdDocument", "parse", "decode_layer_rgba"]


class PsdFormatError(Exception):
    """The file is not a supported PSD."""


class PsdLayer:
    """One record from the Layer and Mask Information section."""

    def __init__(self, name, group_path, top, left, bottom, right,
                 opacity, visible, blend_mode, divider, channels):
        self.name = name
        self.group_path = list(group_path)  # groups above this layer, outermost first
        self.top = top
        self.left = left
        self.bottom = bottom
        self.right = right
        self.opacity = opacity  # 0..255
        self.visible = visible
        self.blend_mode = blend_mode  # PSD key, e.g. "norm", "mul "
        self.divider = divider  # None (pixel layer), 1/2 (group open), 3 (group close)
        # channels: list of (channel_id, compression, data_offset, data_length)
        self.channels = list(channels)
        self.children = []  # only for group-open records
        self.is_group = divider in (1, 2)

    @property
    def width(self):
        return max(0, self.right - self.left)

    @property
    def height(self):
        return max(0, self.bottom - self.top)

    @property
    def is_group_open(self):
        return self.divider in (1, 2)

    @property
    def is_group_close(self):
        return self.divider == 3

    def __repr__(self):
        return ("PsdLayer(%r, groups=%r, rect=(%d,%d,%d,%d), opacity=%d, "
                "visible=%s, blend=%r, divider=%r)" % (
                    self.name, self.group_path, self.top, self.left,
                    self.bottom, self.right, self.opacity, self.visible,
                    self.blend_mode, self.divider))


class PsdDocument:
    """A parsed PSD: header + flat record list (file order = bottom layer first).

    Records in the file run bottom-to-top, which is also the painter's order
    of the Genesys project (index 0 = bottom). Inside a group the records run
    close-divider, children (bottom first), open-divider.
    """

    def __init__(self, data, width, height, channel_count, records, roots):
        self.data = data
        self.width = width
        self.height = height
        self.channel_count = channel_count
        self.records = records  # flat, file order (bottom first)
        self.roots = roots  # tree: leaves and groups, file order (bottom first)

    @property
    def pixel_layers(self):
        """Leaf (non-divider) layers, file order (bottom first)."""
        return [r for r in self.records if r.divider is None]

    @property
    def groups(self):
        """Group-open records, file order."""
        return [r for r in self.records if r.is_group_open]


class _Reader:
    def __init__(self, data):
        self.data = data
        self.pos = 0

    def need(self, n):
        if self.pos + n > len(self.data):
            raise PsdFormatError("PSD truncado: fim do arquivo inesperado")

    def bytes(self, n):
        self.need(n)
        out = self.data[self.pos:self.pos + n]
        self.pos += n
        return out

    def u8(self):
        return self.bytes(1)[0]

    def u16(self):
        return struct.unpack(">H", self.bytes(2))[0]

    def i16(self):
        return struct.unpack(">h", self.bytes(2))[0]

    def u32(self):
        return struct.unpack(">I", self.bytes(4))[0]

    def i32(self):
        return struct.unpack(">i", self.bytes(4))[0]

    def ascii(self, n):
        return self.bytes(n).decode("ascii", "replace")

    def skip(self, n):
        self.need(n)
        self.pos += n

    def pascal_string_padded4(self):
        """Pascal string padded so the total size is a multiple of 4."""
        n = self.u8()
        raw = self.bytes(n)
        total = 1 + n
        pad = (-total) % 4
        self.skip(pad)
        return raw.decode("utf-8", "replace")

    def length_block(self):
        """4-byte length + data (no padding)."""
        n = self.u32()
        return self.bytes(n)


def _decode_packbits_row(packed, row_size):
    """One PackBits row: returns exactly row_size bytes (zero-padded if short)."""
    out = bytearray(row_size)
    i = 0
    j = 0
    n = len(packed)
    while i < n and j < row_size:
        header = packed[i]
        i += 1
        if header > 128:
            count = 257 - header
            if i >= n:
                break
            value = packed[i]
            i += 1
            take = min(count, row_size - j)
            out[j:j + take] = bytes([value]) * take
            j += take
        elif header < 128:
            count = header + 1
            take = min(count, n - i, row_size - j)
            out[j:j + take] = packed[i:i + take]
            j += take
            i += min(count, n - i)
        # header == 128: no-op
    return bytes(out)


def _decode_channel(data, compression, offset, length, width, height):
    """Decodes one channel (width*height bytes, row-major) from data[offset:offset+length]."""
    if width <= 0 or height <= 0:
        return b""
    if compression == 0:  # raw
        want = width * height
        chunk = data[offset:offset + length]
        if len(chunk) < want:
            return chunk + b"\x00" * (want - len(chunk))
        return chunk[:want]
    if compression == 1:  # PackBits RLE: height row counts (2 bytes each), then rows
        if length < 2 * height:
            raise PsdFormatError("Dados RLE truncados")
        counts = struct.unpack(">%dH" % height, data[offset:offset + 2 * height])
        pos = offset + 2 * height
        rows = []
        for count in counts:
            rows.append(_decode_packbits_row(data[pos:pos + count], width))
            pos += count
        return b"".join(rows)
    raise PsdFormatError("Compress\u00e3o de canal %d n\u00e3o suportada (s\u00f3 raw e RLE)" % compression)


def parse(data):
    """Parses a PSD file (bytes) into a PsdDocument. Raises PsdFormatError."""
    r = _Reader(data)
    if r.ascii(4) != "8BPS":
        raise PsdFormatError("N\u00e3o \u00e9 um arquivo PSD (assinatura 8BPS ausente)")
    version = r.u16()
    if version != 1:
        raise PsdFormatError("Vers\u00e3o PSD %d n\u00e3o suportada (s\u00f3 PSD, n\u00e3o PSB)" % version)
    r.skip(6)  # reserved
    channel_count = r.u16()
    height = r.u32()
    width = r.u32()
    depth = r.u16()
    color_mode = r.u16()
    if depth != 8:
        raise PsdFormatError("Profundidade %d-bit n\u00e3o suportada (s\u00f3 8-bit)" % depth)
    if color_mode != 3:
        raise PsdFormatError("Modo de cor %d n\u00e3o suportado (s\u00f3 RGB)" % color_mode)
    if channel_count < 3 or channel_count > 4:
        raise PsdFormatError("N\u00famero de canais %d n\u00e3o suportado (3 ou 4)" % channel_count)
    if width <= 0 or height <= 0 or width > 30000 or height > 30000:
        raise PsdFormatError("Dimens\u00f5es inv\u00e1lidas: %dx%d" % (width, height))

    r.length_block()  # color mode data
    r.length_block()  # image resources
    # Note: there is no "reserved" section here (the 6 reserved bytes live in
    # the header). The Layer and Mask Information section follows directly.
    layer_mask_len = r.u32()
    layer_mask_end = r.pos + layer_mask_len
    if layer_mask_len == 0:
        return PsdDocument(data, width, height, channel_count, [], [])

    layer_info_len = r.u32()
    records = []
    if layer_info_len > 0:
        layer_info_end = r.pos + layer_info_len
        count = r.i16()
        count = abs(count)  # negative: first alpha is the merged-image transparency
        raw_records = []
        for _ in range(count):
            top = r.i32()
            left = r.i32()
            bottom = r.i32()
            right = r.i32()
            n_channels = r.u16()
            channel_info = []
            for _ in range(n_channels):
                cid = r.i16()
                clen = r.u32()
                channel_info.append((cid, clen))
            sig = r.ascii(4)
            if sig != "8BIM":
                raise PsdFormatError("Assinatura de camada inv\u00e1lida: %r" % sig)
            blend = r.ascii(4)
            opacity = r.u8()
            r.u8()  # clipping
            flags = r.u8()
            r.u8()  # filler
            # psd-tools LayerFlags: bit 1 SET means the layer is hidden.
            visible = (flags & 0x02) == 0
            extra_len = r.u32()
            extra_end = r.pos + extra_len
            r.length_block()  # layer mask data
            r.length_block()  # blending ranges
            name = r.pascal_string_padded4()
            unicode_name = None
            divider = None
            while r.pos + 8 <= extra_end:
                block_sig = r.ascii(4)
                if block_sig not in ("8BIM", "8B64"):
                    raise PsdFormatError("Assinatura de bloco inv\u00e1lida: %r" % block_sig)
                key = r.ascii(4)
                block_len = r.u32()
                block_start = r.pos
                if key == "lsct":
                    divider = r.u32()
                elif key == "luni":
                    n_chars = r.u32()
                    raw = r.bytes(2 * n_chars)
                    unicode_name = raw.decode("utf-16-be", "replace")
                r.pos = block_start + block_len
                # No padding here: psd-tools reads these blocks with padding=1,
                # i.e. the next block starts right after the data.
            r.pos = extra_end
            raw_records.append({
                "name": unicode_name or name,
                "top": top, "left": left, "bottom": bottom, "right": right,
                "opacity": opacity, "visible": visible, "blend": blend,
                "divider": divider, "channel_info": channel_info,
            })
        # Channel image data, in record order, channel order: 2-byte
        # compression + (length - 2) data bytes per channel.
        for rec in raw_records:
            channels = []
            for cid, clen in rec["channel_info"]:
                if clen == 0:
                    channels.append((cid, 0, r.pos, 0))
                elif clen == 1:
                    r.skip(1)
                    channels.append((cid, 0, r.pos, 0))
                else:
                    compression = r.u16()
                    channels.append((cid, compression, r.pos, clen - 2))
                    r.skip(clen - 2)
            rec["channels"] = channels
        r.pos = layer_info_end
        # Global layer mask info + additional layer info blocks: skip.
        r.pos = layer_mask_end

    # Build the tree from the divider records. The file runs bottom-to-top:
    # a group is bounded by its CLOSE divider first, then its children
    # (bottom first), then its OPEN divider, which carries the group name.
    # (Same construction as psd-tools PSDImage._init.)
    roots = []
    stack = [roots]  # stack of child lists; stack[-1] receives new nodes
    open_groups = []  # group nodes waiting for their OPEN record
    out = []
    for rec in raw_records:
        layer = PsdLayer(rec["name"], [g.name for g in open_groups],
                         rec["top"], rec["left"], rec["bottom"], rec["right"],
                         rec["opacity"], rec["visible"], rec["blend"],
                         rec["divider"], rec["channels"])
        out.append(layer)
        if rec["divider"] == 3:  # group close: open a group node, fill it later
            group = PsdLayer("</Layer group>", [g.name for g in open_groups],
                             0, 0, 0, 0, 255, True, "pass", 3, [])
            group.is_group = True
            stack[-1].append(group)
            stack.append(group.children)
            open_groups.append(group)
        elif rec["divider"] in (1, 2):  # group open: name the group just built
            if open_groups:
                group = open_groups.pop()
                group.name = rec["name"]
                group.group_path = [g.name for g in open_groups]
                group.opacity = rec["opacity"]
                group.visible = rec["visible"]
                group.blend_mode = rec["blend"]
                group.divider = rec["divider"]
                if len(stack) > 1:
                    stack.pop()
            # An unbalanced OPEN divider (no group open) is ignored.
        else:
            stack[-1].append(layer)
    # Group names are only known when the OPEN record is read, so fill in the
    # group paths from the finished tree (outermost first).
    def fix_paths(nodes, path):
        for node in nodes:
            node.group_path = list(path)
            if node.is_group:
                fix_paths(node.children, path + [node.name])
    fix_paths(roots, [])
    return PsdDocument(data, width, height, channel_count, out, roots)


def decode_layer_rgba(doc, layer):
    """Decodes one layer to full-canvas RGBA bytes (width*height*4)."""
    w, h = doc.width, doc.height
    canvas = bytearray(w * h * 4)
    lw, lh = layer.width, layer.height
    if lw == 0 or lh == 0:
        return bytes(canvas)
    planes = {}
    for cid, compression, offset, length in layer.channels:
        if cid in (0, 1, 2, -1):
            planes[cid] = _decode_channel(doc.data, compression, offset, length, lw, lh)
    r_plane = planes.get(0, b"\x00" * (lw * lh))
    g_plane = planes.get(1, b"\x00" * (lw * lh))
    b_plane = planes.get(2, b"\x00" * (lw * lh))
    a_plane = planes.get(-1, b"\xff" * (lw * lh))
    for y in range(lh):
        cy = layer.top + y
        if cy < 0 or cy >= h:
            continue
        for x in range(lw):
            cx = layer.left + x
            if cx < 0 or cx >= w:
                continue
            i = y * lw + x
            o = (cy * w + cx) * 4
            canvas[o] = r_plane[i]
            canvas[o + 1] = g_plane[i]
            canvas[o + 2] = b_plane[i]
            canvas[o + 3] = a_plane[i]
    return bytes(canvas)
