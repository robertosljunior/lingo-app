# Piloto com brasileiros: protocolo

Item 53 da lista. Isto é um plano pronto para usar, não um resultado: **ninguém foi convidado e nada foi gravado.** Começa só
quando o dono decidir, com adultos que aceitem por escrito. Gravação da família não entra, a menos que ele autorize
separadamente.

## Para que serve

As medidas de hoje vêm de quatro lugares: vozes sintéticas com um erro só, alunos chineses avaliados por professores
(speechocean762), nativos lendo (LibriSpeech) e 57 brasileiros lendo o mesmo parágrafo (Speech Accent Archive). Falta o que
mais importa: **brasileiros falando no celular, com frases variadas e conversa livre**, e ouvidos treinados dizendo o que saiu.

O piloto responde a três perguntas:

1. Quando o app aponta um som, uma pessoa que entende de fonética ouve a mesma coisa?
2. Quando a pessoa ouve um desvio, o app aponta?
3. Quando o app diz que duas palavras ficaram separadas, houve mesmo uma pausa?

## Quem e quanto

| | Mínimo | Observação |
|---|---|---|
| Pessoas | 10 adultos nascidos no Brasil | pelo menos 3 regiões, 4 mulheres e 4 homens, níveis A2 a C1 |
| Trechos anotados no teste | 200 | pelo menos 15 por pessoa |
| Trechos de ajuste | 100 | de **outras** 4 pessoas, que nunca entram no teste |

Dez pessoas dão um piloto, não uma prova. O relatório informa quantos casos de cada som apareceram de verdade. Um som com
menos de 20 casos fica como “sem dados”, sem porcentagem.

## Consentimento

Antes de gravar, cada pessoa lê e assina um texto curto que diz:

- para que servem as gravações: medir o Lingo, um aplicativo pessoal, sem venda;
- quem ouve: o dono e quem anotar, mais ninguém;
- onde ficam: num disco do dono, protegido por senha, fora do GitHub, do Colab e de qualquer nuvem;
- até quando: são apagadas 90 dias depois do relatório, ou no mesmo dia em que a pessoa pedir;
- que ninguém será identificado: no arquivo há só um número (P01, P02…), a região, a faixa de idade e o tempo de estudo;
- que as gravações **não treinam** nenhum modelo.

Quem não assinar não grava. Menores de 18 anos ficam fora deste piloto.

## O que cada pessoa grava

Cerca de 25 trechos, em duas trilhas que **nunca se misturam na conta**. São usos diferentes da voz, com erros diferentes.

**Trilha A, leitura guiada (16 frases).** Frases inteiras, nunca palavras soltas, tiradas do banco do app. Cada família
aparece em pelo menos 4 frases:

| Família | Exemplo de frase |
|---|---|
| ship/sheep | “I need to leave this big city.” |
| bad/bed | “My dad had a bad headache.” |
| TH de “think” e de “this” | “I think they are both from the north.” |
| vogal a mais | “She stopped at a small school in Spain.” |
| consoantes do fim | “The last bus left at eight.” |
| T e D antes de “i” | “Did the team eat at ten?” |
| R e H do começo | “Her house is right behind the hotel.” |
| M, N e NG do fim | “Someone sang a song at the station.” |
| palavras que se ligam | “Pick it up and turn it on.” |

**Trilha B, fala livre (9 respostas).** Três ligações guiadas do próprio app: No café, uma reunião de trabalho e um assunto
livre. Ninguém lê nada.

Condições, iguais para todos: o celular da própria pessoa na mão, sem fone, num cômodo comum. Em 5 das frases da trilha A, uma
segunda gravação com rua ou conversa ao fundo. O áudio é guardado como o app o recebe (16 kHz, mono).

## Anotação

Duas pessoas anotam **sem ver o que o app disse** e sem conversar entre si. Uma terceira decide onde discordarem.

- **Por som:** certo; trocado, e por qual som; faltou; vogal a mais; **não dá para saber**.
- **Por fronteira entre palavras:** ligadas; pausa; pausa entre duas ideias; não dá para saber.
- **Por frase:** dá para entender de primeira? (sim, com esforço, não)

Sotaque não é erro. “Water” com T britânico, “car” sem R e “gonna” são “certo”.

Antes das contas, mede-se a concordância entre as duas pessoas (kappa de Cohen). Abaixo de 0,6 num som, ele sai da conta: se
quem ouve bem não concorda, não há como cobrar isso do app.

## Contas, decididas antes

Os limites do app ficam congelados no commit escolhido **antes** de abrir as gravações do teste.

Para cada som e cada trilha: verdadeiros e falsos positivos, verdadeiros e falsos negativos, abstenções, precisão, detecção,
alarmes falsos e cobertura, com intervalo de 95% sorteando **pessoas**, não trechos. Um erro real que o app deixou de julgar
conta como não encontrado.

A régua é a do projeto (AND-07): precisão de 80% ou mais, detecção de 50% ou mais, no máximo 5% de alarmes falsos em sons
aceitáveis e 80% de cobertura. O som que não passar continua no app como treino, sem diagnóstico. Para as ligações entre
palavras vale a régua própria do item 147.

O relatório mostra tudo, inclusive o que saiu pior do que o esperado.

## O que já está pronto

- o app grava, avalia e guarda por fala, só no celular;
- `core/bench/Bench.kt` avalia uma pasta de gravações com o código do app e escreve cada decisão;
- `tools/lab/habits.py` faz as contas por som, com intervalos;
- `tools/pilot/pilot.py` cuida do resto, só no disco local: número no lugar do nome, gravação sem etiquetas, uma página para as
  duas anotações cegas e outra para o desempate, kappa, a tabela da AND-07 **uma única vez**, a saída de quem pedir no mesmo dia e o
  fim do prazo. Foi ensaiado do começo ao fim com pessoas inventadas ([P1-02](pos-0.5/evidence/P1-02.md),
  [P1-07](pos-0.5/evidence/P1-07.md)). Por “20 casos” ele entende 20 desvios de verdade, a leitura mais dura.

Falta, se o piloto for aprovado: exportar do celular as gravações de um perfil com o número no lugar do nome.
