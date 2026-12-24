# App nativo: o que foi feito, medido e o que falta

**Data:** 23/12/2026 · **Versão:** 0.1.0 · **Onde foi testado:** emulador Android 17 e máquinas do GitHub.
**Nenhum celular físico foi usado ainda.** Tudo o que depende de um (tempo de resposta, calor, bateria, voz real
de vocês) está marcado como não medido.

O dono do produto pediu para refazer o app com liberdade de escolha e usá-lo em casa, com o filho. Por isso as
tarefas AND-01 a AND-13 foram feitas de uma vez, e não uma a uma. Os aceites do plano continuam valendo como
régua, e aqui está o que passa e o que não passa.

## Situação por tarefa

| Tarefa | Situação | O que falta |
|---|---|---|
| AND-00 #116 base congelada | PWA intacto: nada mudou fora de `android/`, `docs/` e dos fluxos novos | Matriz de portabilidade: não se aplica, ver [ADR 0001](../adr/0001-motor-novo.md) |
| AND-01 #117 projeto e CI | Feito: `android.yml` testa, analisa e monta a cada mudança | — |
| AND-02 #118 corpus e protocolo | Feito com gravações públicas, separadas por falante | Não há brasileiros nas gravações. (Corrigido em 24/12: existe um corpus aberto, o Speech Accent Archive, com 58 brasileiros; entra como prova, item 143 da [evolução](../evolucao.md)) |
| AND-03 #119 modelo de fonemas | Feito: modelo escolhido, convertido e publicado com SHA-256 | — |
| AND-04 #120 captura e inferência | Feito, igual ao laboratório nos testes | Medir em celular |
| AND-05 #121 léxico e alinhamento | Feito, com variantes e fala emendada | — |
| AND-06 #122 diagnóstico por som | Feito | — |
| AND-07 #123 **gate acústico** | **Não passa como foi escrito.** Ver “Pronúncia” | Precisão por som abaixo de 80%; teste com vocês no celular |
| AND-08 #124 motor pedagógico | Trocado por um motor novo ([ADR 0001](../adr/0001-motor-novo.md)) | — |
| AND-09 #125 banco e recuperação | Feito: perfis, histórico, cópia em arquivo, conversa interrompida recuperada | — |
| AND-10 #126 variedade | Feito: 223 textos diferentes em 240 atividades (meta: 200) | — |
| AND-11 #127 vozes e escuta | Feito, tudo local | Tempo e bateria em celular |
| AND-12 #128 treino e progresso | Feito | — |
| AND-13 #129 conversa e gramática | Feito, com e sem modelo de linguagem, por voz ou escrevendo | — |
| AND-14 #130 uso real | **Pendente** | Precisa do celular |
| AND-15 #131 conversa livre | Feito como parte opcional | Medir em celular; só inglês |

## Pronúncia

Tudo foi medido com o código e os arquivos do app (`core/…/bench/Bench.kt`), em gravações, vozes e frases que não
participaram do ajuste.

**Quando não há erro.** Quarenta pessoas nativas lendo livros (LibriSpeech, quase 15 mil palavras):

| Como | Palavras marcadas | Marcadas com certeza |
|---|---|---|
| Gravação limpa | 1,0% | 0,2% |
| Com eco, ruído e outro microfone | 1,3% | 0,3% |
| Com voz de criança simulada, no perfil de criança | 0,4% | 0,3% |

**Quando há um erro.** A mesma frase dita por centenas de vozes sintéticas, americanas e britânicas, com um único som
trocado como um brasileiro trocaria. Duas rodadas, 96 casos por erro (a margem é de uns 10 pontos):

| Troca | O app percebe | E acerta qual foi |
|---|---|---|
| think → “sink” | 91% | 90% |
| think → “tink” | 91% | 74% |
| think → “fink” | 44% | 25% |
| mother → “mozer” | 84% | 72% |
| mother → “moder” | 75% | 58% |
| house → “rouse” | 97% | 93% |
| red → “hed” | 94% | 90% |
| tea → “tchi” | 88% | 71% |
| dinner → “djiner” | 88% | 78% |
| ship → “sheep” | 66% | 41% |
| sheep → “ship” | 75% | 54% |
| good → “gúd” longo | 62% | 48% |
| bad → “bed” | 12% | 3% |
| ball → “bau” | 83% | 56% |
| come → sem o M | 73% | 50% |
| school → “eschool” | 56% | 55% |
| big → “bigui” | 42% | 35% |
| the, this, that → “de, dis, dat” | 28% | 8% |

Juntando os 40 tipos de troca testados, inclusive os raros em brasileiros e os das palavrinhas, o app percebe metade (49%).

**Contra especialistas.** Cinco professores deram notas a 2.500 frases de alunos chineses (speechocean762, metade
crianças). Correlação entre as notas do app e as deles:

| | Geral | Pronúncia | Fluência | Ritmo e melodia |
|---|---|---|---|---|
| Adultos | 0,83 | 0,80 | 0,87 | 0,85 |
| Crianças | 0,53 | 0,47 | 0,63 | 0,63 |

Som por som, eles discordam do app: dos sons que o app marca em adultos, os professores só chamaram de errados 25%, e de
imperfeitos 36%. Fomos ver por quê. O app marcou “TH dito como S” em 55% dos TH desses alunos. Em 71% desses casos, o
modelo que escuta a frase inteira, treinado à parte, também ouviu S; os professores deram nota perfeita a 40% deles. Em
nativos, a mesma regra disparou em 1 de 304 lugares. Nas trocas mais típicas, portanto, boa parte da diferença é
tolerância dos professores, e não engano do app. Não dá para dizer quanto sem alguém ouvir caso a caso.

**O gate AND-07**, como o plano escreveu:

| Critério | Medido | Passa? |
|---|---|---|
| Precisão ≥ 80% | 25% contra os professores | **Não** |
| Achar ≥ 50% dos erros | 49% de todas as trocas; 14 das 18 da tabela passam de 50% | No limite |
| Alarme falso ≤ 5% nos sons certos | 1% das palavras de nativos | Sim |
| Cobertura ≥ 80% | 99% das frases avaliadas | Sim |
| Brasileiros de verdade, celular físico | não testado | **Falta** |

O app foi em frente por decisão do dono, para uso em casa. Quando ele diz qual foi a troca, quase nunca é alarme falso em
nativos; o “pode ficar mais claro” é um convite para repetir. Mede-se de novo com vocês, no celular.

Como as notas foram esticadas para acompanhar a distribuição das notas dos professores (`tools/lab/spread.py`) usando
estes mesmos alunos, a semelhança das médias não é prova de nada; a correlação é.

## Gramática

Medido com o código e a rede do app (`core/…/bench/GrammarBench.kt`):

| Conjunto | Resultado |
|---|---|
| 79 frases longas de brasileiro, com 135 erros | 133 erros corrigidos |
| 143 frases curtas com um erro | 138 corrigidas |
| 1.629 frases certas | 10 mudadas (0,6%), quase sempre para outra forma também certa |
| Regras próprias em 15.171 frases certas | nenhuma mudada |

As frases de brasileiro foram escritas para este projeto, e parte das regras nasceu delas. Em fala nova o acerto
será menor. O reconhecimento de voz às vezes **conserta o erro sozinho** antes de o app ver: numa amostra de 286
frases erradas ditas por vozes sintéticas, isso aconteceu em 10%. Esses erros passam sem aviso.

## Aulas

- 223 textos diferentes em 240 atividades simuladas; palavras soltas são 3% do que se fala numa aula.
- Uma palavra só é isolada depois de um tropeço nela, uma vez, e volta para a frase em seguida.
- Todas as frases vêm de nativos (Tatoeba). Cada uma passou por filtros e por uma leitura, ver
  `tools/content/review_sentences.py`. Um modelo de linguagem leu
  18.081 pares e 14.915 entraram. Testado com frases de resposta conhecida, ele deixou passar 3 de 160 impróprias para
  criança e pegou 71% das traduções erradas; por isso há também filtros de expressões e regras de tempo, número, negação e
  falsos amigos. Uma frase estranha ainda pode aparecer: avise.

## Vozes, rosto e conversa

- Quatro pessoas: Grace e Marcus (EUA), Olivia e Tom (Inglaterra). Os outros sotaques pedidos ficaram para depois:
  as vozes abertas que testamos soam americanas quando imitam os outros (31 de 32 falantes, por um
  classificador de sotaque).
- Um transcritor entendeu as vozes britânicas com no máximo 4% de palavras erradas. Ninguém ouviu e aprovou as
  vozes ainda: **essa parte é de vocês.**
- Transcrição (Parakeet) em alunos reais: 16% de palavras erradas em adultos e 22% em crianças, a melhor entre
  quatro opções testadas.
- Conversa livre (Gemma 4 E2B) em 10 conversas simuladas: não saiu do papel, 9 deslizes pequenos de regra em 78
  respostas, cerca de 1,5 s por resposta num servidor comum. Sem essa parte, 78 situações com roteiro.

## O que foi exercitado no emulador

Primeiro uso, download real com conferência, ligação com as quatro pessoas, câmera, resposta escrita, relatório,
aula completa com um aluno sintético que erra de propósito, revisão, perfil de criança, régua avançada, tema escuro,
cópia de segurança e restauração, telefone tocando no meio da conversa, sair e voltar, app morto no meio da
conversa e recuperação, sessenta toques seguidos atropelando a voz e o microfone, cena criada a partir de um pedido em português (com um modelo pequeno, só para provar o
caminho).

## O que não funciona bem

- **Crianças:** as notas concordam bem menos com os especialistas (0,53 contra 0,83 em adultos). Por isso o perfil de
  criança só marca o que os dois ouvidos têm certeza. Use as notas dela como incentivo, não como veredito.
- **“the”, “this”, “that” com D:** o app quase não percebe, porque nativos também amolecem esses sons. “Bad/bed” idem.
- **Sílaba tônica:** o app não julga. O acerto medido (AUC 0,73) é baixo para dizer a alguém que errou.
- **Emulador:** lento, por desenhar e calcular tudo no processador. Os tempos dele não dizem nada sobre um celular.

## Como repetir as medidas

| Medida | Onde |
|---|---|
| Notas contra especialistas | `android-lab-speech.yml` |
| Segundo ouvido, limites e contagem final | `android-lab-ear.yml`, artefato `hearing-report` |
| Gramática | `./gradlew :core:bench` e `GrammarBench` |
| Conversas simuladas | `android-lab-language.yml` |
| Leitura das frases | `android-lab-sentences.yml` |
| Variedade das aulas | `LearningTest`, em `./gradlew :core:test` |
