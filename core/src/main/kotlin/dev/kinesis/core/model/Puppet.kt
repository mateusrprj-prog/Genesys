package dev.kinesis.core.model

import dev.kinesis.core.anim.AnimVec2
import dev.kinesis.core.anim.anim
import dev.kinesis.core.anim.at
import dev.kinesis.core.math.Vec2
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.max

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
 * influência em pixels locais; fora dele o pin não deforma nada.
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
) {
    val isStiffness: Boolean get() = kind == PuppetPinKind.STIFFNESS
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
) {
    val pointCount: Int get() = (cols + 1) * (rows + 1)

    /** Deslocamentos da grade no tempo [t], com o tamanho certo para [cols]×[rows] (o que falta vale zero). */
    fun gridOffsets(t: Double): List<Vec2> {
        val n = pointCount
        if (grid.isEmpty()) return List(n) { Vec2.ZERO }
        return List(n) { i -> grid.getOrNull(i)?.at(t) ?: Vec2.ZERO }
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
)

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
)

/** Amostra [puppet] no tempo local [t]; `null` quando não há deformação nenhuma. */
fun Puppet.resolve(t: Double): ResolvedPuppet? {
    if (!enabled) return null
    val cols = cols.coerceIn(1, Puppet.MAX_CELLS)
    val rows = rows.coerceIn(1, Puppet.MAX_CELLS)
    val pins = pins.map { p ->
        val o = if (p.isStiffness) Vec2.ZERO else p.offset.at(t)
        ResolvedPin(p.x, p.y, o.x, o.y, max(p.radius, 1f), p.isStiffness)
    }
    // Amostrado já no tamanho coerido, para a grade nunca desalinhar da malha (um arquivo
    // escrito à mão com cols/rows fora de 1..16 não quebra o desenho).
    val grid = List((cols + 1) * (rows + 1)) { i -> grid.getOrNull(i)?.at(t) ?: Vec2.ZERO }
    val hasPinMotion = pins.any { it.dx != 0f || it.dy != 0f }
    val hasGridMotion = grid.any { it.x != 0f || it.y != 0f }
    if (!hasPinMotion && !hasGridMotion) return null
    return ResolvedPuppet(cols, rows, pins, grid)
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
                out[k++] = x + g.x + pin.x
                out[k++] = y + g.y + pin.y
            }
        }
        return out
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
