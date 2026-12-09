package dev.kinesis.core

import dev.kinesis.core.psd.PsdFormatException
import dev.kinesis.core.psd.PsdReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PSD import, against the synthetic fixture built by `tools/make_psd_fixture.py`
 * (8x6 canvas; group "Grupo" with Base/Meio/Oculta, then "Topo" on top).
 * The fixture exercises RAW and RLE channels, a `luni` unicode name, an odd-length
 * tagged block followed by another block, opacity, a hidden layer and a multiply blend mode.
 */
class PsdReaderTest {

    private fun sample() = javaClass.getResourceAsStream("/psd/sample.psd")!!.readBytes()

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun fixtureParsesWithGroupsInOrder() {
        val doc = PsdReader.read(sample())
        assertEquals(8, doc.width)
        assertEquals(6, doc.height)
        assertEquals(6, doc.records.size)
        assertEquals(4, doc.pixelLayers.size)
        // File order is bottom first: the group, then the top layer.
        assertEquals(2, doc.roots.size)
        val group = doc.roots[0]
        assertTrue(group.isGroup)
        assertEquals("*Grupo", group.name)
        assertEquals(listOf("Base", "Meio", "Oculta"), group.children.map { it.name })
        assertEquals("Topo", doc.roots[1].name)
        assertFalse(doc.roots[1].isGroup)
        assertEquals(listOf("*Grupo"), group.children[0].groupPath)
        assertEquals(emptyList<String>(), doc.roots[1].groupPath)
    }

    @Test
    fun fixtureLayerProperties() {
        val doc = PsdReader.read(sample())
        val base = doc.pixelLayers[0]
        assertEquals("Base", base.name)
        assertEquals(0, base.top); assertEquals(0, base.left)
        assertEquals(6, base.bottom); assertEquals(8, base.right)
        assertEquals(255, base.opacity)
        assertTrue(base.visible)
        assertEquals("norm", base.blendMode)
        val meio = doc.pixelLayers[1]
        assertEquals("Meio", meio.name)
        assertEquals(1, meio.top); assertEquals(2, meio.left)
        assertEquals(4, meio.bottom); assertEquals(6, meio.right)
        assertEquals(128, meio.opacity)
        assertTrue(meio.visible)
        assertEquals("mul ", meio.blendMode)
        val oculta = doc.pixelLayers[2]
        assertEquals("Oculta", oculta.name)
        assertFalse(oculta.visible)
        assertEquals(255, oculta.opacity)
        val topo = doc.pixelLayers[3]
        assertEquals("Topo", topo.name)
        assertEquals(200, topo.opacity)
        assertTrue(topo.visible)
    }

    @Test
    fun fixturePixelsDecode() {
        val doc = PsdReader.read(sample())
        val base = doc.decodeLayerPixels(doc.pixelLayers[0])
        assertEquals(argb(255, 10, 20, 30), base[0])
        assertEquals(argb(255, 17, 25, 30), base[5 * 8 + 7])
        val meio = doc.decodeLayerPixels(doc.pixelLayers[1])
        assertEquals(0, meio[0]) // outside the layer rect: transparent
        assertEquals(argb(128, 200, 100, 50), meio[1 * 8 + 2])
        assertEquals(0, meio[5 * 8 + 7])
        val oculta = doc.decodeLayerPixels(doc.pixelLayers[2])
        assertEquals(argb(255, 1, 2, 3), oculta[0])
        assertEquals(0, oculta[2 * 8 + 2])
        val topo = doc.decodeLayerPixels(doc.pixelLayers[3])
        assertEquals(argb(255, 77, 66, 55), topo[3 * 8 + 3])
    }

    @Test(expected = PsdFormatException::class)
    fun rejectsNonPsd() {
        PsdReader.read("not a psd file".toByteArray(Charsets.US_ASCII))
    }

    @Test(expected = PsdFormatException::class)
    fun rejects16Bit() {
        val bytes = sample()
        bytes[22] = 0
        bytes[23] = 16 // depth field of the header
        PsdReader.read(bytes)
    }

    @Test(expected = PsdFormatException::class)
    fun rejectsCmyk() {
        val bytes = sample()
        bytes[24] = 0
        bytes[25] = 4 // colour mode field of the header
        PsdReader.read(bytes)
    }

    @Test(expected = PsdFormatException::class)
    fun rejectsTruncated() {
        PsdReader.read(sample().copyOf(40))
    }

    @Test
    fun packBitsRowsDecode() {
        // Literal run: 3 bytes.
        assertArrayEquals(
            byteArrayOf(10, 20, 30),
            PsdReader.decodePackBitsRow(byteArrayOf(0x02, 10, 20, 30), 0, 4, 3),
        )
        // Repeat run: 257 - 254 = 3 copies of 7.
        assertArrayEquals(
            byteArrayOf(7, 7, 7),
            PsdReader.decodePackBitsRow(byteArrayOf(0xFE.toByte(), 7), 0, 2, 3),
        )
        // 0x80 is a no-op; a short row is zero-padded.
        assertArrayEquals(
            byteArrayOf(9, 0, 0),
            PsdReader.decodePackBitsRow(byteArrayOf(0x80.toByte(), 0x00, 9), 0, 3, 3),
        )
    }
}
