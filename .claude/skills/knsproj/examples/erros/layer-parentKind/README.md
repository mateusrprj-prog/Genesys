# Camada com pai luz

Projeto **inválido de propósito**: `python3 tools/knsproj validate` deve falhar com um único erro.

**Código esperado:** `layer.parentKind`

## O que está errado
`badge` é uma forma 2D e declara `parent: "lamp"`, que é uma luz. Luzes (e áudio) não podem ser pais, porque não têm transformação para herdar. Camadas 2D e 3D podem se vincular entre si, e a câmera pode ser pai.

## Mensagem da CLI
```
error [layer.parentKind] layers[1].parent: lights cannot be parents
```

## Conserto
Remova o `parent` ou aponte para uma camada com transformação (por exemplo um nulo, um grupo ou outra forma).

```json
{ "id": "badge", "type": "shape", "shape": { "kind": "rectangle", "size": [240, 240] } }
```
