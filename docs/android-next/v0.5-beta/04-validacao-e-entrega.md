# Validação e entrega da 0.5 beta

[Plano](README.md) · [V05-02](tarefas.md#v05-02) · [V05-37 a 41](tarefas.md#v05-37) · [Ficha de evidência](modelo-evidencia.md) · [Ambiente e testes](../arquitetura-e-engenharia.md)

**Os números desta página são critérios iniciais propostos para discussão e medição, não resultados obtidos.** Registrar na V05-02 as decisões, dispositivos, critérios por finalidade e exceções antes de ouvir ou medir candidatos. O limite histórico das junções continua separado. Revisões futuras de critérios precisam de justificativa e de nova rodada, sem apagar resultados anteriores.

## 1. Congelar uma referência justa

- Identificar APK, commit, build, assinatura compatível, variante, hash dos modelos, catálogo, configurações, arquivo de voz, rig e versões de ferramentas. Se a 0.4 ainda não estiver disponível, identificar o ensaio como provisório. Para decisão final usar a 0.4 efetiva.
- Comparar A, a 0.4, com B, a 0.5 com Qwen desligado, antes de comparar B com C, a 0.5 com Qwen ativo. Adicionar D, uma única mudança de voz, efeito ou animação por comparação. Em estilo e foco manter o texto constante. Na avaliação da redação, declarar a mudança de texto e manter a voz constante.
- [casos.tsv](casos.tsv) tem 42 roteiros de regressão em UTF-8, separados por tabulações. `T01–T14` tratam tônica e homógrafos, `T15–T26` foco, ritmo, sentido e melodia, `T27–T33` estilos, `T34–T35` normalização, `T36–T38` boca, `T39–T42` conversa. `contexto` orienta o ensaio. Só `texto_en` é falado, sem anotações. Em T39 o texto é um pedido do aluno. Preparar uma frase anterior e verificar a reação. Alguns casos exigem eventos adicionais, como sobreposição e cancelamento.
- Manter novos exemplos reservados e inéditos para confirmação. Não usar os casos publicados como prova independente nem para ajustar o conjunto de teste. Separar por texto, sessão e falante conforme o objetivo. Registrar a origem e a revisão linguística dos rótulos. Medir vozes sintéticas e alunos reais separadamente.
- Usar [elenco.tsv](elenco.tsv) para comparar alterações de IDs, vozes ou rigs com a base inicial. Para novos resultados, anexar ficha por revisão. Não sobrescrever a fotografia histórica de 38bfaef.

## 2. Escuta e percepção

**Triagem.** O dono pode ranquear amostras cegas e descrever quais parecem robóticas. Isso identifica prioridades. Não transformar uma preferência individual em homologação do elenco.

**Confirmação proposta.** Para cada finalista, iniciar com 24 pares de frases inéditas e pelo menos 12 ouvintes independentes no total, distribuindo cada par a pelo menos seis pessoas. Incluir estudantes brasileiros e ouvintes proficientes em inglês com familiaridade com a variante. Sortear e contrabalançar ordem A/B por participante. Manter volumes percebidos semelhantes, sem saturação, mesmo equipamento e reprodução comparável. Pausar entre blocos. Permitir empate e “não consegui avaliar”. Ampliar a amostra se inconclusiva.

1. Ouvir sem imagem. Registrar preferência de naturalidade A/B/empate, naturalidade e clareza de 1 a 5, entendimento do texto, palavras ausentes, sotaque, continuidade entre turnos e fadiga. Comparar também conversas de vários turnos.
2. Para ênfase, perguntar o que foi contrastado. Para emoção, oferecer opções plausíveis e neutra. Para identidade, comparar trechos do mesmo personagem e de personagens distintos sem mostrar o nome. Não revelar intenção antes da resposta.
3. Avaliar rosto isolado e depois cena combinada com ordem alternada e exemplos equivalentes. Registrar tensão no olhar, dentes, lábios, contorno, sincronia, pausas, interrupções e experiência ao pedir repetição.
4. Divulgar contagens de vitórias, derrotas, empates e abstenções. Estimar preferência entre decisões e também sobre o total, com intervalo de 95% que considere dependência de ouvinte e frase, por reamostragem agrupada. Interpretação por voz e estilo exige amostra própria. Registrar divergência entre grupos e evitar escolher o vencedor só com média geral.

## 3. Matriz mínima de aparelhos e cenários

| Dimensão | Cobertura prevista |
|---|---|
| Ambiente | JVM para domínio. Robolectric para tela e banco. Emuladores x86_64 com 6 e 8 GB para regressões. Aparelhos físicos arm64 das duas faixas quando disponíveis, incluindo o celular do dono para o sintoma relatado |
| Pacote | Instalação limpa, atualização da 0.4 com dois perfis, sem pacote, íntegro, parcial, corrompido, versão antiga, remoção durante uso e reinstalação |
| Motor | Padrão da 0.4, padrão da beta, prévia Qwen, Qwen ativo, indisponível e desligado após uso. Gemma presente, ausente e suspenso por pressão de memória |
| Rota | Prévia, chamada guiada individual, livre, grupo com interrupção e risada, aula, revisão, palavra tocada, repetição e reescuta da própria tentativa |
| Uso | Partida fria, cache aquecido, nova frase sem cache, sem rede, rede medida, pouco espaço, segundo plano, reinício, troca de perfil e cancelamento |
| Áudio e vídeo | Alto-falante, fone com fio quando disponível e Bluetooth. Velocidade normal e extremos permitidos, repetição lenta, cenário silencioso e ambiente. Rosto animado, parado, redução do sistema, texto grande e câmera opcional |

Cruzar obrigatoriamente a rota guiada com Qwen ligado e desligado e a rota livre com Gemma carregado nas duas condições quando suportadas. Para o restante usar cobertura aos pares e adicionar combinações de alto risco, em especial grupo + Gemma + Qwen + áudio Bluetooth. Para configuração sem suporte demonstrar indisponibilidade e recuperação. Relatar quais células ficaram sem medição. A ausência de aparelho impede aprovar aquela faixa de hardware, sem impedir as demais trilhas.

## 4. Instrumentação e critérios

Identificar dispositivo, SO, ABI, memória total e disponível, temperatura inicial, taxa da tela, volume, rota de áudio, revisão do motor e estado de cache. Como ponto inicial, coletar dez partidas frias e cem turnos aquecidos por configuração finalista. Repetir uma sessão de 15 minutos e ao menos 30 turnos por aparelho para observar aquecimento e memória. Nas amostras pequenas mostrar os tempos individuais, evitando inferir uma cauda estável.

- **Tempo.** Marcar fim real da fala, decisão de turno, fim de ASR, primeira resposta textual, pedido de síntese, primeiro PCM, primeiro som audível, último som e relatório pronto. Reportar mediana e p95 em ms para cada trecho e para o total. Não somar percentis. RTF é tempo de síntese dividido pela duração do áudio produzido. Medir separadamente leitura em cache e geração nova.
- **Recursos.** Medir PSS e memória privada, alocações nativas, modelos mapeados, espaço em disco permanente e temporário, CPU, aquecimento, energia por sessão, descarte de quadros, fila de áudio, retornos ao padrão, erro de processo e encerramento pelo sistema. Comparar sob o mesmo protocolo com a 0.4. Ausência de travamento em emulador não prova estabilidade física.
- **Sincronia.** Alinhar gravação de tela e saída audível com tempo comum. Para Bluetooth incluir medição externa quando possível. Distinguir o tempo de escrita no buffer do instante ouvido. Medir desvio assinado, absoluto, p95 e deriva entre início e fim, incluindo oclusões. Informar precisão da captura e eventual antecipação natural do gesto.
- **Correção pedagógica.** Contar erros de texto e pronúncia críticos, falsos alarmes de avaliação e cobertura por sotaque e modalidade. Usar as mesmas entradas para conferir que trocar a voz de saída não altera diretamente a avaliação de um áudio fixo do aluno.

| Decisão | Critério inicial proposto | Se faltar evidência ou reprovar |
|---|---|---|
| Padrão com Qwen desligado | Zero download, carregamento ou inferência Qwen sem solicitação. Zero perda de histórico, duplicação de nota ou falha grave reproduzível. p95 de resposta aquecida e pico de memória até 10% acima da 0.4 equivalente | Investigar regressão, conservar rota anterior |
| Nova voz padrão | Pelo menos 60% de preferência entre decisões, limite inferior do intervalo acima de 50%, sem queda maior que 0,2 em clareza média sobre 5. Zero mudança de sentido em negação, valores ou tônica crítica do conjunto revisado | Preservar a voz anterior por personagem. Mais ouvintes quando inconclusivo |
| Qwen para conversa experimental | Prova offline por frase inédita, identidade e clareza aprovadas, p95 do pedido ao primeiro som aquecido até 1,5 s e RTF p95 menor que 1, sem cortes. p95 do turno completo até 20% acima do padrão no mesmo modo. Sem queda, travamento ou pressão persistente de memória | Aprovar apenas prévia identificada se segura, ou manter indisponível. Sem promoção automática |
| Foco e intenção | Foco identificado em pelo menos 80% dos casos válidos. Para estilo, pelo menos 75% de reconhecimento entre alternativas balanceadas, com intervalo acima do acaso e clareza preservada. Reportar indecisões e rejeições | Manter direção neutra ou exemplo de referência aprovado. Não indicar suporte genérico |
| Tônica e junções do aluno | Requer piloto humano separado, rótulos confiáveis e critérios pré-fixados. Para junção manter o histórico de pelo menos 80% de detecção e até 3% de erro. Para tônica definir piloto próprio antes de habilitar qualquer diagnóstico | Ensino de referência sem penalização. Não importar para tônica a régua de junção |
| Rosto e sincronia | Todos os 20 revisados em movimento. Nenhum defeito grave reproduzível. Para alvo de 30 fps propor p95 entre quadros até 50 ms e desvio audiovisual absoluto p95 até 100 ms, distinguindo cada rota. Sem deriva crescente ou boca de outro personagem | Corrigir por ID e dispositivo. Manter alternativa estática confiável e informar limitação |
| Instalação e reversão | Dois perfis íntegros, reabertura e restauração verificadas. Desligar Qwen funciona offline, a próxima síntese elegível usa o padrão e nenhuma fala cancelada reaparece | Não integrar a mudança que causou a regressão |

## 5. Testes de falha e entrega

1. Executar os [comandos de compilação e testes](../arquitetura-e-engenharia.md#como-desenvolver-e-reproduzir). Acrescentar testes puros para decisão por capacidade, tônica, variantes, tempo, pose e cancelamento. Cobrir Compose, acessibilidade, Room, DataStore e ciclo de vida com falhas simuladas. Repetir as verificações de peso e runtime em APK real.
2. Instalar a 0.4 identificada, criar dois perfis fictícios com aulas, chamadas, gravação permitida em um só, revisão pendente, histórico e preferências diferentes. Registrar contagens, relacionamentos, notas e resultados do backup antes e depois da atualização. Testar encerramento no meio da avaliação, retomada sem dupla contagem e restauração com remapeamento de IDs. Preservar cenários de migração anteriores.
3. Injetar rede interrompida, pouco espaço, pacote truncado ou incompatível, carregamento recusado, silêncio, bloco inválido, erro antes e depois do primeiro som, cancelamento, troca de motor, perda de foco, processo encerrado e falha na superfície GL. Verificar motivo visível, recuperação e ausência de dados privados no diagnóstico.
4. Testar reversão primeiro pela chave e depois pelo pacote. Se necessário reverter código em uma compilação compatível com o banco atualizado, mantendo versionCode e assinatura adequados à atualização. Nunca tratar desinstalação, downgrade destrutivo ou limpeza de dados como solução normal.
5. Registrar cada decisão com [modelo-evidencia.md](modelo-evidencia.md) em `docs/android-next/evidence/V05-XX.md` ou em registro versionado equivalente. Publicar no PR somente métricas e material permitido. Atualizar a issue do lote, guias, mapa técnico, ADRs, versões, licenças, diagnóstico, instruções de reversão e limitações conhecidas.
6. Separar o parecer de cada recurso em **aprovado**, **experimental restrito**, **reprovado** ou **pendente**, com dispositivo, voz, modo e justificativa. Explicitar o que ainda impede a entrega integral. A preparação do PR não autoriza merge, assinatura de distribuição, publicação de APK ou pesos nem gastos.
