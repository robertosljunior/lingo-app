# Segunda rodada: gente, lugares, grupo e memória

**Data:** 23/12/2026 · **Versão:** 0.2.1 · **Onde foi testado:** emuladores (no computador e no GitHub) e laboratório.
Continua valendo o [primeiro relatório](2026-12-23-app-nativo.md) para tudo o que não aparece aqui.

## O que foi pedido e o que existe

| Pedido | Hoje |
|---|---|
| Mais mulheres de várias origens e mais crianças | 20 pessoas: 12 mulheres, 3 homens e 5 crianças. Rostos pintados por computador a partir de uma descrição; ninguém é real |
| Gente ao fundo e ruído de verdade | 29 lugares com 227 gravações abertas, cães, pássaros, risadas e conversa ao longe |
| Ligação com três ou mais | 31 cenas escritas para 2 ou 3 pessoas e quem aprende; elas se interrompem, riem juntas e falam umas das outras. Cenas próprias também podem ter até 3 pessoas |
| Jogos, reunião, compras, família | Blocos, kart e pista de obstáculos sem marca nenhuma; projeto atrasado, entrevista, presente, mercado, almoço de domingo |
| Registro quando o app cai | Aviso ao reabrir, motivo em palavras simples, botão para enviar |

## A queda no celular

O dono instalou a 0.1.0 num celular de verdade, completou uma ligação, pediu uma cena personalizada e o app fechou duas
vezes numa ligação. O aparelho e a memória dele ainda não são conhecidos. **A causa não está provada.** O que se sabe:

- Uma cena personalizada pede a Conversa livre. Dali em diante **toda** ligação carrega também o modelo de linguagem.
- A 0.1.0 não media memória nenhuma antes disso.
- Fechar uma conversa enquanto o modelo escreve, ou desligar no meio, **não** derruba o app no emulador. Mas congelava a
  tela até a última palavra, e quem era interrompido não respondia mais. Os dois defeitos foram corrigidos.
- Do Android 17 em diante o sistema fecha o app que passa de uma cota: 4 GB num aparelho de 6 GB, 5 GB num de 8 GB
  ([documentação](https://source.android.com/docs/core/perf/memory-limiter)). Nas outras versões, fecha quando falta memória para todos.

O mesmo caminho (perfil novo, cena “pedir um café e um bolo numa padaria”, sete falas, relatório, segunda ligação com cinco
falas) foi feito por um programa em quatro aparelhos virtuais, com o modelo grande de verdade
(`android-lab-phone.yml`), três vezes na versão nova e duas ou três na 0.1.0:

| No pior momento | 0.1.0, 6 GB | 0.1.0, 8 GB | Agora, 6 GB | Agora, 8 GB |
|---|---|---|---|---|
| Memória que só o Lingo usa | 2,1 a 2,5 GB | 2,2 a 2,6 GB | 0,8 a 0,9 GB | 0,8 a 1,0 GB |
| Memória disponível no aparelho | 1,9 a 2,3 GB | 3,6 a 3,9 GB | 3,3 a 3,4 GB | 5,0 a 5,2 GB |
| Outros apps fechados pelo Android | 2 a 32 | 0 | 0 a 3 | 0 |
| O Lingo caiu | não | não | não | não |

Uma terceira ligação, com uma cena própria para duas pessoas (“combinar um churrasco”), chegou a 1,1 GB na versão nova.

Na 0.1.0 a memória ainda **crescia de uma ligação para outra** e não voltava, o que combina com a história de que a
primeira deu certo e as quedas vieram depois. Na primeira das rodadas, no aparelho de 6 GB, no pior momento de cada etapa:

| | 1ª ligação | Relatório | 2ª ligação | Relatório |
|---|---|---|---|---|
| 0.1.0 | 1.682 MB | 1.984 MB | 2.299 MB | 2.376 MB |
| Agora | 640 MB | 797 MB | 860 MB | 525 MB |

A 0.1.0 não caiu nem ali, então a queda **não foi reproduzida**. Mas no aparelho de 6 GB o sistema já fechava tudo o que podia,
e um celular de verdade tem menos folga: a câmera, a placa de vídeo e os serviços do fabricante também ocupam memória, e lá o
modelo roda na placa de vídeo, o que um emulador não faz. O registro da nova versão deve dizer o que foi.

## De onde vinha tanta memória

Medido no aparelho virtual, contando só o que é do app e o sistema não pode simplesmente esquecer:

| Parte | Antes | Agora | Por quê |
|---|---|---|---|
| Palavras (Parakeet) | 830 MB | 80 MB | Os pesos eram copiados e guardados de novo, rearrumados. Agora são lidos do arquivo |
| Sons (wav2vec2) | 650 MB, crescendo com a frase mais longa | 20 MB | O mesmo, e a memória de trabalho nunca era devolvida |
| Voz de Grace e Marcus | 560 MB | 240 MB | A cada 80 ms de fala ela copiava 49 MB de estado, feito para 80 segundos; e carregava 73 MB para escutar sempre a mesma gravação |
| Cada pacote das outras vozes | 190 MB depois de uma frase longa | 45 MB | Memória de trabalho nunca devolvida |
| **Uma ligação com o modelo grande** | **1,7 GB** | **0,5 a 0,6 GB** | |

Depois de desligar, o relatório abre em 35 a 51 s em vez de 108 a 227 s nesses aparelhos, que fazem tudo no processador: as notas vêm
primeiro, e as sugestões do modelo de linguagem entram na tela quando ficam prontas.

O tempo ficou igual para as palavras (59 s contra 58 s em 196 s de fala) e menor para a voz de Grace e Marcus. As outras
vozes ficaram de 25% a 35% mais lentas. Quando o sistema esquece os pesos, é preciso lê-los de novo: no emulador, de disco
lento, isso custou de 5 a 50 segundos; num celular, a conta é de menos de um segundo, **mas ainda não foi medido**.

## O ouvido

Para ler os pesos do arquivo, o app passou a rodar o reconhecedor sem o sherpa-onnx, desenhando o som como no
treinamento dele. 1.250 frases de alunos (speechocean762), 7.987 palavras:

| Palavras erradas | Adultos | Crianças | Todos |
|---|---|---|---|
| Com o sherpa-onnx | 16,7% | 22,6% | 19,4% |
| Agora | 16,8% | 21,5% | 19,0% |

A diferença total está entre 0,95 ponto a menos e 0,09 a mais (95%): **não piora**; não dá para dizer que melhora.

## Vozes

Escolhidas entre mais de mil falantes já prontos, com as frases que cada pessoa diz no app. Naturalidade por um avaliador
automático (UTMOS, de 1 a 5): de 3,5 a 4,3. Um transcritor erra 5% das palavras em média; os mais difíceis para ele são
Arjun (14%), Tom (14%) e Rohan (12%). Os sotaques mostrados são os que a voz tem: um classificador ouviu Inglaterra em
Aoife, que é da Irlanda, e em Isla, que é da Escócia, com pouca certeza (58%). As vozes das crianças são de adultos,
afinadas. Todas ficam na mesma altura, com 3 dB de diferença entre a mais forte e a mais fraca. **Ninguém ouviu e aprovou
ainda.**

## Lugares

Um modelo que conhece sons ouviu 40 segundos de cada lugar e escolheu entre os 29 nomes:

- **17 acertos de primeira e 23 entre os três primeiros.** Os que ele não reconhece são os quase silenciosos (casa, sala de
  reunião, loja, sala de espera, silêncio) e o mercado de rua, que confunde com estádio.
- Um transcritor perde 0% das palavras no nível leve, 0,2% no real e 4% no difícil. Os mais duros são o navio (22%) e a
  escola (17%), só no difícil.
- O lugar silencia enquanto quem aprende fala, para o microfone não ouvir. Com fones ele continua.

## Conversa em grupo com o modelo

Em conversas simuladas com o modelo de verdade: 6 regras quebradas em 48 respostas, quase sempre falta de pergunta no fim,
que o app completa. Ninguém falou no lugar de quem aprende. Sem o modelo, o roteiro escrito leva a cena até o fim, diga a
pessoa o que disser.

## O que foi exercitado

No emulador, com o modelo grande de verdade (2,5 GB): cena criada a partir de “pedir um café e um bolo numa padaria”,
ligação, resposta escrita, relatório; ligação de uma pessoa e em grupo com três interrupções seguidas de três respostas cada;
desligar no meio; relatório depois de cada uma; cena própria com duas pessoas; ligar de novo enquanto o modelo ainda relia a conversa
anterior. As quatro quedas de propósito (erro, falha interna, travamento, encerrado
pelo sistema), cada uma contada certo ao reabrir. Atualização da 0.1.0 para a 0.2.0 com download real das vozes.

## O que não funciona bem, ou não se sabe

- **Nada foi medido num celular de verdade**, nem o tempo de resposta com o modelo na placa de vídeo.
- Em aparelhos com pouca memória a primeira resposta pode demorar, porque o modelo é lido do disco.
- Os rostos se rasgam de leve perto da orelha quando viram muito; por isso viram pouco.
- Crianças com mais de uma pessoa falando ao mesmo tempo: ninguém testou ainda.

## Como repetir as medidas

| Medida | Onde |
|---|---|
| Uso completo em emuladores de 6 e 8 GB | `android-lab-phone.yml` |
| Reconhecedor com e sem sherpa-onnx | `android-lab-ears.yml` |
| Lugares | `android-lab-places.yml` |
| Vozes e elenco | `android-lab-voices.yml`, `android-lab-cast.yml` |
| Conversas em grupo | `android-lab-language.yml` |
| Memória e tempo de cada parte, e quedas de propósito | `adb shell am start -n app.lingo.speak/.MainActivity --es lab ears` (ver `Lab.kt`) |
