# Voz natural, experimento Qwen e expansão do elenco

[Plano](README.md) · [V05-04 a 08](tarefas.md#v05-04) · [V05-09 a 15](tarefas.md#v05-09) · [V05-32 a 36](tarefas.md#v05-32) · [Elenco de referência](elenco.tsv)

**Objetivo da beta.** Descobrir em que etapa a voz perde naturalidade, melhorar o padrão e permitir que o dono experimente Qwen3-TTS localmente. Manter o app utilizável sem o experimento. O modelo que reconhece fonemas, o que escreve respostas e o que gera áudio têm funções independentes. Confirmar a finalidade exata dos treinamentos da 0.4 antes de propor outro.

## Isolar o que soa artificial

Começar com o mesmo texto, personagem, intenção, aparelho, velocidade e volume percebido. Comparar em ordem sorteada e com os nomes dos motores ocultos. Registrar [protocolo e evidências](04-validacao-e-entrega.md). Em cada linha alterar **um fator**. Os pontos de partida abaixo vêm do [código de voz](../../../android/app/src/main/kotlin/app/lingo/speak/speech/Voices.kt) e do [tocador](../../../android/app/src/main/kotlin/app/lingo/speak/audio/Audio.kt) da 0.3. Conferir se permanecem na 0.4.

| Pergunta | Experimento controlado | O que procurar |
|---|---|---|
| O roteiro já soa escrito? | Leitura humana autorizada de referência e síntese do mesmo texto. Depois, comparar a redação original a uma versão conversacional equivalente | Frases longas, tradução literal, repetição, vírgulas e pausas que não fazem sentido |
| A preparação altera o inglês? | Comparar texto exibido, `SpokenText`, expansão de números, nomes, `sayable` e `ConnectedSpeech` com as opções ativas e inativas | Negação, horas, datas, siglas, apóstrofos, homógrafos e reduções incorretas. Guardar o texto apenas nos testes sintéticos |
| A geração corta palavras ou reinicia a melodia? | Frase inteira versus blocos por sentido. Marcar primeiro e último fonema, silêncio e término da geração. Inspecionar `max_frames=280` no Pocket e os limites de cada motor | Cortes, repetição, respirações artificiais, demora ou quebra no meio do grupo de palavras |
| A conversão alterou a voz? | Comparar a implementação de referência, exportação e pesos finais, inclusive INT8 quando existir. Manter identidade, entrada e semente quando suportada | Sibilância metálica, consoantes fracas, instabilidade da vogal e queda de inteligibilidade |
| O efeito vem do personagem? | Comparar PCM bruto e processado. No VITS medir `noiseScale=0.6` e `noiseScaleW=0.75` como referência, variando um parâmetro por ensaio. Remover individualmente `pitch`, `pace`, `gain` e `shake`. Inspecionar limites de amplitude, recorte e transições | Auditar especialmente o tremor de Dorothy e as elevações de tom de Lily, Rohan, Zoe, Noah e Camila. Evitar voz caricatural |
| A reprodução agrava o sintoma? | Mesmo PCM fora e dentro de `AudioTrack`, a 1×, na velocidade escolhida e na repetição lenta. Comparar geração lenta nativa e alteração na reprodução | Alongamento, estalos, conversão de taxa, voz abafada, diferença entre fone e alto-falante, efeito de velocidade aplicado duas vezes |
| A repetição é mecânica? | Dois contextos para a mesma fala e um pedido explícito para repetir. Comparar cache limpo e preenchido | O cache atual mantém até 60 itens no total e usa a combinação de personagem e texto como chave. Pode reaproveitar uma leitura inadequada. A repetição didática deve ser estável |
| A sensação vem da animação? | Ouvir sem imagem, observar sem som e depois combinar ambos | Separar qualidade vocal, sincronia do personagem e defeitos do rosto |

Não resolver monotonias com variação aleatória de tom, aceleração global, pausas fixas ou ruídos de respiração. Testar frases completas com pausas sintáticas, contrações naturais e ênfase perceptível. Se a correção de texto ou ganho resolver parte do problema, medir novamente antes de trocar o modelo.

## Contrato proposto para todos os motores

Os nomes ilustram responsabilidades. Reaproveitar tipos equivalentes que já existirem na 0.4. Manter seleção e regras testáveis em Kotlin, sem dependências de Android no domínio.

| Contrato | Conteúdo mínimo |
|---|---|
| Pedido | Identificadores opacos de perfil, sessão, turno e personagem, finalidade, idioma e variante, texto visível, texto pronunciável, direção estruturada, pista de foco, velocidade e política de repetição |
| Capacidade | Motor, revisão e identidade vocal, idioma, sotaque, formas de direção efetivamente validadas, operação incremental ou em bloco, taxa de saída, limites, dispositivo e rota elegíveis |
| Resultado | Motor pedido e efetivo, versão, voz, estilo realizado, cache, taxa real, blocos PCM em ordem, término normal ou motivo categórico, tempo até o primeiro som e total |
| Ciclo de vida | Preparar, gerar, cancelar, esvaziar e liberar. Propagar cancelamento até a inferência quando suportado. Descartar resultados tardios por geração e turno, inclusive após fechar a tela |
| Decisão | Consultar preferência → instalação íntegra → compatibilidade e recursos → voz do personagem → finalidade. Se um requisito falhar, resolver para o padrão da 0.4 e informar o motivo local |

Criar um adaptador do motor atual e provar paridade com a chave desligada. Ligar ao [Kit](../../../android/app/src/main/kotlin/app/lingo/speak/LingoApp.kt), [Engines](../../../android/app/src/main/kotlin/app/lingo/speak/speech/Engines.kt), [Stage](../../../android/app/src/main/kotlin/app/lingo/speak/talk/Stage.kt), [CallSession](../../../android/app/src/main/kotlin/app/lingo/speak/talk/CallSession.kt), [Booth](../../../android/app/src/main/kotlin/app/lingo/speak/talk/Booth.kt) e às prévias. Procurar usos diretos de `prepare`, `ready`, `voices.use`, `speak` e emissão de respostas curtas. Todas as rotas de síntese precisam respeitar a mesma decisão. A reprodução da voz do estudante e os sons ambientais ficam fora desse caminho.

- Reservar a identidade de cada personagem por sessão. Evitar alternância inesperada em diálogos. Uma voz sem correspondência aprovada continua no motor de origem, inclusive em grupo.
- Reutilizar o formato `Sound` quando compatível. Declarar taxa e canal reais de cada bloco. Estabelecer um único ponto para velocidade e um único caminho de áudio até os lábios. Não reaplicar ganho sobre PCM já tratado.
- Diferenciar texto, forma pronunciada, direção, variante, versão de normalização e do motor, voz, idioma, parâmetros de geração, perfil, taxa e velocidade se incorporada ao PCM. Limitar por bytes além do número de itens, medir acertos e descartar entradas canceladas. Limpar referências na troca de perfil, motor, versão ou remoção. Não persistir conversas livres.
- Fila limitada, prioridade de fala sobre pré-carga e invalidação de callbacks antigos. Testar chamada terminada durante o primeiro bloco, resposta lenta, duas personagens e retomada de atividade. Pré-aquecer apenas quando permitido e medir o custo.
- Separar diagnóstico técnico sem texto do roteiro sintético de laboratório. O primeiro deve permitir distinguir solicitação, seleção, início real de áudio, cache, cancelamento e retorno ao padrão.

## Comparação de modelos

Registre cada combinação de código, pesos, idioma, dados, voz, conversor e dispositivo. As fontes são pontos de partida para conferir a revisão usada. Fixar o commit e a licença de cada artefato no experimento. Suporte no projeto de origem não comprova compatibilidade com a compilação Android instalada.

| Candidato | Papel e pergunta do ensaio |
|---|---|
| Piper/VITS e Pocket atuais | Controles obrigatórios. Medir diferenças por personagem e fazer primeiro os testes de pós-processamento |
| [Pocket TTS](https://github.com/kyutai-labs/pocket-tts) com outra referência | No laboratório, variar somente o áudio de referência autorizado, depois a configuração de síntese. Testar consistência e identidade em turnos consecutivos |
| [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) | Candidato compacto em inglês. Comparar inteligibilidade, variedade de sotaque e latência no aparelho |
| [Supertonic 3](https://huggingface.co/supertone-oss-archive/supertonic-3) | Ensaiar a versão e os arquivos de voz correspondentes. Verificar manutenção, origem, termos dos pesos e suporte antes de integrar |
| [ZipVoice-Distill](https://github.com/k2-fsa/ZipVoice) | Testar condicionamento com referência autorizada e custo de todos os componentes necessários, inclusive vocoder quando aplicável |
| [Qwen3-TTS](https://github.com/QwenLM/Qwen3-TTS) | Experimento obrigatório da beta. Estabelecer referência de qualidade e provar ou refutar a rota arm64 nas condições abaixo |
| [Chatterbox Turbo](https://github.com/resemble-ai/chatterbox) e [VibeVoice Realtime](https://github.com/microsoft/VibeVoice/blob/main/docs/vibevoice-realtime-0.5b.md) | Referências de expressividade e continuidade no laboratório. Separar os resultados de cada um. Não assumir execução móvel, licença de redistribuição ou adequação pedagógica |

Conferir a [API Kotlin de sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/blob/master/sherpa-onnx/kotlin-api/Tts.kt) e o [artefato usado no projeto](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) antes de atualizar dependências. Comparar em inglês, com e sem contrações, grupo e leitura lenta. Registrar indisponibilidade com motivo específico. A seleção é por voz e situação, sem eleger um vencedor por tamanho ou por demonstração do fabricante.

## Qwen3-TTS em Opções

### Prova técnica antes da integração

1. Fixar revisão e reproduzir o caminho de referência no laboratório com texto de teste. **0.6B-CustomVoice** é a primeira hipótese para celular. No [código de inferência do projeto](https://github.com/QwenLM/Qwen3-TTS/blob/main/qwen_tts/inference/qwen3_tts_model.py), `generate_custom_voice` descarta `instruct` para o tamanho `0b6`. Confirmar na revisão adotada. Não prometer emoção comandada nesse modelo.
2. Medir **1.7B-CustomVoice** com e sem instrução no mesmo locutor para isolar direção expressiva. Experimentar **1.7B-VoiceDesign** para criar uma identidade fictícia em laboratório. Para testar condicionamento por uma referência devidamente autorizada, avaliar a variante **Base** separadamente. [Ajuste supervisionado do Qwen](https://github.com/QwenLM/Qwen3-TTS/blob/main/finetuning/README.md) é uma investigação posterior e específica de variante. Nenhuma dessas comparações exige trocar o Gemma.
3. Escolher a rota local mais simples comprovada. Conferir ABI, bibliotecas nativas, tokens de texto e áudio, condicionamento, gerador, cache de atenção, limites, fim de sequência, decodificação pelo codec e conversão a PCM. Testar incrementalidade real. Se for necessário conversor ou runtime adicional, isolar em um protótipo e justificar o custo antes de incorporá-lo.
4. Comparar referência, conversão, quantização e APK com o mesmo corpus. Tolerâncias numéricas cabem em componentes determinísticos. Na geração variável avaliar conteúdo, naturalidade, identidade e duração com repetições. Medir carregamento frio, memória máxima, tempo até o primeiro som, velocidade sustentada e recuperação após cancelamento.
5. Provar em **arm64 real e modo avião** uma frase inédita sem cache, com identificação do adaptador, versão e PCM efetivamente tocado. Repetir com Gemma ausente e presente. Uma prévia gravada, simulação, execução em desktop ou voz padrão rotulada como Qwen não satisfaz essa etapa.

### Pacote e preferência

Incluir **Opções → Conversa → Usar voz Qwen (beta)** em [Study](../../../android/app/src/main/kotlin/app/lingo/speak/ui/Study.kt), com chave por perfil em [Settings](../../../android/app/src/main/kotlin/app/lingo/speak/data/Settings.kt), inicialmente desligada na instalação, migração e restauração sem escolha válida. Arquivos instalados pertencem ao aparelho. Não copiar a preferência ativa entre perfis. Separar a intenção do usuário, a integridade da instalação e a decisão da próxima fala.

| Estado visível | Ação e consequência |
|---|---|
| Desligado | Sem inicialização, reserva de RAM, transferência automática ou inferência Qwen. O padrão da 0.4 continua funcionando |
| Pacote ausente | O toque mostra tamanho real, espaço temporário, rede, compatibilidade, licença e opção de cancelar. Pedir confirmação para baixar. A chave continua desligada |
| Baixando ou verificando | Progresso, cancelar e retomar, inclusive após reinício. Permitir usar o app normalmente. Download concluído não ativa a chave sozinho |
| Disponível | Oferecer **Comparar vozes** com a mesma frase e volume, motor identificado após ouvir. Prévia Qwen exige gesto explícito, termina liberando recursos e não altera nota, histórico ou preferência |
| Ligado | Exibir disponibilidade efetiva para aquela voz e modo somente depois de o teste local passar. Aplicar à próxima fala segura. Dar opção de retornar ao padrão a qualquer momento |
| Indisponível ou temporariamente suspenso | Motivo curto, ação de recuperação e indicação de voz padrão. Para uso restrito à prévia, inibir ativação em chamada. Não mascarar falha com um estado ativo |
| Remover pacote | Explicar o impacto em outros perfis, confirmar, cancelar sessões dependentes em segurança, liberar recursos, limpar cache e redefinir preferências afetadas. Desligar sozinho preserva o download |

No [catálogo](../../../android/app/src/main/assets/models.json) planejar pacote separado com `required=false`, revisão imutável, URLs permitidas, hashes, tamanhos e arquivos auxiliares obrigatórios **dentro desse pacote**. Estender [ModelStore](../../../android/app/src/main/kotlin/app/lingo/speak/models/ModelStore.kt) e [Setup](../../../android/app/src/main/kotlin/app/lingo/speak/ui/Setup.kt) com instalação somente manual. Se todos os arquivos forem `extra=true`, `present` pode considerar o pacote pronto e `fetchExtras` pode baixá-lo sozinho. Excluir também reparo automático sem decisão do usuário. Validar conjunto completo antes de promovê-lo e manter a versão anterior em caso de falha.

### Falhas e reversão

- **Antes de tocar** — erro, memória insuficiente, tempo esgotado ou PCM inválido permitem uma tentativa com o padrão. Invalidar a geração original. Informar qual motor falou. Dimensionar o limite a partir da medição da 0.4.
- **Depois de tocar** — interromper na fronteira segura, sem repetir a parte já ouvida. Se não houver posição de retomada confiável, manter a legenda e oferecer **Ouvir de novo** pelo padrão. Não registrar falha do aluno. Cancelamento intencional nunca dispara leitura alternativa.
- **Memória** — medir concorrência com Gemma, reconhecimento, fonética e renderização. Se não houver orçamento, preservar a conversa escolhida e recuar só o TTS. Usar proteção própria contra falhas repetidas e ciclos de reinício, sem imputá-las ao `MindGuard`.
- **Resultado explícito** — por dispositivo, rota e voz, registrar experimental aprovado, somente prévia ou indisponível. Na impossibilidade técnica manter a integração pendente, documentar a barreira e seguir nas demais melhorias. Não recorrer a servidor, download escondido ou nova dependência paga.

## Lingo Voice e expansão

1. **Inventário inicial.** [elenco.tsv](elenco.tsv) transcreve `Voices.CAST` de `38bfaef`. Os índices Pocket são entradas de referência. Os de Piper são locutores dentro de um pacote. `NA` indica parâmetro inaplicável. O campo do rig registra presença em Git, sem afirmar aprovação visual. Reconciliar alterações da 0.4. Associar sotaque ouvido, faixa de aplicação, estilo, licença, revisão, memória, testes e voz de retorno.
2. **Piloto.** Começar por Grace e Marcus como controles Pocket, Olivia e Mei como controles Piper e Dorothy para isolar o efeito de tremor. Cobrir vozes com ajuste de tom em um lote próprio. Comparar a mesma identidade em várias sessões. Concluir o restante dos 20 e grupos antes de propor personagens adicionais.
3. **Dados.** Documentar autorização de locução, treino, derivação e distribuição. Usar material próprio ou licenciado, identidade fictícia, ambiente limpo, transcrição revisada e pausas naturais. Cobrir perguntas, respostas curtas, hesitações úteis, correções, diálogo, contrações, sotaques e diferentes velocidades. Não reutilizar gravações pessoais, material de menores ou vozes de pessoas identificáveis sem autorização. Revisar separadamente as condições de qualquer saída sintética.
4. **Referência antes do ajuste.** Comparar mais de uma amostra de referência da mesma identidade, com texto e condições controlados. Preservar essência da voz ao alternar direção. Usar o melhor resultado como novo controle. Se já resolver o problema, registrar a economia e manter o ajuste opcional.
5. **Especialização condicional.** Se persistir lacuna, seguir o [treinamento oficial do Pocket](https://github.com/kyutai-labs/pocket-tts/blob/main/training/README.md) na revisão fixada. Reproduzir o professor inglês de 24 camadas e comparar o ajuste com `finetune.yaml`. Separar sessões e textos antes de qualquer transformação. Para generalização reservar locutores inteiros. Para identidade fixa usar textos e sessões inéditas. Registrar horas limpas por estilo, amostragem, sementes, taxa de aprendizado, lote efetivo, custo, validação, parada antecipada, esquecimento e critério de seleção.
6. **Destilação e instalação.** Avaliar o estudante de 6 camadas com `depth_distill.yaml`, depois exportação, quantização e otimizações móveis isoladamente. Verificar compatibilidade com o runtime e regenerar referências e tabelas `slim`. Comparar perdas em cada etapa e só promover o conjunto completo e reversível. Manter origem, direitos e diferenciação entre adaptação de modelo e identidade exclusiva.
7. **Escala.** A próxima voz precisa de ID estável, roteiro, contexto cultural, sotaque, escopo de estilos, referência, contrato de pacote e alternativa padrão, retrato fictício autorizado, rig, fala e movimento acessíveis. Provar com um novo perfil fictício de teste. Ampliar por lotes conforme [critérios de entrega](04-validacao-e-entrega.md). Novos idiomas exigem léxico, normalização, fonologia, dados e validação próprios. A beta continua centrada no inglês para brasileiros.
