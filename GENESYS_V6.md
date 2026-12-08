# Genesys V6 — Cinematic Camera Rigs, Living Manga, Spectral Glow, LUT 3D, Sample Project

Primeira parte do roteiro "From Panels to Dimensions" (Fase 01 Fundação + Fase 02 MMV).
Base: V5 + fix (`8ea9e07`). Nada aqui é motor novo: tudo reusa o que já existe
(keyframes, expressões, passe de efeitos, importador `.knsproj`).

## 1. Rigs de câmera (9 + push/pull)

Presets que geram keyframes na camada de câmera, começando no playhead, em 1 undo.
A câmera ativa é garantida (`ensureCameraLayer()`); o rig só escreve as propriedades
que anima e faz merge como `Presets.apply` (só as chaves dentro do span são
substituídas; o resto é mantido).

| Rig | O que anima |
|---|---|
| Dolly Zoom | `position.z` + `fov` casado (mantém o enquadramento) |
| Whip Pan | `rotation.y` 0 → +75° em 0,4 s |
| Impact Shake | `position` x/y e roll com amplitude decrescente (±18/±10/±5/0) |
| Vertigo | Dolly Zoom + roll de 4° |
| Tunnel Zoom | `fov` 40 → 110° + push-in junto |
| Cinematic Orbit | `position` em círculo ao redor do alvo fixo (9 chaves) |
| Barrel Roll | `rotation.z` 0 → 180 → 360° |
| Rack Focus | `dof.focusDistance` perto → longe |
| Push-in / Pull-out | `position.z` 0,7× / 1,4× da distância |

UI: fileira de botões no fim da seção CAMERA do painel da camada
(`PropertiesPanel.kt`, `CameraRigsRow`). Não há focal em mm no modelo — só FOV
em graus; o Dolly Zoom calcula o FOV por `2·atan((h/2)/d)`.

Gap corrigido junto: `AnimTraversal.mapAnimatables()` (ramo `camera`) só mapeava
`position`/`target`/`fov` — agora inclui `rotation` e `dof.{focusDistance,range,blur}`,
então mover diamantes e os losangos da timeline passam a ver essas chaves.
Sem isso, as chaves de rotação/DOF geradas pelos rigs existiriam mas não se
moveriam nem apareceriam.

Arquivos: `core/.../plugin/CameraRigs.kt` (novo), `core/.../edit/AnimTraversal.kt`,
`EditorViewModel.applyCameraRig()`, `PropertiesPanel.kt`, `Labels.kt`,
11 strings `camera_rig_*`, testes `CameraRigsTest.kt` (14 testes, incluindo
Dolly Zoom mantendo o tamanho projetado).

## 2. Living Manga (3 presets, sem bake)

Presets como receitas de chaves diretas (Caminho A) — depois de aplicar, o usuário
edita as chaves normalmente no GraphEditor. Sem bake de expressão (fica para
uma próxima parte; não existe API pública para amostrar expressão hoje).

| Preset | Chaves | Loop |
|---|---|---|
| Respiração (2 s) | `scale.y` 1→1,03→1 + `position.y` 0→−4px→0 | CYCLE |
| Piscada (~0,15 s) | `scale.y` 1→0,08→1 (x intacto) | nenhum |
| Vento (1,6 s) | `rotation` 0→+5°→−5° + `position.x` 0→+8px→−8px | PINGPONG |

O loop é preservado ao empilhar presets (piscada sobre respiração não mata a
respiração). UI: seção "Manga vivo" no `PluginsSheet`, com 3 chips
(desabilitados sem camada selecionada ou sem transform 2D). Não se aplica a
camadas 3D.

Ressalva: se respiração e vento forem empilhados na mesma camada, `position`
fica com o último loop aplicado (o do vento, PINGPONG), pois os dois tocam
`position`.

Arquivos: `core/.../plugin/LivingMangaPresets.kt` (novo),
`EditorViewModel.applyLivingMangaPreset()` + `livingMangaName()`,
`PluginsSheet.kt`, 4 strings `living_manga_*`, testes `LivingMangaTest.kt`
(5 testes).

## 3. Efeitos — lote 3 (97 → 102)

| Efeito | Tipo | Notas |
|---|---|---|
| `liftGammaGain` | single-pass | Lift/gamma/gain master + RGB (12 NUMBER). O `aeLumetri` não tem lift nem gain por canal |
| `spectralGlow` | multi-passe (molde `deepGlow`) | Threshold suave + dispersão espectral por escala (matiz gira ±120°×dispersão). `threshold.frag` e `aeGlow` intactos |
| `lut3d` | ramo próprio + textura | 3 LUTs `.cube` embutidas (teal-orange, bleach-bypass, noir, 17³). LUT do usuário fica fora |
| `volumetricLight` | single-pass | God rays procedurais a partir de um ponto. Fake: sem buffer de oclusão, o feixe não é bloqueado por objetos |
| `anamorphicFlare` | single-pass | Streak horizontal azul com threshold nos realces |

`spectralGlow`: `spectralThreshold.frag` (threshold + `u_softness`) +
`spectralGlowCombine.frag` + `Compositor.spectralGlow()` (threshold → 3 blurs →
combine; 8 passes, 6 no preview, como o `deepGlow`).
`lut3d`: nova classe `LutTextures` (cache `HashMap`, parse `.cube` em Kotlin,
textura HALD 2D, registrada em `RenderResources` ao lado de `glyphs`); o shader
faz trilinear manual entre as fatias B. O `choice("lut")` seleciona a LUT —
nenhum `ParamType` novo foi preciso.

Fora desta versão: Vector Motion Blur (inviável de verdade — não há buffer de
velocidade), displacement por mapa de imagem, Hue vs Sat, LUT do usuário.

Arquivos: `EffectRegistry.kt` (+63), `Compositor.kt` (+57, `spectralGlow()` +
`lut3d()` + 2 ramos), `LutTextures.kt` (novo), 6 `.frag` novos,
3 `.cube` em `app/src/main/assets/luts/`, `effects.json` + schemas v2–v12 +
`docs/knsproj.md` regenerados, zip regenerado (138 entradas), README 97→102.

## 4. Projeto de exemplo — infraestrutura (sem o conteúdo)

O mecanismo está confirmado e implementado; o conteúdo da edit ainda será
definido pelo WIZE.

- Na primeira abertura da home, `HomeViewModel.init` chama
  `ensureSampleProject()`: abre `assets.open("sample/exemplo.knsproj")` e passa
  o stream para o `ProjectStore.import()` existente (desempacota, valida e cria
  o projeto com UUID novo). O id é guardado em `AppSettings.sampleProjectId`
  (nova chave `sample_project_id`, mesmo padrão de `onboarding_done`).
- Cartão "Ver exemplo" no cabeçalho da home, entre "Abrir arquivo .knsproj" e
  "SEUS PROJETOS". Abrir = **duplicata** (`store.duplicate`) — o original nunca
  é editado. Se o usuário apagar o exemplo, o próximo toque reinstala do asset.
- Sem o asset, nada aparece: a falha é silenciosa e a home fica como antes.
  O arquivo `app/src/main/assets/sample/exemplo.knsproj` **não foi criado**
  nesta versão (o conteúdo vem quando o WIZE disser como quer a edit).
- Nada muda em `Onboarding.kt` / `MainActivity.kt`.

Arquivos: `HomeScreen.kt`, `AppSettings.kt`, 2 strings `sample_project_*`.

## Verificação

- `git status`: 26 modificados + 12 novos (38 entradas), só os arquivos dos
  4 itens; HEAD continua `8ea9e07`.
- Junção conferida: os 13 arquivos copiados das fatias são byte a byte
  idênticos às fontes; `EditorViewModel.kt` (rigs + Living Manga) e
  `strings.xml` (3 fatias, 17 strings novas, 1× em cada idioma) juntados
  à mão e conferidos.
- `effects.json`: 102 efeitos, 5 novos presentes; `fx/*.frag`: 91 (85 + 6);
  3 LUTs com SHA conferido.
- Shaders: `tools/check_shaders.py` — **110/110 OK, 0 FAIL** (revalidado no
  stage com glslangValidator 16.7.0). Cross-check uniform↔param OK nos 5.
- Zip: `python3 tools/pack_skill.py --check` → up to date (138 entradas).
- Chaves/parênteses/colchetes = 0 nos 12 `.kt` tocados; XMLs válidos.
- Testes novos: `CameraRigsTest.kt` (14) + `LivingMangaTest.kt` (5) — não
  executados localmente (sem JDK/SDK na VM); o portão é o CI.

## Limites honestos

- Sem build local: a compilação real acontece no GitHub Actions, como nas
  V2–V5. Pontos de atenção para a build (verificados por leitura, não por
  compilação): `EasingPreset.EASE_OUT` existe; os spreads `*…toTypedArray()`
  em `CameraRigs.timed()` são arrays tipados casando com o vararg genérico;
  o `FlowRow` novo tem `@OptIn(ExperimentalLayoutApi::class)`.
- O pré-render por camada e o da timeline (V5) não foram tocados.
- `VolumetricLight` é fake (sem oclusão). `lut3d` é RGBA8 — pode bandear em
  gradientes muito suaves.

## Fica para as próximas partes

- Bake de expressão em keyframes (API pública em `ExpressionResolver` +
  botão no editor de expressões) — Living Manga caminho B.
- Manga Decompose / Manga Depth (segmentação + inpainting — precisa de
  modelo de IA), Puppet Pro (pins, mesh warp, ossos), Particle Studio.
- Hue vs Hue / Hue vs Sat, LUT `.cube` do usuário, displacement por mapa.
- Editor de nodes (timeline continua o fluxo principal).
- Conteúdo da edit de exemplo (aguardando o WIZE dizer como quer).
- Infra de render (FP16, pipeline linear, render graph, Performance vs
  Studio Mode) — Fase 01 do documento, trabalho de motor.
