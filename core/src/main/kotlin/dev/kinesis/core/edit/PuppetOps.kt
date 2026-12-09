package dev.kinesis.core.edit

import dev.kinesis.core.anim.AnimVec2
import dev.kinesis.core.anim.Interpolators
import dev.kinesis.core.anim.KeyframeOps
import dev.kinesis.core.anim.anim
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.Puppet
import dev.kinesis.core.model.PuppetPin
import dev.kinesis.core.model.PuppetPinKind
import kotlin.math.min

/** Operações puras sobre o [Puppet] de uma camada (o ViewModel só as aplica com undo). */
object PuppetOps {

    /** Uma camada com o Puppet ativado (grade 4×4, sem pins). */
    fun enable(layer: Layer): Layer = layer.copy(puppet = Puppet())

    fun disable(layer: Layer): Layer = layer.copy(puppet = null)

    fun setEnabled(layer: Layer, on: Boolean): Layer = if (on) enable(layer) else disable(layer)

    /** Adiciona um pin de [kind] em [at] (posição de repouso, pixels locais). */
    fun addPin(layer: Layer, at: Vec2, radius: Float, kind: PuppetPinKind = PuppetPinKind.DEFORM): Layer {
        val p = layer.puppet ?: Puppet()
        val pin = PuppetPin(id = newPinId(p), x = at.x, y = at.y, radius = radius, kind = kind)
        return layer.copy(puppet = p.copy(pins = p.pins + pin))
    }

    private fun newPinId(p: Puppet): String {
        var n = p.pins.size + 1
        while (p.pins.any { it.id == "pin$n" }) n++
        return "pin$n"
    }

    fun removePin(layer: Layer, pinId: String): Layer {
        val p = layer.puppet ?: return layer
        return layer.copy(puppet = p.copy(pins = p.pins.filter { it.id != pinId }))
    }

    fun updatePin(layer: Layer, pinId: String, f: (PuppetPin) -> PuppetPin): Layer {
        val p = layer.puppet ?: return layer
        return layer.copy(puppet = p.copy(pins = p.pins.map { if (it.id == pinId) f(it) else it }))
    }

    /** Deslocamento do pin no tempo [t]: cria/atualiza o keyframe quando já há animação, senão muda o valor. */
    fun setPinOffset(layer: Layer, pinId: String, t: Double, offset: Vec2): Layer =
        updatePin(layer, pinId) { it.copy(offset = KeyframeOps.setValue(it.offset, t, offset)) }

    /** Liga/desliga o keyframe do deslocamento do pin no tempo [t]. */
    fun togglePinKeyframe(layer: Layer, pinId: String, t: Double): Layer =
        updatePin(layer, pinId) { it.copy(offset = KeyframeOps.toggle(it.offset, t, Interpolators.vec2)) }

    fun clearPinKeyframes(layer: Layer, pinId: String, t: Double): Layer =
        updatePin(layer, pinId) { it.copy(offset = KeyframeOps.clear(it.offset, t, Interpolators.vec2)) }

    /** Muda o tamanho da grade, mantendo os deslocamentos dos pontos que continuam existindo. */
    fun setGridSize(layer: Layer, cols: Int, rows: Int): Layer {
        val p = layer.puppet ?: return layer
        val nc = cols.coerceIn(1, Puppet.MAX_CELLS)
        val nr = rows.coerceIn(1, Puppet.MAX_CELLS)
        if (nc == p.cols && nr == p.rows) return layer
        val old = p.grid
        val oldCols = p.cols
        val oldRows = p.rows
        val kept = ArrayList<AnimVec2>((nc + 1) * (nr + 1))
        for (r in 0..nr) for (c in 0..nc) {
            // O ponto novo herda o deslocamento do ponto antigo mais próximo (grade proporcional).
            val oc = if (oldCols == 0) 0 else min((c * oldCols + nc / 2) / nc, oldCols)
            val orow = if (oldRows == 0) 0 else min((r * oldRows + nr / 2) / nr, oldRows)
            kept += old.getOrNull(orow * (oldCols + 1) + oc) ?: anim(Vec2.ZERO)
        }
        return layer.copy(puppet = p.copy(cols = nc, rows = nr, grid = kept))
    }

    /** Deslocamento de um ponto de controle da grade no tempo [t] (índice em ordem das linhas). */
    fun setGridOffset(layer: Layer, index: Int, t: Double, offset: Vec2): Layer {
        val p = layer.puppet ?: return layer
        if (index !in 0 until p.pointCount) return layer
        val grid = p.gridOffsets(t).toMutableList()
        // setValue sobre o AnimVec2 guardado (ou zero estático quando a grade estava vazia).
        val cur = p.grid.getOrNull(index) ?: anim(Vec2.ZERO)
        val next = KeyframeOps.setValue(cur, t, offset)
        val full = List(p.pointCount) { i -> if (i == index) next else p.grid.getOrNull(i) ?: anim(grid[i]) }
        return layer.copy(puppet = p.copy(grid = full))
    }

    /** Liga/desliga o keyframe do deslocamento de um ponto da grade no tempo [t]. */
    fun toggleGridKeyframe(layer: Layer, index: Int, t: Double): Layer {
        val p = layer.puppet ?: return layer
        if (index !in 0 until p.pointCount) return layer
        val cur = p.grid.getOrNull(index) ?: anim(Vec2.ZERO)
        val next = KeyframeOps.toggle(cur, t, Interpolators.vec2)
        val full = List(p.pointCount) { i -> if (i == index) next else p.grid.getOrNull(i) ?: anim(p.gridOffsets(t)[i]) }
        return layer.copy(puppet = p.copy(grid = full))
    }

    /** Zera todos os deslocamentos da grade (mantém os keyframes? não — volta a estático em zero). */
    fun resetGrid(layer: Layer): Layer {
        val p = layer.puppet ?: return layer
        return layer.copy(puppet = p.copy(grid = emptyList()))
    }
}
