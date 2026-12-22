# 01 — Histórico e baseline do Lingo

## Registro de preservação

- Repositório: [robertosljunior/lingo-app](https://github.com/robertosljunior/lingo-app).
- Base consultada em 21/12/2026: `main` no commit [77e6623e669cd4fcea88f677b62951036375b1b3](https://github.com/robertosljunior/lingo-app/commit/77e6623e669cd4fcea88f677b62951036375b1b3), árvore `ca908b22bc065af060c1884a030a61fe4152172b`, merge do [PR #113](https://github.com/robertosljunior/lingo-app/pull/113).
- Este registro foi obtido por leitura de repositório/PR e não pela reexecução de testes. A primeira task AND-00 reproduzirá a base e explicará divergências. Não é uma certificação nova.
- Não alterar o significado histórico de branches, evidências, issues, testes ou commits. Usar o SHA acima nos links para consultar o estado original.
- O README legado descreve partes do produto anteriores ao experimento V3; a informação mais recente de V3 vem do PR #113 e seus artefatos. Não usar comentários obsoletos do catálogo como contagem homologada.

## Evolução documentada

| Marco | Decisão / resultado | Fonte |
|---|---|---|
| V1 legado | PWA React+Vite, aprendizado offline, importação de aulas, erros/histórico, exportação para tutor. | [README na base](https://github.com/robertosljunior/lingo-app/blob/77e6623e669cd4fcea88f677b62951036375b1b3/README.md) |
| V2 | Pipeline Planner → Focus Resolver → Lesson Engine/ActivityPlan → Assessment → Evidence → Learner Model; UI apresenta estruturas. 9 receitas no contrato; disponibilidade real depende de capabilities. | [documentação V2](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3/docs), [código](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3/src/lib/pedagogy-v2) |
| Recuperação V1/V2 (issue #58 e PRs RX) | Registro de bugs, recuperação de histórico e persistência durável; diagnóstico e auditoria são parte da arquitetura. | [#58](https://github.com/robertosljunior/lingo-app/issues/58), [docs/recovery](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3/docs/recovery) |
| V2.24 e léxico semântico | Compilador de realizações licenciadas e piloto de rede semântica; produção sujeita à aprovação e contrato explícito; não confundir pilotos com runtime. | [README](https://github.com/robertosljunior/lingo-app/blob/77e6623e669cd4fcea88f677b62951036375b1b3/README.md), [léxico](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3/src/content/lexicon) |
| Voz PWA | TTS (incluindo Piper), STT do browser, rotas próprias; análise de transcrição não equivale a pronúncia. V2 possui capability gate e não expõe conversa V1 como evidência V2. | [áudio](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3/src/lib/audio), [runtime capabilities](https://github.com/robertosljunior/lingo-app/blob/77e6623e669cd4fcea88f677b62951036375b1b3/src/lib/pedagogy-v2/runtime-capabilities.js), [V2TalkUnavailable](https://github.com/robertosljunior/lingo-app/blob/77e6623e669cd4fcea88f677b62951036375b1b3/src/screens/V2TalkUnavailable.jsx), [plano de áudio histórico](https://github.com/robertosljunior/lingo-app/blob/77e6623e669cd4fcea88f677b62951036375b1b3/docs/plano-tts-e-fala.md) |
| V3 — 28/09/2026 | Experimento combinatório opcional; 48 focos e 3.072 realizações bilíngues candidatas, 64 por foco. Mesclado com flag OFF por padrão; meta de produto **não atingida**. | [PR #113](https://github.com/robertosljunior/lingo-app/pull/113), [pedagogy-v3](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3/src/lib/pedagogy-v3), [comparação](https://github.com/robertosljunior/lingo-app/blob/77e6623e669cd4fcea88f677b62951036375b1b3/test-evidence/v3-combinatorial-practice-comparison.md) |

## Última evidência de variedade (PR #113)

O PR registra dois braços do fluxo real de Praticar (20 sessões × 12 atividades, 240 por braço, mesmo seed 20260927, perfil e clock, IndexedDB preservado, reload entre sessões, respostas contratuais). O experimento usou conteúdo ainda provisório.

| Métrica por braço, conforme PR | V2 / OFF | V3 / ON | Meta / observação |
|---|---:|---:|---|
| Atividades alcançadas | 240 | 240 | Mesmo procedimento |
| Textos EN distintos exatos | 31 | 108 | ≥200: **FALHOU** |
| Slots de repetição | 209 | 132 | Melhorou, mas persistente |
| Taxa de repetição | 87,08% | 55% | Ainda elevada |
| Frequência do texto mais repetido | 21 | 23 | Piorou |
| Repetições exatas consecutivas | 11 | 8 | Persistente |
| Sessões sem texto novo | 10 | 0 | Melhorou |
| Repetições evitáveis observadas | 1 | 6 | Ainda há problema de política/eligibilidade |
| Realizações V3 utilizadas | 0 | 82 | Cada ID V3 usado uma vez |
| Construções distintas | 9 | 9 | Concentração curricular |
| Receitas distintas | 7 | 7 | Não confundir com as 9 contratuais |

Segundo o PR, apenas 192 de 3.072 realizações tinham bindings ao V2 ativo e somente 82 foram utilizadas; quatro receitas context-free eram elegíveis, cinco receitas dependentes de contexto não tinham supply V3. Além disso, o lint automático encontrou 141 achados em 77 realizações, incluindo 64 superfícies com `next to to` duplicado. Não houve aprovação humana declarada. O relatório conclui que o supply existe, mas cobertura de receitas e gates de elegibilidade limitam o uso. A contagem candidata NÃO certifica elegibilidade, naturalidade ou seleção no produto.

O PR informa 1.071 testes locais V2/V3 aprovados, comparação Playwright remota 240+240 sem retries, workflow dedicado bem-sucedido ([run histórico](https://github.com/robertosljunior/lingo-app/actions/runs/36357914834)). Isso não resolve a aceitação da variedade. O gate global de dependências falhou historicamente com 4 ocorrências high versus baseline 0 ([run histórico](https://github.com/robertosljunior/lingo-app/actions/runs/36357914824)); não atestar estado atual sem reteste. Não reduzir gate existente.

**Decisão:** preservar esse protocolo e tornar sua repetição em Kotlin (controlador integrado e, depois, UI) critério de promoção. O cenário deve manter coerência, pré-requisitos, modalidades, dificuldade, política de repetição legítima e registro durável. Não manipular pesos, encurtar a sessão, fabricar foco/evidência nem flexibilizar regras para maquiar variedade. Diagnosticar o gargalo real.

## Matriz inicial do patrimônio a portar

| Legado (caminho relativo à base) | Responsabilidade | Estratégia Kotlin |
|---|---|---|
| `src/lib/pedagogy-v2/registry.js`, `contracts.js`, validadores e `src/content/pedagogy-v2/` | Conteúdo, IDs, pré-requisitos, sentidos/construções, receitas | Contratos tipados + fixture JSON; preservar IDs e limites |
| `study-planner.js`, `study-focus-resolver.js`, `lesson-engine.js`, `study-session-controller.js` (V2) | Escolher e executar atividades | Motor JVM puro, paridade determinística, injetar clock/RNG |
| `activity-assessment.js`, `assessment-to-evidence.js`, `learner-model.js`, `production-assessment-service.js` (V2) | Avaliar, construir evidências e conhecimento | Portar contratos/decisões; adaptadores para acústica e semântica |
| `src/lib/pedagogy-v2/durable-interaction-storage.js`, `durable-submission-recovery.js`, `src/lib/storage.js` | Histórico, recuperação, IndexedDB | Room + SQLite, journal imutável e transações |
| `src/lib/pedagogy-v3/`, `src/content/pedagogy-v3/` | Supply e currículo, IDs, combinatória | Portar, ampliar por coerência e validar gate; OFF por padrão |
| `src/lib/audio/`, `speech-router.js` | Piper/WebSpeech, roteamento de voz | Adaptadores Kotlin, ONNX/Sherpa; não portar APIs do browser |
| `src/lib/language-analysis/`, `nlp-worker.js`, `nlp-client.js` | Semântica e análise de estrutura | Reavaliar modelos locais, regras; manter contrato e testes, não equivalência presumida |
| `src/screens/`, `src/components/`, `src/styles/`, `store.jsx` | React/UI | Nova UI original Compose; sem port visual automático |
| `e2e/`, `scripts/`, `test-evidence/`, `*.test.js` | Evidência e testes | Reusar casos/contratos/fixtures e ampliar instrumentação; preservar arquivos originais |

## Dívidas e decisões antigas (não fechar automaticamente)

No snapshot de issues abertas consultado, estavam #58 (recovery master), #79 e #81–#85 (variedade/licenciamento/conteúdo), #94–#101 (recursos e rede semântica/diagnosticidade), #102–#103 (docs/dist), #107 e #111 (distratores e repetição). Havia ainda PRs abertos #78 (preservar knowledge packs) e #108 (diagnóstico de gate). Elas permanecem separadas do backlog Android, sem fechamento ou alteração automática. AND-00 relacionará cada dívida relevante ao novo requisito e definirá o que fica no legado, o que migra e o que precisa de prova nova.
