# Genesys V5 — timecode, efeitos AE lote 2 (MMV) e pré-render da timeline

Base: HEAD `799c9816` (fix da V4). WIZE testou a V4 no Poco ("show") e pediu
3 coisas; esta versão entrega as 3. Nada foi subido ao GitHub nesta etapa.

## 1. Balão do timecode parado no início (bug, só isso foi mexido)

**Sintoma (WIZE):** "o ponteiro que corre junto com tempo da timeline, o
número só começa a andar junto com ele a partir do 19".

**Causa raiz (`Timeline.kt:296`, introduzido na V4).** O balão era posicionado
com `(scale.xOf(time) - timecodeW / 2f).coerceIn(0f, …)`: o `coerceIn(0f, …)`
travava a borda esquerda do balão na borda esquerda da pista, então o balão
só começava a se mover quando o ponteiro já tinha andado metade da largura
do balão. O número atualizava; a posição, não. Medido nos 3 vídeos do teste:
com o ponteiro indo de x=828 para x=518, a borda esquerda do balão ficou
congelada em x≈508 e o descolamento chegou a +106 px; longe da borda o balão
volta a acompanhar. O "19" é metade da largura do balão ÷ px/s naquele zoom
(≈116 px ÷ 330 px/s ≈ 0,35 s ≈ 21 quadros a 60 fps).

**Correção (só `Timeline.kt`, 1 linha + comentário):** o limite inferior do
`coerceIn` passa de `0f` para `-timecodeW / 2f` — o balão fica sempre centrado
no ponteiro, desde `t = 0`. O clamp direito continua. Nenhum import novo.
Em `t = 0` a metade esquerda do balão cobre o canto acima da coluna de nomes
(é o preço de o número andar junto desde o zero; o balão nunca sai da tela).
Detalhes e tabelas de medição em `GENESYS_V5_FIX_TIMECODE.md` (doc local).

## 2. Efeitos AE lote 2 — MMV / animação de mangá (85 → 97 efeitos)

Rota igual à V2: registro nativo + shader `fx/<id>.frag`, caminho genérico
single-pass, sem tocar `Compositor.kt`. Verificação: **12/12 shaders OK** no
glslangValidator 16.7.0; uniform↔param conferido mecanicamente (0 problemas);
os artefatos (`effects.json`, schemas v2–v12, `docs/knsproj.md`) foram
regenerados com o gerador da V2 adaptado, que primeiro reproduz os arquivos
atuais byte a byte a partir do registro (self-check) e só então acrescenta os
novos efeitos; o zip `.claude/skills/knsproj/knsproj-skill.zip` foi
regenerado com `python3 tools/pack_skill.py`.

| Efeito | Categoria | O que faz (numa frase) |
| --- | --- | --- |
| `speedLines` | Estilizar | Linhas de ação de mangá irradiando do centro, animadas |
| `waveWarp` | Distorção | Onda senoidal/triangular/quadrada animada (AE Wave Warp) |
| `impactFlash` | Cor e luz | Flash de luz para a batida, do quadro todo aos realces |
| `zoomPunch` | Movimentar | Zoom com ataque seco e decaimento a cada batida |
| `crossHatch` | Estilizar | Hachura de mangá cuja densidade segue a luminância |
| `lightLeak` | Cor e luz | Luz quente vazando de uma borda, com deriva lenta |
| `shockwave` | Distorção | Anel de choque que se expande empurrando os pixels |
| `kaleidoscope` | Distorção | Espelho em leques ao redor do centro |
| `neonEdge` | Desenho e borda | Contornos neon com halo (personagens e títulos) |
| `cinemaBars` | Estilizar | Barras de cinema (letterbox) |
| `sliceGlitch` | Glitch | Faixas horizontais deslocadas com separação RGB |
| `moshGlitch` | Glitch | Blocos deslocados ao acaso com rastro (datamosh) |

Fora do lote porque **já existem**: `chromaticAberration`, `rgbSplit`,
`directionalBlur`, `radialBlur`, `vignette`, `halftone`, `posterize`, `echo`,
`filmGrain`, `scanlines`, `pixelate`, `outline`, `findEdges`, `sharpen`.
`cameraShake` ficou fora porque o `autoShake` já é tremor suave em posição +
rotação; `zoomBlur` porque é o `radialBlur`. Aproximações single-pass honestas,
documentadas no cabeçalho de cada shader (ex.: `moshGlitch` não é datamosh de
verdade — não há propagação por vetores de movimento). Specs completos
(Kotlin + tabelas de parâmetros) em `GENESYS_V5_EFFECTS.md` (doc local).

## 3. Pré-render da timeline (estilo Keyflow)

A base já tem pré-render **por camada** (`PreRender.kt` + `preRenderLayer()`,
que substitui a camada por um vídeo). A V5 adiciona o pré-render **da
timeline para playback**, sem tocar no projeto:

- **Renderizar:** `EditorViewModel.preRenderTimeline()` renderiza a composição
  inteira (`0..duration`) com o `VideoExporter` para
  `cacheDir/prerender/timeline-<projectId>.mp4` (ORIGINAL/HIGH, sem áudio,
  sem alfa), com progresso + ETA no diálogo existente. O arquivo não é
  importado nem entra no projeto.
- **Usar o cache:** `PreviewState.proxy` + ramo no `PreviewRenderer` — com
  proxy válido, o preview mostra o quadro do vídeo em cache (via
  `VideoFrames.frame`, o mesmo caminho das camadas de vídeo) em vez de
  compor a cena ao vivo. O áudio continua vindo do projeto, no mesmo playhead.
- **Invalidação:** contador `projectRevision` incrementado em `apply()` (funil
  de edit/undo/redo); o proxy guarda a revisão do render — qualquer edição
  invalida o cache e o preview volta sozinho ao vivo. Mover a câmera do
  editor não invalida (só `editorView` muda, e a revisão ignora essa parte).
  Quando o proxy muda (ou some), o renderizador descarta o decodificador e
  os quadros em cache, para nunca mostrar um pré-render velho.
- **UI:** botão com ícone de vídeo na barra de transporte, antes do fullscreen
  (a barra não tem espaço para um chip com texto ao lado dos sete ícones):
  roxo enquanto o preview usa o cache; ponto rosa quando o cache está
  desatualizado; tocar renderiza, ou abre o menu quando pronto
  ("Pré-renderizar novamente" / "Limpar pré-render"). O diálogo de progresso
  abre sozinho quando o render começa e fecha quando termina (ou é cancelado).
- **Limites da v1:** timeline inteira (sem seleção de trecho); proxy só de
  vídeo; não entra no export. Design completo em
  `GENESYS_V5_PRERENDER.md` (doc local).

Desvios do plano (decididos na implementação, com o motivo):

- O botão é um **ícone** e não um chip com texto: a barra de transporte já
  está cheia (7 ícones + play ocupam quase toda a largura do Poco) e um chip
  com texto cortaria o ícone de fullscreen.
- `Compositor.kt` ganhou **um** método novo (`drawVideoFrame`): o desenho do
  quadro de vídeo (textura OES) vive num método privado dele, e duplicar esse
  desenho no `PreviewRenderer` seria pior. O método reutiliza o mesmo caminho
  do desenho de camada de vídeo (`quad_oes.frag`, `flipY`, `texMatrix`).
- O diálogo de falha mostra "Falha na exportação" quando o pré-render da
  timeline falha (o texto de falha é o do export); a mensagem do erro aparece
  logo abaixo.

## Arquivos desta versão

- `Timeline.kt` — fix do timecode (1 linha + comentário).
- `EffectRegistry.kt` — 12 `spec(...)` novos.
- `app/src/main/assets/shaders/fx/` — 12 `.frag` novos.
- `tools/knsproj/effects.json`, `schema/knsproj-v12.schema.json`,
  `docs/knsproj.md`, `.claude/skills/knsproj/knsproj-skill.zip` — regenerados.
- `README.md` — 85 → 97 efeitos.
- `core/.../edit/PreRender.kt` — `TimelineProxy` (arquivo, trecho, revisão,
  tamanho).
- `EditorViewModel.kt` — `projectRevision` + `apply()`; `preRenderTimeline()`;
  `clearTimelinePreRender()`; estado `timelineProxy`; flag `preRenderTimeline`
  no `ExportUiState.Running`.
- `PreviewRenderer.kt` — `PreviewState.proxy`; ramo do proxy no `onDrawFrame`;
  `TIMELINE_PROXY_ID`; descarte do decodificador/cache quando o proxy muda.
- `Compositor.kt` — `drawVideoFrame()` (novo).
- `Viewport.kt` — resolve o proxy no lambda `proxies`; passa o proxy ativo
  ao `PreviewState`.
- `EditorChrome.kt` — botão de pré-render na barra de transporte (estados +
  menu).
- `EditorScreen.kt` — liga o botão ao ViewModel; abre/fecha o diálogo de
  progresso do pré-render.
- `Panels.kt` — título e texto do diálogo para o pré-render da timeline.
- `values/strings.xml` + `values-pt/strings.xml` — 6 strings novas.
- `GENESYS_V5.md` (este arquivo).

## Como verificar no Poco

1. Timecode: ir ao início (⏮) — balão `00:00:00` centrado no ponteiro; dar
   play — o balão anda junto desde o quadro 0, sem zona morta; ir ao fim — o
   balão continua inteiro dentro da pista.
2. Efeitos: aplicar cada um dos 12 numa camada e conferir o preview; em
   especial `speedLines` (centro fora do meio), `kaleidoscope` (2 e 16
   segmentos) e `sliceGlitch`/`moshGlitch` (com `speed` 0 = parado).
3. Pré-render: tocar o ícone de vídeo na barra de transporte, acompanhar o
   progresso, dar play — o preview usa o cache (ícone roxo); editar qualquer
   coisa — o ícone ganha o ponto rosa e o preview volta ao vivo; no menu,
   "Limpar pré-render" apaga o cache.

## Limitações honestas

- Sem build local (sem JDK/SDK na VM): verificação por leitura + validação de
  shaders com glslangValidator; o portão é o CI (`RegistryArtifactsTest`,
  `EffectsTest`, `check_shaders.py`, `test_skill_zip_is_up_to_date`).
- Os shaders foram validados, mas a compilação real no aparelho/CI e o teste
  no Poco ainda estão pendentes.
- O pré-render da timeline v1 não tem seleção de trecho nem inclui áudio no
  cache; o texto de falha do diálogo é o do export.
