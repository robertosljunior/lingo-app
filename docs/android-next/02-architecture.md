# 02 — Arquitetura e decisões (ADRs iniciais)

> **Proposta inicial** · Documento histórico. Para o aplicativo nativo, consultar o [ADR 0001](adr/0001-motor-novo.md), o [mapa de engenharia atual](arquitetura-e-engenharia.md) e a [fila própria da 0.5 beta](v0.5-beta/tarefas.md).

Status: proposta de implementação; homologação por gate. A decisão de plataforma não é um claim de compatibilidade/performance de modelo.

## ADR-001 — Kotlin/Compose em Android nativo

- Um diretório `android/` novo, em paralelo ao PWA. Android Gradle Plugin/Kotlin/Compose via Gradle Wrapper com versões pinadas em AND-01, toolchain e minSdk/targetSdk confirmados conforme aparelhos-alvo; primeira ABI a aferir: arm64-v8a.
- Android APIs para microfone, reprodução, ciclo de vida e arquivos; Kotlin coroutines, flows e estados de UI; processamento pesado fora da main thread.
- CI Android independente (`android-ci.yml` sugerido), cache verificável, tests/lint/build/APK debug. Não tocar workflows Pages/Playwright existentes e não publicar loja. Nenhum segredo necessário para PoC; assinatura debug para instalação interna.
- UI original; funcionalmente inspirada em treino e diagnóstico de fala, sem componentes, ativos, marca ou layout copiados.
- Desenvolvimento e PRs podem ser feitos por agentes com GitHub/CI; Android Studio/ADB/telefone físico para validar microfone, performance, consumo e modo avião. Não declarar teste não executado.

## ADR-002 — Motor de aprendizagem independente de plataforma

```text
Compose UI / ViewModel → StudySessionController (Kotlin)
      ↓ requests                 ↑ ActivityPlan / feedback
ContentRegistry → StudyPlanner → FocusResolver → LessonEngine
                                                    ↓
                      Assessment (ports: phonetic / structural / semantic)
                                                    ↓
                               Evidence → LearnerModel → Next plan
                                                    ↓
                                    Durable journal (transaction)
```

- `core:pedagogy` (JVM puro) não conhece Android, ONNX, UI ou Room. Clock, RNG, capabilities, assessment providers e storage via contratos injetados. Começar com poucos módulos e separar à medida que a fronteira justificar.
- Portabilidade V2 é comportamento + contratos + evidência, não tradução mecânica JS/Kotlin. Priorizar fixtures/golden outputs alinhados com versões do JS e comparações exatas onde possível. Usar tolerâncias justificadas para floats, explícitas para relógio/seed. Não mudar pesos, thresholds, pré-requisitos, atribuição de mastery ou cooldown durante a portabilidade sem ADR próprio.
- V3 é **experimental** até gate de qualidade (AND-10, AND-12). Content registry decide o que aprender; léxico semântico descreve possibilidades; supply fornece realizações, não decisão pedagógica. Conteúdo só entra ativo após revisão/validação, nunca sozinho pelo tamanho do corpus.
- Acústica adiciona uma capability e evidência por som/fonema, não inventa sentido/construção para registrar progresso. Associar fonema, contexto, variante, modalidade, origem e confiança. Erro de pronúncia não implica erro gramatical. Texto correto não implica pronúncia correta; apoio e tentativa sem avaliação não contam como domínio.
- A UI consome planos e capability snapshots; pode renderizar e registrar interação, não gerar tarefas que bypassam currículo. O motor determina próximo foco com base em evidências e banco de material autorizado.

## ADR-003 — Pipeline de fala local e independente

```text
AudioRecord → PCM/normalização conforme manifest → phoneme CTC model (ORT)
           → expected phoneme variants (léxico) → CTC alignment
           → GOP/raw diagnostics → calibrated assessment + abstention
           → replay/timings/feedback + evidence (apenas se defensável)

TTS / STT / VAD (Sherpa ou adaptadores Android) são portas independentes.
STT fornece transcrição para conversa, NÃO a nota fonética.
```

- Implementar alinhamento, cálculo GOP e diagnóstico com Kotlin independente. Wav2Vec2 é candidato de pesos pré-treinados para **saída fonética**; não qualquer modelo textual. ONNX Runtime Mobile candidato para execução; sem treinar modelo base do zero.
- Python separado em `android/tools/reference/` para exportação, quantização, benchmark e golden vectors. Não empacotar interpretador Python no app. Projetos de terceiros, como OpenPronounce, são referências de pesquisa; nenhum código/peso copiado sem verificação de licença, compatibilidade e proveniência.
- Sherpa-ONNX para comparar ASR/VAD/TTS, incluindo vozes neurais candidatas (Piper/Kokoro), e adaptador de sistema quando comprovadamente offline. Alinhamento do Sherpa é recurso distinto do GOP e pode servir de comparação, não prova de pontuação. Modelos, dados e executáveis só escolhidos após P1/P2.
- Semantic provider substituível (MiniLM/alternativa ONNX + avaliação estrutural/regras, apenas após benchmark), com relevância/negativos difíceis, não similaridade cega. Conversação guiada funciona sem LLM. LLM local é opcional pós-release, não fonte autoritativa de decisão pedagógica.

## ADR-004 — Dados, offline e recuperação

- Room/SQLite com journal durável, eventos/evidência imutáveis, projeções reconstituíveis. Uma transação para interação + evidence batch; idempotência por perfil/interaction ID; retomada pós-crash, correlação trace/session/activity, testes de migrations. Guardar versões de modelo/catálogo/assessment, clocks e source/provenance. Histórico completo consultável (não só últimos 100 eventos) para diagnóstico e variedade; evitar leituras desnecessárias com índices e consulta paginada, medir longo histórico.
- Perfil local isolado; export/backup/restauração explícitos, com schema version e validação. Sem cópia implícita do IndexedDB do PWA; planejar export controlado, import idempotente, preservação de IDs e contagens, rejeição de formato inválido. Não destruir/mutar dados antigos para migrar.
- Arquivos do modelo fora do Git: pequeno manifest versionado (fonte, versão, SHA-256, licença, tamanho, ABI/runtime, tokenizer/vocab, sample rate, shape, pré/pós-processamento, quantização, requisitos, métricas). Download opcional/consentido com verificação e instalação atômica; modo avião funciona após provisionamento. Modelo ausente = capacidade indisponível, nunca fallback cloud invisível.
- Dados e gravações pessoais mantidos localmente e opcionalmente retidos, sem rastreamento remoto obrigatório. Logs com códigos de erro/medidas sem conteúdo privado ou voz; export explícito, consentimento e possibilidade de remoção. Corpus de teste redistribuível/licenciado ou fixtures sintéticas; vozes de voluntários ficam fora da árvore pública.

## Organização sugerida do novo código

```text
android/
  gradlew, gradlew.bat, gradle/wrapper/, settings.gradle.kts
  app/                  # Compose, ViewModels, composição DI
  core/pedagogy/         # domínio Kotlin/JVM e validators
  core/content/          # contratos/parser/catálogo versionado
  core/speech/           # PCM, alinhamento, GOP, contratos de avaliação puros
  speech/onnx/           # adapter ONNX + gerência modelo
  speech/android/        # AudioRecord, playback e adapters Sherpa/TTS/ASR
  data/room/             # perfis, journal, evidence, migração
  tools/reference/       # Python: export/benchmark/goldens, fora do APK
  test-fixtures/         # sanitizados/licenciados, expected outputs versionados
  README.md              # build/ADB e pré-requisitos (AND-01)
docs/android-next/
  evidence/              # relatórios de cada task, não dados pessoais
```

Não criar 10 módulos vazios na fundação. AND-01 decide granularidade inicial, mantendo contratos e fronteiras. Futuros módulos surgem com a task que os utiliza.

## Contratos mínimos (rascunho, congelar em AND-00/AND-06/AND-08)

| Contrato | Campos/propósito |
|---|---|
| ModelManifest | id, version, license, source, sha256, input format/sample rate, output vocab/shape, quantization, runtime, compatibility |
| AudioInput / AudioQuality | PCM, duração, sample rate, channels, clipping/noise/silence indicators, quality status; nunca guardar bytes no log |
| ExpectedSpeech | text/locale, word IDs, candidate phoneme sequences + variant source; unknown/OOV explicit |
| PhonemeAlignment | word/phone IDs, expected token, span por frame/ms, path confidence/quality, mismatch status |
| SpeechAssessment | contract version, interaction, model + scorer versions, assess status, reason codes, per-phone/word raw values, accepted variant, alternatives/confidence, coverage, diagnostics, latency; notas calibradas só após gate |
| RuntimeCapabilities | text/audio output/speech input/phonetic assessment/semantic assessment; block reason codes |
| ActivityPlan / Response | identidade estável, recipe, target, modality, support, source/exemplar/realization IDs, response metadata |
| EvidenceEvent | profile/session/activity/interaction IDs, target type/id, modality/capability, assessed/observed/unable, provenance, support, clock/model version; idempotency key |
| LearnerModel | projeção auditável por alvo, habilidade/modalidade, evidência e revisões; sem misturar dimensões |

## Referências avaliadas — não dependências aprovadas

- [Android Kotlin-first](https://developer.android.com/kotlin), [Android developer docs](https://developer.android.com/).
- [ONNX Runtime Mobile](https://onnxruntime.ai/docs/get-started/with-mobile.html).
- [Sherpa-ONNX Android](https://k2-fsa.github.io/sherpa/onnx/android/index.html), [forced alignment](https://k2-fsa.github.io/sherpa/onnx/forced-alignment/).
- [Kaldi GOP recipe](https://github.com/kaldi-asr/kaldi/blob/master/egs/gop_speechocean762/README.md).
- [OpenPronounce](https://github.com/OpenPronounce/OpenPronounce) (referência externa em Python; não adotar instalação como app nem copiar código sem avaliação).
- [MiniLM export ONNX](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/tree/main/onnx) (semelhança semântica ≠ correção).
- [llama.cpp Android](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md) (opcional pós-release).

Toda versão/modelo está pendente de pin, confirmação de licença e avaliação no aparelho. Não aplicar modelos na UI ou enviar evidência de aprendizagem antes dos gates.
