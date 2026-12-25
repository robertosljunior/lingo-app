# Fila de implementação · Android 0.5 beta

[Plano](README.md) · [Issue mestre #137](https://github.com/robertosljunior/lingo-app/issues/137) · [Aceite](04-validacao-e-entrega.md) · [Evidência](modelo-evidencia.md)

As 42 tarefas abaixo foram abertas como planejamento. **O estado de cada uma está na [matriz](../evidence/V05-00.md).** As listas nas oito issues são o quadro de execução. Use o identificador estável no commit, no PR e na evidência. As dependências formam um grafo, a ordem numérica serve para localização.

**Estados propostos** — fila, em andamento, bloqueada, verificada, concluída ou experimento descartado com evidência. Um item experimental pode produzir uma decisão negativa documentada. Um requisito funcional sem implementação real permanece pendente. Uma dependência de ensaio requer o resultado para decidir, inclusive quando negativo. Uma dependência de implementação requer o código funcionando.

Se uma trilha estiver bloqueada, avance nas independentes. Não afrouxe critérios e não trate ausência de aparelho ou escuta humana como aprovação. Para integrar sobre a 0.4, cumprir também V05-03. Se uma dependência só cobre recurso opcional, validar em separado o modo padrão e explicitar o que não foi entregue. Vincular a evidência a um SHA verificável.

## A · Base, dependências e diagnóstico

[#138](https://github.com/robertosljunior/lingo-app/issues/138) · P0 · [Especificação](README.md)

Registrar o ponto de partida e separar o que pode avançar enquanto a 0.4 ainda está em treinamento.

### V05-00

**Localizar a 0.4 e mapear o que está treinando** · Entrada da fila

Confirmar branch, tag, SHA, versão, responsáveis pelos artefatos e estado de cada modelo. Conferir se altera síntese, avaliação ou conversa. Abrir a matriz de transição.

**Aceite** — Apontar a origem de cada fato. Registrar AUSENTE quando não houver candidato, preservar os treinamentos e seguir nos itens independentes.

### V05-01

**Reproduzir a voz artificial e os defeitos faciais** · Depende de [V05-00](#v05-00)

Capturar cenas de referência com duas vozes Pocket, duas Piper e um grupo. Variar velocidade, rosto parado e ambiente. Marcar o instante, a região e o personagem de cada defeito.

**Aceite** — Uma reprodução identificável ou NÃO REPRODUZIDO por relato. Comparar som isolado, imagem muda e ambos, sem imagem do aluno.

### V05-02

**Congelar o protocolo de comparação** · Depende de [V05-00](#v05-00)

Fixar corpus, divisão por falante, sementes, aparelhos, cenários, orçamentos e plano de análise. Inspecionar licença, versão e hash dos candidatos.

**Aceite** — Manifesto reproduzível e revisão dos casos antes das medições. Notas de laboratório separadas das de aparelho.

### V05-03

**Integrar a referência efetiva da 0.4** · Depende de [V05-00](#v05-00), [V05-02](#v05-02)

Após disponibilidade, fixar SHA, builds, versões de Room e dos pacotes, hash dos arquivos e diferenças de contratos. Rodar o mesmo roteiro com o app original e guardar a referência.

**Aceite** — Matriz preenchida com testes da 0.4. Sem ela, bloquear a comparação final e a integração dependente, mantendo disponíveis os experimentos isolados.

**Saída do lote** — A comparação distingue o laboratório 0.3 da referência de integração 0.4. Nenhum peso é promovido pela existência de um arquivo.

## B · Vozes, comparação e integração dos motores

[#139](https://github.com/robertosljunior/lingo-app/issues/139) · P0 · [Especificação](01-voz-e-qwen.md)

Descobrir de onde vem o som robótico e oferecer um ponto único para escolher a voz em todos os fluxos.

### V05-04

**Auditar texto, geração e reprodução** · Depende de [V05-01](#v05-01), [V05-02](#v05-02)

Traçar texto original e pronunciável em testes locais, segmentação, INT8, ritmo, ganho, tremor, tom e processamento do Android. Fazer ablações uma de cada vez.

**Aceite** — Relatório atribui cada efeito a um teste ou o mantém como hipótese. Incluir cortes, saturação e artefatos de desaceleração.

### V05-05

**Definir o contrato da voz e o roteamento** · Depende de [V05-00](#v05-00)

Modelar pedido, capacidades, resultado, falhas, cancelamento e retorno ao motor padrão. Encapsular o motor existente, incluindo pré-aquecimento e escuta da aula.

**Aceite** — Testes de paridade em conversa, grupo, aula, revisão e palavra tocada. A fala do aluno nunca passa pelo sintetizador.

### V05-06

**Tornar cache, fila e reprodução seguros** · Depende de [V05-05](#v05-05)

Distinguir versão, personagem, texto falado, intenção, variante, perfil e taxa. Limitar bytes em memória, invalidar ao trocar motor e tratar síntese interrompida.

**Aceite** — Mesma fala em duas intenções não reutiliza áudio indevido. Repetição solicitada preserva conteúdo. Nenhum quadro ou áudio de um turno cancelado chega ao próximo.

### V05-07

**Comparar candidatos locais e referências maiores** · Depende de [V05-02](#v05-02), [V05-04](#v05-04)

Comparar Piper e Pocket atuais, Pocket com novas referências, Kokoro, Supertonic 3 e ZipVoice-Distill. Incluir Chatterbox Turbo e VibeVoice Realtime no laboratório. Integrar os resultados do Qwen na mesma ficha.

**Aceite** — Uma ficha por variante, inclusive indisponíveis, com motivo, licença, audição, inteligibilidade e desempenho onde medido. Marcar Qwen pendente até o ensaio específico.

### V05-08

**Escolher vozes por personagem e expandir** · Depende de [V05-06](#v05-06), [V05-07](#v05-07)

Montar mapa personagem × motor × voz × sotaque × capacidade, aprovar piloto e expandir por lotes. Cobrir as 20 identidades iniciais e registrar as que ficam no motor atual.

**Aceite** — Não há troca de identidade inadvertida, inclusive em grupos. Tudo que não passou preserva a voz anterior.

**Saída do lote** — O caminho padrão é preservado. A seleção inclui comparações cegas e custo no aparelho com o mesmo conteúdo e cenário.

## C · Qwen3-TTS local e controle em Opções

[#140](https://github.com/robertosljunior/lingo-app/issues/140) · P0 · [Especificação](01-voz-e-qwen.md)

Permitir que o usuário compare o Qwen com a voz padrão e o desligue com segurança.

### V05-09

**Estabelecer a referência do Qwen** · Depende de [V05-02](#v05-02)

Avaliar 0.6B-CustomVoice em inglês, 1.7B-CustomVoice com instruções e 1.7B-VoiceDesign para personagens fictícios em laboratório. Comparar Base se houver referência autorizada.

**Aceite** — Configuração, tokenizador, pesos e amostras de uso permitido identificados. Confirmar quais parâmetros têm efeito real e quais são ignorados.

### V05-10

**Provar uma rota Android arm64** · Depende de [V05-05](#v05-05), [V05-09](#v05-09)

Prototipar o menor perfil viável, comparar saída de referência e conversão local, incluindo tokenização, geração, decodificação, ABI, tempo, memória e cancelamento.

**Aceite** — Frase inédita inteligível em aparelho sem rede, com traço do motor real. Registrar NO-GO técnico se a conversão, licença ou execução falhar.

### V05-11

**Isolar o pacote opcional** · Depende de [V05-05](#v05-05), [V05-09](#v05-09)

Planejar catálogo versionado e instalação verificada. Excluir Qwen de essenciais e downloads automáticos. Implementar consentimento, progresso, pausa ou cancelamento, retomar, validar e remover.

**Aceite** — Testar rede medida, falta de espaço, arquivo truncado, hash incorreto, concorrência e reinício. Nenhum byte do pacote antes da solicitação.

### V05-12

**Adicionar a chave por perfil em Opções** · Depende de [V05-05](#v05-05), [V05-11](#v05-11)

Criar “Usar voz Qwen (beta)” desligado por padrão, com estado efetivo, motivo, prévia comparativa, tamanho e remoção independente.

**Aceite** — Compose e DataStore comprovam instalação nova, atualização, dois perfis, exclusão, restauração, TalkBack e letras grandes. Não exibir ativo até a inferência ser comprovada.

### V05-13

**Conectar o motor real aos fluxos** · Depende de [V05-06](#v05-06), [V05-10](#v05-10), [V05-11](#v05-11), [V05-12](#v05-12)

Compor o roteador com a prévia A/B, ligação individual guiada e livre, grupos, aulas, revisão e explicação de palavras. Definir elegibilidade por rota e personagem.

**Aceite** — Confirmar o motor por evento, testar frase inédita, cache frio e quente, desligar e repetir. Rotas sem suporte usam o padrão com indicação fiel.

### V05-14

**Recuperar falhas sem duplicar a fala** · Depende de [V05-13](#v05-13)

Injetar falhas de carregamento, silêncio, lentidão, falta de memória, erro após primeiro bloco, interrupção, encerramento e troca de perfil. Limitar tentativas e isolar do MindGuard.

**Aceite** — Recuo verificável antes e depois de começar o áudio, sem tocar duas vezes, escrever nota indevida, prender a UI ou reativar pacote por conta própria.

### V05-15

**Decidir a disponibilidade do Qwen** · Depende de [V05-03](#v05-03), [V05-14](#v05-14)

Executar a matriz por aparelho com e sem Gemma, individual e grupo. Classificar cada combinação para prévia, uso experimental ou indisponível.

**Aceite** — Publicar decisão técnica e comparativo. Se bloqueado, manter OFF, explicar limitação e deixar a integração pendente. Nenhuma substituição silenciosa.

**Saída do lote** — Para declarar o teste integrado, produzir áudio Qwen real e identificável em Android físico, em modo avião, e comprovar a volta ao padrão. Um botão sem motor ou apenas áudio de exemplo não satisfaz o aceite.

## D · Prosódia lexical, ritmo e fala conectada

[#141](https://github.com/robertosljunior/lingo-app/issues/141) · P1 · [Especificação](02-prosodia-e-expressoes.md)

Ensinar onde cai a sílaba forte em inglês e como a frase muda com o contexto. Separar a referência didática de qualquer diagnóstico acústico.

### V05-16

**Modelar a posição da sílaba tônica** · Depende de [V05-02](#v05-02)

Estender o léxico com índice de tônica primária, acentos secundários, classificação a partir do fim, origem e variantes. Reutilizar StrongSyllable.

**Aceite** — Testar oxítona, paroxítona, proparoxítona, posição anterior à antepenúltima, monossílabo, ausência de tônica, variantes e palavra desconhecida.

### V05-17

**Desambiguar pelo contexto e validar o destaque** · Depende de [V05-16](#v05-16)

Usar o papel gramatical quando disponível e seguro. Associar sílabas fonológicas a intervalos gráficos e à pronúncia escolhida.

**Aceite** — Cobrir record e present como nome e verbo, homógrafos isolados, caracteres compostos e formas reduzidas. Nenhum destaque falso nos casos críticos.

### V05-18

**Criar a experiência didática** · Depende de [V05-17](#v05-17)

Integrar explicação opcional em português, sílaba destacada, reprodução de palavra e frase, velocidade clara e natural, comparação com a própria tentativa e revisão.

**Aceite** — Aula e revisão preservam recuperação sem cola, preferências, letras grandes e acessibilidade. Mostrar a explicação no momento apropriado.

### V05-19

**Modelar a frase completa** · Depende de [V05-05](#v05-05), [V05-17](#v05-17)

Representar agrupamento por sentido, foco contrastivo, ritmo, entonação, pausas, formas fracas e reduções. Manter vínculo com o texto canônico.

**Aceite** — A/B com mesma frase e focos diferentes. Descrever a intenção como referência se o motor não produzir contraste audível.

### V05-20

**Verificar a pronúncia produzida por cada voz** · Depende de [V05-07](#v05-07), [V05-19](#v05-19)

Alinhar o áudio de saída a referências e conferir tônica, palavras omitidas, contrações e trechos problemáticos em escuta cega.

**Aceite** — Controle por voz e velocidade. Bloquear exemplos com sílaba errada, mudança de sentido ou discrepância entre som e destaque.

### V05-21

**Avaliar a fala do aluno com abstenção** · Depende de [V05-03](#v05-03), [V05-18](#v05-18), [V05-19](#v05-19)

Revisar o que a 0.4 validou sobre junções e tônica. Ensaiar alinhamento, duração, energia, F0 e qualidade vocálica com rótulos externos e falantes separados.

**Aceite** — Comparar leitura e fala espontânea por coorte. Sem validação independente, manter apenas ensino de referência, sem penalização, XP ou atualização de domínio por esse detector.

**Saída do lote** — Evidências de léxico, texto, áudio e aprendizagem permanecem distintas. O aluno vê uma explicação útil quando há confiança e não recebe nota a partir de uma suposição.

## E · Direção vocal, emoções e coerência de cena

[#142](https://github.com/robertosljunior/lingo-app/issues/142) · P1 · [Especificação](02-prosodia-e-expressoes.md)

Dar intenção à fala sem comprometer o sentido de uma frase nem transformar emoção em julgamento do aluno.

### V05-22

**Mapear intenção por evento de diálogo** · Depende de [V05-05](#v05-05), [V05-19](#v05-19)

Criar um conjunto pequeno de intenções e intensidade a partir da cena, turno e papel. Incluir saudações, surpresa, apoio, pergunta, discordância e explicação.

**Aceite** — Testes determinísticos para negação, dúvida, pedido de repetição, acerto e dificuldade. Nunca inferir sentimento do aluno nem usar conteúdo livre como instrução de controle.

### V05-23

**Realizar estilos conforme o motor** · Depende de [V05-07](#v05-07), [V05-22](#v05-22)

Separar instrução, voz e texto falado. Comparar referências autorizadas, estilos nativos, pausas e ritmo por motor. Coordenar risos e respirações com Stage.

**Aceite** — Nenhuma marca lida, nenhum efeito duplicado, sem caricaturas ou mudanças de timbre indevidas. Comparar o mesmo personagem em estilos distintos.

### V05-24

**Validar a expressividade percebida** · Depende de [V05-23](#v05-23)

Testar contraste de intenção, naturalidade, clareza e consistência de identidade em avaliação cega com distratores e exemplos inéditos.

**Aceite** — Resultados por estilo, voz e modo, inclusive erros. Estilo sem ganho ou sem dados fica neutro e fora da apresentação como suportado.

### V05-25

**Unir expressão sonora e visual** · Depende de [V05-23](#v05-23), [V05-28](#v05-28), [V05-29](#v05-29)

Compartilhar apenas intenção e marcação de tempo validadas entre fala e rosto. Sincronizar adesão e retorno ao neutro, inclusive durante cancelamento.

**Aceite** — Comparar voz isolada, rosto isolado e conjunto. Emoções não comprovadas ficam desligadas. Respeitar rosto parado e redução de movimento.

**Saída do lote** — Cada estilo ativado é reconhecível por pessoas, preserva identidade, texto e inteligibilidade. Onde faltarem provas, o tom neutro funciona.

## F · Rostos, sincronismo e interface de chamada

[#143](https://github.com/robertosljunior/lingo-app/issues/143) · P0 · [Especificação](03-rostos-e-interface.md)

Corrigir as pequenas deformações e mudanças bruscas que quebram a naturalidade nas chamadas individuais e em grupo.

### V05-26

**Criar uma reprodução visual determinística** · Depende de [V05-01](#v05-01), [V05-02](#v05-02)

Fixar retrato, rig, semente, eventos, poses, PCM permitido, velocidade e tempo por quadro. Catalogar sintomas, gravidade e regiões de interesse.

**Aceite** — Reproduzir ângulos extremos e transições em todos os rostos. Capturar sequência e métricas antes das correções.

### V05-27

**Corrigir contorno, olhos e boca no rig** · Depende de [V05-26](#v05-26)

Inspecionar campos de deslocamento, máscara, bordas do atlas, mistura e saturação de camadas. Corrigir causa confirmada e regenerar seletivamente apenas rigs necessários.

**Aceite** — Antes/depois com a mesma pose, sem rasgo em orelha, halo, duplicação de dentes ou pálpebras soltas nos casos reproduzidos. Rigs antigos continuam legíveis.

### V05-28

**Suavizar olhar, piscar e transições** · Depende de [V05-26](#v05-26)

Variar o tempo individual, suavizar por tempo decorrido e limitar amplificação de movimentos combinados. Rever a autoria das mudanças de Pose entre threads.

**Aceite** — Reproduzir escutar, pensar, falar, interromper e rir em diferentes cadências, sem salto, piscada coletiva artificial ou retorno brusco à pose inicial.

### V05-29

**Sincronizar boca ao áudio realmente tocado** · Depende de [V05-26](#v05-26), [V05-06](#v05-06)

Interpolar poses pelo relógio de áudio de cada participante. Testar oclusão labial, transição entre sons, silêncio, risada, velocidades e Bluetooth.

**Aceite** — Medir desvio e deriva, fechar boca ao cancelar e manter o locutor certo mesmo com sobreposição. Conferir início e fim em vídeo.

### V05-30

**Estabilizar renderização e composição** · Depende de [V05-27](#v05-27), [V05-28](#v05-28), [V05-29](#v05-29)

Instrumentar cadência real, comparar agendamento com o controle atual e corrigir oscilação de enquadramento, camadas e retorno do segundo plano.

**Aceite** — Sem salto no carregamento, corte de olhos ou boca, tela preta, legenda no rosto ou botão inacessível. Validar grupo, câmera própria, teclado e texto grande.

### V05-31

**Homologar rostos e alternativas acessíveis** · Depende de [V05-30](#v05-30)

Examinar cada personagem em vídeo e em aparelho alvo. Verificar foto estática, redução de movimento, falta de rig, falha GL e economia de memória.

**Aceite** — Ficha por rosto e por falha, com comparação lado a lado ou pendência explícita. O modo parado não depende da qualidade do motor de voz.

**Saída do lote** — A correção inclui comparação temporal, inspeção humana e medição em dispositivo. Preservar o elenco, o espaço das legendas e o controle de movimento.

## G · Lingo Voice, treinamento e expansão do elenco

[#144](https://github.com/robertosljunior/lingo-app/issues/144) · P2 · [Especificação](01-voz-e-qwen.md)

Testar se a especialização em diálogo melhora o inglês falado em relação à melhor alternativa pronta. Manter o trabalho da 0.4 intacto.

### V05-32

**Auditar dados e identidades vocais** · Depende de [V05-00](#v05-00), [V05-02](#v05-02)

Definir objetivo, origem, permissão de treino, derivação e redistribuição por fonte. Separar falantes, textos e sessões antes das transformações.

**Aceite** — Ficha de dados, lacunas por sotaque e estilo, controle de duplicatas e proveniência verificável. Sem gravações de alunos, crianças reais ou imitação de pessoas identificáveis.

### V05-33

**Experimentar referências sem atualizar os pesos** · Depende de [V05-07](#v05-07), [V05-32](#v05-32)

Comparar a voz padrão, referências conversacionais autorizadas de Pocket e criação de identidades sintéticas via VoiceDesign, quando permitida.

**Aceite** — Medir ganhos em frases inéditas e consistência entre turnos. Não atribuir ganhos de referência a treinamento.

### V05-34

**Executar piloto de especialização** · Depende de [V05-33](#v05-33)

Se o diagnóstico justificar, ajustar o professor inglês do Pocket TTS com amostra conversacional e conjunto de validação separado. Registrar configuração, custos e checkpoint.

**Aceite** — Isolar o efeito dos dados e do estilo, medir esquecimento e comparar ao melhor motor pronto. Se não houver autorização, GPU ou dados adequados, registrar bloqueio sem afetar a beta padrão.

### V05-35

**Destilar, exportar e conferir equivalência** · Depende de [V05-34](#v05-34)

Comparar professor, estudante, exportação ONNX e quantização em separado. Regenerar tabelas slim compatíveis e verificar a cadeia do modelo até o aparelho.

**Aceite** — Tabela de perda por etapa, ensaio local com arquivos finais e reversão comprovada. Candidato sem ganho permanece no laboratório.

### V05-36

**Planejar expansão para novos personagens e contextos** · Depende de [V05-08](#v05-08), [V05-24](#v05-24), [V05-31](#v05-31)

Versionar ficha por personagem e processo para adicionar voz, sotaque, domínio, rig e cenários. Liberar por capacidade e revisar identidade, acessibilidade e custo por lote.

**Aceite** — Mapa das identidades existentes, exercício com um novo perfil fictício de teste e plano de expansão posterior. Incorporar modelo próprio apenas se 35 aprovado.

**Saída do lote** — O resultado é uma decisão documentada por artefato. Pesos personalizados só podem avançar após comparação com alternativa pronta, licenças, teste local e aprovação auditiva.

## H · Qualidade, documentação viva e entrega da beta

[#145](https://github.com/robertosljunior/lingo-app/issues/145) · P0 · [Especificação](04-validacao-e-entrega.md)

Produzir uma beta verificável, com atualização segura da 0.4, evidências auditáveis e documentação suficiente para manutenção.

### V05-37

**Reconciliar arquitetura e decisões técnicas** · Depende de [V05-00](#v05-00), [V05-05](#v05-05)

Manter o mapa de módulos, sequência de chamada, armazenamento, modelos, permissões, versões e runbook de compilação. Documentar decisões de roteamento, personalidade vocal e renderização.

**Aceite** — Outro colaborador consegue rastrear de Opções até o motor, de uma nota até a evidência e de um rosto até o arquivo gerador. Atualizar a cada lote.

### V05-38

**Testar instalação, migração e recuperação** · Depende de [V05-03](#v05-03), [V05-12](#v05-12), [V05-30](#v05-30)

Ensaiar instalação limpa, atualização real 0.4 → 0.5, preservar dois perfis, sessões, revisões e cópia. Exercitar arquivos ausentes, abandono, retomada e modo avião.

**Aceite** — Comparar contagens e relações antes/depois, chave desligada por padrão, preferências isoladas e caminho de recuperação sem excluir dados.

### V05-39

**Medir qualidade e orçamento de ponta a ponta** · Depende de [V05-03](#v05-03), [V05-08](#v05-08), [V05-15](#v05-15), [V05-20](#v05-20), [V05-21](#v05-21), [V05-24](#v05-24), [V05-25](#v05-25), [V05-31](#v05-31), [V05-38](#v05-38)

Executar cenários, medições humanas e matriz física com os arquivos candidatos. Inspecionar memória, aquecimento, energia, fila, quedas, áudio, quadros e regressão pedagógica.

**Aceite** — Tabela por dispositivo, perfil, rota, motor e estado do Gemma. Reprovações e ausência de medições ficam visíveis. Qualificar separadamente a rota padrão quando houver bloqueio experimental.

### V05-40

**Fechar documentação operacional e evidências** · Depende de [V05-37](#v05-37), [V05-38](#v05-38), [V05-39](#v05-39)

Atualizar guias do usuário, engenharia, catálogo, licenças, resultados, limitações, notas de versão e instruções para diagnosticar e reverter.

**Aceite** — Links verificados, exemplos executáveis conferidos, evidência com SHA e manifestos. Dados sensíveis e artefatos pesados fora do Git.

### V05-41

**Emitir parecer por recurso e preparar PR final** · Depende de [V05-40](#v05-40)

Consolidar decisões para voz padrão, Qwen, emoções, prosódia avaliada, expressões e expansão. Definir elegibilidade por aparelho, plano de reversão e pendências.

**Aceite** — PR com testes e estado real de cada entrega. Sem merge, assinatura, upload de pesos ou publicação automática. Itens não comprovados permanecem abertos.

**Saída do lote** — Documentação corresponde ao código e aos pacotes efetivos. Um recurso experimental reprovado continua identificado, com estado e pendências reais. Nenhuma publicação automática.

## Registro de mudanças

| Data | Alteração | Evidência |
|---|---|---|
| 24/12/2026 | Fila inicial V05-00 a V05-41 e oito issues de execução. Nenhuma funcionalidade marcada como entregue. | [#137](https://github.com/robertosljunior/lingo-app/issues/137) |
| 25/12/2026 | As 42 tarefas têm estado e prova. Três pessoas escutaram às cegas. A 0.5.0-beta foi juntada na `main` e publicada por ordem do dono, com as pendências de aparelho e de ouvintes à vista. | [Matriz](../evidence/V05-00.md), [parecer](../evidence/V05-41.md) |
| 25/12/2026 | Lote C (Qwen) congelado por decisão do dono. O que existe fica no app, desligado, sem novos testes. | [V05-15](../evidence/V05-15.md) |
