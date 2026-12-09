"""Format migrations, mirroring `Migrations` in core/src/main/kotlin/dev/kinesis/core/format/KnsprojJson.kt."""

import copy


def v1_to_v2(doc):
    """Version 2 replaces `colorAdjust` by `hueShift`, `brightnessContrast` and `saturation` (in the order v1
    applied them), keeping static values and keyframes. Every other effect is unchanged."""
    doc = copy.deepcopy(doc)

    def split(effect):
        if not isinstance(effect, dict) or effect.get("type") != "colorAdjust":
            return [effect]
        parts = []
        for new_type, keys in (("hueShift", ("hue",)), ("brightnessContrast", ("brightness", "contrast")), ("saturation", ("saturation",))):
            present = [k for k in keys if k in effect]
            if not present:
                continue
            part = {"type": new_type}
            if "enabled" in effect:
                part["enabled"] = effect["enabled"]
            for k in present:
                part[k] = effect[k]
            parts.append(part)
        if not parts:
            # A colorAdjust with only defaults keeps a neutral entry so the effect list keeps its length.
            part = {"type": "brightnessContrast"}
            if "enabled" in effect:
                part["enabled"] = effect["enabled"]
            parts.append(part)
        return parts

    def layer(l):
        if not isinstance(l, dict):
            return l
        if isinstance(l.get("effects"), list):
            l["effects"] = [p for e in l["effects"] for p in split(e)]
        if isinstance(l.get("layers"), list):
            l["layers"] = [layer(c) for c in l["layers"]]
        return l

    if isinstance(doc.get("layers"), list):
        doc["layers"] = [layer(l) for l in doc["layers"]]
    doc["formatVersion"] = 2
    return doc


def v2_to_v3(doc):
    """Version 3 only adds optional fields (expressions, text property animators); v2 documents are valid as they are."""
    doc["formatVersion"] = 3
    return doc


def v3_to_v4(doc):
    """Version 4 only adds null layers and camera.rotation/camera.aim; v3 documents are valid as they are."""
    doc["formatVersion"] = 4
    return doc


def v4_to_v5(doc):
    """Version 5 only adds the cyclic easing ({"cyclic": {...}}); v4 documents are valid as they are."""
    doc["formatVersion"] = 5
    return doc


def v5_to_v6(doc):
    """Version 6 only adds optional fields (shading, shadows, depth of field, environment, 3D text, packed alpha)."""
    doc["formatVersion"] = 6
    return doc


def _cyclic_to_phase(node):
    if isinstance(node, dict):
        cyc = node.get("cyclic")
        if isinstance(cyc, dict) and len(node) == 1:
            shift = cyc.pop("offset", 0)
            if shift:
                cyc["phase"] = shift
            return node
        for v in node.values():
            _cyclic_to_phase(v)
    elif isinstance(node, list):
        for v in node:
            _cyclic_to_phase(v)
    return node


def v6_to_v7(doc):
    """Version 7: cyclic.offset is now the skew of each cycle; the old shift of the whole wave becomes cyclic.phase."""
    doc = _cyclic_to_phase(copy.deepcopy(doc))
    doc["formatVersion"] = 7
    return doc


def v7_to_v8(doc):
    """Version 8 only adds optional fields (markers, the eq of audio and video clips)."""
    doc["formatVersion"] = 8
    return doc


def v8_to_v9(doc):
    """Version 9 only adds optional fields (editorView, the TimeSlice effect, Pincel de recorte strokes)."""
    doc["formatVersion"] = 9
    return doc


def v9_to_v10(doc):
    """Version 10 only adds effects (8-bit, PixDither, Pixel Encoder, Kernel, Signal Analog, Glitchify, Dissolve Shake)."""
    doc["formatVersion"] = 10
    return doc


def v10_to_v11(doc):
    """Version 11 only adds an effect (Copy Background)."""
    doc["formatVersion"] = 11
    return doc


def v11_to_v12(doc):
    """Version 12 renames the cut-out recipe of a packed-alpha clip from `roto` to `cutout`."""
    def walk(e):
        if isinstance(e, dict):
            is_media = "asset" in e and "roto" in e
            out = {}
            for k, v in e.items():
                if is_media and k == "roto":
                    if "cutout" not in e:
                        out["cutout"] = v
                else:
                    out[k] = walk(v)
            return out
        if isinstance(e, list):
            return [walk(x) for x in e]
        return e
    doc = walk(doc)
    doc["formatVersion"] = 12
    return doc


def v14_to_v15(doc):
    """Version 15 only adds optional fields (Puppet morph targets, spring bones, pin priority/depth)."""
    doc["formatVersion"] = 15
    return doc


def v13_to_v14(doc):
    """Version 14 only adds optional fields (Puppet bones, kinematics, weights, pin boneId)."""
    doc["formatVersion"] = 14
    return doc


def v12_to_v13(doc):
    """Version 13 only adds an optional field (the `puppet` of a layer: Puppet / mesh warp)."""
    doc["formatVersion"] = 13
    return doc


STEPS = {1: v1_to_v2, 2: v2_to_v3, 3: v3_to_v4, 4: v4_to_v5, 5: v5_to_v6, 6: v6_to_v7, 7: v7_to_v8, 8: v8_to_v9, 9: v9_to_v10, 10: v10_to_v11, 11: v11_to_v12, 12: v12_to_v13, 13: v13_to_v14, 14: v14_to_v15}


def migrate(doc, to_version):
    """Upgrades `doc` (any older version) to `to_version`, one step at a time."""
    v = doc.get("formatVersion")
    while v < to_version:
        doc = STEPS[v](doc)
        v += 1
    return doc
