package dev.kinesis.editor.data

import android.graphics.Bitmap
import dev.kinesis.core.anim.anim
import dev.kinesis.core.edit.Factory
import dev.kinesis.core.edit.Ids
import dev.kinesis.core.edit.TimelineOps
import dev.kinesis.core.model.Asset
import dev.kinesis.core.model.AssetType
import dev.kinesis.core.model.BlendMode
import dev.kinesis.core.model.ImageContent
import dev.kinesis.core.model.KnsProject
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.LayerTree
import dev.kinesis.core.model.LayerType
import dev.kinesis.core.model.Transform2D
import dev.kinesis.core.psd.PsdDocument
import dev.kinesis.core.psd.PsdFormatException
import dev.kinesis.core.psd.PsdLayer
import dev.kinesis.core.psd.PsdReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/** What a PSD import produced: the assets and top-level layers to add to the project. */
data class PsdImportResult(
    val assets: List<Asset>,
    val layers: List<Layer>,
    val layerCount: Int,
    val groupCount: Int,
    val warnings: List<String>,
    /** Id of the topmost imported layer (a group when the top node is one), for selection. */
    val topLayerId: String?,
)

/**
 * Imports a PSD file into the open project: one image layer per PSD layer, PSD groups as
 * [LayerType.GROUP] layers, each layer as a full-canvas PNG so its position is preserved.
 *
 * Layers are decoded one at a time, row by row, straight into a [Bitmap] that is written out
 * as PNG and recycled before the next layer, so only one canvas-sized bitmap is alive at a
 * time. The PSD bytes themselves stay in memory during the import.
 *
 * Decisions: hidden PSD layers are imported as hidden layers (so nothing is lost); layer
 * opacity is kept as the layer's opacity, not baked into the pixels; blend modes other than
 * normal/multiply/screen/add fall back to normal with a warning.
 */
object PsdImporter {

    /** PSDs above this are refused before they are read. */
    const val MAX_PSD_BYTES = 256L * 1024 * 1024

    /**
     * Reads [input] (a `.psd` file), decodes its layers into `assets/` PNGs of [projectId] and
     * builds the layers to add at [start] seconds. Does not touch the project document: the
     * caller adds [PsdImportResult.assets] and [PsdImportResult.layers] in one edit.
     */
    fun import(store: ProjectStore, projectId: String, project: KnsProject, input: InputStream, start: Double): PsdImportResult {
        val bytes = readCapped(input)
        val doc = PsdReader.read(bytes)
        if (doc.pixelLayers.isEmpty()) throw PsdFormatException("O PSD não tem camadas")
        val warnings = ArrayList<String>()
        // Pass 1: decode every leaf layer to a PNG asset. Skipped layers stay out of the map
        // and are dropped from the tree in pass 2.
        var assets = project.assets
        val newAssets = ArrayList<Asset>()
        val assetsByLayer = HashMap<PsdLayer, Asset>()
        try {
            for (layer in doc.pixelLayers) {
                if (layer.width == 0 || layer.height == 0 || layer.right <= 0 || layer.bottom <= 0 ||
                    layer.left >= doc.width || layer.top >= doc.height
                ) {
                    warnings += "Camada \"${layer.name}\" vazia ou fora do canvas, ignorada"
                    continue
                }
                val asset = Factory.newAsset(project.copy(assets = assets), AssetType.IMAGE, "png", layer.name, "image/png")
                    .copy(width = doc.width, height = doc.height) // the PNG is full-canvas
                writePngAsset(store, projectId, asset, doc, layer)
                assets = assets + asset
                newAssets += asset
                assetsByLayer[layer] = asset
            }
        } catch (e: Exception) {
            // The project document was never touched; drop the PNGs already written.
            for (asset in newAssets) runCatching { store.assetFile(projectId, asset).delete() }
            throw e
        }
        if (assetsByLayer.isEmpty()) throw PsdFormatException("O PSD não tem camadas com pixels")
        // Pass 2: build the layers, bottom first (the file order is already the painter's order).
        val builder = LayerBuilder(project, start, warnings, assetsByLayer)
        val layers = doc.roots.mapNotNull { builder.build(it, start) }
        return PsdImportResult(
            assets = newAssets,
            layers = layers,
            layerCount = assetsByLayer.size,
            groupCount = builder.groupCount,
            warnings = warnings,
            topLayerId = layers.lastOrNull()?.id,
        )
    }

    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_PSD_BYTES) throw PsdFormatException("PSD grande demais (limite ${MAX_PSD_BYTES / (1024 * 1024)} MB)")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Decodes one layer row by row into a full-canvas PNG under `assets/`. */
    private fun writePngAsset(store: ProjectStore, projectId: String, asset: Asset, doc: PsdDocument, layer: PsdLayer) {
        val file = store.assetFile(projectId, asset)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        val bitmap = Bitmap.createBitmap(doc.width, doc.height, Bitmap.Config.ARGB_8888)
        try {
            doc.decodeLayerRows(layer) { y, row -> bitmap.setPixels(row, 0, doc.width, 0, y, doc.width, 1) }
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("Cannot encode PNG")
            }
            if (!tmp.renameTo(file)) throw IOException("Cannot store media")
        } finally {
            bitmap.recycle()
            tmp.delete()
        }
    }

    private class LayerBuilder(
        val project: KnsProject,
        val start: Double,
        val warnings: MutableList<String>,
        val assetsByLayer: Map<PsdLayer, Asset>,
    ) {
        val taken = LayerTree.allIds(project).toMutableSet()
        val duration = (project.composition.duration - start).coerceAtLeast(1.0)
        var groupCount = 0

        /** Builds one PSD node; [childStart] is the layer start (0 for group children). */
        fun build(node: PsdLayer, childStart: Double): Layer? {
            if (node.isGroup) {
                val children = node.children.mapNotNull { build(it, 0.0) }
                if (children.isEmpty()) {
                    warnings += "Grupo \"${node.name}\" ficou vazio e foi ignorado"
                    return null
                }
                val id = Ids.newId(TimelineOps.prefixFor(LayerType.GROUP), taken)
                taken += id
                groupCount++
                return Layer(
                    id = id,
                    type = LayerType.GROUP,
                    name = node.name.ifBlank { "Group" },
                    start = childStart,
                    duration = duration,
                    visible = node.visible,
                    transform = Transform2D(opacity = anim(node.opacity / 255f)),
                    layers = children,
                )
            }
            val asset = assetsByLayer[node] ?: return null
            val id = Ids.newId(TimelineOps.prefixFor(LayerType.IMAGE), taken)
            taken += id
            return Layer(
                id = id,
                type = LayerType.IMAGE,
                name = node.name.ifBlank { "Layer" },
                start = childStart,
                duration = duration,
                visible = node.visible,
                blendMode = mapBlendMode(node),
                image = ImageContent(asset.id),
                transform = Transform2D(
                    scale = anim(Factory.fitScale(project, asset)),
                    opacity = anim(node.opacity / 255f),
                ),
            )
        }

        private fun mapBlendMode(node: PsdLayer): BlendMode = when (node.blendMode) {
            "norm", "pass" -> BlendMode.NORMAL
            "mul " -> BlendMode.MULTIPLY
            "scrn" -> BlendMode.SCREEN
            "lddg" -> BlendMode.ADD
            else -> {
                warnings += "Blend mode \"${node.blendMode}\" da camada \"${node.name}\" não suportado, usado normal"
                BlendMode.NORMAL
            }
        }
    }
}
