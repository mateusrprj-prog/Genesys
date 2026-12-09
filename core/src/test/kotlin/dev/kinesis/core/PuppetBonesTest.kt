package dev.kinesis.core

import dev.kinesis.core.anim.anim
import dev.kinesis.core.anim.at
import dev.kinesis.core.edit.Factory
import dev.kinesis.core.edit.PuppetOps
import dev.kinesis.core.math.Color
import dev.kinesis.core.math.Vec2
import dev.kinesis.core.model.Asset
import dev.kinesis.core.model.AssetType
import dev.kinesis.core.model.Layer
import dev.kinesis.core.model.Puppet
import dev.kinesis.core.model.PuppetBone
import dev.kinesis.core.model.PuppetDeform
import dev.kinesis.core.model.PuppetKinematics
import dev.kinesis.core.model.PuppetPin
import dev.kinesis.core.model.ResolvedBone
import dev.kinesis.core.model.chainTo
import dev.kinesis.core.model.resolve
import dev.kinesis.core.model.resolveBones
import dev.kinesis.core.model.restGrid
import dev.kinesis.core.model.solveTwoBoneIk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** Puppet Pro parte 2 (V8): ossos, FK, IK two-bone e weight paint. */
class PuppetBonesTest {

    private fun imageLayer(): Layer {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        return Factory.image(project, 0.0, asset, "img")
    }

    /** Cadeia de 2 ossos em linha reta: raiz (0,0) -> (100,0) -> ponta (200,0). */
    private fun twoBonePuppet(): Puppet = Puppet(
        bones = listOf(
            PuppetBone("bone1", "Osso 1", null, 0f, 0f, anim(0f), 100f),
            PuppetBone("bone2", "Osso 2", "bone1", 100f, 0f, anim(0f), 100f),
        ),
    )

    private fun boneById(bones: List<ResolvedBone>, id: String): ResolvedBone =
        bones.first { it.id == id }

    @Test
    fun fkParentRotationMovesChild() {
        var layer = PuppetOps.enable(imageLayer())
        layer = layer.copy(puppet = twoBonePuppet())
        layer = PuppetOps.setBoneAngle(layer, "bone1", 0.0, 90f)
        val resolved = layer.puppet!!.resolve(0.0)
        assertNotNull(resolved)
        resolved!!
        val parent = boneById(resolved.bones, "bone1")
        val child = boneById(resolved.bones, "bone2")
        // O pai girou 90° (para baixo, y+): a ponta dele — base do filho — foi para (0, 100).
        assertEquals(0f, parent.tip.x, 1e-3f)
        assertEquals(100f, parent.tip.y, 1e-3f)
        assertEquals(0f, child.base.x, 1e-3f)
        assertEquals(100f, child.base.y, 1e-3f)
        // O filho manteve o ângulo local 0, então aponta para baixo também: ponta (0, 200).
        assertEquals(0f, child.tip.x, 1e-3f)
        assertEquals(200f, child.tip.y, 1e-3f)
        // Girar só o filho não move a base dele.
        var layer2 = PuppetOps.enable(imageLayer())
        layer2 = layer2.copy(puppet = twoBonePuppet())
        layer2 = PuppetOps.setBoneAngle(layer2, "bone2", 0.0, 90f)
        val childOnly = layer2.puppet!!.resolve(0.0)!!
        assertEquals(100f, boneById(childOnly.bones, "bone2").base.x, 1e-3f)
        assertEquals(0f, boneById(childOnly.bones, "bone2").base.y, 1e-3f)
        assertEquals(100f, boneById(childOnly.bones, "bone2").tip.x, 1e-3f)
        assertEquals(100f, boneById(childOnly.bones, "bone2").tip.y, 1e-3f)
    }

    @Test
    fun fkChainFollowsParentAngleSum() {
        val puppet = twoBonePuppet()
        val bones = puppet.resolveBones(0.0)
        assertEquals(2, bones.size)
        assertEquals(200f, boneById(bones, "bone2").tip.x, 1e-3f)
        assertEquals(0f, boneById(bones, "bone2").tip.y, 1e-3f)
    }

    @Test
    fun twoBoneIkReachesTargetWithinTolerance() {
        // Alvo (150, 80) a partir da base (0, 0): dentro do alcance (200).
        val angles = solveTwoBoneIk(Vec2(0f, 0f), Vec2(150f, 80f), 100f, 100f)
        val joint = Vec2(
            kotlin.math.cos(Math.toRadians(angles.first.toDouble())).toFloat() * 100f,
            kotlin.math.sin(Math.toRadians(angles.first.toDouble())).toFloat() * 100f,
        )
        val tip = Vec2(
            joint.x + kotlin.math.cos(Math.toRadians(angles.second.toDouble())).toFloat() * 100f,
            joint.y + kotlin.math.sin(Math.toRadians(angles.second.toDouble())).toFloat() * 100f,
        )
        assertEquals(150f, tip.x, 1e-3f)
        assertEquals(80f, tip.y, 1e-3f)
        // Alvo fora do alcance: a cadeia estica na direção dele, sem NaN.
        val far = solveTwoBoneIk(Vec2(0f, 0f), Vec2(500f, 0f), 100f, 100f)
        assertTrue(far.first.isFinite() && far.second.isFinite())
    }

    @Test
    fun ikModeMovesChainToBoundPinTarget() {
        var layer = PuppetOps.enable(imageLayer())
        val pin = PuppetPin("pin1", 200f, 0f, anim(Vec2(-50f, 80f)), boneId = "bone2")
        layer = layer.copy(puppet = twoBonePuppet().copy(kinematics = PuppetKinematics.IK, pins = listOf(pin)))
        val resolved = layer.puppet!!.resolve(0.0)
        assertNotNull(resolved)
        resolved!!
        // A ponta do último osso tem que chegar no alvo (repouso 200,0 + offset -50,80).
        val tip = boneById(resolved.bones, "bone2").tip
        assertEquals(150f, tip.x, 1f)
        assertEquals(80f, tip.y, 1f)
        // E o pin vinculado passa a ter o repouso na ponta resolvida.
        assertEquals(150f, resolved.pins[0].x, 1f)
        assertEquals(80f, resolved.pins[0].y, 1f)
    }

    @Test
    fun applyIkWritesLocalAngles() {
        var layer = PuppetOps.enable(imageLayer())
        layer = layer.copy(puppet = twoBonePuppet())
        layer = PuppetOps.applyIk(layer, "bone2", 0.0, Vec2(150f, 80f))
        val tip = boneById(layer.puppet!!.resolveBones(0.0), "bone2").tip
        assertEquals(150f, tip.x, 1f)
        assertEquals(80f, tip.y, 1f)
        // Os ângulos locais continuam coerentes: o pai não é o último elo, então o dele é o
        // ângulo absoluto do two-bone; o do filho é a diferença para o pai.
        val parentAngle = layer.puppet!!.bones.first { it.id == "bone1" }.angle.at(0.0)
        val childAngle = layer.puppet!!.bones.first { it.id == "bone2" }.angle.at(0.0)
        assertEquals(parentAngle + childAngle, boneById(layer.puppet!!.resolveBones(0.0), "bone2").angleDeg, 1e-3f)
    }

    @Test
    fun addBoneSnapsParentToNearbyTip() {
        var layer = PuppetOps.enable(imageLayer())
        layer = PuppetOps.addBone(layer, Vec2(0f, 0f), Vec2(100f, 0f))
        layer = PuppetOps.addBone(layer, Vec2(100f, 0f), Vec2(200f, 0f))
        val bones = layer.puppet!!.bones
        assertEquals(2, bones.size)
        assertEquals("bone1", bones[1].parentId)
        assertEquals(100f, bones[1].length, 1e-3f)
        // Remover o pai reanexa o filho à raiz e desvincula os pins dele.
        layer = PuppetOps.bindPinToBone(PuppetOps.addPin(layer, Vec2(200f, 0f), 100f), "pin1", "bone2")
        layer = PuppetOps.removeBone(layer, "bone1")
        assertEquals(1, layer.puppet!!.bones.size)
        assertNull(layer.puppet!!.bones[0].parentId)
        assertNull(layer.puppet!!.pins[0].boneId)
    }

    @Test
    fun weightBrushFallsOffWithDistanceAndNormalizes() {
        var layer = PuppetOps.enable(imageLayer())
        layer = layer.copy(puppet = twoBonePuppet())
        val puppet = layer.puppet!!
        val rest = puppet.restGrid(-200f, -200f, 200f, 200f)
        // Centro da grade (0, 0) é o ponto 12 de uma grade 4x4.
        layer = PuppetOps.paintWeight(layer, "bone1", Vec2(0f, 0f), 100f, 1f, rest)
        val weights = layer.puppet!!.weights["bone1"]!!
        assertEquals(1f, weights[12], 1e-4f)
        // Ponto a 100 px (limite do raio): peso zero. Os vizinhos ortogonais do centro estão a
        // 100 px (a grade 4x4 sobre 400 px tem passo 100), então também zeram.
        assertEquals(0f, weights[11], 1e-4f)
        assertEquals(0f, weights[7], 1e-4f)
        // Pintar o segundo osso no mesmo ponto normaliza: a soma fica 1.
        layer = PuppetOps.paintWeight(layer, "bone2", Vec2(0f, 0f), 100f, 1f, rest)
        val w1 = layer.puppet!!.weights["bone1"]!![12]
        val w2 = layer.puppet!!.weights["bone2"]!![12]
        assertEquals(1f, w1 + w2, 1e-4f)
        assertTrue(w1 > 0f && w2 > 0f)
        // Fora do alcance do pincel, nada muda.
        assertEquals(0f, layer.puppet!!.weights["bone1"]!![0], 1e-4f)
    }

    @Test
    fun boneRotationDeformsVerticesByWeight() {
        // Grade 4x4 sobre [-200, 200]; osso horizontal (0,0)->(200,0) girado 90°.
        val bone = PuppetBone("bone1", "Osso 1", null, 0f, 0f, anim(90f), 200f)
        val puppet = Puppet(bones = listOf(bone))
        val resolved = puppet.resolve(0.0)
        assertNotNull(resolved)
        resolved!!
        assertTrue(resolved.autoWeights)
        val out = PuppetDeform.deform(-200f, -200f, 200f, 200f, resolved)
        // Vértice (200, 0) — índice da linha 2, coluna 4 — segue o osso: vai para (0, 200).
        val i = (2 * 5 + 4) * 2
        assertEquals(0f, out[i], 1e-3f)
        assertEquals(200f, out[i + 1], 1e-3f)
        // Vértice (-200, 0) está longe do segmento, mas ainda é o osso mais próximo (só há um):
        // pesos automáticos dão 1 a ele também — ele gira em torno da base (0,0) para (0,-200).
        val j = (2 * 5 + 0) * 2
        assertEquals(0f, out[j], 1e-3f)
        assertEquals(-200f, out[j + 1], 1e-3f)
    }

    @Test
    fun paintedWeightsLimitBoneInfluence() {
        val bone = PuppetBone("bone1", "Osso 1", null, 0f, 0f, anim(90f), 200f)
        val puppet = Puppet(bones = listOf(bone), weights = mapOf("bone1" to List(25) { 0f }))
        val resolved = puppet.resolve(0.0)
        assertNotNull(resolved)
        resolved!!
        assertEquals(0f, resolved.boneWeights["bone1"]!![12], 1e-4f)
        val out = PuppetDeform.deform(-200f, -200f, 200f, 200f, resolved)
        // Peso zero em toda a grade: o vértice central não se move.
        val i = (2 * 5 + 2) * 2
        assertEquals(0f, out[i], 1e-3f)
        assertEquals(0f, out[i + 1], 1e-3f)
    }

    @Test
    fun bonesRoundTripThroughKnsprojJson() {
        val project = Factory.newProject("t", 1080, 1920, 30.0, 10.0, Color.BLACK, null, "test")
        val asset = Asset("asset1", AssetType.IMAGE, "assets/panel.png", "panel.png", width = 800, height = 600)
        var layer = Factory.image(project, 0.0, asset, "img")
        layer = PuppetOps.enable(layer)
        layer = PuppetOps.addBone(layer, Vec2(0f, 0f), Vec2(100f, 0f))
        layer = PuppetOps.addBone(layer, Vec2(100f, 0f), Vec2(200f, 0f))
        layer = PuppetOps.setBoneAngle(layer, "bone1", 0.0, 30f)
        layer = PuppetOps.setKinematics(layer, PuppetKinematics.IK)
        layer = PuppetOps.addPin(layer, Vec2(200f, 0f), 100f)
        layer = PuppetOps.bindPinToBone(layer, "pin1", "bone2")
        layer = PuppetOps.paintWeight(layer, "bone1", Vec2(0f, 0f), 100f, 1f, layer.puppet!!.restGrid(-200f, -200f, 200f, 200f))
        val text = dev.kinesis.core.format.KnsprojJson.encode(project.copy(layers = listOf(layer)))
        val back = dev.kinesis.core.format.KnsprojJson.decode(text)
        assertEquals(dev.kinesis.core.model.FORMAT_VERSION, back.formatVersion)
        val restored = back.layers[0].puppet
        assertNotNull(restored)
        restored!!
        assertEquals(layer.puppet, restored)
        assertEquals(2, restored.bones.size)
        assertEquals(PuppetKinematics.IK, restored.kinematics)
        assertEquals("bone2", restored.pins[0].boneId)
        assertEquals(1f, restored.weights["bone1"]!![12], 1e-4f)
        // Um documento v13 (sem ossos) migra para v15 sem mudar nada.
        val v13 = text.replace("\"formatVersion\": ${dev.kinesis.core.model.FORMAT_VERSION}", "\"formatVersion\": 13")
        val migrated = dev.kinesis.core.format.KnsprojJson.decode(v13)
        assertEquals(dev.kinesis.core.model.FORMAT_VERSION, migrated.formatVersion)
        assertEquals(layer.puppet, migrated.layers[0].puppet)
    }

    @Test
    fun noBoneMotionResolvesToNull() {
        assertNull(twoBonePuppet().resolve(0.0))
        assertNull(Puppet(bones = listOf(PuppetBone("bone1", "Osso 1", null, 0f, 0f, anim(0f), 100f))).resolve(0.0))
    }

    @Test
    fun chainToStopsAtRoot() {
        val puppet = twoBonePuppet()
        val chain = puppet.chainTo(puppet.bones[1])
        assertEquals(listOf("bone1", "bone2"), chain.map { it.id })
        assertEquals(1, puppet.chainTo(puppet.bones[0]).size)
        // Distância do ponto à ponta: o osso mais próximo do vértice (200, 0) é o bone2.
        val bones = puppet.resolveBones(0.0)
        assertEquals("bone2", PuppetDeform.nearestBone(Vec2(190f, 10f), bones))
        assertEquals("bone1", PuppetDeform.nearestBone(Vec2(10f, 0f), bones))
        assertEquals(hypot(0f, 0f), 0f, 1e-4f)
    }
}
