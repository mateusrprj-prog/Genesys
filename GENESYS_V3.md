# Genesys V3 — Passada de UI/UX modelada no Aurea

Data: 08/12/2026. Base: `mateusrprj-prog/Genesys`, HEAD `3c84ac1e` (V2 toda verde).
Origem: feedback direto do WIZE com 10 vídeos de tela + 7 fotos comparando o Genesys com o Aurea
(editor de referência). Objetivo: nada escondido — ferramentas visíveis, com nome, sem rolar para
achar, sem textos cortados.

## O que mudou

### 1. Preview da camada selecionada não encolhe mais
Causa raiz (por leitura em `EditorScreen.kt`): o `Viewport` não isola a camada nem dá zoom-out —
ele faz `fit` da composição. O encolhimento vinha do editor: todo toque num clipe abria o painel
dockado (36% da tela). Agora o 1º toque só seleciona (preview intacto); o painel abre por
demanda — 2º toque no clipe, toque no nome da camada no topo, ou após adicionar efeito. Painel
dockado 0,36f → 0,32f; mínimo do preview 120 → 180 dp.

### 2. Uma barra só embaixo — tudo no "+"
Removida a chamada a `SelectionActions` da `EditorScreen` (a "segunda barra"). A `ShortcutBar` é
sempre a mesma, e o painel docka acima dela quando aberto. As ações da camada vivem no painel da
camada (item 3). O composable `SelectionActions` foi mantido em `EditorChrome.kt` (hoje sem
chamador). Transporte inalterado.

### 3. Painel da camada — tudo visível, com nome
- Fileira de ações rápidas agora com ícone + nome embaixo (Speed, Trim start, Split, Trim end,
  Mute/Unmute) — antes era só-ícone.
- Grade com ícones menores e rótulos de até 2 linhas: nenhum rótulo corta ("Motion & transform",
  "Border & shadow" cabem), nenhuma ferramenta exige rolagem horizontal.
- Altura total ≈ 244 dp, dentro dos ~252 dp do painel; rolagem vertical continua como reserva.

### 4. Nomes de camada nunca truncados no começo
- O nome que o provedor Android reporta para arquivos recebidos de outro app às vezes é um
  hash (`file_<32 hex>.png`) — nenhum código do repo gera isso, e o nome original já era
  guardado em `Asset.name`. A limpeza acontece na exibição: `layerDisplayName()` (novo,
  `ui/editor/LayerNames.kt`) tira o prefixo `file_<hash>`, usa o nome original, e cai para um
  nome amigável por tipo ("Image", "Video", "3D Object"…) quando só sobra o hash.
- Onde ainda precisar cortar, o corte é no MEIO (`middleEllipsize`, em `Timeline.kt`), nunca no
  começo: "file_000…59.png".
- Coluna de nomes da timeline alargada (72 → 152 dp); cabeçalho do painel, lista de camadas,
  seletor de parente e seletor de track matte usam o mesmo nome.

### 5. Barra de cima como a do Aurea
Nome do projeto + botão Export (pílula roxa) sempre visível. Com uma camada selecionada, o
título vira o nome completo dela numa pílula com ícone de ajustes + X; tocar no nome abre o
painel. Export ligado à ação de exportar já existente.

### 6. Barra de adicionar — tudo visível sem rolar
7 itens (Shape, Media, Audio, Text, Element, Captions, Presets) + "+": células por conteúdo em
vez de peso igual — ~300 dp dos ~359 dp da pílula no Poco (1220 px ≈ 437 dp). Cabem os 7 sem
rolar; Captions/Presets não precisaram ir para o "+".

### 7. Transform Move — área visível e usável
O pad já tinha campos X/Y, corner brackets e gesto — mas era transparente sobre o fundo escuro,
com brackets finos quase invisíveis (daí o "espaço vazio com textinho"). Agora: fundo + borda em
cantos arredondados, brackets maiores (26 dp, 3 dp) recuados 12 dp, campos X/Y mais largos
(92×44 dp) e leitura ao vivo no centro do pad ("X 120 · Y -45"). O fluxo de valores já era ao
vivo (`vm.setProperty` → recomposição); só ficou visível. Modos, keyframe, trilhos e dial de
rotação intactos.

### 8. Editor de curva — copiar/colar, speed, presets com nome
- **Copiar/colar easing:** nova API no `EditorViewModel` — `copySelectedEasing`,
  `pasteEasingToSelection` (um passo de undo), `canPasteEasing`. Botões Copy/Paste no painel e
  no gráfico; Paste sempre visível e desabilitado sem nada copiado. Funciona entre keyframes,
  propriedades e camadas (clipboard em memória no ViewModel).
- **Speed:** modo Value/Speed no `GraphEditor`. O modelo não tem campo de velocidade/influência,
  mas não precisa: num Bézier, velocidade de saída = média × y1/x1 e influência = x1. O modo
  Speed plota a derivada e o arraste edita y1 (vertical) e x1 (horizontal), ao vivo, com a mesma
  chave de coalescing do modo Value. Hold/Bounce/Elastic/Cyclic não têm forma Bézier e não são
  editáveis em Speed (aviso no texto).
- **Presets com nomes:** `PresetCard` — desenho da curva com o nome escrito embaixo (Linear,
  Hold, EaseIn, EaseOut, EaseInOut, EaseIn Cubic… — os 36 presets mapeados).
- **Sem cortes:** `cubic-bezier(...)` com 2 linhas e largura total; ações em linhas que quebram
  em vez de cortar ("Apply to all keyframes" inteiro).
- A correção ao vivo da V2 (`onEasing` por movimento + `onEasingEnd`) foi preservada.

### 9. Home — logo maior
`Brand()`: logo wide 78×30 → 160×62 dp.

## Notas da junção (coordenador)
- Os 3 pacotes (shell, painéis, curva+nomes) foram feitos em paralelo sobre o mesmo HEAD e
  juntados por mim: `Panels.kt.diff` e `EditorScreen.kt.diff` (trabalhador C) aplicaram limpos
  sobre os arquivos dos trabalhadores B e A; o `Timeline.kt.diff` (remoção da definição antiga
  de `layerDisplayName`) foi aplicado à mão com efeito idêntico, porque o arquivo do trabalhador
  A deslocou as linhas.
- **Correção feita na junção:** o trabalhador B usou `TextOverflow.MiddleEllipsis` em 3 lugares
  — o trabalhador A provou (lendo o `ui-text-1.7.6-sources.jar`) que ele NÃO existe no Compose
  1.7.6 (chegou no 1.8). Troquei pelos helpers manuais de corte no meio (`middleEllipsize` em
  `Timeline.kt`, `middleEllipsis` em `PropertiesPanel.kt`). Sem isso a build quebraria.
- `layerDisplayName` existe exatamente 1 vez no repo (em `LayerNames.kt`).

## Divergência honesta: uma foto é do app antigo
A foto do painel da camada (`1000248056_2_j0b3.jpg`) mostra uma grade com "Motion Sculpt" e
"Presets" em 4 colunas e uma fileira com X, cronômetro, 3 alinhamentos e "proibido" — **nada
disso existe no código da V2** ("Motion Sculpt"/"Presets" não aparecem em nenhum `.kt` nem em
`strings.xml`). Quase certamente é o Genesys antigo (legacy), que o WIZE ainda tem instalado. O
equivalente foi implementado no painel real da V2 (`HomeGrid`: fileira Speed/Trim/Split/Mute +
grade de até 6 tiles). Vale confirmar com o WIZE se ele estava com o app novo aberto nas fotos.

## Verificação
- Balanço de `{}`/`()`/`[]` nos 10 arquivos; `layerDisplayName` 1 definição; zero
  `TextOverflow.MiddleEllipsis` em código; 390 recursos `R.string` usados, todos existem;
  73 chamadas `vm.*` conferidas (incluindo `setProperty` genérico); call sites dos painéis
  conferidos; diffs aplicados com `git apply --check`.
- **Não verificado:** compilação (sem JDK/SDK na VM) e comportamento no Poco — o portão real é
  o GitHub Actions, e o teste final é o WIZE no aparelho.

## O que testar no Poco (V3)
1. Tocar numa camada: o preview continua grande; o painel só abre no 2º toque ou tocando no nome.
2. Barra de baixo: uma só; "+" abre adicionar; nada de segunda barra ao selecionar camada.
3. Topo: nome do projeto + Export sempre visíveis; com camada selecionada, o nome dela aparece
   na pílula (sem "file_00000…").
4. Barra de adicionar: os 7 itens + "+" visíveis sem rolar.
5. Painel da camada: fileira com nomes (Speed, Trim start, Split, Trim end, Mute); grade sem
   rótulo cortado e sem rolagem horizontal.
6. Transform → Move: área com moldura e cantos visíveis; X/Y mudam enquanto o dedo move.
7. Curva: copiar/colar entre keyframes e camadas; modo Speed; presets com nome; textos inteiros.
8. Home: logo maior no topo.
