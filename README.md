<h1 align="center">SSR</h1>

<p align="center">
<b>Selrach Super Resolution</b><br>
Upscale de anime em tempo real para PC e Android, com redes neurais treinadas do zero.
</p>

<p align="center"><img src="docs/capa.jpg" alt="Cena de Campione! em 720p, desligado à esquerda e com SSR Nítido Ultra à direita"></p>

O SSR amplia o vídeo para o tamanho da tela e redesenha as linhas do anime enquanto ele toca. Foi criado para o [SelrachAni](https://github.com/Selrach45/SelrachAni) e está aqui em duas versões:

| Versão | Para quê | Onde está |
|---|---|---|
| **PC** | O player mpv no computador | [`shaders`](shaders) e [`input.conf`](input.conf) |
| **Android** | Apps com OpenGL ES 3, em Kotlin | [`android`](android) |

As duas têm um modo fiel ao original e o Nítido, de traço mais firme, além de versões leves para aparelhos mais fracos.

*English: SSR is a set of real-time anime upscaling networks, trained from scratch. For PC, copy `shaders/` and `input.conf` to your mpv config folder and press Ctrl+1 to Ctrl+5. For Android, see the Kotlin and OpenGL ES 3 code in `android/`. Comparisons with Anime4K are below.*

## Comparações no PC

Cenas de episódios reais, sem redução nem compressão feita de propósito. Cada quadro foi capturado no mpv, em tela de 1440p, com o recorte ampliado 1,5×. Nenhum desses animes entrou no treino.

O Anime4K aparece no modo indicado para cada resolução e também no modo A, o de traço mais forte. Abra a imagem para ver no tamanho original.

### 1080p

![Comparação em 1080p](docs/1080p.jpg)

### 720p

![Comparação em 720p](docs/720p.jpg)

### 480p e 576p

![Comparação em 480p](docs/480p.jpg)

## Medidas no PC

**Força do traço** é o contraste das linhas em relação ao vídeo sem shader (100%). Média de 12 cenas de 11 animes, 4 por resolução. Onze delas estão nas imagens acima. Mais alto quer dizer linha mais marcada, não necessariamente mais fiel.

| Vídeo | Anime4K indicado | Anime4K modo A | SSR fiel (Ultra) | SSR Nítido (Ultra) |
|---|---|---|---|---|
| 480p | 109% (modo C) | 140% | 116% | **144%** |
| 720p | 128% (modo B) | 132% | 107% | **143%** |
| 1080p | 136% (modo A) | 136% | 141% | **144%** |

**Fidelidade** foi medida em 6 animes fora do treino: o quadro em alta é reduzido e comprimido, passa pelo shader e é comparado com o original.

| Teste | Shader | PSNR ↑ | SSIM ↑ | GMSD ↓ |
|---|---|---|---|---|
| Baixa resolução (360p e 540p) | Anime4K modo C | 41,92 | 0,9793 | 1,48 |
| | **SSR Anime Ultra** | **43,44** | **0,9829** | **1,37** |
| | SSR Anime | 43,13 | 0,9824 | 1,42 |
| | SSR Anime Leve | 42,73 | 0,9816 | 1,46 |
| 1080p | Anime4K modo A | 36,15 | 0,9605 | 3,99 |
| | **SSR HD Ultra** | **36,38** | **0,9650** | 3,68 |
| | SSR HD | 36,33 | 0,9640 | **3,53** |

**Tempo por quadro**, de 1080p para 1440p, em uma RTX 5070:

| Shader | Tempo |
|---|---|
| Anime4K modo A | 6,2 ms |
| SSR HD | 7,1 ms |
| SSR HD Ultra | 16,3 ms |

## Android

São redes menores, feitas para gastar pouco: 8 canais, 2 ou 3 passadas e tudo em 8 bits.

![Comparação das redes do Android](docs/android.jpg)

Tempo por quadro num Galaxy A05, um aparelho de entrada, com saída em 1280×720 e sem vídeo decodificando ao mesmo tempo:

| Vídeo | Anime e Nítido | Versões leves |
|---|---|---|
| 848×480 | 9,6 ms | 8,0 ms |
| 1024×576 | 12,3 ms | 9,0 ms |
| 1280×720 | 16,2 ms | 11,1 ms |

O código mede a placa de vídeo, troca para a rede leve quando precisa e desliga tudo com o aparelho quente ou em economia de energia. As outras medidas e o modo de usar estão em [android](android).

## O que esperar

- Em 1080p, SSR e Anime4K ficam parecidos a olho nu. A vantagem aparece nas medidas e no zoom.
- A maior diferença visível está em 480p e 720p com o Nítido.
- Em um teste que simula anime antigo e borrado em 1080p, o Anime4K modo A foi mais fiel que o SSR HD (SSIM 0,8925 contra 0,8847).
- No celular, o modo Anime muda pouco a imagem. A diferença visível está no Nítido.
- Nenhum shader recupera o que o arquivo já perdeu. Em vídeo muito comprimido ou borrado o ganho é pequeno.
- O teste de fidelidade usa uma degradação parecida com a do treino do SSR, o que pode favorecê-lo.

## Qual usar no PC

| Vídeo | Fiel ao original | Traço mais firme |
|---|---|---|
| 1080p | `SSR_HD` | `SSR_HDNitido` |
| 720p | `SSR_Anime` | `SSR_HD` |
| 480p e 576p | `SSR_Anime` | `SSR_Nitido` |

Cada um tem uma versão `_Ultra`, para placas de vídeo fortes. Para placas mais fracas, use `SSR_Anime_Leve` ou `SSR_Nitido_Leve`. Nos painéis, o SSR Nítido Ultra em 720p é o `SSR_HD_Ultra`.

`SSR_Cinema` e `SSR_Cinema_Leve` são para filmes e séries com atores. Eles são de uma geração anterior e não entraram nas comparações.

## Instalação no PC

1. Copie a pasta `shaders` e o arquivo `input.conf` para a pasta de configuração do mpv (`%APPDATA%\mpv` no Windows, `~/.config/mpv` no Linux e no macOS). Se você já tem um `input.conf`, junte as linhas.
2. Abra um vídeo e use os atalhos:

| Atalho | Shader |
|---|---|
| Ctrl+1 | SSR Anime Ultra |
| Ctrl+2 | SSR Nítido Ultra |
| Ctrl+3 | SSR HD |
| Ctrl+4 | SSR HD Ultra |
| Ctrl+5 | SSR HD Nítido Ultra |
| Ctrl+0 | Desligar |

Para deixar um sempre ligado, coloque no `mpv.conf`:

```
vo=gpu-next
glsl-shaders="~~/shaders/SSR_HD.glsl"
```

Os shaders só entram quando o vídeo é ampliado ou exibido perto do tamanho original. Na primeira vez, o Ultra pode levar alguns segundos para montar. Testado no Windows, com `vo=gpu-next` e Direct3D 11.

## Como funciona

Redes convolucionais pequenas redesenham o brilho do vídeo no dobro da resolução, e o resultado é ajustado ao tamanho da tela. O vídeo nunca é reduzido antes de passar pela rede.

- **PC:** as versões HD usam cada leitura de textura duas vezes, o que deixa o SSR HD com custo perto do Anime4K.
- **Android:** as redes de anime leem 5 pontos em cruz no lugar de 9, o que pesa menos em placas de vídeo de celular.

O treino foi feito em PyTorch com pares de quadros em alta e em baixa resolução. Nenhum dado de treino está neste repositório.

## Créditos e licença

- A forma das camadas segue o [ArtCNN](https://github.com/Artoriuz/ArtCNN), de João Chrisóstomo e Kacper Michajłow (MIT). Os pesos foram treinados do zero para o SSR. Veja [CREDITOS.md](CREDITOS.md).
- [Anime4K](https://github.com/bloc97/Anime4K), de bloc97 (MIT), é a referência das comparações.
- Os shaders e o código do SSR estão sob a licença [MIT](LICENSE).
- As imagens dos animes pertencem aos seus donos. Elas aparecem só para comparação e não fazem parte da licença MIT.
