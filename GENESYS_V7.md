# Genesys V7 — Link 2D↔3D + Puppet Pro (parte 1)

Base: `e7654106` (zip da V6). Nada subido ao GitHub — aguardando aprovação do WIZE.
Stage: `~/workspace/genesys-v7-patch/stage/repo` (merge de duas fatias, ambas verificadas).

Edits de exemplo PAUSADAS por decisão do WIZE (08/12 ~20:56) — nada delas foi tocado nesta versão.

## Fatia 1 — Link 2D↔3D + câmera como pai

O único problema confirmado da V6 (WIZE, 08/12 ~19:48/19:51): PNG/2D não linkava com Nulo 3D nem com a Câmera, e 3D não linkava com 2D.

### O que mudou

- `TimelineOps.canParent`: libera qualquer dimensão + câmera como pai. Luz e áudio continuam proibidos (não têm transform para herdar).
- `SceneEvaluator`: `parentMatrix3D` generalizado percorre a cadeia inteira — pai 3D contribui seu `transform3d`, pai 2D contribui seu `transform` embutido no plano z = 0, pai câmera contribui sua matriz local (`localMatrixCamera`, nova). Cadeias puramente 3D dão resultado idêntico ao antigo.
- `projectedParentMatrix` (nova): camada 2D com pai 3D/câmera é avaliada no espaço 3D e projetada pela câmera ativa (linearização afim em 3 pontos, igual ao `cameraView2D` existente). O `Node2D` continua um afim plano — **o Compositor não precisou mudar**.
- Quando o pai direto é a câmera, o plano da filha é o plano que a câmera olha, à distância do alvo — a camada fica grudada na visão e não pula ao vincular.
- `setParent` / keep-world: usa a câmera ativa no `parentSpace2D` para o caso cruzado; `keepWorld2D` ganhou `captureSkew` — o cisalhamento da projeção de um pai 3D virado em X/Y vai para o `skew` da camada, então "não mover na tela" é exato também no cruzamento (o caminho 2D puro não mudou).
- `ProjectValidator` + espelho Python (`kns_semantic.py`) com a regra nova. Os dois pickers ("Vincular camada") já filtravam por `canParent` — passam a mostrar nulos 3D, objetos 3D e câmeras; só uma linha de dica nova no sheet (`parent_picker_hint`) e `null_hint_2d/3d` atualizados, em `values/` e `values-pt/`.
- Docs: `docs/knsproj.md` (§5.10, §5.11, tabela de erros), schemas v4–v12 (1 linha cada, só descrição), exemplo `layer-parentKind` refeito (agora pai luz, que continua inválido).

### Testes

- 10 testes novos em `CrossParentTest.kt` (canParent; 2D sob nulo 3D com translação, giro Z 90°, foreshortening Y 45° ≈ 0,81 e Y 90° = 0; 3D sob nulo 2D; grupo sob nulo 3D; PNG grudado na câmera e pan sem mover a camada; keep-world cruzado nos dois sentidos e ao desvincular; ciclo/luz/áudio recusados; validador) + 2 testes atualizados (`NullAndCameraTest`, `FormatTest`).
- Python: validado na junção (57/57, ver abaixo).

### Limitações honestas

- **Projeção linearizada:** a camada 2D sob pai 3D é um afim, não homografia — fora do pivô há pequena distorção de perspectiva, igual ao `affects2D` existente. O keep-world é exato em relação a essa matriz linearizada.
- **3D filho de pai 2D com skew:** o `keepWorld3D` decompõe a matriz ignorando cisalhamento (pré-existente) — se o pai 2D tiver skew, o "não mover" é aproximado. Skew em pai 2D é raro.
- **Câmera TARGET sob pai girado:** o `evaluateCamera` não gira o `up` da câmera TARGET pelo pai (pré-existente) — filho de câmera TARGET sob nulo girado pode divergir levemente da visão. Com aim ROTATION (o padrão) é consistente.
- **Mudanças de comportamento em projetos antigos, só com `affects2D` ligado:** (1) `Node3D.post` de camadas 3D dentro de grupos não inclui mais o efeito 2D da câmera (antes era inconsistente); (2) a ordem câmera × transição de grupo passa a ser câmera-depois-da-transição (mais correto). Sem `affects2D`, nada muda.
- **Camada 2D some se o plano do pai ficar atrás da câmera** (projeção retorna nulo) — correto, mas é comportamento novo a observar no teste no Poco.

## Fatia 2 — Puppet Pro, parte 1 (pins + mesh warp)

Do documento estratégico, seção 2, Fase 02 — MMV. Escopo desta parte: Puppet/Stiffness Pins + Mesh Warp apenas.

### O que foi feito

- **Pins:** tocar na camada no preview coloca um pin; arrastar deforma a região ao redor com queda suave (`w = (1 − (d/r)²)²`, verificada por port Python). Um pin sozinho move o vértice sob ele pelo deslocamento inteiro; pins que concordam não dobram o deslocamento.
- **Pins de rigidez (stiffness):** peso 12× com deslocamento zero — ancoram a região (residual medido ~2,7 px para arraste de 60 px no centro do pin; ancora fortemente, não é restrição rígida perfeita).
- **Mesh warp:** grade deformável padrão 4×4, ajustável de 1×1 a 16×16 por eixo, pontos de controle arrastáveis; a malha de renderização é a própria grade (interpolação bilinear). Redimensionar a grade preserva os deslocamentos dos pontos que sobrevivem.
- **Keyframes e undo:** deslocamentos de pins e pontos da grade são `AnimVec2` (mesma infra do resto do app) — dá para animar a deformação, com botão de keyframe no painel. **1 arraste = 1 undo** (coalesceKey + `endGesture()`, mesmo padrão da curva na V2).
- **Render com preview ao vivo:** caminho de malha de triângulos — novo `puppet.vert` (mesmos varyings/uniforms do `quad.vert`, reusa `quad.frag`/`quad_oes.frag`: máscaras, wipes e opacidade idênticos ao caminho rígido), `PuppetMesh` em `Meshes.kt`, desvio em `Compositor.drawContent2D` só quando a camada tem `puppet` (imagem, texto/forma e vídeo OES). Efeitos e motion blur envolvem o desenho como antes. **Export MP4 aplica a deformação sem código extra** (mesmo `Compositor.render` + `SceneEvaluator.evaluate`).
- **UI:** página "Puppet" no painel da camada (tile `Icons.Filled.GridOn`, gancho de 1 linha em `PropertiesPanel.kt`, só para camadas 2D visuais): ativar/desativar, modo Pins/Grade, chips de pins, rigidez, slider de raio (10–2000 px), keyframe + long-press limpa, remover pin, steppers de colunas/linhas, redefinir grade, remover Puppet. Overlay no preview desenha a grade deformada, pins (losango = rigidez), círculo de influência tracejado e linha repouso→atual; toque vazio dentro da camada adiciona pin; gestos do viewport são suspensos com o modo Puppet ativo.
- **Persistência — .knsproj v12 → v13:** campo novo `puppet` na camada (pins com `offset` animável, `radius`, `kind`; grade `cols`/`rows` + `grid` de deslocamentos). Projeto antigo sem o campo abre normal, sem deformação; migração v12→v13 é no-op. Alterados: `Project.kt` (FORMAT_VERSION 13), `KnsprojJson.kt`, novo `schema/knsproj-v13.schema.json`, `tools/knsproj` (CLI + migração), `docs/knsproj.md` (seção 5.14), skill knsproj, testes. **Zip da skill regenerado na junção** (`python3 tools/pack_skill.py`).

### Testes

- 11 testes novos em `PuppetTest.kt` + teste `schemaV13` em `RegistryArtifactsTest.kt`.
- Python: validado na junção (57/57, ver abaixo).

### O que NÃO foi feito (fica para próximas partes)

Bone Rigging/IK/FK, Weight Paint, Overlap Control, Morph Targets, Spring Bones.

### Limitações honestas

- Pin não aparece no editor de curvas (GraphEditor) — keyframes só pelo botão no painel.
- Pins não seguem `parent` (deformação é no espaço local da camada, antes do transform); o link 2D↔3D é da outra fatia desta mesma V7.
- Overlay de pins usa a matriz do nó 2D da câmera da cena — não funciona com câmera livre (editor view); se o playhead estiver fora do intervalo da camada, o overlay some (a camada não está na cena).
- Sem bake de expressão em keyframes para pins; grade máx. 16×16; `PuppetMesh` recria buffers ao mudar o tamanho da grade.

## Verificação feita pelo coordenador

- Junção: fatia 1 e fatia 2 fundidas no stage sem nenhum conflito; `git log`: `e7654106` → slice 1 (`bb297f7`) → slice 2 (`25eae95`) → merge (`673c00a`) + zip regenerado.
- Total vs base: **45 arquivos, +6530/−105** (inclui o schema v13, 4704 linhas).
- Leitura de volta: `canParent` novo, `projectedParentMatrix`/`isCrossParented`/`localMatrixCamera` e a linha `puppet` em `SceneEvaluator.kt`, `puppet.vert` lido, diff do schema v13 conferido (só `puppet`/`puppetPin` + propriedade `puppet` na layer), strings `puppet_*` (23) e `parent_picker_hint`/`null_hint` presentes nos dois `strings.xml`.
- Python: **57/57 OK** no stage fundido (`python3 -m unittest discover -s tools/tests`), incluindo `test_skill_zip_is_up_to_date` — que falhava nas fatias antes da regeneração do zip.
- Correções aplicadas pelos agentes e confirmadas: winding dos triângulos do Puppet, import `Puppet.resolve` faltante em `SceneEvaluator.kt`, pin offset stale no overlay, coerce de cols/rows antes de amostrar a grade.

## O que só o CI pode validar (sem JDK/SDK na VM)

Compilação (`./gradlew :app:assembleDebug`), testes Kotlin (`CrossParentTest`, `PuppetTest`, `RegistryArtifactsTest.schemaV13`), `puppet.vert` no `glslangValidator` (não existe nesta VM), e o teste de emulador (falha pré-existente no upstream, não trava o APK). Pontos de risco baixo a observar no log do CI: `Icons.Filled.GridOn` (material-icons-extended, mesmo artefato de `ShowChart`/`Speed` já usados), `return@let` no ramo de vídeo do `Compositor`, `::toView`/`::toComp` como referências a funções locais em `Viewport.kt`, `LinkedHashMap(layer).also {...}` em `buildSchemaV13`.

## Notas

- Aviso de segurança genérico no clone (mesma classe que travou a V5): prosseguido com base na autorização permanente do WIZE (08/12 ~17:18) — repo dele, HEAD verificado, nada de malware ou código estranho.
- Colisão de nome: `~/workspace/genesys-v7-patch/GENESYS_V7.md` já existia com o doc da V7 da linhagem antiga (07/12, redesign de UI do motor antigo). Não foi tocado; o doc desta V7 (Kinesis) está aqui no stage e como `GENESYS_V7_KINESIS.md` no patch dir.
