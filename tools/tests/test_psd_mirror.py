"""Tests for the Python mirror of the Kotlin PSD reader (tools/psd_mirror.py).

The mirror implements the same algorithm as core/.../psd/PsdReader.kt, so these
tests pin the behaviour both implementations must have: the synthetic fixture
(tools/make_psd_fixture.py) and, when present, the real Hiyori Momose PSD
(/tmp/hiyori-test.psd, never committed) cross-checked against psd-tools.

Run: python3 -m unittest discover -s tools/tests -v
"""

import os
import sys
import unittest

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools"))

import psd_mirror  # noqa: E402

FIXTURE = os.path.join(ROOT, "core", "src", "test", "resources", "psd", "sample.psd")
HIYORI = "/tmp/hiyori-test.psd"


def tree_names(nodes):
    """(name, [children...]) tuples, file order (bottom first)."""
    out = []
    for node in nodes:
        if node.is_group:
            out.append((node.name, tree_names(node.children)))
        else:
            out.append((node.name, None))
    return out


class FixtureTest(unittest.TestCase):
    def setUp(self):
        with open(FIXTURE, "rb") as f:
            self.doc = psd_mirror.parse(f.read())

    def test_canvas_and_counts(self):
        self.assertEqual((self.doc.width, self.doc.height), (8, 6))
        self.assertEqual(len(self.doc.records), 6)
        self.assertEqual(len(self.doc.pixel_layers), 4)
        self.assertEqual(len(self.doc.groups), 1)

    def test_tree_groups_and_order(self):
        self.assertEqual(tree_names(self.doc.roots), [
            ("*Grupo", [("Base", None), ("Meio", None), ("Oculta", None)]),
            ("Topo", None),
        ])

    def test_layer_properties(self):
        base, meio, oculta, topo = self.doc.pixel_layers
        self.assertEqual((base.opacity, base.visible, base.blend_mode), (255, True, "norm"))
        self.assertEqual((base.top, base.left, base.bottom, base.right), (0, 0, 6, 8))
        self.assertEqual((meio.opacity, meio.visible, meio.blend_mode), (128, True, "mul "))
        self.assertEqual((meio.top, meio.left, meio.bottom, meio.right), (1, 2, 4, 6))
        self.assertEqual((oculta.opacity, oculta.visible, oculta.blend_mode), (255, False, "norm"))
        self.assertEqual((topo.opacity, topo.visible, topo.blend_mode), (200, True, "norm"))

    def test_pixels_decode(self):
        def px(rgba, x, y):
            off = (y * self.doc.width + x) * 4
            return tuple(rgba[off:off + 4])

        base = psd_mirror.decode_layer_rgba(self.doc, self.doc.pixel_layers[0])
        self.assertEqual(px(base, 0, 0), (10, 20, 30, 255))
        self.assertEqual(px(base, 7, 5), (17, 25, 30, 255))
        meio = psd_mirror.decode_layer_rgba(self.doc, self.doc.pixel_layers[1])
        self.assertEqual(px(meio, 0, 0), (0, 0, 0, 0))
        self.assertEqual(px(meio, 2, 1), (200, 100, 50, 128))
        self.assertEqual(px(meio, 7, 5), (0, 0, 0, 0))
        oculta = psd_mirror.decode_layer_rgba(self.doc, self.doc.pixel_layers[2])
        self.assertEqual(px(oculta, 0, 0), (1, 2, 3, 255))
        topo = psd_mirror.decode_layer_rgba(self.doc, self.doc.pixel_layers[3])
        self.assertEqual(px(topo, 3, 3), (77, 66, 55, 255))

    def test_rejects_non_psd_and_unsupported(self):
        with self.assertRaises(psd_mirror.PsdFormatError):
            psd_mirror.parse(b"not a psd file")
        with open(FIXTURE, "rb") as f:
            raw = f.read()
        bad = bytearray(raw)
        bad[22] = 0
        bad[23] = 16  # depth field -> 16-bit
        with self.assertRaises(psd_mirror.PsdFormatError):
            psd_mirror.parse(bytes(bad))
        bad = bytearray(raw)
        bad[24] = 0
        bad[25] = 4  # colour mode field -> CMYK
        with self.assertRaises(psd_mirror.PsdFormatError):
            psd_mirror.parse(bytes(bad))
        with self.assertRaises(psd_mirror.PsdFormatError):
            psd_mirror.parse(raw[:40])


@unittest.skipUnless(os.path.isfile(HIYORI), "real Hiyori PSD not present at /tmp/hiyori-test.psd")
class HiyoriTest(unittest.TestCase):
    """The real Live2D sample PSD: structure and pixels against psd-tools."""

    def test_structure_matches_psd_tools(self):
        from psd_tools import PSDImage
        from psd_tools.api.layers import Group

        with open(HIYORI, "rb") as f:
            doc = psd_mirror.parse(f.read())
        self.assertEqual((doc.width, doc.height), (2976, 4175))
        self.assertEqual(len(doc.records), 87)
        self.assertEqual(len(doc.pixel_layers), 57)
        self.assertEqual(len(doc.groups), 15)

        ref = []

        def walk(layer, path):
            if isinstance(layer, Group):
                ref.append((layer.name, list(path), layer.opacity, layer.visible, "group"))
                for child in layer:
                    walk(child, path + [layer.name])
            else:
                ref.append((layer.name, list(path), layer.opacity, layer.visible, "leaf"))

        for layer in PSDImage.open(HIYORI):
            walk(layer, [])
        mine = []

        def walk_mine(nodes, path):
            for node in nodes:
                if node.is_group:
                    mine.append((node.name, list(path), node.opacity, node.visible, "group"))
                    walk_mine(node.children, path + [node.name])
                else:
                    mine.append((node.name, list(path), node.opacity, node.visible, "leaf"))

        walk_mine(doc.roots, [])
        self.assertEqual(mine, ref)

    def test_sampled_layers_byte_identical(self):
        import numpy as np
        from psd_tools import PSDImage
        from psd_tools.api.layers import Group, PixelLayer

        with open(HIYORI, "rb") as f:
            doc = psd_mirror.parse(f.read())
        psd = PSDImage.open(HIYORI)
        for name in ["\u524d\u9aea", "\u5de6\u767d\u76ee", "\u30b9\u30ab\u30fc\u30c8", "\u53f3\u76ee\u7389"]:
            layer = next(item for item in doc.pixel_layers if item.name == name)
            rgba = psd_mirror.decode_layer_rgba(doc, layer)
            arr = np.frombuffer(rgba, dtype=np.uint8).reshape(doc.height, doc.width, 4)
            ref_layer = None

            def find(found, target):
                nonlocal ref_layer
                if isinstance(found, PixelLayer) and found.name == target:
                    ref_layer = found
                elif isinstance(found, Group):
                    for child in found:
                        find(child, target)

            for top in psd:
                find(top, name)
            ref_np = (np.asarray(ref_layer.numpy()) * 255).round().astype(np.uint8)
            left, top, right, bottom = ref_layer.bbox
            self.assertTrue(np.array_equal(arr[top:bottom, left:right], ref_np), name)


if __name__ == "__main__":
    unittest.main()
