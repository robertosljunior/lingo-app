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
| AND-02 #118 corpus e protocolo | Feito com gravações públicas, separadas por falante | Não há brasileiros nas gravações: não existe corpus aberto |
| AND-03 #119 modelo de fonemas | Feito: modelo escolhido, convertido e publicado com SHA-256 | — |
| AND-04 #120 captura e inferência | Feito, igual ao laboratório nos testes | Medir em celular |
| AND-05 #121 léxico e alinhamento | Feito, com variantes e fala emendada | — |
| AND-06 #122 diagnóstico por som | Feito | — |
| AND-07 #123 **gate acústico** | **Não passa como foi escrito.** Ver “Pronúncia” | Precisão por som abaixo de 80%; teste com vocês no celular |
| AND-08 #124 motor pedagógico | Trocado por um motor novo ([ADR 0001](../adr/0001-motor-novo.md)) | — |
| AND-09 #125 banco e recuperação | Feito: perfis, histórico, cópia em arquivo, conversa interrompida recuperada | — |
| AND-10 #126 variedade | Feito: 225 textos diferentes em 240 atividades (meta: 200) | — |
| AND-11 #127 vozes e escuta | Feito, tudo local | Tempo e bateria em celular |
| AND-12 #128 treino e progresso | Feito | — |
| AND-13 #129 conversa e gramática | Feito, com e sem modelo de linguagem, por voz ou escrevendo | — |
| AND-14 #130 uso real | **Pendente** | Precisa do celular |
| AND-15 #131 conversa livre | Feito como parte opcional | Medir em celular; só inglês |

## Pronúncia

@@PRONUNCIA@@

## Gramática

Medido com o código e a rede do app (`core/…/bench/GrammarBench.kt`):

| Conjunto | Resultado |
|---|---|
| 79 frases longas de brasileiro, com 135 erros | 133 erros corrigidos |
| 143 frases curtas com um erro | 134 corrigidas |
| 1.629 frases certas | 6 mudadas (0,4%), metade para melhor |
| Regras próprias em 15.756 frases certas | nenhuma mudada |

As frases de brasileiro foram escritas para este projeto, e parte das regras nasceu delas. Em fala nova o acerto
será menor. O reconhecimento de voz às vezes **conserta o erro sozinho** antes de o app ver: numa amostra de 286
frases erradas ditas por vozes sintéticas, isso aconteceu em 10%. Esses erros passam sem aviso.

## Aulas

- 225 textos diferentes em 240 atividades simuladas; palavras soltas são 3% do que se fala numa aula.
- Uma palavra só é isolada depois de um tropeço nela, uma vez, e volta para a frase em seguida.
- Todas as frases vêm de nativos (Tatoeba). Cada uma passou por filtros e por uma leitura, ver
  `tools/content/review_sentences.py`. @@FRASES@@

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
conversa e recuperação, cena criada a partir de um pedido em português (com um modelo pequeno, só para provar o
caminho).

## O que não funciona bem

- **Crianças:** as notas concordam menos com os especialistas (0,59 contra 0,85 em adultos, na frase inteira).
  Para o seu filho, use as marcas como convite para tentar de novo, não como veredito.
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
