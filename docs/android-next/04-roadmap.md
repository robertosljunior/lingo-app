# 04 — Roadmap e fila de execução

> **Fila original AND** · Documento histórico. Para o aplicativo nativo, consultar o [ADR 0001](adr/0001-motor-novo.md), o [mapa de engenharia atual](arquitetura-e-engenharia.md) e a [fila própria da 0.5 beta](v0.5-beta/tarefas.md).

Master: [#115](https://github.com/robertosljunior/lingo-app/issues/115) | Baseline: `77e6623e669cd4fcea88f677b62951036375b1b3` | Inicialização: 21/12/2026.

**Próxima ação:** aprovar/mergir PR de planejamento; então executar [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116). Nenhuma task de implementação foi realizada no planejamento. Não trabalhar em tasks bloqueadas nem avançar após um gate NO-GO. Todas as tarefas têm issue real e descrição/aceites específicos; histórico e dívidas V1/V2 ficam preservadas em suas próprias issues.

## Backlog ordenado

| Task / issue | Fase | Entrega | Bloqueada por | Status inicial |
|---|---|---|---|---|
| [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116) | P0 | Congelar baseline e estabelecer matriz de portabilidade | Merge do plano | Aguardando aprovação do plano (primeira) |
| [AND-01 #117](https://github.com/robertosljunior/lingo-app/issues/117) | P0 | Bootstrap Kotlin/Android e CI independente do PWA | [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116) | Bloqueada |
| [AND-02 #118](https://github.com/robertosljunior/lingo-app/issues/118) | P1 | Corpus, protocolo de benchmark e referência Python | [AND-01 #117](https://github.com/robertosljunior/lingo-app/issues/117) | Bloqueada |
| [AND-03 #119](https://github.com/robertosljunior/lingo-app/issues/119) | P1 | Selecionar/exportar modelos de fonemas ONNX e medir referência | [AND-02 #118](https://github.com/robertosljunior/lingo-app/issues/118) | Bloqueada |
| [AND-04 #120](https://github.com/robertosljunior/lingo-app/issues/120) | P1 | Captura, pré-processamento e inferência ONNX em Kotlin | [AND-03 #119](https://github.com/robertosljunior/lingo-app/issues/119) | Bloqueada |
| [AND-05 #121](https://github.com/robertosljunior/lingo-app/issues/121) | P1 | Léxico fonético, variantes e alinhamento CTC determinístico | [AND-04 #120](https://github.com/robertosljunior/lingo-app/issues/120) | Bloqueada |
| [AND-06 #122](https://github.com/robertosljunior/lingo-app/issues/122) | P1 | Implementar GOP e diagnóstico por fonema/palavra em Kotlin | [AND-05 #121](https://github.com/robertosljunior/lingo-app/issues/121) | Bloqueada |
| [AND-07 #123](https://github.com/robertosljunior/lingo-app/issues/123) | P2 | Gate acústico GO/NO-GO em falantes brasileiros e Android físico | [AND-06 #122](https://github.com/robertosljunior/lingo-app/issues/122) | Bloqueada |
| [AND-08 #124](https://github.com/robertosljunior/lingo-app/issues/124) | P3 | Portar núcleo pedagógico V2 para Kotlin com paridade | [AND-07 #123](https://github.com/robertosljunior/lingo-app/issues/123), [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116) | Bloqueada |
| [AND-09 #125](https://github.com/robertosljunior/lingo-app/issues/125) | P3 | Room/SQLite, perfis, histórico e recuperação transacional | [AND-08 #124](https://github.com/robertosljunior/lingo-app/issues/124) | Bloqueada |
| [AND-10 #126](https://github.com/robertosljunior/lingo-app/issues/126) | P3 | V3 combinatória: resolver variedade real sem sacrificar coerência | [AND-09 #125](https://github.com/robertosljunior/lingo-app/issues/125) | Bloqueada |
| [AND-11 #127](https://github.com/robertosljunior/lingo-app/issues/127) | P4 | Sherpa-ONNX, TTS/ASR/VAD e packs locais de voz | [AND-10 #126](https://github.com/robertosljunior/lingo-app/issues/126) | Bloqueada |
| [AND-12 #128](https://github.com/robertosljunior/lingo-app/issues/128) | P5 | Experiência nativa de treino, feedback fonético e progresso | [AND-11 #127](https://github.com/robertosljunior/lingo-app/issues/127) | Bloqueada |
| [AND-13 #129](https://github.com/robertosljunior/lingo-app/issues/129) | P5 | Conversação guiada, gramática e semântica contextual | [AND-12 #128](https://github.com/robertosljunior/lingo-app/issues/128) | Bloqueada |
| [AND-14 #130](https://github.com/robertosljunior/lingo-app/issues/130) | P5 | Dogfood Android e gate de release interno | [AND-13 #129](https://github.com/robertosljunior/lingo-app/issues/129) | Bloqueada |
| [AND-15 #131](https://github.com/robertosljunior/lingo-app/issues/131) | P6 | Explorar conversação livre com modelo local e outros idiomas (opcional) | [AND-14 #130](https://github.com/robertosljunior/lingo-app/issues/130) | Opcional; bloqueada |

## Gates por fase

| Fase | Resultado esperado antes de seguir |
|---|---|
| P0 — Fundação | Base congelada, matriz de portabilidade, Android Gradle/CI/build APK sem alterar legado. |
| P1 — PoC acústica | Corpus/benchmark, CTC phoneme ONNX, captura, léxico/alinhamento e GOP Kotlin com prova de inferência; Python só referência. |
| P2 — Validação acústica | **GO/NO-GO AND-07** — qualidade acústica pt-BR + latência, RAM, offline e estabilidade medidas de verdade. Bloqueia port do produto. |
| P3 — Motor pedagógico | Paridade V2, journal durável, variedade real ≥200/240 no cenário declarado e zero repetição evitável com supply elegível. V3 experimental sem aprovação. |
| P4 — Áudio e recursos nativos | ASR/TTS/VAD locais e gerenciamento de pacotes respeitando capabilities. |
| P5 — Experiência e release interno | UI original, avaliação baseada em evidências, conversa contextual guiada, histórico, dogfood em modo avião; APK interno só após aceites. |
| P6 — Pesquisa opcional | Modelo conversacional opcional/outros idiomas, somente após release e aprovação de escopo. |

## Critérios detalhados por task (cópia versionada do escopo inicial das issues)

### [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116) — Congelar baseline e estabelecer matriz de portabilidade

**Fase P0.** Dependências: merge do plano.

Inventariar contratos, conteúdo, estado persistido e testes do PWA na base 77e6623e669cd4fcea88f677b62951036375b1b3. Reproduzir resultados históricos sem modificar o comportamento nem mascarar a auditoria de dependências.

**Entregáveis:** Inventário versionado com entradas/saídas e consumidores; fixture/journal sanitizados e golden exports determinísticos; comandos, SHAs e métricas reais; mapa de dívidas abertas.

**Aceite:**
- [ ] Reproduzir ou explicar divergências dos goldens V2/V3 e do protocolo #113 (20×12, V3 OFF/ON, seed/clock/perfil fixos).
- [ ] Identificar o código puro, os pontos acoplados a Web APIs/IndexedDB/WASM e o caminho de migração explícita.
- [ ] Registrar falhas existentes (incluindo a auditoria de dependências), não reduzir gates nem apagar histórico.
- [ ] Congelar IDs estáveis e os contratos de plano/resposta/assessment/evidence; registrar proveniência de cada fixture.

### [AND-01 #117](https://github.com/robertosljunior/lingo-app/issues/117) — Bootstrap Kotlin/Android e CI independente do PWA

**Fase P0.** Dependências: [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116).

Criar somente o novo diretório android/ com Gradle Wrapper, Kotlin, Compose original mínimo, módulos iniciais e testes JVM; não migrar telas nem implementar acústica ainda.

**Entregáveis:** Estrutura buildável, versão de dependências pinada, workflow Android CI com unit tests/lint/assembleDebug e APK de desenvolvimento; instruções Android Studio/ADB.

**Aceite:**
- [ ] CI Android separado, com filtros de path e execução manual, sem mudar deploy do GitHub Pages ou testes existentes.
- [ ] Build e testes verificáveis a partir de checkout limpo; APK debug disponível como artifact (sem publicar loja, sem secrets).
- [ ] Documentar minSdk/targetSdk/ABI e justificar compatibilidade; declarar versões e requisitos, não inventar homologação de aparelho.
- [ ] Tela técnica inicial sem simular avaliações nem apresentar notas fictícias.

### [AND-02 #118](https://github.com/robertosljunior/lingo-app/issues/118) — Corpus, protocolo de benchmark e referência Python

**Fase P1.** Dependências: [AND-01 #117](https://github.com/robertosljunior/lingo-app/issues/117).

Construir laboratório offline Python isolado, fixtures sintéticos e corpus licenciado de fala; separar desenvolvimento/calibração/teste por locutor. Coletar amostras pt-BR de maneira consentida, privada e voluntária, sem guardar áudio pessoal em GitHub.

**Entregáveis:** Protocolo predefinido, esquema de métricas, pipeline reproduzível, manifestos/licenças/hash e amostras redistribuíveis autorizadas; conjunto ouro anotado e registro de desacordos.

**Aceite:**
- [ ] Declarar origens/licenças/termos e riscos de leakage; excluir amostras potencialmente vistas pelo modelo do claim de generalização, quando verificável.
- [ ] Fixtures com acerto, troca, omissão, inserção, voz baixa, silêncio, ruído e variantes aceitáveis; áudio de teste independente por falante.
- [ ] Métrica de detecção por fonema com precisão/recall/F1, falsos positivos, cobertura/abstenção, intervalos e análise por som; aprovados antecipadamente.
- [ ] Referência Python fica somente em ferramentas de pesquisa/teste, nunca empacotada no APK; dados pessoais ficam fora do repo.

### [AND-03 #119](https://github.com/robertosljunior/lingo-app/issues/119) — Selecionar/exportar modelos de fonemas ONNX e medir referência

**Fase P1.** Dependências: [AND-02 #118](https://github.com/robertosljunior/lingo-app/issues/118).

Avaliar modelos pré-treinados que retornem distribuições por fonema (ou converter checkpoint adequado para ONNX). Comparar precisão e custo; não treinar Wav2Vec2 base do zero e não copiar implementação de terceiros sem revisão de licença. OpenPronounce é referência de pesquisa, não dependência obrigatória.

**Entregáveis:** Manifesto versionado de modelo com fonte/licença/commit/hash, vocabulário, taxa de amostragem, shape, normalização, operadores e quantização; resultados Python FP32/INT8 quando aplicável.

**Aceite:**
- [ ] Executar pelo menos um candidato funcional e explorar uma alternativa tecnicamente plausível; justificar escolha ou registrar NO-GO.
- [ ] Confirmar saída de fonemas/logits, não somente letras ou texto ASR; medir deslocamento de posterior após quantização.
- [ ] Documentar tamanho, latência, memória, limitações e evidências; não extrapolar desktop para Android.
- [ ] Não adicionar pesos binários gigantes ao Git; distribuição por recurso versionado com download verificável e licença.

### [AND-04 #120](https://github.com/robertosljunior/lingo-app/issues/120) — Captura, pré-processamento e inferência ONNX em Kotlin

**Fase P1.** Dependências: [AND-03 #119](https://github.com/robertosljunior/lingo-app/issues/119).

Implementar contratos independentes de plataforma e adaptador Android (AudioRecord, PCM mono, conversão/re-amostragem conforme modelo), execução assíncrona ONNX Runtime e gerenciamento de modelo. Modelo não carregado na UI thread.

**Entregáveis:** Pipeline local Kotlin e CLI/teste JVM quando compatível, tela de diagnóstico de engenharia ou teste instrumentado; manifestos/validação de integridade e relatórios.

**Aceite:**
- [ ] Conferir PCM, normalização, shape, timestamps e logits frente às fixtures Python dentro da tolerância declarada; sem substituir testes de inferência por mocks.
- [ ] Tratar permissão negada, interrupção, silêncio, falta de modelo, memória/erro e cancelamento com estados explícitos; fechar recursos.
- [ ] Demonstrar inferência sem rede após instalação do modelo; medir tamanho do pacote, latência/PSS e aquecimento em aparelho quando disponível.
- [ ] Nenhuma nota de pronúncia aqui; mera inferência.

### [AND-05 #121](https://github.com/robertosljunior/lingo-app/issues/121) — Léxico fonético, variantes e alinhamento CTC determinístico

**Fase P1.** Dependências: [AND-04 #120](https://github.com/robertosljunior/lingo-app/issues/120).

Implementar resolução frase→palavras→fonemas (CMUdict ou léxico compatível licenciado, normalização e OOV controlado), variantes de pronúncia e Viterbi/CTC forced alignment em Kotlin.

**Entregáveis:** PhoneSequence e AlignmentResult versionados, timings consistentes por fonema/palavra, fonte das variantes e fixtures com logits reais/sintéticos.

**Aceite:**
- [ ] Testes JVM com blancos CTC, fonemas duplicados, duração curta, OOV, omissões/inserções, alinhamento impossível e variantes válidas.
- [ ] Comparar caminhos e fronteiras com referência Python em casos congelados; explicitar tolerância por frame.
- [ ] Quando áudio/texto não correspondem ou alinhamento não confiável, retornar status/reason de não avaliação; não forçar toda frase a parecer correta.
- [ ] Preservar ID da palavra e do fonema; nenhum uso de TTS ou transcrição como proxy de correção acústica.

### [AND-06 #122](https://github.com/robertosljunior/lingo-app/issues/122) — Implementar GOP e diagnóstico por fonema/palavra em Kotlin

**Fase P1.** Dependências: [AND-05 #121](https://github.com/robertosljunior/lingo-app/issues/121).

Calcular escore acústico por fonema a partir de logits/segmentos e hipóteses concorrentes, com estabilidade numérica. Separar scores brutos, calibração, erro provável e incerteza; construir diagnóstico de engenharia.

**Entregáveis:** SpeechAssessment versionado com estado, reason codes, confidências, modelo/versão, intervalos, candidato ouvido (se defensável), resultados por palavra/fonema e métricas de cobertura.

**Aceite:**
- [ ] Fixar fórmula, normalização, conjunto de competidores e tratamento de blank, piso e duração; comparar valores com fixtures Python.
- [ ] Testar escore alto/baixo, competing phone, omissão/inserção, silêncio/ruído, variantes aceitáveis e baixa confiança.
- [ ] Sem nota percentual comercial arbitrária; somente diagnóstico quando suportado. Modelos e pesos configuráveis sem refatorar o motor pedagógico.
- [ ] Impedir que uma transcrição correta seja registrada como pronúncia correta automaticamente.

### [AND-07 #123](https://github.com/robertosljunior/lingo-app/issues/123) — Gate acústico GO/NO-GO em falantes brasileiros e Android físico

**Fase P2.** Dependências: [AND-06 #122](https://github.com/robertosljunior/lingo-app/issues/122).

Avaliar o motor ponta a ponta com corpus separado, anotações humanas, controle de falsos positivos por sotaque, desempenho real e modo avião. Calibrar thresholds somente no conjunto de calibração; congelar antes do conjunto de teste.

**Entregáveis:** Relatório com matriz de confusão, métricas globais e por fonema, cobertura, incerteza, desempenho por aparelho, casos de erro e decisão GO/NO-GO; pacote de evidência sem dados pessoais.

**Aceite:**
- [ ] Aplicar critérios propostos no plano (pronúncia guiada, precisão ≥80%, recall ≥50%, FPR ≤5% em sons aceitáveis, cobertura ≥80%; reportar amostra/tolerâncias/intervalos).
- [ ] Medir p50/p95, PSS de pico, tempo frio/quente, falhas, aquecimento e energia; executar em Android físico com modelo instalado e rede desativada.
- [ ] Não inventar paridade com ELSA, pontuação CEFR ou homologação de sotaques não testados. Se os critérios não forem atendidos, bloquear AND-08 e documentar remediação/novo modelo.
- [ ] Nesta etapa, exigir evidência real; não aceitar apenas build, unit tests ou áudio sintético como prova de qualidade.

### [AND-08 #124](https://github.com/robertosljunior/lingo-app/issues/124) — Portar núcleo pedagógico V2 para Kotlin com paridade

**Fase P3.** Dependências: [AND-07 #123](https://github.com/robertosljunior/lingo-app/issues/123), [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116).

Portar registry/content contracts, planner, focus resolver, lesson engine, assessment, evidence e learner model; módulo JVM puro sem Android, Room ou UI. Injetar clock/seed e serviços; manter comportamento V2 salvo decisão explícita posterior.

**Entregáveis:** Motor Kotlin com API tipada, contrato de JSON interoperável, fixtures e regressões comparadas ao JS; integração acústica por capability/assessor e namespace próprio de evidência fonética.

**Aceite:**
- [ ] Reproduzir golden vectors, trajetórias e gradientes de suporte com IDs estáveis; explicar toda divergência e não alterar pesos/gates silenciosamente.
- [ ] Isolar conhecimento gramatical/semântico, habilidades auditivas e fonéticas; baixa confiança ou indisponibilidade não contam como erro/domínio.
- [ ] Não migrar UI, V1 ou fluxo de importação legado; manter conteúdo autorizado/versionado e V2 default.
- [ ] Usar contratos existentes e testes reais; nenhuma decisão pedagógica na UI.

### [AND-09 #125](https://github.com/robertosljunior/lingo-app/issues/125) — Room/SQLite, perfis, histórico e recuperação transacional

**Fase P3.** Dependências: [AND-08 #124](https://github.com/robertosljunior/lingo-app/issues/124).

Implementar armazenamento local por perfil com diário imutável de interações/evidências, persistência atômica/idempotente, retomada, registros de tentativas e export/import versionado. Tratar migração do PWA por exportação explícita e validada, não acesso direto ao IndexedDB de outro app.

**Entregáveis:** Schema/migrations Room, repositórios, backup/restauração autorizada, fixtures históricos e testes de interrupção/conflito.

**Aceite:**
- [ ] Persistir interaction/evidence em uma transação, deduplicar, retomar após crash, preservar histórico completo e IDs/imported packs; sem perder registros.
- [ ] Análise/pronúncia com baixa confiança ou indisponível não produz domínio artificial; diário por perfil não vaza entre usuários.
- [ ] Validar migração da fixture legada preservando contagens e hashes; rollback; dados pessoais nunca em repo/logs CI.
- [ ] Testar matar processo/reabrir, sessão interrompida, reimportação e recuperação; export de dados explícito, sem sincronização remota obrigatória.

### [AND-10 #126](https://github.com/robertosljunior/lingo-app/issues/126) — V3 combinatória: resolver variedade real sem sacrificar coerência

**Fase P3.** Dependências: [AND-09 #125](https://github.com/robertosljunior/lingo-app/issues/125).

Portar oferta combinatória, contratos curriculares e gates de elegibilidade. Ampliar conteúdo, contextos e cobertura de receitas por foco; revisar qualidade de superfícies (incluindo 'next to to'), não relaxar currículo/domínio para forçar variedade.

**Entregáveis:** Catálogo validado/licenciado, relatório de elegibilidade e protocolo comparativo real de sessões com logs sanitizados e raw evidence synthetic; flag experimental até gate.

**Aceite:**
- [ ] Reproduzir protocolo #113 (20×12, mesmo seed/clock/perfil, mesma regra de correção, diário persistido entre sessões); comparar OFF/ON no controlador Kotlin integrado, depois confirmar em UI no AND-12.
- [ ] Meta ≥200 textos distintos em 240 atividades no cenário homologado, zero repetição evitável quando há item compatível e não visto; reportar repetições necessárias, pior frequência, séries, cobertura e concentração.
- [ ] Distinguir oferta candidata, autorizada, elegível e realizada. Proibir atividade sem target válido e distração que contamine evidência. Auditar naturalidade/coerência e aprovar amostras; nenhuma promoção silenciosa de conteúdo provisional.
- [ ] Se meta falhar, registrar gargalo por foco/recipe/contexto e remediar; manter V3 experimental. Não declarar resolvido apenas com expansão numérica.

### [AND-11 #127](https://github.com/robertosljunior/lingo-app/issues/127) — Sherpa-ONNX, TTS/ASR/VAD e packs locais de voz

**Fase P4.** Dependências: [AND-10 #126](https://github.com/robertosljunior/lingo-app/issues/126).

Integrar adaptadores de áudio nativo para reconhecimento de fala, síntese neural/voz do Android e VAD. Comparar candidatos leves e configurar vozes adequadas. Reutilizar AudioRecord e isolar serviços TTS/STT s/ confundir ASR com avaliação fonética.

**Entregáveis:** Contratos TtsPort/SttPort/VadPort, gerenciamento de recursos com licença e SHA, capability snapshot, playback/recording e fallback offline explícito.

**Aceite:**
- [ ] Testar ASR/TTS em modo avião com modelos instalados; documentar qualidade/latência/bateria e idiomas realmente suportados.
- [ ] Sem fallback de rede invisível, controle de permissões e cancelamento; modelos opcionais removíveis/reinstaláveis com integridade.
- [ ] Aceitar voz regional/variante e avaliação acústica separada; se um serviço estiver ausente, bloquear somente as modalidades correspondentes.
- [ ] Reproduzir referência e gravação com estado correto; testar interrupções de áudio e retomada.

### [AND-12 #128](https://github.com/robertosljunior/lingo-app/issues/128) — Experiência nativa de treino, feedback fonético e progresso

**Fase P5.** Dependências: [AND-11 #127](https://github.com/robertosljunior/lingo-app/issues/127).

Construir experiência original Compose: sessão diária/adaptativa, treino focado, listening, produção guiada, review, gravação/replay, feedback por fonema/palavra, histórico e progresso. Sem copiar interface de terceiros.

**Entregáveis:** UI navegável e acessível, dark/light, renderers mapeados por receita, estado durável e evidência de fluxos instrumentados reais.

**Aceite:**
- [ ] Validação end-to-end em 240 interações (protocolo AND-10), persistência/retomada entre sessões e trilha id→plano→renderer→resposta→assessment→eventos.
- [ ] Feedback somente quando motor produz evidência confiável; estados indisponível, tentar novamente e não avaliado claramente distinguidos; notas não inventadas.
- [ ] Explicação contextual na mesma tela e transições fluidas; replay por palavra quando houver alinhamento; sem falsa nota fonética.
- [ ] Testar  layout, acessibilidade, back, permissão e rotas, concorrência de toque, áudio e ausência de rede; critérios de variedade e história continuam obrigatórios.

### [AND-13 #129](https://github.com/robertosljunior/lingo-app/issues/129) — Conversação guiada, gramática e semântica contextual

**Fase P5.** Dependências: [AND-12 #128](https://github.com/robertosljunior/lingo-app/issues/128).

Construir diálogos guiados e produção em contexto, a partir de situações autoradas/validadas; avaliar intenção, gramática e semântica por serviços injetados (MiniLM/alternativa ONNX candidato, regras/estrutural), sem usar similaridade isolada como veredicto.

**Entregáveis:** ScenarioPlan, response/feedback, evidência separada por habilidade, testes de relevância/negativos, relatório de desempenho local.

**Aceite:**
- [ ] Separar pronúncia, fluência, gramática, vocabulário e adequação semântica; pontuação só com validação. Corrigir ao final por padrão de conversa, sem interromper cada fala.
- [ ] Cobrir negações, papéis/sujeito/objeto, resposta fluente porém semanticamente errada, variantes válidas e ausência de confiança; produzir unable_to_assess quando necessário.
- [ ] Cada erro confirmado alimenta prática posterior conforme modelo do aluno, com novas realizações coerentes e sem reenfileirar mecanicamente a frase.
- [ ] Testar caminho local sem backend/LLM obrigatório, inclusivo de fallback para digitação.

### [AND-14 #130](https://github.com/robertosljunior/lingo-app/issues/130) — Dogfood Android e gate de release interno

**Fase P5.** Dependências: [AND-13 #129](https://github.com/robertosljunior/lingo-app/issues/129).

Validação integrada com usuários consentidos/aparelhos reais, build reproduzível, recursos offline e backup; comparar estabilidade/variedade/aprendizado e documentar restrições; entregar APK interno de teste, sem publicar loja.

**Entregáveis:** APK versionado e instruções, relatório GO/NO-GO, regressões e métricas reais, matriz de requisitos, changelog e plano de rollback.

**Aceite:**
- [ ] CI Android e evidências de aparelho: sessão completa em modo avião, microfone, voz, reabertura após crash, perfis, migração, recuperação e históricos; versões de modelos visíveis.
- [ ] Revalidar gates acústico, pedagógico e de variedade e listar pontos bloqueados; falha impede release, não redefinir métrica após resultado.
- [ ] Sem keys, dados pessoais ou modelos sem licença no repo/APK; reportar peso, RAM, p95, consumo e compatibilidade observados.
- [ ] Instalação/desinstalação e dados independentes do PWA; nenhuma migração destrutiva do legado.

### [AND-15 #131](https://github.com/robertosljunior/lingo-app/issues/131) — Explorar conversação livre com modelo local e outros idiomas (opcional)

**Fase P6.** Dependências: [AND-14 #130](https://github.com/robertosljunior/lingo-app/issues/130).

Exploração posterior: LLM local quantizado para diálogos livres, com limites de dispositivo, feedback validado e conteúdo em outro idioma. Não integra a aceitação da primeira versão; depende de aprovação de escopo.

**Entregáveis:** PoC separada e benchmark; ADR de decisão sobre aproveitar modelo, limitar a interação ou adiar; checklist linguístico por idioma.

**Aceite:**
- [ ] LLM não decide domínio/mastery nem fabrica regras ou notas; conteúdo deve respeitar contracts e qualidade, com decisão explícita de when unable_to_assess.
- [ ] Medir latência, RAM, temperatura, tamanho, contexto útil e respostas incorretas em telefone físico; rede jamais acionada sem opt-in.
- [ ] Novo idioma exige modelo acústico/lexical e conteúdo adequados, próprios goldens e validação humana; não supor portabilidade automática.
- [ ] Manter feature flag; não travar lançamento inicial por experimento opcional.


## Atualização do roadmap

- A status inicial é registro de planejamento, não avanço executado. Mudar status quando a dependência estiver concluída e após verificar sua evidência.
- Em cada PR, alterar status da task trabalhada (READY / IN PROGRESS / BLOCKED / VERIFIED / DONE após revisão e merge) e declarar próxima tarefa elegível. Linkar relatório `evidence/AND-XX.md`, PR, commits, artefatos, testes e medidas observadas.
- Se critério falhar, abrir ou acompanhar remediação na issue, manter dependentes BLOCKED, documentar razão. Não marcar concluído só porque compilou; não alterar aceites retroativamente. Manter uma única task principal ativa por vez.
- Não fechar tarefas/dívidas V1/V2 antigas automaticamente; revisão explícita de escopo.
