package dev.kinesis.core.edit

import dev.kinesis.core.anim.AnimVec2
import dev.kinesis.core.anim.Interpolators
import dev.kinesis.core.anim.KeyframeOps
import dev.kinesis.core.anim.anim
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.Puppet
import dev.kinesis.core.model.PuppetBone
import dev.kinesis.core.model.PuppetKinematics
import dev.kinesis.core.model.PuppetPin
import dev.kinesis.core.model.PuppetPinKind
import dev.kinesis.core.model.chainTo
import dev.kinesis.core.model.dirDeg
import dev.kinesis.core.model.resolveBones
import dev.kinesis.core.model.solveTwoBoneIk
import kotlin.math.atan2
import kotlin.math.hypot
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
        // Os pesos pintados seguem a mesma reamostragem proporcional da grade.
        val keptWeights = LinkedHashMap<String, List<Float>>()
        for ((boneId, list) in p.weights) {
            val remapped = ArrayList<Float>((nc + 1) * (nr + 1))
            for (r in 0..nr) for (c in 0..nc) {
                val oc = if (oldCols == 0) 0 else min((c * oldCols + nc / 2) / nc, oldCols)
                val orow = if (oldRows == 0) 0 else min((r * oldRows + nr / 2) / nr, oldRows)
                remapped += list.getOrNull(orow * (oldCols + 1) + oc) ?: 0f
            }
            keptWeights[boneId] = remapped
        }
        return layer.copy(puppet = p.copy(cols = nc, rows = nr, grid = kept, weights = keptWeights))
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

    // ------------------------------------------------------------------ ossos (V8, Puppet Pro parte 2)

    /** Cria um osso da base [base] à ponta [tip]; a base sobre a ponta de outro osso vira filha dele. */
    fun addBone(layer: Layer, base: Vec2, tip: Vec2): Layer {
        val p = layer.puppet ?: Puppet()
        val dx = tip.x - base.x
        val dy = tip.y - base.y
        val length = hypot(dx, dy)
        if (length < 1f) return layer
        val angle = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / Math.PI).toFloat()
        val parent = p.bones.map { bone ->
            val resolvedTip = boneTipRest(p, bone)
            bone to hypot(resolvedTip.x - base.x, resolvedTip.y - base.y)
        }.filter { pair -> pair.second <= PARENT_SNAP_PX }.minByOrNull { pair -> pair.second }?.first
        val id = newBoneId(p)
        val bone = PuppetBone(
            id = id,
            name = "Osso ${p.bones.size + 1}",
            parentId = parent?.id,
            baseX = base.x, baseY = base.y,
            angle = anim(angle),
            length = length,
            // A bind é a direção de criação: o osso nasce sem deformar nada; só girar
            // depois (FK/IK) deforma, porque o ângulo atual se afasta deste.
            restAngle = angle,
        )
        return layer.copy(puppet = p.copy(bones = p.bones + bone))
    }

    /** Ponta de repouso de um osso (pose de bind), seguindo a cadeia dos pais. */
    fun boneTipRest(puppet: Puppet, bone: PuppetBone): Vec2 {
        val chain = puppet.chainTo(bone)
        var base: Vec2? = null
        var absRest = 0f
        for (b in chain) {
            val restBase = base ?: b.restBase
            absRest += b.restAngle
            base = restBase + dirDeg(absRest) * b.length
        }
        return base ?: Vec2.ZERO
    }

    private fun newBoneId(p: Puppet): String {
        var n = p.bones.size + 1
        while (p.bones.any { it.id == "bone$n" }) n++
        return "bone$n"
    }

    /**
     * Remove um osso: os filhos são reanexados ao avô (ou à raiz) e os pins vinculados ao
     * osso removido — e aos descendentes reanexados, cuja base de repouso muda com a
     * reancoragem — são desvinculados (viram pins livres na posição guardada), para não
     * serem puxados para outro lugar. Os pesos do osso removido saem; os dos filhos ficam.
     */
    fun removeBone(layer: Layer, boneId: String): Layer {
        val p = layer.puppet ?: return layer
        val removed = p.bones.firstOrNull { it.id == boneId } ?: return layer
        // Subárvore do osso removido (ele + todos os descendentes, seguindo parentId).
        val subtree = HashSet<String>()
        subtree += boneId
        var changed = true
        while (changed) {
            changed = false
            for (b in p.bones) {
                if (b.parentId in subtree && b.id !in subtree) { subtree += b.id; changed = true }
            }
        }
        val bones = p.bones.filter { it.id != boneId }.map { b ->
            if (b.parentId == boneId) b.copy(parentId = removed.parentId) else b
        }
        val pins = p.pins.map { pin -> if (pin.boneId in subtree) pin.copy(boneId = null) else pin }
        val weights = p.weights - boneId
        return layer.copy(puppet = p.copy(bones = bones, pins = pins, weights = weights))
    }

    fun updateBone(layer: Layer, boneId: String, f: (PuppetBone) -> PuppetBone): Layer {
        val p = layer.puppet ?: return layer
        return layer.copy(puppet = p.copy(bones = p.bones.map { if (it.id == boneId) f(it) else it }))
    }

    /** Ângulo local do osso no tempo [t] (graus): cria/atualiza o keyframe quando já há animação. */
    fun setBoneAngle(layer: Layer, boneId: String, t: Double, degrees: Float): Layer =
        updateBone(layer, boneId) { it.copy(angle = KeyframeOps.setValue(it.angle, t, degrees)) }

    /** Liga/desliga o keyframe do ângulo do osso no tempo [t]. */
    fun toggleBoneKeyframe(layer: Layer, boneId: String, t: Double): Layer =
        updateBone(layer, boneId) { it.copy(angle = KeyframeOps.toggle(it.angle, t, Interpolators.float)) }

    fun clearBoneKeyframes(layer: Layer, boneId: String, t: Double): Layer =
        updateBone(layer, boneId) { it.copy(angle = KeyframeOps.clear(it.angle, t, Interpolators.float)) }

    fun setBoneParent(layer: Layer, boneId: String, parentId: String?): Layer {
        val p = layer.puppet ?: return layer
        if (parentId != null && parentId != boneId) {
            // Sem ciclos: o novo pai não pode ser o próprio osso nem um descendente dele.
            var cur = p.boneById(parentId)?.parentId
            var guard = 0
            while (cur != null && guard++ < p.bones.size + 1) {
                if (cur == boneId) return layer
                cur = p.boneById(cur)?.parentId
            }
        }
        return updateBone(layer, boneId) { it.copy(parentId = if (parentId == boneId) null else parentId) }
    }

    fun setKinematics(layer: Layer, kinematics: PuppetKinematics): Layer {
        val p = layer.puppet ?: return layer
        return layer.copy(puppet = p.copy(kinematics = kinematics))
    }

    /** Vincula (ou desvincula, com null) um pin à ponta de um osso. */
    fun bindPinToBone(layer: Layer, pinId: String, boneId: String?): Layer =
        updatePin(layer, pinId) { it.copy(boneId = boneId) }

    /**
     * Aplica o IK two-bone no tempo [t]: move a cadeia que termina em [tipBoneId] para a ponta
     * alcançar [target], escrevendo os ângulos locais dos dois últimos elos (o resto da cadeia
     * segue por FK). Cadeia de 1 osso só aponta para o alvo.
     */
    fun applyIk(layer: Layer, tipBoneId: String, t: Double, target: Vec2): Layer {
        val p = layer.puppet ?: return layer
        val tip = p.boneById(tipBoneId) ?: return layer
        val chain = p.chainTo(tip)
        if (chain.isEmpty()) return layer
        val resolved = p.resolveBones(t)
        val byId = resolved.associateBy { it.id }
        val absolute = LinkedHashMap<String, Float>()
        if (chain.size >= 2) {
            val second = chain[chain.size - 2]
            val last = chain[chain.size - 1]
            val secondResolved = byId[second.id] ?: return layer
            val angles = solveTwoBoneIk(secondResolved.base, target, second.length, last.length)
            absolute[second.id] = angles.first
            absolute[last.id] = angles.second
        } else {
            val only = resolved.firstOrNull { it.id == tip.id } ?: return layer
            absolute[tip.id] = (atan2((target.y - only.base.y).toDouble(), (target.x - only.base.x).toDouble()) * 180.0 / Math.PI).toFloat()
        }
        var out = layer
        for ((id, absDeg) in absolute) {
            val bone = p.boneById(id) ?: continue
            val parentAbs = bone.parentId?.let { byId[it]?.angleDeg } ?: 0f
            // O pai pode ter sido reescrito pelo IK acima: usa o ângulo absoluto já calculado.
            val parentAbsNow = bone.parentId?.let { absolute[it] } ?: parentAbs
            val local = absDeg - parentAbsNow
            out = updateBone(out, id) { it.copy(angle = KeyframeOps.setValue(it.angle, t, local)) }
        }
        return out
    }

    /**
     * Pinta pesos do osso [boneId] em torno de [center] (pixels locais), com queda suave até
     * [radius] e [strength] por pincelada; depois normaliza por ponto (soma no máximo 1 entre
     * os ossos). [restPoints] são as posições de repouso dos pontos de controle, em ordem das
     * linhas.
     */
    fun paintWeight(layer: Layer, boneId: String, center: Vec2, radius: Float, strength: Float, restPoints: List<Vec2>): Layer {
        val p = layer.puppet ?: return layer
        if (p.boneById(boneId) == null) return layer
        if (restPoints.size != p.pointCount) return layer
        val r = radius.coerceAtLeast(1f)
        val current = p.weights.mapValues { entry -> entry.value.toMutableList() }
        val painted = (current[boneId] ?: MutableList(p.pointCount) { 0f }).toMutableList()
        for (i in 0 until p.pointCount) {
            val pt = restPoints[i]
            val d = hypot(pt.x - center.x, pt.y - center.y)
            if (d >= r) continue
            val q = 1f - (d * d) / (r * r)
            val falloff = q * q
            painted[i] = (painted[i] + strength * falloff).coerceIn(0f, 1f)
        }
        val next = LinkedHashMap<String, MutableList<Float>>(current)
        next[boneId] = painted
        // Normaliza por ponto: se a soma passar de 1, todos os ossos naquele ponto perdem na
        // mesma proporção (o ponto nunca soma mais que 100% de influência).
        for (i in 0 until p.pointCount) {
            val sum = next.values.sumOf { it.getOrNull(i)?.toDouble() ?: 0.0 }.toFloat()
            if (sum > 1f) for ((id, list) in next) list[i] = list[i] / sum
        }
        return layer.copy(puppet = p.copy(weights = next.mapValues { entry -> entry.value.toList() }))
    }

    /** Distância máxima (px locais) da base de um osso novo à ponta de outro para virar filho. */
    const val PARENT_SNAP_PX = 80f
}
