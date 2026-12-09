"""Generates the small synthetic PSD used by PsdReaderTest (Kotlin).

Writes core/src/test/resources/psd/sample.psd from scratch with struct, so
no Photoshop or psd-tools is needed to regenerate it. Layout (file order =
bottom first):

    close divider            (group "Grupo" starts here, bottom-up)
    "Base"   8x6 full canvas, RAW,  opacity 255, visible, blend norm
    "Meio"   rect (2,1)-(6,4), RLE, opacity 128, visible, blend "mul "
    "Oculta" rect (0,0)-(2,2), RAW, opacity 255, HIDDEN, blend norm
    open divider "Grupo"
    "Topo"   8x6 full canvas, RLE,  opacity 200, visible, blend norm

Pixel patterns (see PsdReaderTest for the asserted values):
    Base:   R=10+x, G=20+y, B=30, A=255
    Meio:   R=200, G=100, B=50, A=128
    Oculta: R=1, G=2, B=3, A=255
    Topo:   R=77, G=66, B=55, A=255

"Meio" also carries a `luni` unicode name, a 1-byte `clbl` block followed by a
`lyid` block, so the reader's no-padding path for tagged blocks is exercised.
"""

import struct
import sys
from pathlib import Path

W, H = 8, 6


def u16(n):
    return struct.pack(">H", n)


def i16(n):
    return struct.pack(">h", n)


def u32(n):
    return struct.pack(">I", n)


def i32(n):
    return struct.pack(">i", n)


def pascal(name):
    raw = name.encode("utf-8")
    out = bytes([len(raw)]) + raw
    out += b"\x00" * ((-len(out)) % 4)
    return out


def tagged_block(key, data):
    # No padding after the data: this matches psd-tools (padding=1) for the
    # tagged blocks inside a layer record's extra data.
    return b"8BIM" + key + u32(len(data)) + data


def luni(name):
    raw = name.encode("utf-16-be")
    return tagged_block(b"luni", u32(len(name)) + raw)


def lsct(kind):
    return tagged_block(b"lsct", u32(kind))


def packbits_encode_row(row):
    """One literal run per row (rows here are <= 128 bytes)."""
    assert len(row) <= 128
    return bytes([len(row) - 1]) + row


def channel_block_raw(plane):
    return u16(0) + plane


def channel_block_rle(plane, width, height):
    rows = [plane[y * width:(y + 1) * width] for y in range(height)]
    encoded = [packbits_encode_row(r) for r in rows]
    counts = b"".join(u16(len(e)) for e in encoded)
    return u16(1) + counts + b"".join(encoded)


def layer_record(top, left, bottom, right, channels, blend=b"norm",
                 opacity=255, flags=0x08, name="", extra_blocks=b""):
    """channels: list of (channel_id, data_bytes including compression short)."""
    rec = i32(top) + i32(left) + i32(bottom) + i32(right) + u16(len(channels))
    for cid, data in channels:
        rec += i16(cid) + u32(len(data))
    rec += b"8BIM" + blend + bytes([opacity, 0, flags, 0])
    extra = u32(0) + u32(0) + pascal(name) + extra_blocks
    rec += u32(len(extra)) + extra
    return rec, [data for _, data in channels]


def plane(width, height, fn):
    return bytes(fn(x, y) for y in range(height) for x in range(width))


def divider_channels():
    # Photoshop writes the 4 channels of a divider with length 2 each:
    # compression short only, no pixel data.
    return [(-1, u16(0)), (0, u16(0)), (1, u16(0)), (2, u16(0))]


def build():
    records = []
    channel_data = []  # (record, [channel bytes]) in record order

    # 0: close divider of "Grupo".
    rec, chs = layer_record(0, 0, 0, 0, divider_channels(), name="</Layer group>",
                            extra_blocks=lsct(3))
    records.append(rec)
    channel_data.append(chs)

    # 1: "Base" — full canvas, RAW.
    w, h = W, H
    r = plane(w, h, lambda x, y: 10 + x)
    g = plane(w, h, lambda x, y: 20 + y)
    b = plane(w, h, lambda x, y: 30)
    a = plane(w, h, lambda x, y: 255)
    chs = [(-1, channel_block_raw(a)), (0, channel_block_raw(r)),
           (1, channel_block_raw(g)), (2, channel_block_raw(b))]
    rec, data = layer_record(0, 0, h, w, chs, name="Base")
    records.append(rec)
    channel_data.append(data)

    # 2: "Meio" — rect (2,1)-(6,4), RLE, opacity 128, blend multiply.
    mw, mh = 4, 3
    r = plane(mw, mh, lambda x, y: 200)
    g = plane(mw, mh, lambda x, y: 100)
    b = plane(mw, mh, lambda x, y: 50)
    a = plane(mw, mh, lambda x, y: 128)
    chs = [(-1, channel_block_rle(a, mw, mh)), (0, channel_block_rle(r, mw, mh)),
           (1, channel_block_rle(g, mw, mh)), (2, channel_block_rle(b, mw, mh))]
    extra = luni("Meio") + tagged_block(b"clbl", b"\x00\x00\x00\x00") + tagged_block(b"lyid", u32(7))
    rec, data = layer_record(1, 2, 4, 6, chs, blend=b"mul ", opacity=128,
                             name="Meio", extra_blocks=extra)
    records.append(rec)
    channel_data.append(data)

    # 3: "Oculta" — rect (0,0)-(2,2), RAW, hidden (flags bit 1 set).
    ow, oh = 2, 2
    r = plane(ow, oh, lambda x, y: 1)
    g = plane(ow, oh, lambda x, y: 2)
    b = plane(ow, oh, lambda x, y: 3)
    a = plane(ow, oh, lambda x, y: 255)
    chs = [(-1, channel_block_raw(a)), (0, channel_block_raw(r)),
           (1, channel_block_raw(g)), (2, channel_block_raw(b))]
    rec, data = layer_record(0, 0, oh, ow, chs, flags=0x08 | 0x02, name="Oculta")
    records.append(rec)
    channel_data.append(data)

    # 4: open divider "Grupo".
    rec, chs = layer_record(0, 0, 0, 0, divider_channels(), name="*Grupo",
                            extra_blocks=lsct(1))
    records.append(rec)
    channel_data.append(chs)

    # 5: "Topo" — full canvas, RLE, opacity 200.
    r = plane(w, h, lambda x, y: 77)
    g = plane(w, h, lambda x, y: 66)
    b = plane(w, h, lambda x, y: 55)
    a = plane(w, h, lambda x, y: 255)
    chs = [(-1, channel_block_rle(a, w, h)), (0, channel_block_rle(r, w, h)),
           (1, channel_block_rle(g, w, h)), (2, channel_block_rle(b, w, h))]
    rec, data = layer_record(0, 0, h, w, chs, opacity=200, name="Topo")
    records.append(rec)
    channel_data.append(data)

    layer_info = i16(len(records)) + b"".join(records)
    for chs in channel_data:
        for data in chs:
            layer_info += data
    # Layer info section: length + body; then the Layer and Mask section:
    # length + layer info + empty global mask info.
    layer_info_section = u32(len(layer_info)) + layer_info
    layer_and_mask_body = layer_info_section + u32(0)
    layer_and_mask = u32(len(layer_and_mask_body)) + layer_and_mask_body

    header = b"8BPS" + u16(1) + b"\x00" * 6 + u16(4) + u32(H) + u32(W) + u16(8) + u16(3)
    composite = u16(0) + bytes(W * H * 4)  # 4 channels, raw
    return header + u32(0) + u32(0) + layer_and_mask + composite


if __name__ == "__main__":
    out = Path(__file__).resolve().parent.parent / "core/src/test/resources/psd/sample.psd"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(build())
    print("wrote", out, len(build()), "bytes")
