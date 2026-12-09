# Genesys V8 — Puppet Pro parte 2 (Bone Rigging + IK/FK + Weight Paint) + correção do painel Puppet

Base: V7 (HEAD `9ed77ef`, build verde run #20). Nada subiu ao GitHub: 4 commits locais
no stage, árvore limpa. Para aprovar e subir, é só `git push` a partir daqui.

## Parte A — correção do painel Puppet (a reclamação do WIZE)

**Causa raiz (confirmada no código):** o painel do Puppet era um `Column` não rolável
com `Spacer(weight(1f))` dentro de um sheet de 32% da tela (`EditorScreen.kt`, altura
`boxMaxHeight * 0.32f`). Em modo Pins com um pin selecionado o conteúdo (título, linha
de edição, chips de modo, chips de pin, switch de rigidez, slider de raio, linha de
keyframe, remover) é mais alto que 32% menos a alça de 28 dp — o fundo era espremido e
cortado pela barra inferior. O Puppet em si funcionava; só não dava para mexer nos
controles de baixo.

**Correção (duas, como pedido):**
1. `PuppetPage` agora é rolável, no padrão das outras páginas (`ScrollPage` em
   `LayerEditor.kt`: `verticalScroll` + 32 dp de padding inferior). O `Spacer(weight(1f))`
   saiu; o botão "Remover" fica no fim do conteúdo rolável. Nada fica cortado sem poder
   rolar.
2. Enquanto `vm.puppetEditingId != null`, o sheet cresce para **58%** da tela, igual ao
   editor de curva: mesmo teto (deixa ao menos 180 dp de preview visível) e mesmo mínimo
   de 160 dp. Os outros modos continuam com 32%, e a curva continua como está.

## Parte B — Puppet Pro parte 2

**Ossos** (`core/.../model/Puppet.kt`, `edit/PuppetOps.kt`): `PuppetBone` com `id`,
`name`, `parentId` (null = raiz), base de repouso (`baseX`/`baseY`), `angle` animável
(`AnimFloat`, graus, 0 = +X) e `length`. A base resolvida de um filho é a ponta
resolvida do pai. Criar um osso é dois toques no preview (base, depois ponta); a base
sobre a ponta de outro osso (até 80 px) já nasce filha dele. Remover um osso reanexa
os filhos ao avô e desvincula os pins dele e dos descendentes reanexados. `restAngle`
é o ângulo local da pose de bind (a direção do osso quando criado): ele é guardado
separado de `angle` de propósito — girar o osso (FK/IK) nunca move a bind, e a
deformação é a diferença entre o ângulo atual e este.

**FK/IK** (`PuppetKinematics`, por Puppet): FK gira osso por osso (slider de ângulo no
painel, arraste no corpo ou na ponta no preview). IK resolve a cadeia pelo two-bone
analítico (`solveTwoBoneIk`): o alvo é a ponta de repouso do último osso + o offset do
pin vinculado a ele, ou o ponto arrastado no preview (`PuppetOps.applyIk` escreve os
ângulos locais dos dois últimos elos). **Limitação documentada:** cadeias com mais de
2 ossos usam o two-bone só nos dois últimos elos; o resto segue por FK. O cotovelo
cai sempre para o mesmo lado.

**Weight paint** (`Puppet.weights`: boneId → lista de pesos 0..1 por ponto de controle):
pincel com tamanho e força, pintando por arraste no preview, com queda suave
`(1 − (d/r)²)²` e normalização por ponto (soma no máximo 1; 0 = segue pins/grade). No
overlay, em modo Pesos, os pontos ganham o mapa de calor azul → vermelho do osso
selecionado. **Sem nada pintado, cada vértice segue o osso mais próximo (peso 1)** —
o rig funciona sem pintar nada; pintar passa aquele ponto a usar só os pesos pintados.

**Integração na deformação:** `Puppet.resolve` amostra a cadeia FK (+ IK), recalcula
o repouso dos pins vinculados para a ponta do osso e normaliza os pesos;
`PuppetDeform.deform` soma o deslocamento dos ossos (rotação em torno da base de
repouso, pelo ângulo desde a pose de bind, transladada para a base resolvida) ao
deslocamento da grade e dos pins. O caminho rápido continua: `resolve` devolve `null`
quando não há movimento nenhum. Preview e export veem o mesmo resultado — tudo passa
por `resolve` (`SceneEvaluator.kt:180`) e `PuppetDeform.deform` (`Compositor.kt`),
sem lógica duplicada no render.

**UI** (`PuppetPanel.kt`): modos PINS / GRADE / OSSOS / PESOS nos `ChoiceChips`
existentes. Ossos: chips de osso, alternância FK/IK, slider de ângulo com keyframe,
vincular/desvincular pin selecionado, remover osso. Pesos: chips de osso, sliders de
tamanho e força do pincel. Overlay: desenha ossos (linhas + juntas, selecionado em
destaque), marca a base pendente do osso sendo criado, e o mapa de calor. Um arraste
= um undo (coalesceKey + `endGesture`), como nos pins.

**ViewModel:** `puppetSelectedBone`, `puppetBrushRadius`/`puppetBrushStrength` e
`puppetAddBone`, `puppetRemoveBone`, `puppetSetBoneAngle` (+ toggle/clear de keyframe),
`puppetSetKinematics`, `puppetSetBoneParent`, `puppetBindPinToBone`, `puppetApplyIk`,
`puppetPaintWeight` — todos seguindo o padrão `PuppetOps` + `updateLayer`.

## Persistência v13 → v14

`FORMAT_VERSION` 13 → 14; migração `v13ToV14` é no-op (só campos opcionais novos:
`bones`, `kinematics`, `weights`, `boneId` no pin). Projetos antigos abrem normal.
Atualizados de forma consistente: `schema/knsproj-v14.schema.json` (novo; o v13 fica),
`RegistryArtifactsTest` (`buildSchemaV14` + teste `schemaV14`), `tools/knsproj`
(CLI + migração Python), `tools/tests/fixtures/full-kotlin.json`, testes que fixavam
o schema v13 (`EffectsTest`, `ExpressionSceneTest`, `PuppetTest`), `docs/knsproj.md`
(seção 5.14 + histórico) e a skill knsproj (zip regenerado,
`python3 tools/pack_skill.py --check` → up to date).

## Testes

- Python: **59/59 OK** (`python3 -m unittest discover -s tools/tests`) — baseline
  57/57 + 2 novos (`FormatV14Tests`: migração v13→v14 sem mudança, ossos válidos
  contra o schema v14).
- Kotlin: `PuppetBonesTest` novo (11 testes: cadeia FK, two-bone IK alcançando o
  alvo, IK via pin vinculado, `applyIk` escrevendo ângulos locais, snap de pai na
  criação/remoção, queda do pincel + normalização, deformação por osso com pesos
  automáticos vs. pintados, round-trip v14, migração v13→v14). **Não foi possível
  rodar os testes Kotlin na VM (sem JDK/SDK — só o CI valida a compilação).**
  Revisão extra feita à mão: sem desestruturação aninhada com `_`, imports
  conferidos, `ResolvedPuppet` posicional nos testes antigos continua válido
  (novos campos têm default), assinatura de `PuppetDeform.deform` inalterada.

## Limitações honestas / o que ficou para a parte 3

- IK é two-bone e o cotovelo cai sempre para o mesmo lado (sem controle de polo).
- Não há IK por arraste de pin vinculado sem offset: o alvo do IK é o offset do pin;
  arrastar a ponta no preview usa `applyIk` direto, não o pin.
- Pesos automáticos (sem pintura) dão peso 1 ao osso mais próximo — vértices entre
  dois ossos não misturam influência até serem pintados.
- Sem Morph Targets, Spring Bones e Overlap Control (parte 3, como combinado).
- A compilação Kotlin só será validada pelo CI após o push — se quebrar, o erro
  estará no log do GitHub Actions, como nas rodadas da V7.

## Arquivos

- `app/.../ui/editor/PuppetPanel.kt` (painel rolável + modos Ossos/Pesos + overlay)
- `app/.../ui/editor/EditorScreen.kt` (sheet 58% com Puppet editando)
- `app/.../ui/editor/EditorViewModel.kt` (métodos puppet de ossos/peso)
- `app/src/main/res/values/strings.xml`, `values-pt/strings.xml` (19 strings novas)
- `core/.../model/Puppet.kt` (ossos, IK, pesos, deformação)
- `core/.../edit/PuppetOps.kt` (ops puras de ossos/peso/IK)
- `core/src/test/kotlin/dev/kinesis/core/PuppetBonesTest.kt` (novo)
- Persistência: `Project.kt`, `KnsprojJson.kt`, `RegistryArtifactsTest.kt`,
  `schema/knsproj-v14.schema.json`, `tools/knsproj/`, `tools/tests/`,
  `docs/knsproj.md`, `.claude/skills/knsproj/` (SKILL.md + zip)
