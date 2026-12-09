package dev.kinesis.core.model

import dev.kinesis.core.anim.AnimFloat
import dev.kinesis.core.anim.AnimVec2
import dev.kinesis.core.anim.anim
import dev.kinesis.core.anim.at
import dev.kinesis.core.math.Vec2
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Puppet / mesh warp (Fase 02 — MMV, parte 1): deforma uma camada 2D com pins e uma grade de
 * controle, no estilo do Puppet Tool do After Effects. A deformação acontece no espaço local da
 * camada (pixels, origem no centro), antes da transformação da camada, e é resolvida por tempo
 * ([Puppet.resolve]) para que preview e exportação vejam o mesmo resultado.
 *
 * Só existe deformação quando há pins com deslocamento ou pontos da grade com deslocamento;
 * uma camada sem `puppet`, ou com tudo zerado, desenha pelo caminho rápido de sempre.
 */
@Serializable
enum class PuppetPinKind {
    /** Arrastar o pin deforma a região ao redor dele. */
    @SerialName("deform") DEFORM,
    /** O pin ancora a região: ela não se deforma (o deslocamento dele é sempre zero). */
    @SerialName("stiffness") STIFFNESS,
}

/**
 * Um pin sobre a camada. [x]/[y] é a posição de repouso (onde o pin foi colocado, em pixels
 * locais); [offset] é o deslocamento animável a partir do repouso. [radius] é o raio de
 * influência em pixels locais; fora dele o pin não deforma nada. [boneId] vincula o pin à ponta
 * de um osso (V8): o repouso do pin passa a ser a ponta do osso no tempo [t], e o [offset]
 * continua somando por cima — em modo IK é esse offset que vira o alvo da cadeia.
 * [priority] (V9, parte 3) é a prioridade de sobreposição do pin: quando dois pins se
 * sobrepõem, o de maior prioridade domina a mistura (o peso dele é multiplicado por 2^priority;
 * 0 = sem mudança, o comportamento antigo). [depth] é um deslocamento de profundidade em
 * pixels, guardado para camadas 3D — o caminho 2D é um único draw e não o consome (ver
 * [PuppetDeform.pinDisplacement]).
 */
@Serializable
data class PuppetPin(
    @EncodeDefault val id: String,
    val x: Float,
    val y: Float,
    val offset: AnimVec2 = anim(Vec2.ZERO),
    /** Raio de influência em pixels locais (padrão: um quarto do maior lado da camada). */
    val radius: Float = 200f,
    val kind: PuppetPinKind = PuppetPinKind.DEFORM,
    /** Osso cuja ponta é o repouso deste pin (null = pin livre, repouso em [x]/[y]). */
    val boneId: String? = null,
    /** Prioridade de sobreposição: maior domina a mistura onde os pins se sobrepõem. */
    val priority: Int = 0,
    /** Deslocamento de profundidade em pixels (reservado para camadas 3D; o 2D não o usa). */
    val depth: Float = 0f,
) {
    val isStiffness: Boolean get() = kind == PuppetPinKind.STIFFNESS
}

/**
 * Parâmetros de mola de um osso (V9, Puppet Pro parte 3): o ângulo do osso passa a perseguir o
 * ângulo keyframado com física de mola amortecida (ver [springAngle]) — o movimento secundário
 * (balanço de cabelo, roupa, etc.) nasce do movimento keyframado, sem keyframes novos.
 * [stiffness] é a constante da mola (1..200; maior = mais rígido, persegue o alvo mais rápido);
 * [damping] é o amortecimento (0..40; 0 = oscila sem parar, alto = volta ao alvo sem oscilar).
 * Um osso sem mola (`spring == null`) usa o ângulo keyframado direto, como antes.
 */
@Serializable
data class PuppetSpring(
    val stiffness: Float = DEFAULT_STIFFNESS,
    val damping: Float = DEFAULT_DAMPING,
) {
    companion object {
        const val DEFAULT_STIFFNESS = 30f
        const val DEFAULT_DAMPING = 6f
        const val MIN_STIFFNESS = 1f
        const val MAX_STIFFNESS = 200f
        const val MIN_DAMPING = 0f
        const val MAX_DAMPING = 40f
    }
}

/**
 * Um morph target (V9, Puppet Pro parte 3): uma pose nomeada — um conjunto de offsets de grade
 * e/ou de pins relativo à grade de repouso — misturada na deformação com o [weight] animável
 * 0..1. A deformação final soma, para cada morph, a diferença entre a pose capturada e a pose
 * de base, ponderada pelo peso: com peso 1 o morph reproduz a pose capturada (sem somar em
 * dobro por cima da base); com peso 0 não muda nada; vários morphs somam as suas diferenças.
 * [gridOffsets] tem (cols+1)×(rows+1) entradas em ordem das linhas (o que falta vale zero);
 * [pinOffsets] só guarda os pins com offset diferente de zero (pins de rigidez nunca entram:
 * o offset deles é sempre zero).
 */
@Serializable
data class PuppetMorph(
    @EncodeDefault val id: String,
    val name: String = "",
    /** Offset de cada ponto de controle da grade, em ordem das linhas (pixels locais). */
    val gridOffsets: List<Vec2> = emptyList(),
    /** Offset por pin (pinId -> deslocamento em pixels locais). */
    val pinOffsets: Map<String, Vec2> = emptyMap(),
    /** Peso animável 0..1: 0 = pose fora, 1 = pose inteira. Canal `puppet.morph.<id>.weight`. */
    val weight: AnimFloat = anim(0f),
)

/** Como uma cadeia de ossos é articulada: osso por osso (FK) ou pela ponta (IK, two-bone). */
@Serializable
enum class PuppetKinematics {
    @SerialName("fk") FK,
    @SerialName("ik") IK,
}

/**
 * Um osso do rig (V8, Puppet Pro parte 2). A base de repouso é ([baseX], [baseY]) em pixels
 * locais; [angle] é o ângulo local animável em graus (0 = apontando para +X, sentido horário,
 * como a rotação da camada) e [length] o comprimento em pixels locais. A base resolvida de um
 * osso filho é a ponta resolvida do pai; a base de repouso de um filho é a ponta de repouso do
 * pai — por isso, ao criar um osso com a base sobre a ponta de outro, ele já nasce filho dele.
 * [restAngle] é o ângulo local da pose de bind (repouso), em graus: a direção do osso quando
 * criado. Ele é guardado separado de [angle] de propósito — editar o ângulo (girar o osso,
 * FK ou IK) nunca move a bind; a deformação é medida pela diferença entre o ângulo atual e
 * este. Sem isso, girar um osso estático reescreveria a própria bind e a deformação sumia
 * (o `resolve` voltava null): foi o que quebrava os testes de FK e de deformação por peso.
 */
@Serializable
data class PuppetBone(
    @EncodeDefault val id: String,
    val name: String = "",
    val parentId: String? = null,
    val baseX: Float,
    val baseY: Float,
    val angle: AnimFloat = anim(0f),
    val length: Float = 100f,
    /** Ângulo local da pose de bind (repouso), em graus (0 = +X, sentido horário). */
    val restAngle: Float = 0f,
    /**
     * Mola do osso (V9, parte 3): null = osso rígido, usa o ângulo keyframado direto; com
     * mola, o ângulo perseguido é o keyframado, com elasticidade (ver [springAngle]).
     */
    val spring: PuppetSpring? = null,
) {
    val restBase: Vec2 get() = Vec2(baseX, baseY)
}

/**
 * Puppet + mesh warp de uma camada 2D.
 *
 * A grade tem [cols]×[rows] células, ou seja (cols+1)×(rows+1) pontos de controle em [grid]
 * (ordem das linhas, de cima para baixo). Cada ponto guarda o seu deslocamento animável; a
 * malha de renderização é a própria grade, então a deformação entre pontos é a interpolação
 * bilinear dos triângulos. [grid] pode estar vazio (sem warp) ou com tamanho diferente de
 * (cols+1)×(rows+1) — nesse caso os pontos que faltam valem zero (ver [gridOffsets]).
 */
@Serializable
data class Puppet(
    val enabled: Boolean = true,
    /** Células da grade na horizontal (1..[MAX_CELLS]). */
    val cols: Int = DEFAULT_COLS,
    /** Células da grade na vertical (1..[MAX_CELLS]). */
    val rows: Int = DEFAULT_ROWS,
    val pins: List<PuppetPin> = emptyList(),
    /** Deslocamento animável de cada ponto de controle, em ordem das linhas. */
    val grid: List<AnimVec2> = emptyList(),
    /** Ossos do rig (V8); vazia = Puppet sem rig, como na V7. */
    val bones: List<PuppetBone> = emptyList(),
    /** FK (osso por osso) ou IK (two-bone pela ponta) — vale para todas as cadeias. */
    val kinematics: PuppetKinematics = PuppetKinematics.FK,
    /**
     * Pesos de influência pintados, por osso: boneId -> peso 0..1 por ponto de controle, no
     * tamanho (cols+1)*(rows+1). Vazio = nada pintado: a deformação dos ossos usa pesos
     * automáticos (cada vértice segue o osso mais próximo, peso 1). Quando há pintura, só os
     * pesos pintados valem (normalizados por ponto, soma no máximo 1; 0 = segue pins/grade).
     */
    val weights: Map<String, List<Float>> = emptyMap(),
    /** Morph targets (V9, parte 3): poses nomeadas misturadas por peso animável 0..1. */
    val morphs: List<PuppetMorph> = emptyList(),
) {
    val pointCount: Int get() = (cols + 1) * (rows + 1)

    fun boneById(id: String): PuppetBone? = bones.firstOrNull { it.id == id }

    fun morphById(id: String): PuppetMorph? = morphs.firstOrNull { it.id == id }

    /** Ossos sem filhos (pontas de cadeia). */
    fun tipBones(): List<PuppetBone> = bones.filter { b -> bones.none { it.parentId == b.id } }

    /** Deslocamentos da grade no tempo [t], com o tamanho certo para [cols]×[rows] (o que falta vale zero). */
    fun gridOffsets(t: Double): List<Vec2> {
        val n = pointCount
        if (grid.isEmpty()) return List(n) { Vec2.ZERO }
        return List(n) { i -> grid.getOrNull(i)?.at(t) ?: Vec2.ZERO }
    }

    /**
     * Contribuição dos morphs à grade no tempo [t]: para cada morph, a diferença entre a pose
     * capturada e a grade de base, ponderada pelo peso. Com peso 1 o morph reproduz a pose
     * capturada (a base cancela); sem isso, ligar o morph com a base ainda na pose somaria
     * a deformação em dobro. O que falta na lista do morph vale zero (repouso).
     */
    fun morphGridOffsets(t: Double): List<Vec2> {
        val n = pointCount
        if (morphs.isEmpty()) return List(n) { Vec2.ZERO }
        val base = gridOffsets(t)
        return List(n) { i ->
            var sx = 0f
            var sy = 0f
            for (m in morphs) {
                val w = m.weight.at(t)
                if (w == 0f) continue
                val o = m.gridOffsets.getOrNull(i) ?: Vec2.ZERO
                sx += w * (o.x - base[i].x)
                sy += w * (o.y - base[i].y)
            }
            Vec2(sx, sy)
        }
    }

    /**
     * Contribuição dos morphs ao deslocamento do pin [pinId] no tempo [t]: para cada morph, a
     * diferença entre a pose capturada (zero quando o morph não inclui o pin) e o deslocamento
     * de base [base], ponderada pelo peso. Igual à grade: peso 1 reproduz a pose capturada.
     */
    fun morphPinOffset(pinId: String, t: Double, base: Vec2): Vec2 {
        var sx = 0f
        var sy = 0f
        for (m in morphs) {
            val w = m.weight.at(t)
            if (w == 0f) continue
            val o = m.pinOffsets[pinId] ?: Vec2.ZERO
            sx += w * (o.x - base.x)
            sy += w * (o.y - base.y)
        }
        return Vec2(sx, sy)
    }

    companion object {
        const val DEFAULT_COLS = 4
        const val DEFAULT_ROWS = 4
        const val MAX_CELLS = 16
        /** Um pin de rigidez pesa isto mais que um pin normal na soma ponderada (ancora a região). */
        const val STIFFNESS_WEIGHT = 12f
    }
}

/** Um pin resolvido num instante: posição de repouso e deslocamento já amostrados. */
data class ResolvedPin(
    val x: Float,
    val y: Float,
    val dx: Float,
    val dy: Float,
    val radius: Float,
    val stiffness: Boolean,
    /** Prioridade de sobreposição (V9): o deformador multiplica o peso do pin por 2^priority. */
    val priority: Int = 0,
)

/** Um osso resolvido num instante: base e ponta já com a cadeia FK (e o IK, se houver) aplicada. */
data class ResolvedBone(
    val id: String,
    val base: Vec2,
    val tip: Vec2,
    /** Ângulo absoluto em graus (0 = +X), já somando os ancestrais e o IK. */
    val angleDeg: Float,
    val length: Float,
    /** Base e ângulo absoluto da pose de repouso (bind): é deles que sai o deslocamento. */
    val restBase: Vec2,
    val restAngleDeg: Float,
) {
    val restTip: Vec2 get() = restBase + dirDeg(restAngleDeg) * length
}

/**
 * A deformação de uma camada num instante: grade e pins já amostrados. `null` quando não há
 * deformação nenhuma (o renderizador usa o caminho rápido).
 */
data class ResolvedPuppet(
    val cols: Int,
    val rows: Int,
    val pins: List<ResolvedPin>,
    /** Deslocamento de cada ponto de controle, em ordem das linhas. */
    val gridOffsets: List<Vec2>,
    val bones: List<ResolvedBone> = emptyList(),
    /**
     * Pesos de influência dos ossos por ponto de controle (boneId -> lista no tamanho
     * (cols+1)*(rows+1), normalizados por ponto, soma no máximo 1). Vazio quando nada foi
     * pintado: nesse caso [autoWeights] diz ao deformador para usar o osso mais próximo.
     */
    val boneWeights: Map<String, List<Float>> = emptyMap(),
    val autoWeights: Boolean = false,
)

/** Direção unitária de um ângulo em graus (0 = +X, sentido horário, como a rotação da camada). */
fun dirDeg(deg: Float): Vec2 {
    val r = deg.toDouble() * PI / 180.0
    return Vec2(cos(r).toFloat(), sin(r).toFloat())
}

/**
 * IK analítico de dois ossos: ângulos absolutos (graus) dos dois elos para a ponta alcançar
 * [target] a partir de [base], com comprimentos [l1] e [l2]. O alvo fora do alcance é
 * aproximado na direção dele (a cadeia estica); perto demais, os elos dobram ao máximo. O
 * cotovelo cai sempre para o mesmo lado (o segundo elo gira no sentido horário a partir do
 * primeiro): cadeias com mais de 2 ossos usam o two-bone só nos dois últimos elos, e o resto
 * da cadeia segue por FK.
 */
fun solveTwoBoneIk(base: Vec2, target: Vec2, l1: Float, l2: Float): Pair<Float, Float> {
    val dx = target.x - base.x
    val dy = target.y - base.y
    val d = sqrt((dx * dx + dy * dy).toDouble()).toFloat()
    val reach = l1 + l2
    val clamped = d.coerceIn(max(1f, kotlin.math.abs(l1 - l2) + 1f), max(1f, reach - 0.001f))
    val aim = atan2(dy.toDouble(), dx.toDouble())
    // Lei dos cossenos: ângulo entre a mira e o primeiro elo.
    val cosA = ((l1 * l1 + clamped * clamped - l2 * l2) / (2f * l1 * clamped)).toDouble().coerceIn(-1.0, 1.0)
    val a1 = aim - acos(cosA)
    val joint = Vec2(base.x + cos(a1).toFloat() * l1, base.y + sin(a1).toFloat() * l1)
    val a2 = atan2((target.y - joint.y).toDouble(), (target.x - joint.x).toDouble())
    return Pair((a1 * 180.0 / PI).toFloat(), (a2 * 180.0 / PI).toFloat())
}

/**
 * Ângulo local efetivo do osso no tempo [t] (graus). Sem mola, é o ângulo keyframado. Com
 * mola, é a simulação de um oscilador amortecido que persegue o ângulo keyframado:
 * x'' = k·(alvo − x) − c·x', integrada por Euler semi-implícito em passos fixos de 1/120 s
 * desde t = 0, com repouso no ângulo keyframado em 0 e velocidade inicial zero.
 *
 * É DETERMINÍSTICA em função de [t] e dos keyframes: o preview e a exportação avaliam a
 * mesma função e veem o mesmo resultado, sem estado guardado entre quadros. O preço é o
 * custo O(t·120) por avaliação — a simulação recomeça do zero a cada quadro — o que é
 * barato em float (10 s de timeline são 1200 passos), mas cresce com o tempo da camada.
 * A mola responde ao movimento keyframado DO PRÓPRIO osso; o movimento do pai chega pela
 * cadeia FK (a base do osso se move com o pai). Em modo IK, a solução two-bone reescreve os
 * ângulos dos dois últimos elos e vence a mola neles.
 */
fun Puppet.springAngle(bone: PuppetBone, t: Double): Float {
    val spring = bone.spring ?: return bone.angle.at(t)
    val k = spring.stiffness.coerceIn(PuppetSpring.MIN_STIFFNESS, PuppetSpring.MAX_STIFFNESS).toDouble()
    val c = spring.damping.coerceIn(PuppetSpring.MIN_DAMPING, PuppetSpring.MAX_DAMPING).toDouble()
    val dt = 1.0 / 120.0
    var x = bone.angle.at(0.0).toDouble()
    var v = 0.0
    var time = 0.0
    val end = t.coerceAtLeast(0.0)
    while (time < end) {
        val step = min(dt, end - time)
        val target = bone.angle.at(time + step).toDouble()
        val acc = k * (target - x) - c * v
        v += acc * step
        x += v * step
        time += step
    }
    return x.toFloat()
}

/** Amostra [puppet] no tempo local [t]; `null` quando não há deformação nenhuma. */
fun Puppet.resolve(t: Double): ResolvedPuppet? {
    if (!enabled) return null
    val cols = cols.coerceIn(1, Puppet.MAX_CELLS)
    val rows = rows.coerceIn(1, Puppet.MAX_CELLS)
    val pointCount = (cols + 1) * (rows + 1)
    // Amostrado já no tamanho coerido, para a grade nunca desalinhar da malha (um arquivo
    // escrito à mão com cols/rows fora de 1..16 não quebra o desenho).
    val baseGrid = List(pointCount) { i -> grid.getOrNull(i)?.at(t) ?: Vec2.ZERO }
    // Morphs (V9, parte 3): a diferença entre a pose capturada e a base, ponderada pelo peso.
    val morphGrid = morphGridOffsets(t)
    val grid = List(pointCount) { i -> baseGrid[i] + morphGrid[i] }

    // --- ossos: FK (cadeia) e, em modo IK, two-bone nas pontas com pin vinculado ---
    val resolvedBones = resolveBones(t)
    val boneById = resolvedBones.associateBy { it.id }
    // Pins vinculados: o repouso é a ponta do osso resolvida; o offset animável soma por cima.
    val pins = pins.map { p ->
        val rest = if (p.boneId != null) boneById[p.boneId]?.tip ?: Vec2(p.x, p.y) else Vec2(p.x, p.y)
        // Pins de rigidez nunca se movem (nem pelo morph: a pose não os inclui na captura).
        val base = p.offset.at(t)
        val o = if (p.isStiffness) Vec2.ZERO else base + morphPinOffset(p.id, t, base)
        ResolvedPin(rest.x, rest.y, o.x, o.y, max(p.radius, 1f), p.isStiffness, p.priority)
    }
    val hasPinMotion = pins.any { it.dx != 0f || it.dy != 0f }
    val hasGridMotion = grid.any { it.x != 0f || it.y != 0f }
    val hasBoneMotion = resolvedBones.any { kotlin.math.abs(it.angleDeg - it.restAngleDeg) > 0.001f }
    if (!hasPinMotion && !hasGridMotion && !hasBoneMotion) return null
    // Pesos pintados, normalizados por ponto (soma no máximo 1; o que falta é 0 = pins/grade).
    val autoWeights = weights.isEmpty() && bones.isNotEmpty()
    val boneWeights = if (autoWeights) emptyMap() else {
        val out = LinkedHashMap<String, List<Float>>()
        for (bone in bones) {
            val raw = weights[bone.id] ?: continue
            out[bone.id] = List(pointCount) { i -> raw.getOrNull(i)?.coerceIn(0f, 1f) ?: 0f }
        }
        val sums = FloatArray(pointCount) { i -> out.values.sumOf { it[i].toDouble() }.toFloat() }
        val normalized = LinkedHashMap<String, List<Float>>()
        for ((id, list) in out) normalized[id] = List(pointCount) { i ->
            val s = sums[i]
            if (s > 1f) list[i] / s else list[i]
        }
        out.clear()
        out.putAll(normalized)
        out
    }
    // Restringe o mapa aos ossos do Puppet (ossos órfãos de um arquivo à mão não pesam).
    return ResolvedPuppet(cols, rows, pins, grid, resolvedBones, boneWeights, autoWeights)
}

/**
 * Resolve a cadeia FK no tempo [t] e, em modo IK, aplica o two-bone nas pontas com pin
 * vinculado e offset diferente de zero. O alvo do IK é a ponta de repouso do osso + o offset
 * do pin; cadeias com mais de 2 ossos usam o two-bone só nos dois últimos elos.
 */
fun Puppet.resolveBones(t: Double): List<ResolvedBone> {
    if (bones.isEmpty()) return emptyList()
    val byId = bones.associateBy { it.id }
    // Ângulos locais efetivos no tempo t: com mola, o ângulo é o simulado (que persegue o
    // keyframado com elasticidade); sem mola, é o keyframado direto. Calculado uma vez por
    // resolve, para a cadeia inteira usar o mesmo valor.
    val effAngle = bones.associate { it.id to springAngle(it, t) }
    fun eff(b: PuppetBone): Float = effAngle[b.id] ?: b.angle.at(t)
    val done = LinkedHashMap<String, ResolvedBone>()
    fun restAngle(bone: PuppetBone, seen: Set<String>): Float {
        var sum = bone.restAngle
        var parentId = bone.parentId
        var guard = seen
        while (parentId != null && parentId !in guard) {
            val parent = byId[parentId] ?: break
            sum += parent.restAngle
            guard += parentId
            parentId = parent.parentId
        }
        return sum
    }
    fun resolveOne(bone: PuppetBone, seen: Set<String>): ResolvedBone {
        done[bone.id]?.let { return it }
        if (bone.id in seen) {
            // Ciclo no parentId (arquivo à mão): trata o osso como raiz para não recursar.
            val a = eff(bone)
            val root = ResolvedBone(bone.id, bone.restBase, bone.restBase + dirDeg(a) * bone.length, a, bone.length, bone.restBase, bone.restAngle)
            done[bone.id] = root
            return root
        }
        val parent = bone.parentId?.let { byId[it] }
        val parentResolved = parent?.let { resolveOne(it, seen + bone.id) }
        val restBase = parentResolved?.restTip ?: bone.restBase
        val base = parentResolved?.tip ?: bone.restBase
        val restAng = restAngle(bone, emptySet())
        var absAng = eff(bone)
        var p = bone.parentId
        var guard = setOf(bone.id)
        while (p != null && p !in guard) {
            val par = byId[p] ?: break
            absAng += eff(par)
            guard += p
            p = par.parentId
        }
        val resolved = ResolvedBone(bone.id, base, base + dirDeg(absAng) * bone.length, absAng, bone.length, restBase, restAng)
        done[bone.id] = resolved
        return resolved
    }
    val resolved = bones.map { resolveOne(it, emptySet()) }.toMutableList()
    if (kinematics == PuppetKinematics.IK) {
        // Uma ponta com pin vinculado e offset != 0 puxa a cadeia: two-bone nos dois últimos elos.
        for (tip in tipBones()) {
            val pin = pins.firstOrNull { it.boneId == tip.id && !it.isStiffness } ?: continue
            val offset = pin.offset.at(t)
            if (offset.x == 0f && offset.y == 0f) continue
            val chain = chainTo(tip)
            val target = tipRestTip(chain) + offset
            if (chain.size >= 2) {
                val second = chain[chain.size - 2]
                val last = chain[chain.size - 1]
                val secondResolved = resolved.first { it.id == second.id }
                val angles = solveTwoBoneIk(secondResolved.base, target, second.length, last.length)
                applyIkAngles(resolved, chain, angles)
            } else {
                val only = resolved.first { it.id == tip.id }
                val aim = atan2((target.y - only.base.y).toDouble(), (target.x - only.base.x).toDouble())
                val absDeg = (aim * 180.0 / PI).toFloat()
                applyIkAngles(resolved, chain, Pair(absDeg, absDeg))
            }
        }
    }
    return resolved
}

/** Cadeia da raiz até [tip], seguindo parentId (sem repetir, sem órfão no meio). */
fun Puppet.chainTo(tip: PuppetBone): List<PuppetBone> {
    val byId = bones.associateBy { it.id }
    val chain = ArrayList<PuppetBone>()
    var cur: PuppetBone? = tip
    var guard = 0
    while (cur != null && guard++ < bones.size + 1) {
        chain.add(0, cur)
        cur = cur.parentId?.let { byId[it] }
    }
    return chain
}

/** Ponta de repouso do último osso da cadeia (pose de bind). */
private fun Puppet.tipRestTip(chain: List<PuppetBone>): Vec2 {
    var base: Vec2? = null
    var absRest = 0f
    for (bone in chain) {
        val restBase = base ?: bone.restBase
        absRest += bone.restAngle
        base = restBase + dirDeg(absRest) * bone.length
    }
    return base ?: Vec2.ZERO
}

/**
 * Reescreve os ângulos absolutos dos dois últimos elos da cadeia com o resultado do two-bone
 * ([angles] = ângulos absolutos do penúltimo e do último), recomputando base/ponta em cascata.
 * [angles] para cadeia de 1 osso usa só o primeiro valor.
 */
private fun applyIkAngles(resolved: MutableList<ResolvedBone>, chain: List<PuppetBone>, angles: Pair<Float, Float>) {
    if (chain.size >= 2) {
        val second = chain[chain.size - 2]
        val last = chain[chain.size - 1]
        val secondOld = resolved.first { it.id == second.id }
        val secondNew = secondOld.copy(angleDeg = angles.first, tip = secondOld.base + dirDeg(angles.first) * secondOld.length)
        val lastOld = resolved.first { it.id == last.id }
        val lastNew = lastOld.copy(base = secondNew.tip, angleDeg = angles.second, tip = secondNew.tip + dirDeg(angles.second) * lastOld.length)
        resolved[resolved.indexOfFirst { it.id == second.id }] = secondNew
        resolved[resolved.indexOfFirst { it.id == last.id }] = lastNew
    } else if (chain.size == 1) {
        val only = chain[0]
        val old = resolved.first { it.id == only.id }
        resolved[resolved.indexOfFirst { it.id == only.id }] =
            old.copy(angleDeg = angles.first, tip = old.base + dirDeg(angles.first) * old.length)
    }
}

/**
 * Posições deformadas da malha de uma camada 2D.
 *
 * A malha cobre o retângulo do conteúdo ([left], [top])–([right], [bottom]) em pixels locais
 * com [cols]×[rows] células. Cada vértice soma dois deslocamentos: o do seu ponto de controle da grade e o dos
 * pins, ponderado pela distância com queda suave (zero fora do raio). A queda é
 * (1 − (d/r)²)²: vale 1 no pin, 0 no limite do raio, e é suave (derivada zero) nos dois
 * extremos — sem vinco no meio e sem salto na borda da influência.
 */
object PuppetDeform {

    /** Posições x, y por vértice, em ordem das linhas (de cima para baixo), no espaço local da camada. */
    fun deform(left: Float, top: Float, right: Float, bottom: Float, puppet: ResolvedPuppet): FloatArray {
        val cols = puppet.cols
        val rows = puppet.rows
        val out = FloatArray((cols + 1) * (rows + 1) * 2)
        val dx = (right - left) / cols
        val dy = (bottom - top) / rows
        var k = 0
        for (r in 0..rows) {
            for (c in 0..cols) {
                val x = left + c * dx
                val y = top + r * dy
                val g = puppet.gridOffsets[r * (cols + 1) + c]
                val pin = pinDisplacement(x, y, puppet.pins)
                val bone = boneDisplacement(x, y, r * (cols + 1) + c, puppet)
                out[k++] = x + g.x + pin.x + bone.x
                out[k++] = y + g.y + pin.y + bone.y
            }
        }
        return out
    }

    /**
     * Deslocamento dos ossos num vértice de repouso (x, y), índice [vertexIndex] em ordem das
     * linhas: soma ponderada, por osso, de (posição transformada pelo osso − posição de
     * repouso). A transformada do osso é a rotação em torno da base de repouso, pelo ângulo
     * que o osso girou desde a pose de bind, transladada para a base resolvida (que já inclui
     * o movimento dos ancestrais). Sem pintura, cada vértice segue o osso mais próximo
     * ([ResolvedPuppet.autoWeights]); com pintura, só os pesos pintados valem.
     */
    fun boneDisplacement(x: Float, y: Float, vertexIndex: Int, puppet: ResolvedPuppet): Vec2 {
        if (puppet.bones.isEmpty()) return Vec2.ZERO
        var sx = 0f
        var sy = 0f
        for (bone in puppet.bones) {
            val w = if (puppet.autoWeights) {
                if (nearestBone(Vec2(x, y), puppet.bones) == bone.id) 1f else 0f
            } else {
                puppet.boneWeights[bone.id]?.getOrNull(vertexIndex) ?: 0f
            }
            if (w <= 0f) continue
            val delta = (bone.angleDeg - bone.restAngleDeg).toDouble() * PI / 180.0
            val cosD = cos(delta).toFloat()
            val sinD = sin(delta).toFloat()
            val rx = x - bone.restBase.x
            val ry = y - bone.restBase.y
            // Rotação horária no espaço da camada (y para baixo), a mesma que dirDeg usa:
            // (x, y) -> (x·cos − y·sin, x·sin + y·cos).
            val tx = bone.base.x + rx * cosD - ry * sinD
            val ty = bone.base.y + rx * sinD + ry * cosD
            sx += w * (tx - x)
            sy += w * (ty - y)
        }
        return Vec2(sx, sy)
    }

    /** Id do osso cujo segmento de repouso está mais perto de [p] (pesos automáticos). */
    fun nearestBone(p: Vec2, bones: List<ResolvedBone>): String? {
        var best: String? = null
        var bestD = Float.MAX_VALUE
        for (bone in bones) {
            val d = distToSegment(p, bone.restBase, bone.restTip)
            if (d < bestD) { bestD = d; best = bone.id }
        }
        return best
    }

    private fun distToSegment(p: Vec2, a: Vec2, b: Vec2): Float {
        val abx = b.x - a.x
        val aby = b.y - a.y
        val len2 = abx * abx + aby * aby
        if (len2 <= 0f) return sqrt(((p.x - a.x) * (p.x - a.x) + (p.y - a.y) * (p.y - a.y)).toDouble()).toFloat()
        var t = ((p.x - a.x) * abx + (p.y - a.y) * aby) / len2
        t = t.coerceIn(0f, 1f)
        val qx = a.x + t * abx
        val qy = a.y + t * aby
        return sqrt(((p.x - qx) * (p.x - qx) + (p.y - qy) * (p.y - qy)).toDouble()).toFloat()
    }

    /** Coordenadas de textura u, v por vértice (a textura não se move: só a malha deforma). */
    fun uvs(cols: Int, rows: Int): FloatArray {
        val out = FloatArray((cols + 1) * (rows + 1) * 2)
        var k = 0
        for (r in 0..rows) {
            for (c in 0..cols) {
                out[k++] = c.toFloat() / cols
                out[k++] = r.toFloat() / rows
            }
        }
        return out
    }

    /** Índices dos triângulos da grade (ordem das linhas). */
    fun indices(cols: Int, rows: Int): IntArray {
        val out = IntArray(cols * rows * 6)
        var k = 0
        val stride = cols + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val a = r * stride + c
                val b = a + 1
                val d = a + stride
                val e = d + 1
                // A ordem dos vértices é a mesma do quad de Primitives.plane() (normal -z, de
                // frente para a câmara): (TL, BR, TR) e (TL, BL, BR).
                out[k++] = a; out[k++] = e; out[k++] = b
                out[k++] = a; out[k++] = d; out[k++] = e
            }
        }
        return out
    }

    /**
     * Deslocamento dos pins num ponto de repouso: soma ponderada dos deslocamentos, dividida pelo
     * peso total (com piso 1). O piso é o que dá a queda suave: um pin sozinho move o vértice sob
     * ele pelo deslocamento inteiro, e cada vez menos até zero no limite do raio; dois pins que
     * concordam não somam o deslocamento em dobro; um pin de rigidez (deslocamento zero, peso
     * [Puppet.STIFFNESS_WEIGHT]×) puxa o resultado para zero na região dele.
     *
     * Overlap (V9, parte 3): o peso de cada pin é multiplicado por 2^priority — onde dois pins
     * se sobrepõem, o de maior prioridade domina a média ponderada. Com todos os pins em
     * prioridade 0 o fator é 1 e o comportamento é o antigo. Isto NÃO reordena triângulos: a
     * malha é um único draw, e a "ordem" só decide qual deslocamento vence na mistura.
     */
    fun pinDisplacement(x: Float, y: Float, pins: List<ResolvedPin>): Vec2 {
        var sx = 0f
        var sy = 0f
        var sw = 0f
        for (p in pins) {
            val ddx = x - p.x
            val ddy = y - p.y
            val d2 = ddx * ddx + ddy * ddy
            val r2 = p.radius * p.radius
            if (d2 >= r2) continue
            val q = 1f - d2 / r2
            var w = q * q
            if (p.stiffness) w *= Puppet.STIFFNESS_WEIGHT
            // Prioridade de sobreposição: 2^priority (0 = sem mudança, 1 = peso dobrado...).
            w *= 2.0.pow(p.priority.toDouble()).toFloat()
            sx += w * p.dx
            sy += w * p.dy
            sw += w
        }
        if (sw <= 0f) return Vec2.ZERO
        val div = if (sw < 1f) 1f else sw
        return Vec2(sx / div, sy / div)
    }
}

/** Posição de repouso de cada ponto de controle da grade, em pixels locais (ordem das linhas). */
fun Puppet.restGrid(left: Float, top: Float, right: Float, bottom: Float): List<Vec2> {
    val out = ArrayList<Vec2>(pointCount)
    for (r in 0..rows) for (c in 0..cols) {
        out += Vec2(left + c * (right - left) / cols, top + r * (bottom - top) / rows)
    }
    return out
}

/** Raio de influência padrão para um pin novo, a partir do tamanho da camada. */
fun defaultPinRadius(width: Float, height: Float): Float = max(width, height) / 4f
