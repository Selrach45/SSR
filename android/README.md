# SSR para Android

Redes feitas para o app de Android do SelrachAni, em OpenGL ES 3. São bem menores que as do PC: 8 canais e 2 ou 3 passadas, com tudo em 8 bits para gastar menos memória e bateria. Nas redes de anime, depois da primeira camada, cada passada lê 5 pontos em cruz no lugar de 9, o que pesa menos em placas de vídeo de celular.

![Comparação das redes do Android](../docs/android.jpg)

As imagens foram geradas num PC com estes mesmos shaders, para uma tela de 1080 linhas. O recorte está ampliado 3×. Nenhum desses animes entrou no treino.

**Força do traço**, em relação ao vídeo ampliado sem shader (100%), média de 4 cenas por resolução:

| Vídeo | Bicúbico com nitidez | Anime Leve | Anime | Nítido Leve | Nítido |
|---|---|---|---|---|---|
| 480p | 114% | 117% | 118% | 131% | **135%** |
| 720p | 116% | 117% | 117% | 130% | **132%** |

O modo Anime muda pouco a imagem, e a diferença mais visível está no Nítido. Numa tela pequena, o efeito é mais discreto do que nos recortes.

**Fidelidade**, no mesmo teste de baixa resolução das redes do PC, com 6 animes fora do treino:

| Rede | PSNR ↑ | SSIM ↑ | GMSD ↓ |
|---|---|---|---|
| Bicúbico | 40,13 | 0,9737 | 1,86 |
| Anime Leve | 41,44 | 0,9771 | 1,60 |
| **Anime** | **41,96** | **0,9789** | **1,54** |
| Nítido Leve | 39,50 | 0,9745 | 2,42 |
| Nítido | 39,25 | 0,9741 | 2,41 |

O Nítido reforça as linhas de propósito, por isso se afasta do original e perde nesse teste.

## Arquivos

| Arquivo | O que faz |
|---|---|
| `SsrShaders.kt` | Pesos das redes, um shader por camada: Anime, Nítido (`SHARP`) e Cinema, cada uma com versão leve |
| `SsrRenderer.kt` | Roda as redes e junta o detalhe ao vídeo ampliado |

## Como usar

Chame na thread de GL, com um contexto OpenGL ES 3 e o framebuffer de saída já ligado:

```kotlin
val ssr = SsrRenderer(context, cinema = false, external = false)
SsrRenderer.sharp = true // Nítido

ssr.draw(textura, null, larguraDoVideo, alturaDoVideo)
ssr.release()
```

- `external = true` é para textura do tipo `samplerExternalOES`, a que vem direto do decodificador. Nesse caso, passe a matriz do `SurfaceTexture`.
- `SsrRenderer.displayHeight` recebe a altura do vídeo na tela, em pixels. É opcional: sem ela, vale a altura do viewport.
- No Media3, o `draw` pode ser chamado dentro de um `BaseGlShaderProgram`.
- Troque o nome do pacote na primeira linha dos dois arquivos.

## Tempo num celular simples

Medido na placa de vídeo de um Galaxy A05 (Mali-G52 MC2), um aparelho de entrada, com saída em 1280×720:

| Vídeo | Anime e Nítido | Versões leves |
|---|---|---|
| 848×480 | 9,6 ms | 8,0 ms |
| 1024×576 | 12,3 ms | 9,0 ms |
| 1280×720 | 16,2 ms | 11,1 ms |

Um quadro a 24 por segundo dura 41,7 ms. O teste rodou estes shaders no Chrome do celular, com 8 quadros seguidos por medida e sem decodificar vídeo ao mesmo tempo. Outros aparelhos não foram medidos.

Com o vídeo tocando no player, em 704×396 e tela cheia, a placa baixa a própria velocidade para poupar bateria e o tempo sobe: 22 ms na rede principal e 19 ms na leve, sem perder quadros.

O código se ajusta sozinho:

- Mede a placa de vídeo no começo e de tempos em tempos. A rede principal passa para a leve acima de 23 ms, e a leve dá lugar ao bicúbico com nitidez acima de 30 ms.
- Sem o medidor `GL_EXT_disjoint_timer_query`, usa só a rede leve.
- Desliga as redes com o aparelho quente ou em economia de energia.
- Só usa as redes quando a imagem na tela é pelo menos 12,5% mais alta que o vídeo. Um vídeo 720p numa tela de 720 linhas, por exemplo, não passa por elas.
