# 05 — Protocolo de execução task a task

> **Protocolo original AND** · Documento histórico. Para o aplicativo nativo, consultar o [ADR 0001](adr/0001-motor-novo.md), o [mapa de engenharia atual](arquitetura-e-engenharia.md) e a [fila própria da 0.5 beta](v0.5-beta/tarefas.md).

## Regras do trabalho

1. Ler [README](README.md), [history](01-history-baseline.md), [architecture](02-architecture.md), [PoC](03-acoustic-poc.md) e [roadmap](04-roadmap.md), além da issue específica. Confirmar checkout/HEAD de main; o SHA histórico é **referência**, não base automática de todo PR novo.
2. Verificar issue predecessora, PR mergeado e evidência dos gates. Se ainda bloqueada, parar e relatar sem implementar a próxima. Nenhum processamento autônomo em background após a task.
3. Criar branch `android-next/and-XX` de main atual (ou nome equivalente documentado), fazer alterações pequenas para um objetivo, preservar toda a árvore PWA e contratos antigos. Não fazer rebase que apague história nem force push sem decisão do mantenedor.
4. Adicionar testes com regressões reais antes de transformar o motor. Para portar V2/V3, comparar entradas/saídas congeladas e real controller, sem atalhos que fabriquem resposta/plan; explicar diferenças.
5. Rodar testes adequados e registrar o que realmente executou (local, CI, emulador, aparelho); registrar também o que não executou, bloqueio, comandos, ambiente, versões e riscos. Build green não significa qualidade fonética; test mock green não significa runtime real; corpus grande não significa variedade.
6. Persistir relatório de evidência em `docs/android-next/evidence/AND-XX.md` (template abaixo) e atualizar status/manifesto/ADRs. Não publicar dados pessoais, áudios próprios, keys ou arquivos-modelo grandes no Git público.
7. Abrir PR com referência à issue (usar "Refs #..." até critérios validados; não usar auto-close em task parcialmente executada). Solicitar revisão e deixar merge sob controle do mantenedor. Depois de merge com aceite, marcar DONE e próxima READY; atualizar issue master e roadmap. Não iniciar uma task sem autorização/iterar automaticamente.
8. Se teste falhar (especialmente GO/NO-GO, história, variedade, coerência, segurança/offline), não mascarar, trocar métrica depois do resultado, reduzir coverage nem relaxar currículo. Abrir remediação, preservar baseline, parar avanço dependente. Gate experimental OFF e feature isolada até nova aprovação.

## Template de instrução para o próximo agente de desenvolvimento

```text
Você está no repositório robertosljunior/lingo-app.
Task: AND-XX (GitHub issue correspondente em docs/android-next/04-roadmap.md).

1. Leia docs/android-next/{README,01-history-baseline,02-architecture,
   03-acoustic-poc,04-roadmap,05-task-execution}.md e a issue.
2. Verifique dependências/gates, estado de main e evidências. Se não houver
   aceite anterior, NÃO comece a implementação; informe o bloqueio.
3. Trabalhe somente no escopo desta task em branch android-next/and-xx.
   Preserve legado, dados, workflows, testes, métricas e IDs.
4. Implemente o necessário, com testes reproduzíveis, sem mocks como
   substituto do motor real e sem falsear análise/confiança.
5. Execute testes possíveis. Device/áudio/corpus não disponíveis =
   explicite pendências; não declare homologação.
6. Escreva docs/android-next/evidence/AND-XX.md e atualize roadmap com
   status, testes, diffs, baseline, falhas, riscos e próximos passos.
7. Abra PR referenciando somente esta task. Informe PR, arquivos alterados,
   verificações executadas e não executadas, GO/NO-GO, e próxima task.
   Pare após a entrega da task; não faça merge automático.
```

## Template de evidência

```markdown
# AND-XX — título
Data e ambiente:
Issue / PR / commit / base:
Gate anterior:
Status: READY | IN_PROGRESS | BLOCKED | VERIFIED | DONE

## Escopo e decisões
Itens entregues; diferenças de comportamento, dependências e licenças.

## Verificação reproduzível
| Teste/comando | Ambiente/versão | Resultado | Evidência |
|---|---|---|---|
| ... | ... | PASS / FAIL / NOT RUN | ... |

## Métricas
Baseline e depois, protocolo fixo, tamanho de amostra, confiança, hardware,
modelo/hash, p50/p95, RAM/erros quando pertinente. Sem inventar resultados.

## Gaps e risco
Critérios não atendidos, motivo, evidência faltante, limitações,
pendências de ação/decisão e mitigação.

## Veredito
GO / NO-GO / parcial. Critérios aceitos ou ainda bloqueados. Próxima task
elegível (ou remediação); não iniciar automaticamente.
```

## Revisões obrigatórias por fase

- AND-00: fontes legadas, fixtures, debt; comparação histórica não equivale a rerun.
- AND-07: acústica (human-reviewed, corpus independente, thresholds predefinidos), offline, Android físico.
- AND-08/09: paridade e journal/transação por perfil.
- AND-10/12: 240 atividades, real controller + UI, conteúdo coerente e autorizado, histórico intacto.
- AND-14: aplicativo local de ponta a ponta, performance, segurança, limites e rollback.

## Definition of done

Código + testes + evidência + aceite explícito + PR revisado/mergeado. Se não conseguir um item (ambiente, device, corpus, modelo), reportar o blocker e manter task aberta. Convite a publicação/distribuição, dados pessoais e ampliação de escopo exigem decisão própria.
