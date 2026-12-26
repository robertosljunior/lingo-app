# Evolução do Lingo para Android: 100 melhorias

Documento único de acompanhamento da terceira rodada. Começa na versão 0.2.1 (commit `763cf9b`) e segue no ramo
`android-next/evolution`. Juntar na `main`, publicar versão e fechar issues são decisões do dono.

**Como ler.** *Encontrado* é o que o código fazia em `763cf9b`: **defeito** (faz errado), **parte** (existe, mas não basta),
**falta** (não existe) ou **existe**. *Situação* é hoje: `feito`, `em parte`, `a fazer` ou `depende de…`. “Feito” quer dizer
código com teste automático. Emulador, celular de verdade e gente ouvindo são provas diferentes e aparecem com nome próprio.

## O que o celular de verdade mostrou

O dono usou a 0.2.1 num Samsung com letra grande, no dia 23/12/2026, e mandou nove telas. Elas valem mais do que a lista,
porque são o que de fato aconteceu, e por isso entram no primeiro lote (itens 101 a 110).

| O que apareceu | O que era |
|---|---|
| “What do you mean by spoiling?” recebeu “Good question! I think so, yes” | `Talk.meaning` só conhece “what does X mean” |
| Nota 89 para uma fala de 1 s, 82 para quatro falas em 4 s | `CallSummary` dá nota a partir de 4 palavras |
| “spoiling” com nota 98 e aviso de “i” a mais | A vogal de apoio não entra na conta da nota |
| “Parece que saiu outra frase”, numa conversa sem frase marcada | Mensagem de exercício usada na conversa |
| Aula de “M, N e NG no fim” destacando “**genius**” e “**mathematics**” | A escolha olha se o som existe, não onde ele está |
| “Ouvir minha voz” e “Três” em pé, uma letra por linha | Botões em fila que não quebra linha |
| Legenda em cima dos olhos e da boca | O texto cresce para cima, sobre o rosto |
| Conversa por roteiro com o pacote “Conversa livre” instalado | A escolha pela memória é feita em silêncio, e uma queda antiga pesa para sempre |

## A · Corrigir decisões que podem ensinar errado (P0)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 01 | Revisão sem nota | **Defeito.** `Study.reviewed` trata nota nula como `Recall.HARD`: muda vencimento, estabilidade e contagem | feito · `ee96031` |
| 02 | Correção gramatical incompleta | **Defeito.** Só `Study.remember` respeita `complete`. A frase meio corrigida vira exercício (`LessonFlow`), exemplo (`EvidenceMaker`, `Modules.fixes`) e gabarito no relatório | feito · `ee96031` |
| 03 | A palavra que resolve a lacuna | **Defeito.** `Booth.take` ignora `hasKey`; “She work here every single day” passa com a nota de pronúncia | feito · `ee96031` |
| 04 | Metas cumpridas por engano | **Defeito.** Qualquer pergunta de 5 palavras cumpre “Ask…” da 3ª fala em diante; uma palavra em comum cumpre as outras | feito · por palavras só passa o que é certo, e uma rede de 31 MB, que chega depois da instalação, reconhece o resto: 482 de 1.089 maneiras escondidas cumprem o objetivo certo (14 só com palavras), 38 cumprem outro da mesma cena, e 33 de 1.936 frases de outras cenas cumprem algum |
| 05 | Crédito sem medir prosódia | **Defeito.** Sem curva de voz, `mel.expressive` ganha ponto | feito · `ee96031` |
| 06 | Respostas escritas em ligações mistas | **Defeito.** O nível conta também o que foi digitado | feito · `ee96031` |
| 07 | Gramática ausente no nível | **Defeito.** Sem corretor, a fala conta como sem erro | feito · `ee96031` |
| 08 | O que o reconhecedor entendeu | **Falta.** Não há como corrigir o texto entendido | feito: quando ouve mal, a pessoa pede para repetir; e no relatório “Não foi isso que eu disse” corrige a frase, que é avaliada de novo, com as notas e o que foi aprendido refeitos |
| 09 | Repetições da mesma tentativa | **Defeito.** Cada gravação acrescenta evidência antes de seguir | feito · `ee96031` |
| 10 | Rigor e domínio | **Defeito.** A régua avançada muda a evidência e o nível, não só a tela | feito · `ee96031` |

## B · Ligações longas e falhas (P0)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 11 | Reproduzir as quedas | **Parte.** `android-lab-phone.yml` faz cena própria e duas ligações; falta a versão atualizada por cima da 0.1.0 e comparar com e sem modelo | em parte · os emuladores fazem cena própria, ligação e grupo com e sem o modelo, sem nenhuma queda; a versão nova instalada por cima da 0.2.1 mantém a pessoa, as falas, as evidências e as notas (execução 51573700560). As quedas do celular do dono dependem do registro dele |
| 12 | Fila de áudio adiado | **Defeito.** `CallSession.later` segura o som de todas as falas (64 KB por segundo) até desligar | feito: cada fala é lida do seu arquivo na hora de avaliar; quem não guarda gravações as tem só até a nota sair |
| 13 | Relatório progressivo | **Parte.** As sugestões do modelo já chegam depois, mas o relatório espera todas as notas | feito: abre ao desligar, com a conversa e os objetivos, e as notas chegam uma a uma |
| 14 | Perfil pela capacidade real | **Defeito.** O pacote anuncia 8 GB, `hasMind` pede 5 GB e `roomForMind` pede memória livre que cresce com quedas antigas; ninguém é avisado | feito: o pacote e o app pedem a mesma coisa (6 GB), e a ligação diz se é livre ou guiada e por quê |
| 15 | Recuo durante a chamada | **Falta.** `onTrimMemory` só age fora da tela | feito: sem memória em duas vezes seguidas, a pessoa se despede e o relatório diz por quê. Falta ver num celular de verdade |
| 16 | Cancelamento imediato | **Parte.** Desligar e interromper estão tratados; troca de perfil e avaliação em andamento não têm teste | feito: perfil apagado ou trocado com notas a caminho tem teste, e sair do app no meio da resposta tem ensaio no emulador |
| 17 | Recursos de áudio e vídeo | **Parte.** Há foco de áudio e pausa; rotas (fone, Bluetooth) não têm teste | em parte · tirar o fone pausa a ligação, e o microfone que para é reaberto duas vezes antes de desistir; rotas de Bluetooth só dá para provar num aparelho |
| 18 | Latência percebida | **Parte.** A caixa-preta mede cada motor; falta o caminho inteiro, com mediana e p95 | em parte · as palavras são procuradas durante o silêncio, então a resposta não espera por elas. Nos emuladores (execução 51560694663) metade das respostas começa em até 2,2 s na conversa guiada, contra 6 s antes, e em até 5,8 a 6,6 s na livre, contra 15 a 20 s. Falta medir num celular |
| 19 | Modelos e armazenamento | **Parte.** Retoma e confere na chegada; não percebe arquivo instalado estragado nem conserta só um | feito: o que não abre, ou derrubou o app ao abrir, é conferido byte a byte; só o arquivo estragado é apagado e baixado de novo. Há também “Conferir os arquivos” |
| 20 | Diagnóstico acionável | **Parte.** Registra motivo, memória e etapa; falta versão dos modelos, fila, câmera e o que fazer | feito: cada tipo de queda diz o que fazer, e o registro leva a versão dos modelos, as notas pendentes e o estado da conversa livre |

## C · Histórico e perfis (P0)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 21 | Fechar a chamada uma vez | **Defeito.** `close` é transação, mas não verifica se a ligação já foi fechada | feito: pontos, evidências e aulas contam uma vez, por qualquer caminho |
| 22 | Aulas e revisões atômicas | **Defeito.** `finishLesson`, `reviewed` e `finishReviews` gravam em passos soltos | feito: tudo ou nada, e a mesma sessão conta uma vez; testado com o banco falhando no último passo |
| 23 | Retomar a aula pelo passo real | **Falta.** Tudo em memória; `nextStep` nunca é usado e o início gravado é a criação do módulo | feito: sair no meio guarda o que foi praticado, e a aula continua dali (“Continua de onde você parou”) |
| 24 | Mais de uma ligação interrompida | **Defeito.** `interrupted` apaga as outras, mesmo com falas, e ignora o último minuto | feito: todas as que tiveram fala ganham relatório |
| 25 | Identidade de sessão, turno e tentativa | **Falta.** Nada impede turno repetido; aulas e revisões gravam evidência sem sessão | feito, sem mudar o formato do banco |
| 26 | Restaurar sem misturar perfis | **Defeito.** Os códigos dentro dos JSON (aula, cena, relatório) continuam apontando para o original | feito: aula, cena, ligação e relatório da cópia ganham nomes próprios |
| 27 | Cópia íntegra | **Defeito.** Grava sem transação e pode deixar perfil pela metade; leva falas de ligações que não leva | feito: cópia e restauração inteiras ou nenhuma |
| 28 | Privacidade por perfil | **Defeito.** `keepRecordings` é uma só para todos e começa ligada | feito: cada um decide, o primeiro relatório pergunta, e desligar apaga o que já existe |
| 29 | Memória dos personagens | **Defeito.** Todos sabem de tudo; a tela mostra só 12 fatos | feito: cada pessoa lembra do que ouviu, a tela diz quem sabe o quê e mostra tudo |
| 30 | Registro sem conteúdo pessoal | **Parte.** Escrito com esse cuidado, mas sem teste que prove | feito: um teste põe nome e frases únicas e procura por eles no registro, inclusive quando algo falha |

## D · Fala conectada no áudio (P1)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 31 | Resultado por fronteira | **Falta** | feito na 0.4.0 · ligado: a medida passou no critério (147) |
| 32 | Possível e observado | **Falta.** Só há a regra do texto | em parte · `79987d0`: o texto diz onde pode ligar, o som diz se ligou, e a dúvida não conta. Desligado até a medida passar |
| 33 | Medir continuidade | **Falta.** `pauseBeforeMs` ignora menos de 250 ms | feito na 0.4.0 · medida com nativos, vozes e alunos; passou por pouco na fala lenta (147) |
| 34 | Pausa pelo contexto | **Falta** | feito: uma pausa entre duas ideias (“… | because it was raining”) não conta como ligação perdida nem como pausa errada; no meio de uma ideia, conta |
| 35 | Consoante e vogal | **Parte.** Marcada no texto | em parte · cada junção é julgada sozinha, só a primeira que falhou é mostrada, e o trecho pode ser ouvido; ligado na 0.4.0 (147) |
| 36 | Vogal e vogal | **Parte.** Marcada no texto | feito · “go‿out” e “see‿it” mostram a passagem possível; com ou sem o W e o Y é inglês bom, e ninguém precisa fabricar um som (`TogetherTest`) |
| 37 | Consoantes iguais | **Parte.** Um som só já é aceito | feito · um som só serve às duas palavras (“big game”), dizer os dois também vale, e nada é contado duas vezes |
| 38 | Assimilação e elisão | **Parte.** Variantes aceitas; sem controles | feito · os 322 pares de palavras do banco que podem se misturar foram ditos misturados, e nenhuma palavra é acusada; falar palavra por palavra vale igual; “think” dito “sink” continua erro |
| 39 | Reduções com sentido | **Defeito.** “Going to Lisbon” aceita “gonna”; três listas diferentes | feito · `ee96031` |
| 40 | Variantes conjuntas e posições | **Defeito.** `everyday` procura a palavra seguinte no texto antigo depois de encurtá-lo | feito · `ee96031`: posições certas; e as duas metades de uma junção são sempre achadas juntas (322 pares do banco) |

## E · Aula de ligações (P1)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 41 | “Falar em blocos” | **Falta** | em parte · aula “Ligar as palavras” feita com as frases em que as palavras saíram separadas; ligada na 0.4.0 (147) |
| 42 | Leitura clara e fala espontânea | **Defeito.** A tela mostra “wanna” e a voz lê “want to” | feito · `everyday.py`, dois exames com 15 vozes: 20 formas são entendidas tão bem quanto as duas palavras, e só elas são faladas e escritas; três que passaram no primeiro exame (“lotta”, “aboutcher”, “getcher”) não passaram nos dois juntos e saíram |
| 43 | Ouvir antes de ler | **Falta** | feito: a partir do A2, parte das frases de melodia é ouvida antes de aparecer |
| 44 | Comparação com a própria voz | **Parte.** Toca uma palavra; não compara tentativas | feito: a primeira e a última tentativa lado a lado, para ouvir, com as notas e as palavras juntas |
| 45 | Repetição progressiva | **Parte.** `Chunks` já corta; sem ouvir, falar junto e tirar o texto | em parte · uma frase que sai bem volta com parte das palavras escondida e depois só com o começo; “falar junto” depende de fone e de um aparelho real |
| 46 | Uma dica de cada vez | **Falta** | em parte · nas ligações: só o primeiro par separado, e o próximo passo treina aquele pedaço |
| 47 | Ritmo e grupos de sentido | **Parte.** `Chunks.split` existe; sem marca de pausa | feito: frases longas mostram onde respirar, com uma barra diferente do arco; se quase todas as pausas quebram uma ideia, o relatório diz, com um exemplo |
| 48 | Ênfase que muda a mensagem | **Falta** | medido, fora do app: nenhuma das vozes prontas destaca uma palavra a pedido. Com maiúsculas, asteriscos ou pausas, em 6 vozes de cada tipo, o pico da melodia não vai para “blue” em “I asked for the BLUE one”. Sem uma voz que faça a diferença, não há contraste para ouvir |
| 49 | Entonação por intenção | **Parte.** Perguntas com “wh” já ficam de fora; o resto depende de pontuação adivinhada | feito · numa conversa o final da frase nunca é erro; lendo, pergunta que desce e afirmação que sobe são só pistas fracas |
| 50 | Provar transferência | **Falta** | em parte · a página de cada habilidade separa “Conversando”, “Lendo em voz alta” e “De ouvido”; a ligação entre palavras já é ouvida nas conversas desde a 0.4.0 (147); falta provar com o tempo que o treino chega à conversa |

## F · Avaliação confiável para brasileiros (P1)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 51 | Refazer a tabela do AND-07 | **Falta.** A tabela junta populações diferentes | feito · uma tabela por som, com acertos, enganos, abstenções e intervalo de 95% (execução 51560694679). Resumo no item 93 |
| 52 | Separar dados por pessoa | **Parte.** Calibração e teste têm falantes separados; o ajuste das notas não | feito · as notas são ajustadas com 125 alunos e provadas com outros 125, que o ajuste nunca viu; o mesmo vale para o aviso de português (três grupos de pessoas separados) |
| 53 | Piloto pt-BR | **Falta** | protocolo pronto em [`piloto-pt-br.md`](piloto-pt-br.md); convidar e gravar pessoas depende do dono |
| 54 | Avaliação infantil | **Parte.** Limites próprios e mais cautela; sem opção de esconder números | feito · o responsável pode trocar os números por palavras (“muito bom”), por perfil. Com crianças o número concorda menos com professores (0,53, contra 0,83 em adultos), e a tela diz isso |
| 55 | Confusões mais frágeis | **Parte.** Medidas com vozes sintéticas: bad/bed 12%, school/eschool 56%, ship/sheep 66% | em parte · “ship/sheep” agora é medido pelo conjunto das falas (113). “Bad/bed” continua fraco (21% das trocas), e medido pelo conjunto não concorda com foneticistas, então o app não afirma nada sobre ele. Ouvido novo treinado, à espera da prova |
| 56 | Variantes legítimas | **Parte.** R, T entre vogais e formas fracas aceitos; sem tabela por sotaque | feito · o laboratório mede as notas por sotaque pedido: vozes americanas perdem 2,6% dos sons e britânicas 5,1%, e pedir “americano” ou “britânico” em vez de “qualquer” muda menos de 0,2 ponto. Nenhum sotaque é cobrado por engano |
| 57 | Certeza de cada aviso | **Falta** | feito · três graus medidos em separado, com trocas sintéticas: “pode melhorar” acha 59% delas e marca 0,5% a 1,4% das palavras de nativos; “errou” acha 40% e marca 0,3%; o som ouvido é dito certo em 40%. Cada troca tem o seu limite e o seu peso do segundo ouvido |
| 58 | Palavras desconhecidas | **Defeito.** Os sons adivinhados entram na média da frase | feito · `ee96031` |
| 59 | Origem do erro | **Falta** | em parte · uma frase que o reconhecedor não entendeu com certeza não conta como erro de gramática de quem falou |
| 60 | Sílaba tônica | **Existe** como pedido: sem diagnóstico (AUC 0,73). Falta mostrar a referência | em parte · a referência aparece (103); continua sem diagnóstico (AUC 0,73) |

## G · Conversas que respondem ao que foi dito (P1)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 61 | Estado da situação | **Falta** | feito · 27 cenas guardam o que a pessoa escolheu ou contou (o prato, o tamanho, a cor, o dia, o destino, o nome) e usam nas falas seguintes; o que já foi dito não é perguntado de novo, e uma surpresa pode desfazer a escolha. Cada frase que isso pode gerar foi impressa e lida (`MemoryTest`). Na conversa livre quem lembra é o modelo |
| 62 | Negação e papéis | **Falta** | feito · negação; o que vem por último é o que vale (“two, please. Actually, just one”); e papéis: quem serve, ensina ou entrevista tem dicas próprias, e o modelo mantém quem é quem nas dez cenas (execução 51593859832) |
| 63 | Pedir esclarecimento | **Falta** | feito · `105a247` e agora também “Thirteen or thirty?”: na dúvida entre dois números parecidos a pessoa pergunta, e a resposta corrige a frase antes de a conversa seguir |
| 64 | Roteiro responsivo | **Parte.** Reage ao tom, não ao conteúdo | em parte · responde ao que a própria cena manda perguntar (1.408 de 1.416) e a 49% do que se pergunta com outras palavras (116), aceita pedidos, lembra do que foi escolhido, pula a pergunta que já foi respondida, e o que cada pessoa sabe muda ao longo da cena. As falas ainda seguem uma ordem |
| 65 | Conversa longa | **Parte.** Só com o modelo | feito · com o modelo de verdade, num emulador de 8 GB: 24 respostas seguidas, 5,5 minutos, despedida sozinha, 651 MB no máximo só do app, metade das respostas em até 5,1 s e 95% em até 7,4 s (execução 51591537368) |
| 66 | Participar de um grupo | **Parte.** Quem responde é sorteado | em parte · quem você chama pelo nome responde primeiro; papéis e desacordos estão nas 33 cenas em grupo |
| 67 | Interrupção natural | **Parte.** Por toque | em parte · com um toque, em qualquer ligação, e na hora: ninguém espera a frase seguinte ficar pronta. Falando, só com fone de ouvido e como experiência desligada (Opções, “Interromper falando”); uma caixa de som que o Android toma por fone é percebida pelo eco. Provado com ligações inteiras nos testes e no emulador; falta um celular de verdade |
| 68 | Tempo para pensar | **Parte.** Depende do nível; corta em 24 s | feito: “Preciso de mais tempo para pensar” na ligação e em Opções (espera 1,6 vez mais); quem é cortado duas vezes ganha tempo sem pedir; depois de 24 s o próximo respiro encerra, em vez de cortar uma palavra. Falta ouvir pela voz se a pessoa terminou (148) |
| 69 | Sugestões com origem | **Falta.** Nada confere se a frase foi dita | feito: uma sugestão só aparece se houver uma fala sua por trás, e cita a fala como ela foi |
| 70 | Criador de cenários | **Parte.** Sem prévia e sem opção sem modelo | feito: a cena inventada aparece antes da ligação, com papéis, lugar, objetivos e dificuldade; sem o modelo, o pedido em português encontra as cenas escritas mais parecidas |

## H · Aulas a partir das minhas dificuldades (P1)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 71 | Da conversa para a prática | **Parte.** O relatório traz aulas | feito: o relatório começa pela melhor frase da pessoa e, logo depois das notas, até duas aulas feitas com o que ela disse |
| 72 | Contexto original | **Falta.** A evidência de som guarda só a palavra | feito: guarda a frase, já corrigida, e a aula de som começa por ela (“Esta frase é sua. Capriche em “beach””) |
| 73 | Palavra isolada só depois do tropeço | **Defeito.** O formato “palavras” programa palavras soltas | feito · `ee96031` |
| 74 | Receptivo e produção | **Parte.** Só muda o peso | feito: acertar de ouvido não conta como saber falar; a página de cada habilidade mostra as duas coisas |
| 75 | Recuperar gramática | **Defeito.** `usedStructures` nunca é informado: acerto espontâneo não conta | em parte · `ee96031`: acerto espontâneo conta para o que já foi errado |
| 76 | Por que esta aula | **Parte.** Diz quantas vezes | feito: diz quantas vezes e em quais palavras |
| 77 | O que revisar | **Parte.** Repetir a mesma palavra conta como vários erros | em parte · `ee96031`: a mesma palavra repetida não vira vários erros |
| 78 | Variar contexto | **Falta** | feito · a revisão traz outra frase a cada vez, as aulas não repetem frases já ditas (`JourneyTest`), e as próximas cenas preferem um ambiente onde a dificuldade ainda não apareceu |
| 79 | Revisão sem cola | **Falta** | feito: primeiro o português; a frase em inglês só aparece depois de dita, ou se a pessoa pedir, e aí conta menos |
| 80 | Tempo real | **Defeito.** Frases só planejadas são marcadas como vistas | feito · `ee96031` |

## I · Experiências em casa (P2)

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 81 | Ligação rápida | **Parte.** A ligação está na primeira tela; não diz se é livre ou guiada | feito |
| 82 | Escuta realista | **Parte.** Há quatro níveis de barulho | feito · o que é repetido vem devagar e sem o barulho do lugar (vinha com uma fala de atraso, ver 151); o relatório conta quantas falas precisaram disso e propõe **uma** mudança por vez: velocidade, legenda ou barulho |
| 83 | Legendas em camadas | **Parte.** Liga e desliga | feito: na hora, depois de ouvir ou sem legenda |
| 84 | Conversa de trabalho | **Falta** | feito: “O relatório parou no tempo”, com um gestor e uma pessoa que discorda do prazo; o resultado diz se o impacto, o responsável e a próxima notícia foram comunicados |
| 85 | Missões para criança | **Parte.** Cenas em grupo de blocos, kart e torre | feito: blocos, kart, torre e agora “Caça ao tesouro”: dizer onde procurar, pedir uma peça e conferir se o amigo entendeu |
| 86 | A mesma cena com surpresa | **Parte.** Só com o modelo | feito: no fim do relatório, “De novo, com uma surpresa”, também sem o modelo de linguagem |
| 87 | Troca de papéis | **Falta** | feito: dez cenas viradas do avesso (barista, garçom, recepcionista, vendedor, guia, entrevistador, médico, suporte, professor de magia, guarda dos dinossauros), oferecidas no relatório |
| 88 | Voz e rosto | **Parte.** Ninguém ouviu e aprovou | em parte · há um modo com o rosto parado, que economiza bateria; a avaliação das vozes e dos rostos precisa de gente |
| 89 | Acessibilidade | **Defeito.** Letra grande quebra botões | feito · 12 telas em que todo botão tem nome falado e tamanho para o dedo, por teste; as marcas de ligação são descritas; rosto parado para quem desliga animações |
| 90 | Relatório semanal | **Falta** | feito: o que melhorou, o que voltou em mais de um dia, com a frase da pessoa e uma aula a um toque, e a melhor frase da semana |

## J · Como provar que ficou melhor

| Nº | Melhoria | Encontrado | Situação |
|---|---|---|---|
| 91 | Regressão do primeiro lote | **Falta** | feito · cada defeito dos primeiros lotes tem um teste que o reproduz (`ReviewTest`, `FirstLotTest`, `ReviewedTest`, `HistoryTest`) |
| 92 | Fronteiras rotuladas | **Falta** | feito · `2cbc675`: 55 mil fronteiras de leitores nativos e 13 mil de vozes, em blocos e ligadas, em todos os ritmos |
| 93 | Critério AND-07 | **Não passa** como foi escrito (precisão 25% contra professores) | medido, **não passa**. Contra professores, em adultos: precisão 24,7%, detecção 55,2%, alarmes falsos 5,8%, cobertura 99%. Em crianças: 17,1%, 62,0%, 4,1%. Só o F chega à régua em adultos, com 5 casos. Metade dos enganos está em TH, “the”, “ship” e “full”, sons que esses professores deixam passar (os alunos são chineses). Sem esses quatro: 36%, 55% e 3,3%. A prova justa é com brasileiros (143 e 53) |
| 94 | Validação da fala conectada | **Falta** | em parte · `2cbc675`: laboratório automático, com a nota de fluência dos professores como prova independente |
| 95 | Variedade real | **Parte.** 223 textos em 240 atividades montadas; sem jornada com histórico | feito · 20 dias, 240 interações, com histórico no banco: 97% (adulto) e 96% (criança) nunca vistas antes daquele dia, 14 repetições planejadas em cada. O teste antigo dos 240 textos continua à parte |
| 96 | Aparelhos e orçamento | **Falta** celular físico | depende de aparelho |
| 97 | Uso offline | **Parte.** Funciona, sem teste | feito · nos emuladores tudo acontece em modo avião, do primeiro toque ao relatório: conversa livre, guiada e em grupo (execução 51555382733) |
| 98 | Experiência infantil | **Parte** | feito · tudo o que uma criança pode ouvir numa cena foi varrido atrás de perguntas por dados pessoais: duas falas reescritas. As aulas têm perguntas próprias para crianças (antes podiam perguntar “How do you drive?” e quando ela nasceu), o modelo é calado se perguntar endereço, escola ou telefone, e nada disso é lembrado (`ChildrenTest`) |
| 99 | Integração contínua e migrações | **Parte.** Sem teste do banco nem das telas | feito · telas, banco e migração da versão 1 para a 2 testados a cada envio, com lint e APK |
| 100 | Relatório por lote | **Falta** | feito · um relatório por lote, abaixo, e as provas da rodada em [`evidence/2026-12-24-terceira-rodada.md`](evidence/2026-12-24-terceira-rodada.md) |

## Descobertas (a partir do 101)

| Nº | Melhoria | De onde veio | Situação |
|---|---|---|---|
| 101 | Explicar palavras e refazer a pergunta quando alguém pede (“What do you mean by…?”) | celular do dono | feito · `105a247`: também em grupo, com o português na tela |
| 102 | Nota só com fala suficiente, com a margem de erro à vista | celular do dono | feito · `ee96031` |
| 103 | Sílaba forte maior e em cor nas palavras de treino: “GEnius” | pedido do dono | feito · em todas as frases das aulas e revisões, em maiúsculas para não depender só da cor |
| 104 | Marcas de ligação sempre que possível, com opção de ver a assimilação (“did you → didja”) | pedido do dono | feito nas aulas · arcos em toda frase; “did you → didja” liga e desliga em Opções, e a tela mostra só o que as vozes dizem. No relatório da ligação desde a 0.4.0 (147) |
| 105 | Botões que quebram linha com letra grande | celular do dono | feito · `ee96031` |
| 106 | Aulas de som destacam o som no lugar certo da palavra | celular do dono | feito · `ee96031` |
| 107 | A vogal de apoio pesa na nota da palavra | celular do dono | feito · `ee96031` |
| 108 | Mensagem própria para fala não entendida numa conversa | celular do dono | feito · `ee96031` |
| 109 | Legenda que não cobre o rosto | celular do dono | feito · `e6c2097`: visto em emulador, rosto em cima e legenda embaixo |
| 110 | Dizer se a conversa é livre ou guiada e por quê; não prender o app no roteiro por uma queda antiga | celular do dono | feito · `e6c2097`, `bd8c891`: diz qual é e por quê; uma queda antiga é perdoada uma vez, depois de uma semana |
| 111 | Certeza do reconhecedor em cada palavra: o personagem pede para repetir em vez de seguir como se tivesse entendido | leitura do código | feito · `c51a216`: limite de 0,7 medido em 500 frases de alunos |
| 112 | Perceber fala em português e convidar a dizer em inglês | leitura do código | feito · no sétimo exame, com pessoas que não entraram em nenhum outro: 94,4% do português percebido e no máximo 0,1% do inglês confundido, também o de brasileiros e o de 1.305 trechos de conversas reais. Respostas com menos de 2 segundos de fala não são julgadas |
| 113 | Mapa das vogais de cada pessoa, para medir “bad/bed” pelo conjunto das falas e não por uma palavra | resultado de 12% no item 55 | feito para “ship/sheep” · em 33 brasileiros transcritos por foneticistas, a medida acha 15 dos 17 que misturam os dois sons e acusa 1 de 40 nativos; olhando palavra por palavra, achava 26%. A tela de progresso mostra as suas palavras em duas linhas de pontos. “Bad/bed” foi medido do mesmo jeito e ficou de fora: concorda só 0,18 com os foneticistas |
| 114 | Tocar numa palavra da legenda e ver o que significa | pedido “explicar palavras” | feito: a ligação espera, e a palavra aparece em até três frases de verdade, com tradução e som |
| 115 | A pessoa não pode recusar o que a própria cena manda pedir | revisão do lote 2: 64 de 128 perguntas e 23 de 25 pedidos ouviam “não sei” | feito · `bd8c891` |
| 116 | Achar a resposta certa quando a pergunta vem de outro jeito, com a rede de intenção | medido: 14% certas, 2,7% erradas, 83% admitidas | feito, por outro caminho · cada um dos 607 fatos ganhou uns cinco jeitos novos de ser perguntado (3.033), e uma tabela de 2 MB, dentro do app, sabe que “near” e “close” são quase iguais; o tipo da pergunta também conta. Nas cenas que só foram lidas depois de tudo fixado: 49% certas (17% antes) e 0,9% trocadas (1,9%). Custo: do que a cena não sabe, 11% recebe outra coisa (4% antes) |
| 117 | Nas cenas em grupo, saber responder sobre a cena, como nas individuais | leitura do código | feito · `65ce6f8` |
| 118 | Medir a memória da conversa livre na placa de vídeo de um celular de verdade | o limite foi afrouxado com base em emulador e voltou atrás | depende de aparelho |

### Revisão independente de 24/12/2026

Um revisor que não escreveu o código leu tudo o que mudou desde a 0.2.1 e parte do que já existia: 26 achados, 19 deles com um teste
que falhava. Os testes ficaram no projeto (`ReviewTest`, `ReviewedTest`). “Antigo” quer dizer que já estava na 0.2.1.

| Nº | O que acontecia | Situação |
|---|---|---|
| 119 | Um “não” recebia resposta de “sim”: “I can’t swim” → “Then the sea is your friend”; “He’s not breathing” → “very good news” | feito · `79987d0`, sozinho e em grupo |
| 120 | Frases comuns desligavam a chamada: “It’s so good to see you!”, “Where do I have to go?” (antigo) | feito · `79987d0` |
| 121 | **Suspeita principal das duas quedas no celular do dono:** “Criar e ligar” carregava o modelo de linguagem sem ver se cabia, e depois a ligação somava vozes e ouvido por cima (antigo) | feito · `79987d0`: pergunta antes, e devolve o modelo se faltar espaço. A prova é o registro de falhas do aparelho |
| 122 | A lacuna de “can’t” pedia “can”, e a frase certa era dada como errada | feito · `79987d0`: conferido em todas as lacunas que as aulas montam |
| 123 | Cinco surpresas contradiziam a cena (o encanador só podia “amanhã de manhã” e chegava “às quatro”) | feito · `79987d0`: reescritas |
| 124 | Ao desligar, quem dá as notas entrava na memória por cima de todos os outros (antigo) | feito · `79987d0`: vozes e ouvido saem antes |
| 125 | Uma vírgula duvidosa fazia o app pedir para repetir um “Yes.” claro | feito · `79987d0` |
| 126 | “Two nights.” ouvia “Can you give me an example?” (antigo) | feito · `79987d0` |
| 127 | Cena própria com duas ou três pessoas acabava depois de uma resposta, ou nunca (antigo) | feito · `79987d0` |
| 128 | “What’s the rent?” recebia o significado de “rent”; “Two nights?” recebia “não sei” | feito · `79987d0` |
| 129 | “I repeat: one in the morning…” era tomado como pedido de ajuda (antigo) | feito · `79987d0` |
| 130 | A colega de dez anos dizia “I’m forty-one” | feito · `79987d0`: a cena responde primeiro |
| 131 | “No problem” → “I’m sorry to hear that”; “I was not happy” → “Brilliant!” (antigo) | feito · `79987d0` |
| 132 | Sair do app enquanto a pessoa pensava engolia a resposta (antigo) | feito · `79987d0`: ela é dita na volta. Ensaio novo no emulador |
| 133 | Desligar enquanto toca e ligar de novo: a primeira ligação tirava o som e os modelos da segunda (antigo) | feito · `79987d0` |
| 134 | Modelo fechado pela metade continuava “carregado” até reiniciar (antigo) | feito · `79987d0` |
| 135 | Ser fechado em segundo plano contava como queda da conversa livre (antigo) | feito · `79987d0` |
| 136 | Toque duplo abria duas ligações, terminava a aula duas vezes e pulava uma frase sem ela aparecer (antigo) | feito · `79987d0` |
| 137 | Sílaba forte errada em palavras com duas pronúncias (“subJECT”), “kinda you”, “hundred” como passado | feito · `79987d0`: na dúvida, sem marca |
| 138 | Palavra que faltou ainda subia a nota final da aula | feito · `79987d0` |
| 139 | Com letra muito grande, os objetivos empurravam o botão de desligar para fora da tela | feito · `79987d0`. Ensaio novo no emulador |
| 140 | Apagar o único perfil deixava o app em branco e podia deixar gravações para trás (antigo) | feito · `79987d0` |
| 141 | Miudezas: surpresa prometida que nunca vinha, ninguém interrompia ninguém nos grupos, sem espaço no celular a ligação caía, inglês torto em nove falas, duas falas impróprias para criança | feito · `79987d0` |
| 150 | Abrir o app pelo instalador, sair e voltar pelo ícone criava uma segunda cópia da tela, com a ligação escondida atrás (achado pelo ensaio no emulador; antigo) | feito: há uma cópia só, por qualquer caminho |
| 142 | Revisões de frases criadas pela 0.2.1 podem ter sido corrigidas só em parte | feito: são relidas uma vez pelo corretor, quando ele já está acordado, e as aulas não usam as antigas |

### Estudo dos modelos de 24/12/2026

| Nº | Melhoria | Medido | Situação |
|---|---|---|---|
| 143 | Prova com **brasileiros de verdade**: 58 pessoas no Speech Accent Archive, 33 com transcrição feita à mão (CC BY-NC-SA, só para prova) | Z final vira S em 48% das vezes, DH vira D em 42%, “ship” vira “sheep” em 34%, TH vira T, F ou S em 28%, “bad” vira “bed” em 5% | feito · `c5f5a78`: exame permanente. Ouvido atual: 0,77 em média (0,5 é chute, 1 é perfeito); melhor em “they/day” (0,85) e Z final (0,82), pior em “ship/sheep” (0,65) |
| 144 | O segundo ouvido também nas notas, não só nos avisos | concordância com professores por som: 0,69 → 0,72 em adultos, 0,62 → 0,66 em crianças | feito · `91141e7` e o exame completo dos arquivos do app (execução 51607104430): dos sons que os professores acharam errados, os adultos têm 63% marcados em vez de 54%, sem mais marcas injustas (5,4%); em crianças 60% em vez de 62%, com menos marcas injustas (3,7% em vez de 4,2%) |
| 145 | Um peso do segundo ouvido para cada tipo de troca | trocas achadas: 57% → 60% | feito · peso próprio para cada troca: 53,5% → 55,9% das trocas achadas com os mesmos alarmes (medida nova, com as regras novas) |
| 146 | Corretor de gramática treinado com fala real de alunos | hoje corrige 38% dos erros de entrevistas de verdade | medido e recusado: a rede treinada no Colab corrige 269 em vez de 253 de 567 erros, mas mexe em 84 frases certas em vez de 50. A atual continua |
| 147 | Rede que ouve se duas palavras se tocaram | a regra pelo volume acha só 15% a 37% das pausas de 80 ms, quando a fala lenta é julgada à parte. A primeira rede, com limites próprios para a fala lenta, acha 85,3% e 80,2%, com 1,3% de engano em nativos por tipo de encontro (2,6% devagar) | feito na 0.4.0 · critério: achar 80% e errar no máximo 3%. Outros três treinos ficaram piores e não entraram, ver [a prova](evidence/2026-12-24-versao-0.4.md). O gabarito foi corrigido em 24/12: em 157 de 3.735 junções “ligadas” a própria voz sintética fazia pausa, de 105 ms em média |
| 149 | “Snow” dito “znow”, “small” dito “zmall” | nos 33 brasileiros aparece em 30% das vezes, e o ouvido atual acharia 88% deles com 5% de alarme falso; o app não tinha essa regra | feito · acha 75% dos “znow” com 1,2 alarme em mil palavras; na próxima medida, com o ouvido novo, de novo |
| 148 | Saber quando a pessoa terminou de falar pelo jeito da voz, não só pelo silêncio | não medido | feito · uma rede pronta (Smart Turn, 9 MB) ouve a melodia, e as palavras confirmam. Em conversas reais de 60 pessoas os cortes no meio da frase caem de 9,7% para 6,9%; em 249 alunos, de 7,1% para 3,0%, com a mesma espera (execução 51548008656, régua fixada antes) |

### Achados de 24/12/2026, à tarde

| Nº | O que acontecia | Situação |
|---|---|---|
| 151 | Quem pedia “can you say that again?” ouvia a repetição rápida e com barulho, e a fala **seguinte** é que vinha devagar (antigo, desde a primeira versão) | feito: cada tipo de conversa sabe como falar antes da primeira palavra (`PartnersTest`). Na conversa livre a mesma frase volta igual, sem gastar o modelo |
| 152 | Uma atualização com um arquivo novo travaria as ligações de quem estivesse sem internet | feito: arquivos que só melhoram o app são marcados como extra; ele funciona como antes e os busca sozinho no Wi-Fi |
| 153 | A cena criada aparecia abaixo da borda da tela, e o teclado cobria o campo de escrever (visto no emulador) | feito: a tela rola até a cena, e os campos ficam acima do teclado |
| 154 | Numa cena de nível 1, “Mais fácil” e “Assim” apareciam marcados ao mesmo tempo (visto numa foto de teste) | feito |
| 155 | O leitor de tela dizia “84 de 100” em cada palavra mesmo para quem desligou os números | feito, achado pelo próprio teste do item 54 |
| 156 | O modelo podia “lembrar” coisas que a pessoa nunca disse | feito: só fica o que tem palavras dela |
| 157 | A legenda da ligação estava em azul escuro, sublinhada, sobre fundo quase preto (visto no emulador; entrou com o item 114) | feito: branca de novo, com um teste que olha a cor das letras |
| 158 | Em grupo, os rostos e o objetivo deixavam uma linha e meia para o que era dito (visto no emulador) | feito: quatro linhas cabem com qualquer tamanho de letra, e os rostos ficam com o resto |

### Segunda revisão independente, de 24/12/2026

Outro agente leu tudo o que mudou desde a primeira revisão, sem saber das minhas conclusões, e trouxe 25 achados; 18 vieram com um
teste que falhava. Todos foram corrigidos e viraram testes do projeto (`SecondReviewTest`, `SecondReviewedTest`, `SecondPartnersTest`,
`TrainNowTest`, `FirstInstallTest`).

| Nº | O que acontecia | Agora |
|---|---|---|
| 159 | “Turn it off and on again, please” e “I eat more slowly than my sister” eram tomados por “repita, por favor” | só um pedido de verdade repete; e formas que faltavam entraram: “what did you say?”, “I didn't hear you”, “you speak very fast” |
| 160 | Fechar a folha de uma palavra, no meio da ligação, devolvia o som do celular: a música podia voltar, e tirar o fone não pausava mais | o som é de quem pediu por último, e só ele o devolve |
| 161 | Uma criança ainda podia ouvir “where do you go to school?” ou “is your mum at home?”; e “is from Campinas” ficava guardado | mais jeitos de perguntar são barrados, e perguntas inocentes sobre a mochila deixaram de ser. A regra nova achou um cabeleireiro que perguntava à criança se ela mora perto: ele pergunta outra coisa agora |
| 162 | Na revisão, a frase aparecia depois da primeira tentativa, e lê-la contava como lembrar: voltava só dali a um ano | conta a primeira tentativa que diz alguma coisa. Barulho não mostra a resposta. O mesmo nas correções e nas aulas |
| 163 | Quem saía para atender o telefone enquanto a resposta era escrita ouvia só o pedaço que já estava pronto; e um segundo toque em “terminei” jogava a resposta fora | a resposta continua sendo escrita, e o toque repetido não faz nada |
| 164 | O cliente do suporte dizia “a tela está preta” logo depois de “apareceu uma imagem azul”, e “já funciona” antes da hora | o que cada pessoa sabe pode mudar ao longo da cena |
| 165 | O visitante do parque, que veio com os pais, dizia ter 45 anos; e o ovo aparecia para quem tinha ficado longe | tem oito, e o ovo é visto de onde se está |
| 166 | Surpresas contradiziam o pedido: café no chão de quem pediu chá, um peixe devolvido e elogiado na fala seguinte; o candidato já tinha saído do emprego e ainda ia sair | surpresas e falas que valem para qualquer resposta |
| 167 | Em grupo, “I think Noah should open it” virava “You? Okay”, e “forty-eight hours” virava “today?”; ninguém sabia dizer se tinha achado o tesouro | corrigido, com respostas para cada momento |
| 168 | A ajuda para quem serve ou ensina sugeria “I'd like…”, que é fala de cliente | dicas próprias: “We have…”, “First, you…”, “You should…” |
| 169 | Na primeira instalação, um arquivo opcional que não chegasse deixava a pessoa de fora | os opcionais vêm por último e não seguram ninguém |
| 170 | O conselho para o ouvido ignorava o botão de legendas da ligação, contava duas vezes o que foi repetido e valia para quem só escreveu | conta o que dava para ler de verdade, uma vez, e só com respostas faladas |
| 171 | “Em 2 dias diferentes” podia ser a mesma noite | dias do calendário |
| 172 | “Treinar agora” criava outra aula em vez de abrir a que esperava | abre a que espera, uma só, também com toque duplo |
| 173 | Tocar numa palavra da legenda apagava a resposta que estava sendo digitada | o texto fica |
| 174 | Uma resposta com exatamente o mesmo tamanho da anterior podia ser entendida como a anterior | os sons são comparados |
| 175 | “Thirteen or thirty?”, respondido com outra coisa, perdia a frase inteira | a conversa segue com a frase original |
| 176 | “That's a good question” para quem não perguntou nada | só para perguntas |
| 177 | “Os arquivos estão perfeitos” com arquivos faltando | diz o que falta, e onde baixar |
| 178 | Um modelo que o celular não abre fazia o app reler 0,7 GB a cada pausa | é conferido uma vez |
| 179 | Quem saía da aula depois de uma frase escondida pulava um passo que nunca viu | continua do primeiro passo que não fez |
| 180 | “Essa volta outro dia, na revisão” não era verdade | volta, a partir do dia seguinte, primeiro em português; no máximo três por aula |
| 181 | “Wait a little” perdia o “wait” | só “wait, no…” volta atrás |
| 182 | Depois de tirar o fone numa aula, a música do celular não voltava mais | volta ao fechar |
| 183 | O app mandava ligar duas palavras exatamente onde mostrava o lugar de respirar | onde se respira não se liga nada |

Quatro verificações minhas nunca poderiam falhar, porque uma barra invertida tinha se perdido (`"\b"`): estão consertadas, e passam.

### Terceira revisão independente, de 24/12/2026

Outro agente leu o que mudou depois da segunda revisão e trouxe 17 achados, 16 com teste que falhava. Para isso construiu um “mundo de
mentira” em que a ligação de verdade roda inteira, em tempo real, com vozes, ouvido e modelo de linguagem fingidos: ele ficou no
projeto (`PretendWorld`), e agora cada envio joga 23 situações de uma ligação.

| Nº | O que acontecia | Agora |
|---|---|---|
| 184 | **A ligação congelava** (“está pensando…” para sempre) para quem desligasse, saísse ou tocasse enquanto a voz da próxima frase era feita. Defeito novo, meu, da mesma manhã; o emulador o achou uma hora antes da revisão | corrigido na raiz, com testes do palco. Nunca chegou a uma versão publicada |
| 185 | “Once again, please” deixou de ser entendido; “I can't hear anything”, numa cena sobre um fone quebrado, virava pedido de repetição | os dois certos |
| 186 | “Who do you live with?”, “Where in Brazil do you live?” e “What's your WhatsApp?” passavam para uma criança, também em cenas criadas; “moved to Recife” ficava guardado | barrados; numa cena criada a pergunta é trocada por outra, e nenhum lugar é guardado sobre uma criança |
| 187 | O que se dizia por cima de “Let me think.” virava a resposta da pergunta seguinte (só com fone e a experiência ligada) | não é ouvido |
| 188 | “Thirteen or thirty?” “No, forty.” virava “thirty”; pedir para repetir a dúvida perdia a frase | aceita um terceiro número, pergunta de novo uma vez, e vale também por escrito |
| 189 | Quem serve ou ensina ainda recebia dicas de cliente em cinco cenas | dicas próprias nas cinco |
| 190 | “I love coffee” cumpria o objetivo “Order a coffee” numa cena criada | contar algo não é fazer |
| 191 | Ao voltar de uma pausa a tela dizia “Sua vez” antes da hora; durante um silêncio dizia “está falando” | a tela diz quem pensa e quem fala |
| 192 | Numa aula, barulho contava como esquecimento; sair em “vou encurtar um pouco” pulava aquela frase para sempre | pergunta de novo; a frase encurtada continua por fazer |
| 193 | Um microfone podia ficar aberto depois da ligação, num celular sem memória | um de cada vez, sempre fechado |
| 194 | Uma caixa de som Bluetooth passa por fone, e as pessoas se interromperiam sozinhas (só lido, sem teste do revisor) | o eco é percebido, a fala recomeça, e a tela avisa; com teste |

### Achados dos laboratórios, 24/12/2026

| Nº | O que se viu | Agora |
|---|---|---|
| 195 | Nas cenas em que a pessoa serve, o modelo trocava de papel: o cliente oferecia mesa, porque na biografia tem um restaurante. E contava conversas que nunca houve (“when we talked last week”) | as instruções separam a cena da biografia e fecham a memória; as dez cenas são jogadas no laboratório, e os papéis se mantêm |
| 196 | “O que pedirem primeiro acabou” era sorteado também para quem vinha comprar | cada surpresa só para quem combina com ela |
| 197 | Cenas criadas com a missão em inglês, exemplos com “[Your Name]”, e a avó que dizia “Hello, Grandma!” | trocados por algo certo antes de aparecer |
| 198 | **Nativos perdem 14% dos TH do fim da palavra (“month”) e 8% dos do meio (“without”)**, contra 1,5% no começo: a média escondia | feito · só esses dois lugares ganharam limites próprios; os outros continuam como foram examinados. Em 132 e 123 sons de nativos: fim **1,5%**, meio **3,3%** (régua escrita antes: 5%); no começo 3,4%, igual antes e depois nas mesmas gravações. Custo: no fim da palavra acha 60% dos “monS” e “monT” e só 12% dos “monF” |

### Achados do fim do dia, 24/12/2026

| Nº | O que se viu | Agora |
|---|---|---|
| 199 | “**Where** can I buy an umbrella?” recebia “Of course.”, porque “can I” era tomado por pedido (antigo; achado por um teste novo) | pergunta com “where”, “when” ou “how” nunca é pedido |
| 200 | Quem não sabe dizia sempre “I'm not sure about that one”, e parecia não ter entendido | diz o que não sabe: “When? Hmm, I'd have to check that” |
| 201 | “I'm hungry. What is there?”: só a segunda frase era lida, e ela sozinha diz pouco | a pergunta é lida também com o que veio antes |
| 202 | A nuvem baixava todas as bibliotecas a cada envio, até ser recusada, e usava um Java mais velho do que o modelo de linguagem pede | guardadas entre as execuções, com paciência, e o mesmo Java do computador |
| 203 | O laboratório da fala examinava limites sorteados de novo a cada vez, e não os do app: duas rodadas iguais deram 43% e 39% nas palavrinhas | examina os próprios arquivos do app; limites novos só quando pedidos |

### Para depois da 0.5 beta, 25/12/2026

| Nº | O quê | Situação |
|---|---|---|
| 204 | O juiz dos sons lê só o que a rede fonética escreve, e ela ouve mais do que escreve | em parte: no exame, ouvir a sétima camada acha mais erros em *ship/sheep* (72 → 85 de 107) e no R (15 → 22 de 35), sem claramente mais alarmes, e em mais nenhum som ([P1-04](pos-0.5/evidence/P1-04.md)). Está no app como segundo juiz, desligado, que só conta ([P1-06](pos-0.5/evidence/P1-06.md)). Os 77,3% que se liam aqui não eram do juiz do app: ele achava 55,8% |
| 205 | Nenhum conjunto público tem brasileiros com a sílaba forte marcada por gente | as ferramentas do piloto estão prontas ([P1-02](pos-0.5/evidence/P1-02.md)); falta gravar |
| 206 | As vozes que leem letras dizem muitos verbos como o substantivo (“conTRACT” sai “CONtract”) | hoje outra pessoa dá o exemplo ([V05-20](evidence/V05-20.md)); uma voz que aceite a pronúncia por escrito resolveria |
| 207 | Voltar no instante de um toque, antes do primeiro desenho, fechava o app inteiro (antigo) | a volta vale desde o toque ([P2-05](pos-0.5/evidence/P2-05.md)) |
| 208 | Dois toques em “Pronto” faziam dois perfis; nas outras perguntas, pulavam uma sem ninguém ver (antigo) | um toque, um passo ([P2-08](pos-0.5/evidence/P2-08.md)) |
| 209 | O microfone abria um instante antes de a última sílaba dos outros sair do alto-falante (antigo) | o app sabe quanto falta, e não toma essa sílaba por resposta ([P3-11](pos-0.5/evidence/P3-11.md)) |
| 210 | Com o modelo de linguagem, 34 de 2.557 falas vinham com o nome em dobro, e a voz lia: “Elena Elena, good talk” (antigo) | lido uma vez só; também a frase do aluno na boca de outro e as indicações de cena ([P3-03](pos-0.5/evidence/P3-03.md)) |
| 211 | Na despedida, o modelo saía da cena em 8 de 72 ligações: “Keep practicing your English” (antigo) | 0 de 36 ([P3-03](pos-0.5/evidence/P3-03.md)) |
| 212 | “I don't know yet.” ouvia “Hmm, interesting.”, e “A book from my sister” ouvia “I was thinking the same” (antigo) | “Me neither, Caio.” e “I didn't know that about you” ([P3-03](pos-0.5/evidence/P3-03.md)) |
| 213 | Em nativos lendo, 463 de 1.598 frases perdiam 3 pontos ou mais só por causa de pausas (antigo) | 5 de 1.598 ([P1-05](pos-0.5/evidence/P1-05.md)) |
| 214 | Numa aula, “pick it, open it” pedia para juntar as palavras por cima da vírgula (antigo) | a vírgula é uma pausa ([P1-08](pos-0.5/evidence/P1-08.md)) |
| 215 | Um toque no instante em que o som de alguém abria não calava ninguém (antigo) | cala ([P3-11](pos-0.5/evidence/P3-11.md)) |
| 216 | No grupo, a reação pronta ouvia a primeira palavra: “The mountains are cheaper than the beach” ganhava um viva à praia (antigo) | ouve o que foi escolhido ([P3-03](pos-0.5/evidence/P3-03.md)) |
| 217 | “Can you repeat that?” podia repetir o que os outros perguntaram entre si: “Of course. Is it a dog?” (antigo) | repete o que disseram ao aluno ([P3-03](pos-0.5/evidence/P3-03.md)) |
| 218 | Na página Conversar, “Crie a sua cena” podia sumir, com “Situações” duas vezes no lugar, quando os grupos chegavam com a página já desenhada (antigo; dois testes falharam por isso na nuvem) | cada parte da página tem o seu nome, e há um teste que conta cada uma |
| 219 | No grupo, o app entendia ao contrário uma em cada cinco respostas a uma pergunta que decide algo: “My wife works on Friday, so Saturday” marcava a sexta | um leitor próprio para respostas; em frases que ninguém do código tinha visto, de 36 em 204 ao contrário para 15 ([P3-03](pos-0.5/evidence/P3-03.md)) |

## Entregas

Cada lote traz o commit testado, o que mudou para quem usa, antes e depois, custo, lacunas e como desfazer.

### Lote 1 · Não ensinar errado, e entender o que foi perguntado

Commits `ee96031` a `105a247`, no ramo `android-next/evolution`. Nada foi publicado.

| Antes (`763cf9b`) | Agora |
|---|---|
| Quatro palavras davam nota 89 | Sem nota até 30 palavras avaliadas; depois, a nota vem com a margem de erro |
| “What is the weather like in London?” cumpria “perguntar o preço”; “How much is it?”, não | O contrário |
| “What do you mean by spoiling?” → “I think so, yes” | A palavra em inglês fácil, o português na tela e a pergunta refeita |
| Revisão sem nota mudava o vencimento | Não muda nada |
| “I’m gonna the store” aceito como redução | “Gonna” só antes de verbo |
| Som avisado como errado e palavra com nota 98 | O aviso limita a nota da palavra |

**Provas.** 120 testes do núcleo e 45 das telas, todos automáticos. No laboratório de som (execução 51504510923, contra a 51474052152),
palavras marcadas por engano em falantes nativos caíram de 1,07% para 0,95%, e a concordância com professores ficou igual ou um pouco
melhor (0,82 para 0,83 em adultos, 0,53 para 0,54 em crianças). O erro “bad/bed” foi achado em 2 de 48 frases, contra 10 de 48 antes:
é pouca frase para ter certeza, e é o alvo do ouvido novo. **Não provado:** nada disso foi ouvido num celular de verdade.

**Lacunas.** Os objetivos ficaram severos demais: só por palavras, 12 de 702 maneiras escondidas de cumprir um objetivo são reconhecidas
(1 engano em 1844). Uma versão com só isso deixaria de marcar objetivos cumpridos, então não deve sair antes da rede treinada.

**Como desfazer.** `git revert` dos commits do lote; o banco de dados não mudou.

### Lote 2 · Conversa que responde, e fala conectada à vista

Commits `5d1f9db` a `5049380`. Juntar na `main` foi autorizado pelo dono em 24/12/2026 (PR #135). Nenhuma versão foi publicada.

| Antes | Agora |
|---|---|
| A pessoa dizia “não sei” a 64 de 128 perguntas e a 23 de 25 pedidos que a cena manda fazer. **Defeito do lote 1**, achado na revisão | 4 de 1.128, em qualquer momento da conversa |
| Em grupo, “I think so, yes” para qualquer pergunta | Quem não sabe admite |
| “Two nights. Is breakfast included?” ouvia de novo “How many nights?” | Responde e segue |
| Uma frase mal ouvida seguia como se tivesse sido entendida | Pede para repetir, uma vez. Em 500 frases de alunos: pega 55% das perdidas e duvida de 4% das boas |
| Frases das aulas sem pista de como soam | **GE**nius, pick‿it‿up e “Didja”, este com opção de desligar |
| Legenda sobre o rosto | Rosto nos 60% de cima, legenda embaixo |
| A ligação virava roteiro em silêncio | A tela diz “livre” ou “guiada”, e por quê |

**Provas.** Testes do núcleo e das telas a cada envio. Emuladores de 6 e 8 GB, com todos os modelos (execução 51509992245): três
ligações em cada, nenhuma queda, no máximo 1.031 MB só do app, relatório entre 9 e 49 segundos depois de desligar. No de 8 GB o
aluno simulado ficou sem falas depois de dois turnos do grupo; o laboratório ganhou mais falas e uma ligação guiada com letra grande.

**Voltou atrás.** O limite de memória da conversa livre tinha sido afrouxado com uma medida de emulador, que só usa o processador. No
celular o modelo roda na placa de vídeo, onde ninguém mediu. O limite antigo voltou.

**Lacunas.** Os objetivos continuam severos até a rede de intenção entrar. Perguntas que a cena não previu quase sempre recebem “não sei”.
Nada foi ouvido num celular de verdade.

**Como desfazer.** `git revert` dos commits do lote; o banco de dados não mudou.

### Lote 3 · Nada se perde, nada é inventado

Commits `2cbc675` a `1199970`, no ramo `android-next/evolution`. Não está na `main` e nada foi publicado.

| Antes | Agora |
|---|---|
| 26 achados de uma revisão independente do código | Os 26 corrigidos, cada um com o seu teste |
| O relatório abria entre 9 e 71 segundos depois de desligar | Abre em 2 a 9 segundos; as notas chegam frase a frase |
| Reabrir o app por outro caminho criava uma segunda cópia e escondia a ligação | Uma cópia só |
| Quem saía da ligação perdia a resposta que estava a caminho | Ouve a resposta ao voltar; quem saiu falando é escutado de novo |
| Texto mal entendido virava erro de quem falou | “Não foi isso que eu disse” corrige a frase, as notas e o que foi aprendido |
| Aula abandonada recomeçava do zero | Continua de onde parou |
| Erro de som sem contexto | A aula de som começa pela frase da pessoa |

**Provas.** Testes a cada envio (execução 51541282592). Emuladores de 6 e 8 GB, com e sem o modelo de linguagem e com letra 1,35
(execução 51544194311): sete ligações, nenhuma queda, 790 MB no máximo só do app, e as duas saídas no meio da ligação funcionam.

**Banco de dados.** Passou à versão 2 (certeza e texto ouvido em cada fala, frase em cada evidência), com migração testada a partir
de um banco da 0.2.1. **Como desfazer:** voltar os commits exige desinstalar ou restaurar uma cópia feita antes, porque a versão antiga
não lê o banco novo.

### Lote 4 · Frases inteiras, no ritmo de quem fala

Commits `ecb4821` em diante. Não está na `main` e nada foi publicado.

| Antes | Agora |
|---|---|
| O reconhecimento começava quando o silêncio acabava | Começa meio segundo depois da última palavra; se nada vem depois, a resposta não espera |
| 24 segundos de fala eram cortados no meio de uma palavra | O próximo respiro encerra |
| Ninguém esperava mais por quem precisa | “Preciso de mais tempo para pensar”, e quem é cortado duas vezes ganha tempo sozinho |
| “Didja” na tela, “did you” na voz | A tela mostra o que a voz diz: as formas que passaram no exame (20 depois do segundo) |
| Quem aprende só respondia | Dez cenas em que a pessoa serve, entrevista ou ensina, e precisa perguntar |
| A mesma cena era a mesma cena | De novo com uma surpresa, também sem o modelo |
| Revisão com a frase na tela | Primeiro o português; a frase só depois, ou a pedido |
| Sem resumo da semana | O que melhorou, o que voltou, a melhor frase |
| Um modelo estragado derrubava o app toda vez | É achado, apagado e só ele é baixado de novo |

**Provas.** Testes do núcleo e 110 das telas e do banco. Exame da fala do dia a dia (execução 51539183425). Limites dos sons medidos de
novo (execução 51544194492). Vinte dias simulados: 97% e 96% do que aparece é novo naquele dia.

**Medido e recusado.** Corretor de gramática treinado no Colab com entrevistas de alunos: corrige 16 erros a mais em 567, e mexe em 34
frases certas a mais. Reconhecer fala em português: três exames, o melhor achou 85% com 0,4% de engano, e o mínimo é 90%.

**Lacunas.** Nada foi medido num celular de verdade, e ninguém ouviu as vozes. Os objetivos seguem severos até a rede de intenção ser
hospedada, o que depende do dono.

**Como desfazer.** `git revert` dos commits do lote; o banco é o do lote 3.

### Lote 5 · Cada um continua quem é, e entende o que você perguntou

Commits `eb22b82` em diante. Versão 0.3.0, com a rede de intenção publicada à parte. Juntar, publicar e hospedar foram autorizados pelo dono
em 24/12/2026.

| Antes | Agora |
|---|---|
| Perguntar com outras palavras quase sempre ouvia “não sei” | Metade das perguntas tem resposta, sem o modelo de linguagem |
| A cena esquecia o que tinha sido escolhido | 27 cenas guardam o prato, o tamanho, o dia, o nome, e não perguntam de novo |
| Só palavras cumpriam objetivos | Uma rede reconhece o que se quis dizer |
| O modelo trocava de papel, inventava conversas passadas e escrevia a missão em inglês | Cada um continua quem é, e a cena criada é revista antes de aparecer |
| As notas ouviam um ouvido só, e “month” de nativo era corrigido em 14% das vezes | Dois ouvidos, e 1,5% |
| “Eu quero um café” era lido como inglês torto | A pessoa percebe e ajuda a dizer em inglês |
| 25 achados da segunda revisão e 17 da terceira | Corrigidos, quase todos com um teste que falhava |

**Provas.** Estão em [`evidence/2026-12-24-terceira-rodada.md`](evidence/2026-12-24-terceira-rodada.md): 294 testes do núcleo, 197 das telas, com
23 situações de ligações inteiras, seis emuladores e quatro exames de laboratório.

**Lacunas.** Nada foi medido num celular de verdade, e ninguém ouviu as vozes. As duas quedas do celular do dono não se repetiram em
emulador nenhum, então a causa continua sem prova. A escuta das ligações entre palavras segue desligada até a rede passar (147).

**Como desfazer.** Instalar a 0.2.1 por cima não funciona, porque o banco mudou no lote 3: é preciso ter guardado
uma cópia antes de atualizar (Opções), desinstalar e restaurar. No código, `git revert` da junção; a rede publicada pode ficar, porque nada antigo a usa.

### Lotes 6 e 7 · A 0.4 e a 0.5 beta

Juntados na `main` e publicados em 25/12/2026, por ordem do dono, como 0.5.0-beta. A 0.4 ouve se as palavras se juntaram
([relatório](evidence/2026-12-24-versao-0.4.md)). A 0.5 trata de vozes, sílaba forte e rostos. A voz Qwen está congelada desde 25/12/2026, por decisão do dono. O que entrou, o que ficou como experiência e o que
não passou está no [parecer](evidence/V05-41.md), e cada tarefa na [matriz](evidence/V05-00.md).

**Provas.** Três pessoas escutaram às cegas; o resto é teste automático, laboratório e celular virtual. **Lacunas.** Celular de verdade, doze
ouvintes, e brasileiros com a sílaba forte marcada por gente. **Como desfazer.** [V05-38](evidence/V05-38.md): o banco é o mesmo da 0.3.

### Lote 8 · Depois da 0.5 beta, em pull requests

Feito em 25/12/2026 a partir da 0.5.0-beta, em quatro frentes: voz e rostos, pronúncia, experiência, e conversa em grupo com emoção. **Não está na `main` nem publicado.** Cada tarefa, com o que passou e o que não passou: [matriz](pos-0.5/evidence/README.md). O que mudou por dentro: [arquitetura](arquitetura-e-engenharia.md#revisão-da-linha-depois-da-05).

**Provas.** Testes automáticos, laboratórios, o modelo de linguagem de verdade, 139 reuniões públicas e celulares virtuais. **Lacunas.** Ninguém ouviu as emoções nem os sons de quem escuta; nada foi medido num celular de verdade; nenhum brasileiro gravou. **Como desfazer.** Não juntar; ou, depois de junto, desligar cada opção. O banco é o mesmo da 0.3.

### Lote 9 · O que as gravações e os estudos de outros ensinaram, em pull request

Feito em 25/12/2026 sobre o lote 8. **Não está na `main` nem publicado.** [Fichas](pos-0.5/evidence/README.md#c--o-que-as-gravações-e-os-estudos-de-outros-ensinaram).

| Antes | Agora |
|---|---|
| “Have to” dito “hafta” era erro | É inglês certo, como “im Paris” e “goin' to” |
| O “her” dos ingleses era corrigido em mais da metade das vezes | A regra que fazia isso saiu |
| A dica falava da palavra com a pior nota | Fala primeiro do que virou outra palavra e do que mais impede de entender, segundo 105 estudos |
| TH errado era um erro como os outros | “É sotaque, e quem ouve entende” |
| “Author” com “au” passava sem aviso | O app ouve a leitura pela escrita em 320 palavras |
| “Elevator” não tinha aula de sílaba forte | Tem, e entra no plano do dia |

**Provas.** 1.715 pessoas do Speech Accent Archive, 57 leitores do VCTK, 83 nativos conversando, exames com regras escritas antes. **O que não deu certo:** ensinar o juiz com erros marcados de outros povos. **Lacunas.** Nenhum brasileiro gravou, e nada foi medido num celular. **Como desfazer.** Não juntar. O banco é o mesmo da 0.3.
