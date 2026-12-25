# P3 · Emoções vocais e conversa em grupo

[Plano mestre](README.md) · [Protocolo e evidências](validacao.md)

**Cena de aceitação.** Beto propõe testar com uma loja. Ana faz um “mm-hmm” baixo durante uma pausa interna. Beto completa a justificativa. Ana diz “Good idea, Beto. If we start with one store, we can compare costs before we expand.” Depois pergunta ao aluno “Which store would you pick?” Se Beto propuser adiar tudo, a resposta sobre uma loja fica proibida. Beto e Ana são papéis de exemplo. Vincular aos personagens disponíveis e pronunciar os nomes reais da cena.

O [GroupTalk](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/talk/GroupTalk.kt) já produz Cue, há roteiro e conversa livre, [GroupScene](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/scenario/GroupScene.kt) já admite AFTER, OVER e WITH. O [Stage](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/talk/Stage.kt) coordena canais por pessoa e risos. [CallSession](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/talk/CallSession.kt) já aceita interrupção por voz em condições específicas com fone. [Direction](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/voice/Direction.kt) e [Intent](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/voice/Intent.kt) oferecem intenções controladas. Hoje [o estilo vocal sob comando não foi comprovado](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-23.md). Estender os pontos existentes.

## Trabalho em ordem de dependência

| ID | Depende de | Entrega | Critério de conclusão |
|---|---|---|---|
| P3-01 | P0-01 | Definir atos, destinatário, dono da vez, fatos e permissões da cena em core. | Reproduzir os casos do catálogo com relógio virtual, semente e decisões esperadas. Modo desligado conserva o roteiro atual. |
| P3-02 | P3-01 | Criar árbitro único entre GroupPartner ou GroupMindPartner e Stage. | Dois candidatos no mesmo instante geram um único dono. Deduplicar reação já contida no roteiro ou resposta livre. |
| P3-03 | P3-02 | Vincular a reação à última proposição confirmada, autor, negação e pendências. | Trocar ideia, nome, data ou polaridade altera a continuação. Sem suporte, perguntar ou ouvir. |
| P3-04 | P3-03 | Adicionar escuta breve, concordância, objeção e elaboração. | “Mm-hmm” mantém a vez e não confirma decisão. Uma resposta substantiva acrescenta consequência, ressalva ou pergunta. |
| P3-05 | P3-04 | Modelar colisão, desistência, conclusão abreviada e passagem prometida. | Em colisão real, um cede, o outro fecha um ponto e devolve a vez uma única vez. Sem disputa circular. |
| P3-06 | P3-03 | Definir personalidades e modos casual, reunião e pressão. | Mesmo conteúdo gera atos coerentes com o papel. Pressão só para adulto que optou. Pedido de ajuda, repetição e mais tempo têm precedência. |
| P3-07 | P3-06 | Separar espera, hesitação, resposta indireta e demora técnica. | Latência de rede, motor, microfone ou reconhecimento nunca dispara cobrança. “Próximo” permite retomar o item. |
| P3-08 | P3-04 P0-03 | Catalogar amostras autorizadas e variantes de interpretação por voz. | Ficha de origem, pessoa, intensidade, duração, volume, idioma, restrição e resultado de escuta. Variante ausente usa neutro ou omissão. |
| P3-09 | P3-05 P3-08 P0-02 | Agendar enunciados e reações no relógio de áudio. | Dois canais no máximo na nova política. Testar corte, expiração, troca de rota, silêncio, saturação e fila lenta. |
| P3-10 | P3-09 P0-07 P2-06 | Sincronizar rosto, olhar, boca e legenda por personagem. | Quem escuta permanece visível. A reação não apaga a legenda de quem fala e termina junto com o som. |
| P3-11 | P3-09 P3-07 | Dar prioridade ao aluno e proteger a avaliação. | Cortar reações ao pedir vez. Sem áudio do app em notas, transcrição atribuída ao aluno, XP, revisão ou memória de fatos pessoais. |
| P3-12 | P3-03 P3-06 | Registrar compromisso de cena e continuidade opcional por perfil e interlocutor. | Retomar, corrigir, esquecer e apagar. Testar negação, troca de assunto, A→B→A e restauração. |
| P3-13 | P3-06 P3-10 P3-11 | Adicionar controles independentes e botão de retorno ao modo normal. | Desligar em andamento invalida filas e expressões sem encerrar a chamada. Sem downloads implícitos. |
| P3-14 | P3-01 P3-06 | Preparar corpus, anotação e caderno Colab. | Separação auditável, direitos conferidos, negativos difíceis e acordo entre anotadores. Sem coleta do app. |
| P3-15 | P3-14 P3-11 | Comparar regras, classificador linear e modelo temporal exportável. | Teste reservado, paridade Kotlin e execução em sombra. Documentar inclusive decisão de manter regras. |
| P3-16 | P3-12 P3-13 P3-15 | Validar grupo, emoção e custo em etapas. | Aprovar separadamente conteúdo, momento, atuação e sincronismo. Evidências por modo e voz, reversão e limites registrados. |

## Sequência de entrega

1. **Primeira demonstração.** Cena da loja, dois personagens e aluno. Usar inglês no áudio e exemplos em português só na explicação. Com regras e voz atual, começar pela réplica após a conclusão e a pergunta ao aluno. Rodar também a versão com proposta negada.
2. **Escuta e disputa entre personagens.** Incluir reações curtas, interrupção e devolução. No primeiro ciclo, limitar a sobreposição nova aos personagens. Com o aluno falando, usar sinais visuais. Manter interrupção pelo aluno como hoje.
3. **Atuação e contexto.** Adicionar material vocal aprovado, rostos e os três modos. Testar voz isolada antes de mostrar o rosto. Levar para chamada livre depois da roteirizada.
4. **Aprendizado.** Comparar o modelo em sombra com regras já utilizáveis. Uma conclusão negativa do experimento encerra a pesquisa desta rodada sem bloquear uma boa experiência com regras.

Detalhes em [motor e diálogos](motor.md), [cenários de regressão](cenarios.tsv), [Colab e bibliotecas](colab.md) e [protocolo](validacao.md).
