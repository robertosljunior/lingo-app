# 03 — PoC acústica offline: Wav2Vec2 + CTC + GOP

## Objetivo e não objetivos

Provar que conseguimos detectar erros de pronúncia em fala guiada de inglês (pt-BR como L1), com feedback justificado por fonema/palavra e processamento local no Android. Priorizar inteligibilidade e variantes aceitáveis, não imitação obrigatória de um único sotaque. Sem depender de backend/API paga. Separar reconhecimento/transcrição, acústica, fluência e semântica.

PoC não significa equivalência com ELSA Speak, nota de proficiência CEFR, avaliação fonética de fala espontânea ou homologação de outras línguas/idades. Nenhum score percentual de aparência comercial até calibração real. Não treinar modelo base do zero; não portar stack Python inteira para o app. Não utilizar TTS gerado ou reconhecimento de texto como única referência da qualidade fonética.

## Experimento e referências

| Função | Candidato e termos de seleção |
|---|---|
| Acoustic phoneme posterior | Modelo CTC de fonemas baseado em Wav2Vec2 ou alternativa (não modelo de caracteres/texto sozinho), comparado com referência Python. Ex.: [wav2vec2-lv-60-espeak-cv-ft](https://huggingface.co/facebook/wav2vec2-lv-60-espeak-cv-ft); avaliar licença, tamanho e variantes. |
| Candidato específico de erros | [pronunciation-en INT8 ONNX](https://huggingface.co/vksbhandary/pronunciation-en), conversão comunitária descrita com ~317 MB e logits de fonemas. Model card admite incerteza sobre treino e potencial leakage de speechocean762 e falta de validação de outros sotaques. **Não é homologado nem benchmark mobile.** Só usar após revisar proveniência/teste independente e licença. |
| Expected phones | [CMU Pronouncing Dictionary](https://github.com/cmusphinx/cmudict) / léxico licenciado e variantes; regras OOV, stress e correspondência de símbolos. Não forçar resultado se não souber canonical phones. |
| Alignment | CTC Viterbi implementado em Kotlin; referência Python fixada (fixtures reais + sintéticas); comparar opcionalmente com o [forced alignment Sherpa](https://k2-fsa.github.io/sherpa/onnx/forced-alignment/) e medir fronteiras. |
| Pronunciation scoring | GOP posterior-based (ver [Kaldi GOP](https://github.com/kaldi-asr/kaldi/blob/master/egs/gop_speechocean762/README.md)). Implementação independente. |
| Pesquisa de arquitetura/calibração | [OpenPronounce](https://github.com/OpenPronounce/OpenPronounce), [how it works](https://github.com/OpenPronounce/OpenPronounce/blob/main/docs/how-it-works.md); solução Python com pesos pesados, útil para ideias de validação e diagnóstico, não runtime Android. Não copiar código/config ou redistribuir modelos sem revisar licenças. |
| Execução | ONNX Runtime Mobile, Kotlin; comparar CPU/quantização e acelerador apenas se suportar operadores e melhorar resultado observado. |

A escolha é saída fonética confiável + qualidade e latência aceitáveis, não nome do modelo. AND-03 pode optar por outro candidato com justificativa e contrato compatível.

## Pipeline e algoritmo (rascunho para congelar antes de medir)

1. Capturar PCM via AudioRecord; verificar sample rate/canais, clipping, silêncio e qualidade. Converter/normalizar exatamente conforme manifesto. Não inferir em áudio inválido; informar motivo.
2. Obter tensor de logits por janela/frame; converter com log-softmax estável/mascarar tokens não fonéticos conforme vocabulário. Manifesto declara frame stride, blank e mapeamento do vocabulário.
3. Resolver texto esperado em palavras/fonemas e variantes legítimas. CTC Viterbi com blank e repetições; obter spans consistentes e confiança de alinhamento. Guardar caminho, falhas, OOV, incompatibilidade e variantes. Comparar às hipóteses sem texto imposto quando possível para detectar mismatch/omissão/inserção. **Alinhamento forçado sempre tenta encaixar a referência; não basta para dizer que o falante realizou o som.**
4. Exemplo de fórmula candidata (congelar no AND-06): para segmento S e alvo p, `GOP_raw(p,S) = mean_t(log P(p|x_t)) - max_{q≠p in eligible_competitors} mean_t(log P(q|x_t))`. Esse valor é uma margem logarítmica, **não uma porcentagem**. Variantes aceitas, stress/allophones e blank precisam de regra explícita; qualquer fórmula alternativa precisa de justificativa, fixtures e comparação antes de medir holdout.
5. Diagnóstico por som/word: combinar evidência acústica, qualidade/alinhamento, duração, hipóteses e threshold calibrado. Exibir erro somente com confiança suficiente. Valores brutos e diagnóstico são versionados. Separar: `assessed`, `uncertain`, `not_assessed`, `invalid_audio`, `unavailable`. Reportar omissão/inserção apenas quando confiável; não forçar todos os fonemas. Para retorno incerto, tocar a referência e permitir regravação sem penalidade ou registrar domínio.
6. Aprender thresholds somente com conjunto de calibração; congelar modelo/decoder/threshold antes do teste por locutor disjunto. Scores por palavra, fluência (pausas, velocidade, duração, ritmo) e prosódia (curva de pitch/energia) são extensões distintas que exigem seus próprios testes; não usar GOP como score genérico.
7. Registrar evidência fonética para motor pedagógico apenas depois do gate AND-07, com confidence, versão e modalidade. Exemplo de feedback hipotético (não resultado): dificuldade confirmada em /θ/ ⇒ selecionar novas palavras e situações alvo sem repetir a frase exata nem alterar evidência de gramática.

## Corpus e laboratório (AND-02)

- Fixtures mínimas: áudio limpo e verdadeiro com fala correta, exemplos anotados de trocas, omissões, inserções, variantes legítimas, pausas, ruído, silêncio, clipping, fala rápida/lenta e resposta a frase errada. Goldens de PCM, tokenizer, logits/CTC e fórmula GOP. Dados sintéticos servem só a testes algorítmicos, não a claim de qualidade humana.
- [speechocean762](https://www.openslr.org/101/) é referência conhecida, não comprovação pt-BR; checar consentimento e licença de cada dataset/weight. Possível sobreposição com treinamento impede claim independente; declarar risco e preferir corpus holdout próprio/independente. Não escolher threshold por resultados do holdout.
- Proposta de amostra para primeiro piloto: pelo menos 10 falantes adultos voluntários pt-BR e 200 clipes anotados no teste independente, diversificados por locutor/phone, além da calibração separada. Quando possível incluir duas avaliações independentes com adjudicação e reportar desacordos. Volume por fonema e intervalos de confiança determinam quais sons podem receber feedback. Sem amostra suficiente, o gate fica bloqueado ou restringido por alvo com decisão documentada; não generalizar.
- Voz pessoal, identificadores e gravações ficam fora do repo público; guardar apenas manifestos/fingerprints permitidos, agregados e fixtures com licença explícita. Sem gravação invisível, upload ou retained data sem consentimento. Por padrão testar com arquivos redistribuíveis/locais.
- Baseline: comparar candidato quantizado vs float e contra referência do algoritmo; verificar seleção e falso positivo para pronúncias aceitáveis. Congelar splits, versão dos modelos, confiança, seed, ambiente, comandos, thresholds e cálculo.

## Critérios de aceite de engenharia

### P1 — AND-03 a AND-06

- Export/execução reproduzíveis; entrada, vocab e shape verificados; sem fake inference. Comparar float/int8 e outputs Python/Kotlin; tolerâncias por operação justificadas **antes** dos testes.
- Validação CTC (blank, repetidos, silêncio, áudio curto, variantes, OOV); GOP (log-softmax, competidores, score alto/baixo, erro, abstention); robustez/falhas/cancelamento e ausência de recursos.
- A app executa inferência local (modo avião com modelo instalado) e registra diagnósticos. CI JVM/instrumentação + aparelho físico pendente explicitamente, se não disponível.
- Saída é avaliação de laboratório; nenhum "acerto" ou percentual pedagógico enganoso.

### P2 — AND-07: critérios iniciais propostos de GO/NO-GO

Aprovar os critérios e design do corpus **antes** de medir. Caso haja razões para ajustar um requisito, abrir ADR, versionar e repetir com novo holdout; nunca redefinir sucesso depois de ver os resultados para passar. As metas aqui são hipóteses de aceitação, não alegações de performance.

| Dimensão | Gate proposto | Como medir |
|---|---|---|
| Precisão do erro fonético | ≥80% | TP / (TP+FP) nos sons marcados, referência humana; high precision para evitar ensinar errado |
| Recall de erro fonético | ≥50% | TP / (TP+FN), incluindo como misses os erros em que o modelo se absteve; reportar F1 |
| Falsos positivos aceitáveis | ≤5% | FP / (FP+TN) nos sons humanos julgados aceitáveis; tratar abstenções separadamente |
| Cobertura de avaliação | ≥80% | fonemas elegíveis realmente avaliados / fonemas rotulados; reportar OOV e abstenções e estratos |
| Longitudinal/variantes | Sem penalização comprovadamente sistemática | revisar erros por fonema, locutor e variante; baixa evidência = não homologar aquele alvo |
| Tempo no aparelho mínimo designado | p95 posterior à captura ≤ duração do clipe, para clipes de 3–8s | execução fria/quente, CPU/ABI e modelo identificado; tempo de captura fora do cálculo, reportar ambos |
| Memória/estabilidade | target inicial PSS pico ≤650 MiB; zero OOM/crashes em 30 ciclos representativos | ADB/instrumentação em Android físico; medir energia e temperatura e registrar limites |
| Offline | 100% dos fluxos PoC funcionais após provisionamento | modo avião; nenhum fallback cloud; erro explícito para modelo ausente |
| Validação de processo | artefato auditável | split por locutor, n e IC95% onde possível, confusão e exemplos, modelo/hash, comparador, resultado e lacunas |

O aparelho mínimo da família de dispositivos-alvo deve ser escolhido e documentado no AND-01, confirmado no AND-07; não extrapolar desktop nem emulador para hardware. Metas de RAM/latência são orçamento inicial a verificar. Não alegar que o motor é ELSA-equivalente, que mede CEFR, que suporta todas as idades ou que avalia fala livre com validade. Registrar casos de alto risco de erro. Se falhar: **NO-GO**, bloquear evolução dependente, reduzir escopo homologado apenas por decisão explícita, comparar modelo/feature/latência e repetir benchmark. Nenhum score inventado, nenhum salto de gate.

## Entrega obrigatória

Relatórios em `docs/android-next/evidence/AND-02.md` a `AND-07.md`: commit/versões, arquivos e licenças, dataset manifest, comandos, logs/metrics sem voz ou identificação, desvios, falhas, decisão e próximas ações. POC só começa código após AND-01. POC só ganha uso pedagógico após AND-07 aprovado. Referências técnicas são candidatas, não dependências confirmadas.
