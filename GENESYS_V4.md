# Genesys V4 — correções do teste da V3 no Poco

Base: HEAD `5ab5e402` (V3). WIZE testou a V3 no Poco e achou 4 "erros bobos";
esta versão corrige todos, mais 2 pequenos da mesma passada.

## 1. Buraco na timeline em 00:00:00 + nome que some

**Causa raiz (Timeline.kt).** O scroll era `tempo × px/s − trackWidth/2` — negativo
para qualquer tempo menor que meia viewport. Em `t = 0` valia `-trackWidth/2`: a
janela mostrava tempo negativo, os clipes começavam meia pista à direita e ficava
um vão vazio antes deles. É exatamente a diferença entre a foto ERRADO (vão antes
do clipe em 00:00:00) e a foto CERTO (~1 s, scroll ≈ 0, clipe colado na borda).

**Correção.**
- Scroll travado em ≥ 0: em 00:00:00 o zero fica na borda esquerda e os clipes
  começam colados nele, sem vão.
- O playhead deixa de ser fixo no meio: agora é `laneLeft + scale.xOf(time)` —
  na borda esquerda no início, centrado quando a timeline passa a rolar.
- O timecode `00:00:00` segue o playhead (centrado nele, travado dentro da régua).
- A coluna de nomes já era fixa por construção (cabeça de 152 dp fora da pista,
  sem `horizontalScroll`) e foi mantida; o nome dentro do clipe agora é cortado
  no meio até a largura visível em vez de sumir cortado no meio da letra.

**Honesto:** o preview preto em 00:00:00 não teve causa verificável em `t = 0` no
código lido (`isActiveAt` inclui o início; texturas de imagem carregam de forma
síncrona; nada no `PreviewRenderer`/`Viewport` desvia em `t = 0`). O vão (tempo
negativo) está corrigido e pode ser a causa; se o preview continuar preto no Poco
com os clipes colados no zero, é outro bug (primeiro frame/GL ou keyframes do
projeto) e precisa de investigação separada.

## 2. Preview não encolhe mais ao abrir painéis

**Causa raiz (EditorScreen.kt).** O painel da camada vivia dentro do fluxo da
`Column` principal com altura fixa de 32% da tela; ao abrir, roubava esse espaço
da coluna de preview/timeline e o preview virava uma faixinha no topo. O mínimo
de 180 dp da V3 não salvava, pois era calculado dentro do espaço já encolhido.
O painel de efeitos (Dialog) e camadas/configurações (ModalBottomSheet) já eram
overlays — só o painel da camada era o problema.

**Correção.** O painel saiu do fluxo e virou um overlay (cantos arredondados,
sombra) acima da barra de atalhos: preview e timeline não mudam de tamanho ao
abrir/fechar o painel. Altura adaptativa `min(32% da tela, altura da timeline −
56 dp)`, piso de 160 dp — os 56 dp deixam a régua (46 dp, o controle de scrub)
visível, então o scrub continua funcionando com o painel aberto. No Poco:
painel ≈ 275 dp, preview ≈ 421 dp (era ~150–250 dp). Fechamento: X na alça,
arrastar a alça para baixo (> 40 dp), Back, X do nome no topo. Sem scrim de
toque-fora, de propósito: um scrim sobre a timeline engoliria o scrub.

**Limite:** com o painel aberto só a régua + um pedaço da 1ª trilha ficam
visíveis — tocar num clipe de trilha mais baixa exige fechar o painel (um gesto).

## 3. Painel de curva

**Causa raiz (Panels.kt / EditorScreen.kt).** O painel da camada e o editor de
curva dividiam a mesma coluna dockada de 32%: em cima o `PropertiesPanel` (com
o `RotationDial`) e embaixo, espremido, o `CurveEditorPanel`. Por isso o dial
continuava visível e mexível acima da curva, os presets eram cortados e o
copiar/colar da V3 ficava abaixo da dobra, invisível.

**Correção.**
- Com a curva aberta o `PropertiesPanel` não é composto: o dial some (nem
  visível, nem recebe toque) e o editor de curva ocupa o painel sozinho; o
  painel cresce de 32% para 58% da altura (no overlay da V4, pode flutuar
  sobre a timeline e a parte de baixo do preview, sempre deixando pelo menos
  180 dp do preview visível). Fecha, volta ao normal. Vale também para o
  `GraphEditorPanel`.
- Gráfico 150 → 180 dp; coluna com `verticalScroll` de segurança.
- **"Copiar curva" / "Colar curva" como botões preenchidos sempre visíveis**,
  reaproveitando `copySelectedEasing` / `pasteEasingToSelection` /
  `canPasteEasing` do ViewModel (Colar desabilitado sem nada copiado). O
  `GraphEditorPanel` ganhou a mesma fileira de botões.
- Nada do editor de curva do Aurea foi copiado — só ajustes no editor existente.

## 4. Linkar camada no nulo — fácil como no Aurea (só o link)

O controle existia, mas enterrado nos chips "Pai" da seção "Camada" do painel
de propriedades. Agora, com uma camada selecionada, há um **ícone de corrente
na barra de cima** (entre a pílula do nome e Configurações; corrente fechada =
já tem pai, aberta = sem pai; Export continua visível). Tocar abre o sheet
**"Vincular camada"** com Nenhum / candidatos (irmãos que passam em
`TimelineOps.canParent`, pai atual marcado) / **Novo nulo** (cria o nulo 2D ou
3D conforme a camada e vincula num só passo de desfazer, sem trocar a seleção).
Ao vincular, o aviso é "1 camada seguindo \<nome\>", igual ao toast do Aurea;
ao desvincular, "Vínculo com o pai removido". O picker antigo da seção "Camada"
foi mantido como caminho alternativo.

## 5. Pequenos

- **(5a)** "Movimento e tran..." na grade: a V3 pôs `maxLines = 2`, mas o rótulo
  só tinha 32 dp para 2 linhas de 17 sp (34 dp). Fileira 72 → 80 dp e
  `lineHeight` explícito de 13 sp: "Movimento e transformação" agora aparece
  inteiro em 2 linhas.
- **(5b)** Pílula do nome no topo ("10002..."): o corte era do próprio `Text`
  em `titleMedium`, não do `middleEllipsize`. Texto `labelLarge` (14 sp),
  paddings mais justos, X 32 → 28 dp: `1000247819.jpg` (14 caracteres) passa a
  caber inteiro; nomes maiores que ~16 caracteres continuam cortados no meio.

## Arquivos

- `Timeline.kt` — scroll ≥ 0, playhead e timecode seguem o tempo, rótulo do
  clipe com largura limitada.
- `EditorScreen.kt` — painel como overlay; dock cresce com a curva aberta e
  esconde as propriedades (dial); ícone de link na barra de cima; sheet de
  vínculo.
- `EditorChrome.kt` — pílula do nome mais justa; botão de link no topo.
- `Panels.kt` — curva com gráfico maior, scroll e botões Copiar/Colar; novo
  `ParentPickerSheet`.
- `GraphEditor.kt` — botões Copiar/Colar no editor de gráfico.
- `EditorViewModel.kt` — `linkParent()` e `createNullParent()`.
- `LayerEditor.kt` — rótulos da grade com orçamento vertical para 2 linhas.
- `values/strings.xml` + `values-pt/strings.xml` — 5 strings novas
  (`link_parent`, `parent_picker_title`, `parent_new_null`, `parent_linked`,
  `parent_removed`).

## Como verificar no Poco

1. Abrir o projeto das fotos e ir ao início (⏮): playhead e `00:00:00` na borda
   esquerda; clipes começam exatamente no `0s`, sem vão; o preview mostra a
   imagem. Dar play: o playhead anda até o meio e só então a timeline rola;
   os nomes da coluna nunca somem. Arrastar o playhead para ~5 s: o nome no
   clipe continua na borda esquerda, cortado no meio (`10002…7819.jpg`).
2. Selecionar a camada da imagem: a pílula no topo mostra `1000247819.jpg`
   inteiro; o Export continua visível.
3. Abrir o painel da camada (2º toque no clipe ou no nome no topo): o preview
   **não muda de tamanho**. Com o painel aberto, arrastar na régua faz scrub.
   Fechar com o X, arrastando a alça para baixo ou com Back.
4. Abrir a curva de um keyframe: o dial de rotação some; gráfico maior;
   presets inteiros com os nomes; botões "Copiar curva"/"Colar curva"
   visíveis sem rolar. "Colar curva" nasce desabilitado; copiar e abrir a
   curva de outro keyframe habilita o colar. Fechar a curva: as propriedades
   (e o dial) voltam.
5. Com uma camada selecionada, tocar o ícone de corrente no topo: abre
   "Vincular camada". Escolher um nulo: aviso "1 camada seguindo \<nome\>" e
   a camada passa a seguir o pai. "Novo nulo" cria e vincula sem trocar a
   seleção. "Nenhum" remove o vínculo.
6. Painel da camada de uma imagem: "Movimento e transformação" em 2 linhas
   completas, sem "…".

## Limitações honestas

- Sem build local (sem JDK/SDK na VM): verificação por leitura (balanço de
  chaves, strings, call sites) + `git diff --check`; o portão é o CI.
- Preview preto em 00:00:00: sem causa verificável no código (ver item 1) —
  o teste no Poco decide se era só o vão.
- Com a curva aberta o sheet cobre a timeline inteira e a parte de baixo do
  preview (o preview mantém o tamanho; só fica parcialmente coberto até a
  curva fechar). O scrub pela régua não funciona enquanto a curva está aberta.
- O picker de vínculo lista só irmãos da camada (mesmo critério do picker
  antigo).
- Os nomes dos presets da curva continuam em inglês hardcoded (herdado da V3).
