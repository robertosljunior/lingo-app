# Experimento no Colab · aprender o momento da reação

[Plano mestre](README.md) · [Decisões do motor](motor.md)

**Hipótese.** Com o mesmo texto, vozes e regras de segurança, um modelo causal pequeno consegue reduzir entradas inconvenientes sem deixar a conversa muda. A escolha das palavras continua vinculada aos fatos. A realização da emoção é avaliada em outro experimento. Este documento especifica um treino futuro. Nenhum peso foi treinado para este plano.

## O que reaproveitar

| Referência primária | Papel no experimento | Limite |
|---|---|---|
| [Smart Turn](https://github.com/pipecat-ai/smart-turn) | Estimar conclusão da fala em áudio mono. Inventariar a versão já instalada e medir o TurnDetector atual primeiro | Não decide quem responde ou em que tom |
| [Voice Activity Projection](https://github.com/ErikEkstedt/VoiceActivityProjection) e [estudo de prosódia](https://aclanthology.org/2022.sigdial-1.51/) | Referência para prever atividade futura e oportunidades de troca em pares | O modelo estéreo usa canais separados para duas pessoas. Comparar em pares no laboratório. Manter o árbitro multipessoa no app |
| [AMI Meeting Corpus](https://groups.inf.ed.ac.uk/ami/corpus/) e [manual de atos](https://groups.inf.ed.ac.uk/ami/corpus/Guidelines/dialogue_acts_manual_1.0.pdf) | Reuniões em inglês, turnos e sinais de escuta. Usar canais individuais quando disponíveis | Confirmar a licença de cada anotação e dar atribuição. Reunião não representa toda conversa casual |
| [ONNX Runtime Mobile](https://onnxruntime.ai/docs/tutorials/mobile/) | Testar o classificador em CPU no Android, com e sem quantização | Conferir operadores, memória e tempo no aparelho |
| [Qwen3-TTS](https://github.com/QwenLM/Qwen3-TTS) | Comparar controle de estilo do 1.7B CustomVoice no laboratório | O 0.6B Base da beta não demonstrou esse controle. Manter a opção independente |
| [Chatterbox](https://github.com/resemble-ai/chatterbox) | Comparador opcional para risos e sinais paralinguísticos em inglês, incluindo o Nano se houver vantagem mensurável | Turbo já foi descartado na 0.5. Não repetir o teste sem mudança de hipótese. Avaliar licença, identidade, custo e efeito audível de cada sinal |

Não há necessidade de descobrir pelo áudio qual personagem do app falou. Stage já conhece os canais. Confrontar toda biblioteca com a alternativa simples e com o custo de manter mais uma dependência. Fixar revisão, licença do código, dos dados, pesos e saídas antes de incorporar qualquer artefato.

## Caderno proposto para P3-14 e P3-15

Criar no laboratório Android um caderno reproduzível que chama módulos testáveis também por linha de comando. O [Colab](https://research.google.com/colaboratory/intl/pt-BR/faq.html) tem recursos variáveis. Estimar tempo por época em lote pequeno, suportar CPU, salvar estado retomável e interromper antes de exceder o orçamento combinado. Não depender do Colab na chamada.

1. **Configuração.** Congelar versões, semente, revisão, custo máximo, vocabulário de atos e manifesto com origem e direitos de cada item. Rejeitar entradas sem permissão para processamento remoto. Nenhum áudio de aluno, família, criança ou piloto PT-BR no Colab.
2. **Dados.** Começar por reuniões autorizadas e cenas encenadas por adultos com autorização específica de treino. Balancear modos, sotaques, papéis, falas curtas e longas, duplas e grupos. Roteiros sintéticos servem para testar a infraestrutura. Reservar conversas naturais inéditas para avaliação independente.
3. **Partição.** Agrupar sessões conectadas por pessoa, roteiro, paráfrase ou gravação de origem antes de segmentar. Alvo de 70/15/15 por grupos para treino, validação e exame. Se não houver grupos independentes, recolher novas cenas. Exibir tabela de interseções vazia. Ruído e aumentos só no treino.
4. **Anotação.** Em cada oportunidade, dois avaliadores marcam locutor, destinatário, janela aceitável, atos possíveis, intensidade e atos proibidos. Incluir oportunidades em que a resposta correta é silêncio, finais falsos, tosse, ironia ambígua e distração. Separar escuta de concordância. Terceiro resolve divergências. Revisar classes com kappa abaixo de 0,60 e medir acordo temporal separadamente.
5. **Atributos causais.** A cada 100 ms resumir os últimos 2 s em janelas de 100 ms. Usar atividade por canal, pausas, energia relativa, variação de frequência fundamental quando confiável, tempo de posse, troca recente, modo, papel e ato já conhecido. Marcar dados ausentes. Simular atraso de reconhecimento. Nenhuma palavra futura, pontuação final ainda indisponível ou duração futura como entrada.
6. **Alvos.** Por ouvinte elegível, estimar probabilidade de janela segura nos próximos 300 ms e classe entre esperar, sinal curto e pedir vez. Anotar aceitação semântica separadamente. O árbitro resolve concorrência e pode vetar. Nunca usar o classificador para rotular a emoção do aluno.
7. **Comparadores.** A = regras atuais e propostas registradas separadamente. B = regressão logística nas mesmas oportunidades. C = GRU de 32 unidades ou convolução temporal causal com duas saídas. Usar perda ponderada, penalizar cortes indevidos, calibrar limiar e opção de abstenção na validação. Comparar sem prosódia e sem contexto. Avaliar três sementes, parar cedo e manter o modelo mais simples em empate.
8. **Teste congelado.** Medir precisão, cobertura, F1 por classe, atraso p50/p95, entradas proibidas por 100 oportunidades e cortes por minuto de fala do aluno. Parear evento e janela uma única vez. Duplicata é falso positivo. Informar por modo, equipamento, nível e número de participantes. Reamostrar conversas inteiras. Controle negativo sempre silencioso.
9. **Exportação.** Gerar modelo ONNX, descrição das entradas, normalização, limiares, versão, hashes, atribuições, métricas e vetores artificiais de referência. Conferir saídas em Python e Kotlin, inclusive silêncio e dados ausentes. Quantizar apenas se mantiver o critério de qualidade. Falha de importação ou prazo vencido mantém regras.
10. **Sombra e decisão.** Inicialmente registrar apenas contadores locais de divergências sem alterar o áudio. Usar [os critérios](validacao.md) e comparar em escuta cega. Se a rede perder ou os dados forem insuficientes, publicar a conclusão e continuar com regras.

## Experimento separado de interpretação

Começar com duas vozes autorizadas, três intensidades e seis funções com versão neutra pareada. Cobrir escuta, aprovação, dúvida, objeção, alegria e firmeza. Gravar ou licenciar variações da mesma pessoa. Alternar frases idênticas e frases inéditas, controlar volume e testar sem imagem. Exigir preservação do timbre, palavras, sotaque e naturalidade. Só depois estudar ajuste fino com corpus expressivo próprio e consentimento explícito para a finalidade e para distribuição. Separar por texto e sessão dentro de cada identidade autorizada. Sem material suficiente, manter banco pequeno de reações aprovadas.

O treino fonético do P1 tem outro objetivo, conjunto de dados e relatório. Jamais compartilhar gravações do piloto de avaliação com o treino de nenhum dos dois modelos.
