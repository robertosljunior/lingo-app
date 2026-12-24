# Prosódia, inglês falado e expressão

[Plano](README.md) · [V05-16 a 21](tarefas.md#v05-16) · [V05-22 a 25](tarefas.md#v05-22) · [Casos de teste](casos.tsv) · [Voz](01-voz-e-qwen.md) · [Rostos](03-rostos-e-interface.md)

Há três perguntas distintas. **Qual é a referência?** O léxico e o contexto propõem uma leitura. **O personagem fez o que pedimos?** A gravação da saída e ouvintes independentes verificam. **Como o aluno falou?** Isso exige evidência própria, calibrada em pessoas. Uma resposta positiva nas duas primeiras não autoriza dar nota na terceira.

## Tônica da palavra

Na base atual, [Lexicon](../../../android/core/src/main/kotlin/app/lingo/core/speech/Lexicon.kt) fornece pronúncias, sons e sílabas. [StrongSyllable](../../../android/core/src/main/kotlin/app/lingo/core/speech/StrongSyllable.kt) tenta mapear a sílaba forte a um intervalo de letras, com abstenção quando variantes divergem. [LessonUi](../../../android/app/src/main/kotlin/app/lingo/speak/ui/LessonUi.kt) já destaca a tônica. Preservar isso e ampliar a explicação. Conferir também a origem e a cobertura das variantes do [CMUdict](https://github.com/cmusphinx/cmudict) se usado na geração do léxico.

Proposta de cálculo por pronúncia escolhida, com índice iniciado em zero. Localizar a sílaba que contém o núcleo de acento **primário**. Calcular `distância = total de sílabas − 1 − índice da tônica`. Não contar letras ou vogais escritas. As categorias em português servem de apoio ao brasileiro. No inglês não se aplicam as regras de acentuação gráfica do português.

| Distância | Termo para o aluno | Exemplos em inglês | Explicação curta |
|---|---|---|---|
| 0 | Oxítona | ho**TEL**, re**LAX** | A última sílaba é a mais forte |
| 1 | Paroxítona | **TA**ble, **PA**per | A penúltima é a mais forte |
| 2 | Proparoxítona | **AN**imal, **CI**nema | A antepenúltima é a mais forte |
| 3 ou mais | Tônica anterior à antepenúltima | **CAL**culator, na leitura de quatro sílabas | Mostrar a posição exata, sem forçar uma das três classes anteriores |
| Uma sílaba | Monossílabo | **book** | Pode receber destaque na frase. Omitir a classificação por posição |
| Indefinida | Sem indicação segura | Palavra desconhecida ou variantes conflitantes | Mostrar só o que for confiável |

- Em `Sound.stress`, `1` é primário, `2` secundário, `0` átono e `-1` sem marca. `isStressed` também inclui o secundário. Conservar a lista de secundários para explicação avançada, sem substituir o principal. Núcleos ausentes, múltiplos primários incompatíveis ou segmentação incerta exigem abstenção.
- Guardar com cada resultado a pronúncia, fonemas, limites de sílabas, variante regional, intervalo gráfico, origem e confiança. Usar `syllableStarts()` e as variantes do léxico. Testar contrações, Unicode, apóstrofo tipográfico, hífen e grafias irregulares. Se o alinhamento gráfico falhar, não colorir letras arbitrárias.
- Resolver **RE**cord em “I kept a record” e re**CORD** em “Please record it”. Fazer o mesmo com **PRE**sent e pre**SENT**. Preferir marcação do conteúdo revisado e evidência contextual segura. Para a palavra isolada, oferecer leituras com significado e frase de exemplo ou omitir a tônica única. Registrar diferenças entre variantes regionais e reduções legítimas.
- Alinhar a pronúncia usada na explicação com a realmente sintetizada. Se o motor não respeitar o homógrafo ou o foco, bloquear aquela combinação para ensino e usar alternativa aprovada. Alterar caixa ou pontuação não comprova que a tônica mudou.

## Como fica a atividade

1. No momento de prática, respeitar quando a atividade exige que o aluno tente primeiro. Deixar a explicação em português acessível depois da resposta ou por pedido de ajuda, sem entregar a solução de uma recuperação ativa.
2. Exemplo de retorno para *hotel* — “A força cai no final, em **TEL**. É uma oxítona. Ouça a palavra e depois a frase.” Oferecer **Palavra**, **Na frase**, **Mais devagar** e **Natural**, com o mesmo personagem quando houver leitura aprovada.
3. Só apresentar **Ouvir minha tentativa** se houver áudio local permitido. Comparar trechos equivalentes com volume compatível. Distinguir claramente voz de referência e voz do aluno. Se a gravação não existir, permitir nova tentativa sem penalidade técnica.
4. Dar uma dica por vez. Destacar por peso e texto, com semântica para TalkBack, sem depender exclusivamente de cor ou maiúsculas. Manter o texto canônico para cópia, leitura assistiva, mecanismos de voz e histórico. Testar letras grandes e orientação da tela.
5. Propor revisão com uma frase nova e o mesmo padrão. Reutilizar o fluxo existente de habilidades e revisão. Uma consulta a uma dica, prévia de motor ou falha técnica não deve criar um erro de pronúncia.

## Prosódia da frase

Uma palavra tem tônica lexical. O enunciado tem foco, ritmo e entonação. Preservar ambos de forma independente.

| Alvo | Situação de contraste | Como avaliar |
|---|---|---|
| Foco | “I asked for the blue one.” Ao corrigir a cor, destacar **blue**. Ao corrigir quem pediu, destacar **I** | Mesma cadeia de palavras. Ouvintes indicam qual alternativa foi contrastada sem ver o destaque |
| Agrupamento | “After lunch, we can call Ana.” | Pausa curta ou mudança melódica depois do primeiro grupo. Evitar reiniciar a frase a cada palavra |
| Ritmo | “Can you send it to me?” | Observar palavras importantes e formas fracas. Não exigir durações idênticas nem premiar falar depressa |
| Ligações e reduções | “Pick it up”, “Did you see it?”, “I want to go” | Comparar fala clara e natural. Aceitar leituras plenas e reduzidas adequadas ao contexto, sem exigir “didja” ou “wanna” |
| Entonação | “You're coming.” e “You're coming?” | Interpretar intenção e contexto. Não impor subida ou descida obrigatória para toda pergunta |
| Sentido | “I can go” e “I can't go” | Preservar a negação audível, inclusive em velocidade rápida, fala ligada e sotaques distintos |

Modelar por trecho o vínculo entre texto original, tokens pronunciados, grupos de sentido, foco e pausas pretendidas. Usar os dados de [ConnectedSpeech](../../../android/core/src/main/kotlin/app/lingo/core/speech/ConnectedSpeech.kt), [Reductions](../../../android/core/src/main/kotlin/app/lingo/core/speech/Reductions.kt) e as capacidades do adaptador. Hoje `Voices.melts` exclui Pocket das reescritas de fala ligada. Não enviar grafias de um motor para todos. Manter a legenda ortográfica e uma explicação separada da redução. No grupo, sincronizar intenção e trecho por participante.

### Validar sem ensinar errado

A [evolução, itens 48, 60, 103 e 147](../evolucao.md) registra destaque de referência, dificuldade de comandar ênfase, AUC de 0,73 para o diagnóstico de tônica e cobertura inicial de 76% para pausas em junções. A [terceira rodada](../evidence/2026-12-24-terceira-rodada.md) mantém AND-07 aberto. Conferir o resultado real da 0.4 antes de usar esses números como comparação.

- **Saída da voz.** Comparar o segmento esperado ao realizado, marcando sílabas, duração, energia relativa, F0 nos trechos sonoros, pausas e vogais reduzidas. Ouvir o resultado integral. Medir separadamente entonação e erro de palavra. Revisar manualmente discrepâncias de alinhamento. Não usar o próprio motor de transcrição como árbitro único.
- **Entrada do aluno.** Ensaiar alinhamento e normalização por falante e contexto. Tratar ruído, clipping, ausência de vozeamento, falhas de F0, sotaque e baixa confiança. Examinar qualidade vocálica e duração relativa aos núcleos vizinhos. F0 alto ou vogal longa isoladamente não determinam a tônica. [PitchTracker](../../../android/core/src/main/kotlin/app/lingo/core/speech/PitchTracker.kt) e [prosody.py](../../../android/tools/lab/prosody.py) são pontos de partida.
- **Validação.** Separar falantes e frases de treino, desenvolvimento e teste. Usar anotadores independentes, resolver divergências e estratificar brasileiros por variante, velocidade, tarefa e aparelho. Publicar precisão, cobertura, omissões, alarmes falsos, incerteza e abstenções. Para junção preservar o critério já documentado de detectar pelo menos 80% e errar no máximo 3%, sem reutilizá-lo para outra habilidade.
- **Decisão.** Para tônica e foco sem validação independente, manter explicação da referência e oportunidade de repetição. Não emitir diagnóstico individual, desconto, XP ou mudança de domínio com base nesse sinal. A presença de uma habilidade como `mel.stress` não constitui validação do detector.

## Direção vocal e emoções possíveis

A direção nasce de um evento do roteiro ou de uma intenção permitida do diálogo. É o personagem que interpreta a cena. Não interpretar humor ou emoção do usuário pela voz ou câmera. Separar a fala literal de qualquer instrução interna e validar os parâmetros contra uma lista fechada. Começar com intensidade neutra ou leve.

| Contexto | Direção desejada | Voz de referência | Movimento opcional |
|---|---|---|---|
| Cumprimento | Acolhimento, alegria leve | “Good to see you!” | Sorriso breve e contato visual |
| Pergunta real | Curiosidade | “How did it go?” | Sobrancelha discreta, aguardar resposta |
| Descoberta | Surpresa contida | “You did?” | Olhos atentos sem exagero |
| Dificuldade | Apoio e paciência | “Take your time.” | Pequena inclinação, sem riso |
| Acerto | Satisfação | “That's it!” | Sorriso curto, sem comemoração repetitiva |
| Discordância | Respeito, seriedade | “I see it differently.” | Expressão serena sem reprovação |
| Explicação técnica | Clareza profissional | “Let's check the last number.” | Pouco movimento |
| Narrativa | Interesse e expectativa | “Then the lights went out.” | Pausa de atenção |
| Repetição e contraste | Neutro, didático | “I'll say it again.” | Reduzir gestos e preservar a visibilidade dos lábios |

Definir evento, intensidade limitada, intervalo do gesto, prioridade e retorno ao neutro. Direção compartilhada com o rosto por turno, preservando `Mood` como estado de atuação. A rota de acessibilidade pode reduzir toda expressão. Em estilo sem suporte usar voz neutra e gestos compatíveis. Não anunciar estilo que o teste de percepção não confirmou.

Ensaiar em ordem a voz neutra, a referência expressiva autorizada, os controles nativos suportados e ajustes pequenos de frase ou pausa. Não transmitir instruções de estilo como texto falado. Evitar rir durante correção, duplicar risadas e respirações entre o sintetizador e `Stage` ou inserir sons que escondam fonemas. Testar o mesmo texto com duas intenções, a mesma intenção em frases inéditas e um diálogo com retorno ao neutro. Verificar se a identidade permanece reconhecível.

Para promoção, solicitar a ouvintes que escolham a intenção entre alternativas plausíveis, incluindo neutro e “não consegui distinguir”. Apresentar primeiro áudio sem rosto, depois imagem sem áudio e por fim a cena. Avaliar clareza, adequação e desconforto além do acerto de intenção. Registrar por voz e estilo o que foi aprovado, bloqueado ou não testado.
