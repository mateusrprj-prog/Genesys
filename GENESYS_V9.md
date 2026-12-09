# Genesys V9 — Keyframes dos pins visíveis + curva nos pins + importação de PSD + Puppet Pro parte 3

Base: V8 (HEAD `b236b71`, build verde run #26). Nada subiu ao GitHub: 7 commits
locais no stage, árvore limpa. Para aprovar e subir, é só `git push` a partir daqui.

## Motivo (o teste do WIZE na V8)

WIZE testou a V8 no Poco e disse que foi "mais ou menos": o Puppet funciona, mas
(1) não dava para ver os keyframes colocados em cada pin — "fica complicado de
animar corretamente"; (2) faltava a opção de curva (easing) nos keyframes dos
pins. Ele pediu a próxima atualização planejada + essa correção, e também permitir
importar PSD (ele tinha acabado de receber o PSD da Hiyori e lembrou que o
Genesys não abre PSD). A próxima parte planejada do Puppet Pro era a parte 3.

## Frente A — Keyframes dos pins visíveis

**Causa raiz (confirmada no código):** o deslocamento do pin é um `AnimVec2` com
keyframes, mas os canais do Puppet não estavam no `mapAnimatables` — a timeline,
a navegação de keyframes e o editor de curva não os enxergavam. Os keyframes só
existiam via botão, invisíveis (limitação registrada da V7/V8).

**O que mudou:**
1. `Layer.mapAnimatables` (`AnimTraversal.kt`) agora mapeia também os
   deslocamentos dos pins, os deslocamentos da grade e os ângulos dos ossos.
   Com isso `keyframeTimes()` — que a `Timeline.kt` já usava para desenhar os
   losangos — passa a incluir os keyframes do Puppet automaticamente. Efeito
   colateral correto: trim/split deslocam os keyframes dos pins junto com a
   camada, e arrastar um losango na timeline move o keyframe do pin.
2. `PinControls` ganhou `PinKeyframeList`: uma linha por keyframe com tempo
   (`1.25 s`), deslocamento (`x 12.0, y −5.0`) e easing do segmento. Tocar na
   linha move o playhead até o keyframe.
3. Cada linha tem ícones de curva, duplicar (no playhead, mesmo valor e
   easing) e excluir; um botão abaixo move o keyframe selecionado para o
   playhead. Ops puras novas em `PuppetOps` (`removePinKeyframe`,
   `duplicatePinKeyframe`, `movePinKeyframe`, `setPinEasing`) + métodos no
   ViewModel — cada um 1 undo. Excluir o último keyframe deixa a propriedade
   estática com o valor amostrado (comportamento padrão do `KeyframeOps`).

## Frente B — Curva (easing) nos keyframes dos pins

**O que mudou:**
1. `LayerProps.puppetProps(layer)` cria um `AnimProp` por canal —
   `puppet.pin.<id>.offset` (Vec2), `puppet.bone.<id>.angle` (Float),
   `puppet.grid.<i>.offset` (Vec2) — resolvido por id em `find()`/`all()`. O
   `CurveTarget` do painel abre o `CurveEditorPanel` e o `GraphEditorPanel`
   existentes sobre esses props (curvas X/Y, handles de Bézier, modo Speed,
   copiar/colar curva, "suavizar tudo", copiar/colar keyframes). Os props
   **não** entraram em `sections()`: o painel de propriedades não ganha linhas
   de pin (o Puppet continua sendo a casa dos pins). Bônus no mesmo mecanismo:
   ossos e pontos da grade também ganharam lente (e botão de curva em
   `BoneControls`).
2. O botão de curva (ícone de gráfico) em `PinControls` e em cada linha da
   lista abre o editor de curva existente no segmento daquele keyframe
   (presets nomeados, Bézier, curvas salvas, copiar/colar, aplicar a todos).
   Não foi criado um segundo seletor inline — seria duplicar a UI existente.
3. Atualização ao vivo durante o arraste, herdada: `CurveEditors` já chama
   `onEasing` a cada movimento com `coalesceKey` e `onEasingEnd` →
   `endGesture()`; como os props de pin passam pelo mesmo `vm.setEasing`,
   1 arraste = 1 undo, igual à correção da V2.
4. 9 strings novas em `values/` e `values-pt/`.

## Frente C — Importação de PSD

**O que mudou:**
1. Leitor PSD mínimo em Kotlin no core
   (`core/.../core/psd/PsdReader.kt`, 490 linhas, puro Kotlin, sem biblioteca
   externa): header (`8BPS`, versão 1, canais, altura/largura, profundidade,
   modo de cor), seção Layer and Mask Information com registros de camadas
   (retângulo, canais com id/tamanho, `8BIM`, blend mode, opacidade 0–255,
   flags), divisores `lsct` (grupos), nomes `luni` (UTF-16BE, com precedência
   sobre o Pascal), dados de canal com compressão 0 (raw) e 1 (PackBits RLE).
   Suporte: 8-bit, RGB/RGBA (3–4 canais, alfa no canal −1), opacidade,
   visibilidade e blend normal/multiply/screen/add (outros caem para normal
   com aviso). Rejeita com `PsdFormatException` legível: não-PSD, PSB,
   16/32-bit, CMYK/outros modos, ZIP (2/3), truncado, canvas > 32 MP.
   Decodificação com cuidado de memória: linha a linha, só uma linha vive por
   vez — sem carregar todas as camadas em bitmap ao mesmo tempo.
2. Importação (`app/.../editor/data/PsdImport.kt`): lê o `.psd` (limite
   256 MB), decodifica cada camada para um PNG **em tamanho cheio do canvas**
   em `assets/` (Bitmap criado, preenchido linha a linha, comprimido e
   reciclado antes da próxima camada), cria um `Asset` por camada e monta as
   camadas. **Grupos do PSD viram `LayerType.GROUP`** (aninhados, com
   opacidade/visibilidade do grupo); ordem de empilhamento preservada.
   **Camadas invisíveis são importadas como ocultas** (`visible=false`, nada
   é perdido). Opacidade preservada como opacidade da camada. Camadas
   vazias/fora do canvas são puladas com aviso; se o decode falhar no meio,
   os PNGs já escritos são apagados e o projeto não é tocado. Formato
   `.knsproj` não precisou mudar para esta frente — as camadas importadas são
   camadas de imagem normais.
3. UI: `AddAction.PSD` (`Panels.kt`); item "Importar PSD" na aba Mídia do
   `AddMenu` e na seção Mídia do `AddSheet`; launcher `OpenDocument` em
   `EditorScreen` (mimes `image/vnd.adobe.photoshop`,
   `application/x-photoshop`, `application/octet-stream`);
   `EditorViewModel.importPsd(uri)` — roda em IO, aplica assets+camadas em
   **um único passo de undo**, seleciona a camada do topo, notifica resumo
   (`"PSD importado: N camadas em M grupos"`) + até 3 avisos, e erro legível
   se o PSD for inválido. Strings em `values/` e `values-pt/`.
4. Validação com o PSD real da Hiyori (2976×4175, ~90 camadas em grupos —
   arquivo de teste em `/tmp`, **nunca commitado no repo**): espelho Python
   `tools/psd_mirror.py` com o mesmo algoritmo do Kotlin — estrutura idêntica
   ao `psd-tools`: **87 registros, 57 camadas, 15 grupos**,
   nomes/grupos/ordem/opacidade/visibilidade iguais; **8/8 camadas amostradas
   byte-idênticas em RGBA** (incluindo RLE).

## Frente D — Puppet Pro parte 3

### Morph Targets (expressões faciais e transições de forma)
- **Modelo** (`Puppet.kt`): `PuppetMorph` — `id`, `name`, `gridOffsets`
  (lista de `Vec2` no tamanho da grade), `pinOffsets` (map pinId → `Vec2`,
  só os ≠ 0), `weight: AnimFloat` (0..1). `Puppet.morphs`, `morphById()`.
- **Mistura**: em `Puppet.resolve`, cada morph soma a diferença entre a pose
  capturada e a base, ponderada pelo peso — peso 1 reproduz a pose capturada, sem
  somar em dobro; vários morphs somam as suas diferenças. Pins de rigidez nunca entram (nem na
  captura).
- **Ops** (`PuppetOps.kt`): `captureMorph` (grade + pins no instante `t`,
  peso nasce em **0**), `removeMorph`, `renameMorph`, `setMorphWeight` /
  `toggleMorphKeyframe` / `clearMorphKeyframes`, `updateMorph`. `removePin`
  apaga a entrada do pin nos morphs; `setGridSize` reamostra os
  `gridOffsets` dos morphs junto com pesos/grade.
- **Canal animável** (mesma regra de ouro da frente A):
  `puppet.morph.<id>.weight` em `puppetProps` + `mapAnimatables` — timeline,
  navegação de keyframes, editor de curva e GraphEditor veem o peso de graça.
- **UI**: novo modo `MORPHS` no painel (chips de modo + chips de morph),
  botão "Capturar pose atual como morph" e `MorphControls` (renomear — grava
  ao perder o foco; slider de peso 0–100% com keyframe + curva; excluir).
- **Decisão documentada** (corrigida na rodada 2 de conserto): o morph guarda a pose absoluta
  e o resolve mistura `peso × (pose capturada − base)` — peso 1 reproduz a pose
  capturada, sem dobrar por cima da base. O peso nasce em 0; o fluxo típico é
  capturar → zerar a base → dirigir pelo peso. Isso está no hint da UI e em `docs/knsproj.md`.

### Spring Bones (movimentos secundários com elasticidade)
- **Modelo**: `PuppetSpring(stiffness = 30, damping = 6)` (faixas 1..200 e
  0..40) e `PuppetBone.spring: PuppetSpring? = null` (null = osso rígido,
  comportamento antigo).
- **Simulação** (`Puppet.springAngle`): oscilador amortecido
  `x'' = k·(alvo − x) − c·x'` perseguindo o ângulo keyframado, Euler
  semi-implícito em passos fixos de 1/120 s desde t = 0, repouso no ângulo
  keyframado em 0. **Determinística em função de t e dos keyframes** — preview
  e export avaliam a mesma função, sem estado entre quadros. `resolveBones`
  usa o ângulo efetivo (calculado uma vez por resolve). **Não há simulação em
  tempo real com estado no preview** — é avaliação procedural por tempo +
  bake: o efeito visual é o mesmo (o preview reavalia `resolve(t)` a cada
  quadro), mas não há "física ao vivo" interativa.
- **Bake** (`PuppetOps.bakeSpring`): amostra o ângulo simulado a cada quadro
  de `from` a `to` (fps da composição), grava keyframes com easing linear e
  **desliga a mola** — depois do bake os keyframes são a verdade e dá para
  ajustar à mão. O último keyframe, em `to`, é o alvo keyframado (não a amostra
  da mola, que ainda está perseguindo o alvo): o osso termina exatamente na pose
  keyframada. É o que o documento estratégico pede ("converter a simulação
  em keyframes").
- **UI**: seção de mola em `BoneControls` (switch liga/desliga, sliders de
  rigidez/amortecimento com 1 arraste = 1 undo, botão "Converter mola em
  keyframes"). VM: `puppetSetSpring`, `puppetSetSpringStiffness/Damping`,
  `puppetBakeSpring`.

### Overlap Control (ordem de sobreposição)
- **Modelo**: `PuppetPin.priority: Int = 0` (−5..5) e `depth: Float = 0f`;
  `ResolvedPin.priority`.
- **Mistura** (`PuppetDeform.pinDisplacement`): peso do pin × 2^priority —
  onde dois pins se sobrepõem, o de maior prioridade domina a média
  ponderada. Com todos em 0 o fator é 1: **comportamento antigo intacto**.
- **UI**: em `PinControls`, subir/descer prioridade (botões ↑/↓ com o valor
  no meio) + slider de profundidade (−500..500 px, limite ±2000).
- **Honestidade documentada** (código, strings, docs): a malha é um único
  draw — **não há reordenação de triângulos**; a "ordem" só decide qual
  deslocamento vence na mistura. O `depth` é **guardado, não consumido** pelo
  caminho 2D (o Puppet só se aplica a camadas 2D); é um valor reservado para
  camadas 3D futuras.

## Persistência v14 → v15

`FORMAT_VERSION` 14 → 15; migração `v14ToV15` é no-op (só campos opcionais
novos: `morphs`, `spring` no osso, `priority`/`depth` no pin). Projetos
antigos abrem normal. Atualizados de forma consistente:
`schema/knsproj-v15.schema.json` (novo; o v14 fica), `RegistryArtifactsTest`
(`buildSchemaV15` + teste `schemaV15`), `tools/knsproj` (CLI + migração
Python), `tools/tests/fixtures/full-kotlin.json`, testes que fixavam v14,
`docs/knsproj.md` (tabela 5.14 + histórico) e a skill knsproj (zip
regenerado, `python3 tools/pack_skill.py --check` → up to date).

## Testes

- Python: **68/68 OK** (`python3 -m unittest discover -s tools/tests`) —
  baseline 59/59 + 2 novos (`FormatV15Tests`: migração v14→v15 sem mudança,
  morph/spring/priority válidos contra o schema v15) + 7 novos do PSD
  (`test_psd_mirror.py`: fixture + Hiyori).
- Kotlin (novos, **não foi possível rodar na VM — sem JDK/SDK, só o CI
  valida**): `PuppetPinKeyframesTest` (12 testes: keyframes do pin/grade/osso
  em `keyframeTimes()`, remover/duplicar/mover keyframe, easing moldando a
  interpolação, round-trip do lens do pin), `PuppetPart3Test` (13 testes:
  captura, mistura por peso, soma de 2 morphs, mola com lag/assentamento/
  determinismo, bake com 31 keyframes e mola desligada, prioridade 0 = média
  antiga, prioridade 5 domina, round-trip v15 + migração v14),
  `PsdReaderTest` (8 testes: estrutura/grupos/ordem, propriedades, pixels
  decodificados, rejeições de não-PSD/16-bit/CMYK/truncado, PackBits) +
  fixture sintético `core/src/test/resources/psd/sample.psd` gerado por
  `tools/make_psd_fixture.py` (grupo com Base RAW / Meio RLE opacidade 128
  blend multiply / Oculta invisível / Topo RLE opacidade 200).
- Verificação independente do coordenador sobre o merge final: cherry-pick
  dos 2 commits do PSD aplicado limpo, sem conflitos; `strings.xml` 864
  strings em cada locale, sem duplicadas; chaves/parênteses balanceados nos
  7 arquivos Kotlin principais; sem marcadores de conflito; Hiyori 7/7 OK no
  teste espelho.

## Limitações honestas / o que pode falhar no Poco

- **Compilação Kotlin não validada localmente** — o CI dirá. Pontos de maior
  risco, já revisados à mão: `LayerProps.puppetProps` (lambdas capturando a
  variável do `for`), `PinKeyframeList` (Compose), o `CurveTarget` com prop
  id `puppet.pin.<id>.offset`, e o `PsdReader` (parser manual, sem JDK para
  testar o JUnit).
- Curva só editável com ≥ 2 keyframes (e só no segmento que tem um próximo
  keyframe): mesma regra de todas as outras propriedades — o botão de curva
  fica desabilitado com 0–1 keyframe. O último keyframe não tem segmento de
  saída para editar.
- O losango da timeline não diz de qual pin é — é agregado por instante, como
  já era para as outras propriedades. A distinção por pin está na lista do
  painel.
- "+ ◆" (KeyframeNav.toggle) agora inclui canais Puppet: com um pin animado,
  o botão adiciona keyframe no pin junto com as outras propriedades.
- Grade no GraphEditor por índice: se a grade for redimensionada, o prop
  `puppet.grid.<i>.offset` passa a apontar para outro ponto físico (mesma
  fragilidade dos índices de efeitos). Pins, ossos e morphs usam id estável.
- Pin de rigidez pode receber keyframes pela lista, mas eles não deformam
  nada (o resolve zera o offset).
- PSD: só 8-bit RGB/RGBA, compressão raw/RLE. 16/32-bit, CMYK, Lab, PSB, ZIP
  (2/3) e camadas de ajuste/texto/shape/smart object são rejeitados ou
  ignorados (só camadas de pixel viram camadas; máscaras de camada, layer
  effects, clipping e `pixel_data_irrelevant` não são tratados). Blend modes:
  só normal/multiply/screen/add; o resto vira normal com aviso. Cada PNG é
  full-canvas — na Hiyori são 57 PNGs de 2976×4175 (a maioria transparente,
  comprime bem, mas o projeto cresce). Grupos vazios são descartados com
  aviso; a camada de fundo (Background) não existe como registro e não é
  importada separadamente.
- Mola: custo O(t·120) por `resolve` — a simulação recomeça do zero a cada
  quadro; 10 s de timeline = 1200 passos por osso com mola (barato em float),
  mas camadas longas (60 s+) com vários ossos com mola podem pesar no
  preview/export. Se ficar lento, o bake resolve (vira keyframes). Bake de
  camada longa gera 1 keyframe por quadro (10 s a 30 fps = 301 keyframes por
  osso) — o arquivo cresce e a lista de keyframes do osso fica longa.
- Morph: a captura é um snapshot estático — não segue edições posteriores nos
  pins (é uma pose, não um vínculo vivo). Se o usuário mudar a grade depois,
  o morph capturado não acompanha (só é reamostrado na troca de tamanho da
  grade). Morphs não movem o alvo do IK (o alvo usa só `pin.offset`). Em modo
  IK, o two-bone reescreve os dois últimos elos e vence a mola neles.
- Overlap `depth` não faz nada visível hoje (só guardado); sem controle de
  polo no IK (pré-existente).

## Como testar no Poco

**Keyframes dos pins + curva:**
1. Projeto, camada de imagem → Puppet → editar no preview, adicionar 2 pins,
   arrastar cada um em tempos diferentes (botão ◆ em 2 tempos por pin).
2. **Timeline:** losangos brancos aparecem nos tempos dos keyframes dos pins;
   arrastar um losango move o keyframe (desfaz com 1 undo).
3. **Painel Puppet → Pins:** abaixo dos controles do pin, a lista "Keyframes"
   mostra tempo, x/y e easing; tocar numa linha move o playhead; lixeira
   exclui; ícone de cópia duplica no playhead; "Mover keyframe selecionado
   para o playhead" move o selecionado.
4. **Curva:** ícone de gráfico na linha do keyframe ou ao lado do ◆ abre o
   editor de curva (presets, arrastar handles ao vivo); botão "Gráfico" abre o
   GraphEditor com as curvas X/Y do pin.
5. **Ossos:** na aba Ossos, o botão de gráfico abre a curva do ângulo do osso.
6. **Regressão:** projeto v14 antigo abre normal; desfazer/refazer continua 1
   passo por gesto.

**PSD:**
1. Abrir um projeto e tocar em **+ → Mídia → Importar PSD**.
2. Escolher o `Hiyori-Momose-PSD.psd` (está em `~/workspace/your_files/`).
3. Esperado: aviso "PSD importado: 57 camadas em 15 grupos"; na timeline,
   15 grupos (ex.: `*後ろ髪`, `*目` com `*目玉` dentro) e 57 camadas de imagem
   na ordem certa, cada uma full-canvas; a personagem aparece montada igual
   ao original; mexer na opacidade/visibilidade de um grupo ou camada deve
   refletir no preview.
4. Se aparecer "Não foi possível importar o PSD: …", anotar a mensagem exata
   — ela diz o motivo (ex.: 16-bit, CMYK, PSB).

**Morph:**
1. Camada com Puppet → arraste um pin e um ponto da grade → aba Morphs →
   "Capturar pose atual como morph" → suba o slider de peso: a pose volta (zerar
   a base antes é opcional — o morph já desconta a base).
2. Toque no ◆ para keyframar o peso em 0 e depois em 1: a expressão anima.
3. Renomeie tocando no nome e saindo do campo.

**Spring:**
1. Aba Ossos → crie um osso, keyframe o ângulo (◆ em 0°, arraste para 60° em
   1 s) → ligue "Osso com mola" → dê play: o osso deve balançar/ultrapassar e
   assentar, não seguir seco.
2. Mexa em rigidez (maior = mais duro) e amortecimento (0 = balança muito).
3. "Converter mola em keyframes": o switch da mola some e o ângulo passa a
   ter 1 keyframe por quadro, editável à mão.

**Overlap:**
1. Dois pins no mesmo lugar com offsets opostos → suba a prioridade de um: a
   região deve puxar para o deslocamento dele. Volte a 0: volta à média.

## Arquivos

- Frentes A+B: `core/.../edit/AnimTraversal.kt`, `KeyframeNav.kt`,
  `Props.kt`, `PuppetOps.kt` + novo `PuppetPinKeyframesTest.kt`;
  `app/.../ui/editor/EditorViewModel.kt`, `Labels.kt`, `LayerEditor.kt`,
  `PuppetPanel.kt`, `values/strings.xml`, `values-pt/strings.xml`.
- Frente C: `core/.../core/psd/PsdReader.kt` (novo) +
  `core/.../PsdReaderTest.kt` (novo) + `core/src/test/resources/psd/
  sample.psd` (novo); `app/.../editor/data/PsdImport.kt` (novo);
  `app/.../ui/editor/AddMenu.kt`, `EditorScreen.kt`, `Panels.kt`,
  `EditorViewModel.kt`, `values/strings.xml`, `values-pt/strings.xml`;
  `tools/make_psd_fixture.py`, `tools/psd_mirror.py`,
  `tools/tests/test_psd_mirror.py` (novos).
- Frente D: `core/.../model/Puppet.kt`, `core/.../edit/PuppetOps.kt`,
  `Props.kt`, `AnimTraversal.kt`, `app/.../ui/editor/PuppetPanel.kt`,
  `EditorViewModel.kt`, `Labels.kt`, `values/strings.xml`,
  `values-pt/strings.xml`, `Project.kt`, `format/KnsprojJson.kt`,
  `RegistryArtifactsTest.kt`, `schema/knsproj-v15.schema.json` (novo),
  `tools/knsproj/`, `tools/tests/`, `docs/knsproj.md`,
  `.claude/skills/knsproj/` (SKILL.md + zip) + novo `PuppetPart3Test.kt`.
- Este documento: `GENESYS_V9.md`.
