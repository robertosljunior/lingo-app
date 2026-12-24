# Terceira rodada: não ensinar errado, e conversar de verdade

**Data:** 24/12/2026 · **Versão:** 0.3.0 · **Onde foi testado:** testes automáticos, emuladores no GitHub e laboratório.
**Nada aqui foi medido num celular de verdade, e ninguém ouviu e aprovou as vozes.** O quadro item a item, com os cinco lotes, está em
[`evolucao.md`](../evolucao.md). Continuam valendo o [primeiro](2026-12-23-app-nativo.md) e o [segundo](2026-12-23-segunda-rodada.md) relatórios
para o que não aparece aqui.

## Conversa

“Antes” é o app da manhã de 24/12, já com os lotes 1 a 4, a não ser quando a linha diz outra coisa.

| O que foi medido | Antes | 0.3.0 | De onde vem a prova |
|---|---|---|---|
| Perguntas feitas com outras palavras que recebem a resposta certa, sem o modelo de linguagem | 16,9% | **48,9%** | 425 perguntas escritas por outro modelo, que não viu como a cena as espera, e separadas à mão. As cenas ímpares só foram lidas depois de tudo fixado. Repetido depois em 507 perguntas de mais 30 cenas: 50,1% (antes, 20,5%) |
| … que recebem uma resposta trocada | 1,9% | **0,9%** | as mesmas; na repetição, 0,2% |
| Perguntas que a cena não sabe, respondidas com outra coisa | 3,8% | 10,8% | 130 perguntas; na repetição, 9,2% de 120. **Piorou**: é o preço das duas linhas de cima |
| O que a própria cena manda perguntar, sem resposta | 64 de 128 (lote 1) | 8 de 1.416 | teste do núcleo |
| Maneiras de cumprir um objetivo que são reconhecidas | 14 de 1.089 | 482 de 1.089 | cada maneira escrita é escondida, uma de cada vez. 38 cumprem outro objetivo da cena |
| Objetivos marcados quando se fala de outra coisa | quase nenhum | 38 de 243 | dez frases de uma padaria ditas em 81 outras cenas. Lidos um a um, uns 15 têm razão (“Ask the price” com “How much is it all together?”) e uns 23 não |
| Alunos cortados no meio da frase | 7,1% | 3,0% | 249 alunos do speechocean762 (execução 51548008656) |
| Fala em português percebida | não existia | 94,4%, com até 0,1% do inglês confundido | sétimo exame, com pessoas que não entraram em nenhum outro |

## Correção da fala

Exame completo dos próprios arquivos do app (execução 51607104430) contra o do app da manhã do mesmo dia (51573078829), com as mesmas
gravações de alunos e de nativos. Os professores são os do speechocean762: chineses aprendendo inglês, não brasileiros.

| | Antes | 0.3.0 |
|---|---|---|
| Sons que os professores acharam errados e o app marca, adultos | 54,1% | **63,0%** |
| Sons bons marcados à toa, adultos | 5,4% | 5,4% |
| Sons errados que o app marca, crianças | 61,6% | 59,9% |
| Sons bons marcados à toa, crianças | 4,2% | **3,7%** |
| Palavras de nativos marcadas: gravação limpa, voz de criança, sala barulhenta | 0,97%, 0,47%, 1,33% | **0,79%, 0,39%, 1,25%** |
| “TH” de nativos marcado no fim da palavra (“month”) | 12 de 86 | **2 de 132** |
| “TH” de nativos marcado no meio (“without”) | 7 de 86 | **4 de 123** |
| Nota geral, mediana: app e professores | 78 e 80 (adultos), 77 e 80 (crianças) | iguais |
| Acordo com os professores na nota geral | 0,82 e 0,54 | iguais |

**O que custou.** No fim da palavra, o app agora acha 60% dos “monS” e “monT” e 12% dos “monF”; antes, quando o fim, o meio e o começo eram
julgados juntos, achava entre 73% e 94% dos três. Os outros 64 tipos de troca são achados como antes (54,2% e 54,0%; em palavrinhas, 42,8% e 42,0%).

**Como se escolheu.** A régua foi escrita antes do exame: no máximo 5% dos “TH” de nativos no fim e no meio, com outros leitores, e nada a mais
no total. A primeira versão não passou (7%) e foi refeita; trocar todos os limites de uma vez perdia trocas em palavrinhas, então só os
desses dois lugares mudaram.

## Celulares virtuais

Versão 0.3.0 com todos os modelos, em modo avião depois de baixar tudo (execução 51621381135). Um aluno simulado fala, sai no meio da ligação,
volta, toca duas vezes, interrompe e cria uma cena própria.

| | 6 GB, conversa livre | 8 GB, conversa livre | 6 GB, guiada, letra 1,35 | 8 GB, conversa longa |
|---|---|---|---|---|
| Ligações | 3 | 3 | 3 | 1, com 24 respostas em 5,7 minutos |
| Quedas | 0 | 0 | 0 | 0 |
| Memória que só o Lingo usa, no máximo | 998 MB | 834 MB | 515 MB | 689 MB |
| Espera pela resposta: metade das vezes | 4,5 a 6,2 s | 5,1 a 5,3 s | 1,8 a 2,3 s | 4,3 s |
| Espera pela resposta: 95% das vezes | 7,1 a 9,6 s | 7,1 a 8,0 s | 1,8 a 2,6 s | 4,8 s |

Quem fala por cima, com a experiência ligada, é ouvido em 3 de 3 vezes, sem perder o começo.

**Por cima da 0.2.1** (execução 51624692279): uma pessoa com uma ligação feita na versão publicada recebe a nova. O banco passa da versão 1
para a 2 inteiro, com as mesmas 13 falas, 104 evidências, 18 habilidades, o nome e a nota, e uma ligação na versão nova termina bem.

## O que foi medido e não entrou

- **Corretor de gramática treinado no Colab:** corrige 16 erros a mais em 567, e mexe em 34 frases certas a mais.
- **Ouvir se duas palavras se tocaram:** a primeira rede acha 76% das pausas, e a régua é 80%. A segunda está em treino.
- **Ênfase (“I asked for the BLUE one”):** nenhuma voz pronta destaca uma palavra a pedido.
- **Critério AND-07:** não passa como foi escrito.

## O que falta saber

- Se o app cai no celular do dono, onde caiu duas vezes com a 0.2.1. Em emulador nenhum caiu, em nenhuma versão, então a causa **não está provada**.
- Quanto tempo as respostas demoram num aparelho de verdade: o emulador não tem placa de vídeo.
- Se “ship” e “sheep” são bem ouvidos em brasileiros: acerta 0,65 numa escala em que 0,5 é chute.
