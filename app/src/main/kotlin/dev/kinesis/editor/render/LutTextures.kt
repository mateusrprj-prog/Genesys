package dev.kinesis.editor.render

import android.content.res.AssetManager
import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Built-in 3D LUTs (.cube) of the lut3d effect, parsed at runtime and uploaded once as HALD
 * textures: a 2D RGBA8 texture (N*N) x N, texel (r + g*N, b) — the .cube file order (R fastest,
 * then G, then B) maps 1:1 onto the texture bytes. Built on first use per LUT and kept until
 * [release]; nothing is created per frame. Only the LUTs shipped in `assets/luts/` are available;
 * user LUTs are out of scope (V6).
 */
class LutTextures(private val assets: AssetManager) {
    private class Lut(val texture: Int, val size: Int, val domainMin: FloatArray, val domainMax: FloatArray)

    private val luts = HashMap<String, Lut?>()

    /** GL texture of the LUT [name] (`assets/luts/<name>.cube`), or 0 when it cannot be loaded. */
    fun texture(name: String): Int = get(name)?.texture ?: 0

    /** The LUT size N (the table has N^3 entries), or 0 when it cannot be loaded. */
    fun size(name: String): Int = get(name)?.size ?: 0

    fun domainMin(name: String): FloatArray = get(name)?.domainMin ?: floatArrayOf(0f, 0f, 0f)

    fun domainMax(name: String): FloatArray = get(name)?.domainMax ?: floatArrayOf(1f, 1f, 1f)

    fun release() {
        luts.values.forEach { it?.let { lut -> Gl.deleteTexture(lut.texture) } }
        luts.clear()
    }

    private fun get(name: String): Lut? {
        if (name in luts) return luts[name]
        val lut = load(name)
        luts[name] = lut
        return lut
    }

    private fun load(name: String): Lut? {
        val lines = try {
            assets.open("luts/$name.cube").bufferedReader().use { it.readLines() }
        } catch (e: Exception) {
            Log.w("Kinesis", "cannot load LUT $name", e)
            return null
        }
        var n = 0
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        val data = ArrayList<FloatArray>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"))
            when {
                line.startsWith("TITLE") -> {}
                line.startsWith("LUT_3D_SIZE") -> n = parts.getOrNull(1)?.toIntOrNull() ?: 0
                line.startsWith("LUT_1D_SIZE") -> {
                    Log.w("Kinesis", "LUT $name is 1D, only 3D LUTs are supported")
                    return null
                }
                line.startsWith("DOMAIN_MIN") -> domainMin = parseVec3(parts)
                line.startsWith("DOMAIN_MAX") -> domainMax = parseVec3(parts)
                parts.size >= 3 -> {
                    val v = floatArrayOf(
                        parts[0].toFloatOrNull() ?: return null,
                        parts[1].toFloatOrNull() ?: return null,
                        parts[2].toFloatOrNull() ?: return null,
                    )
                    data.add(v)
                }
            }
        }
        if (n < 2 || n > 64 || data.size != n * n * n) {
            Log.w("Kinesis", "LUT $name: bad size (N=$n, ${data.size} entries)")
            return null
        }
        val bytes = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
        for (entry in data) {
            for (k in 0..2) bytes.put(((entry[k] * 255f + 0.5f).toInt()).coerceIn(0, 255).toByte())
            bytes.put(255.toByte())
        }
        bytes.position(0)
        val id = Gl.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        Gl.setDefaultParams(GLES30.GL_TEXTURE_2D)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, n * n, n, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return Lut(id, n, domainMin, domainMax)
    }

    private fun parseVec3(parts: List<String>): FloatArray =
        floatArrayOf(
            parts.getOrNull(1)?.toFloatOrNull() ?: 0f,
            parts.getOrNull(2)?.toFloatOrNull() ?: 0f,
            parts.getOrNull(3)?.toFloatOrNull() ?: 0f,
        )
}
