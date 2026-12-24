# Lingo Android Next — plano de evolução

> **Por onde começar hoje** · [Aplicativo nativo](../../android/README.md) · [Arquitetura e engenharia](arquitetura-e-engenharia.md) · [Resultados da 0.3](evidence/2026-12-24-terceira-rodada.md) · [v0.5 beta e suas 42 tarefas](v0.5-beta/README.md) · [Issue #137](https://github.com/robertosljunior/lingo-app/issues/137)
>
> A v0.4 tem um ciclo próprio com os modelos em treinamento. Abaixo permanece o planejamento original de 21/12/2026 para consulta histórica. O [ADR 0001](adr/0001-motor-novo.md) explica a mudança de motor.

**Status:** planejamento v1.0 (21/12/2026, America/Sao_Paulo). A primeira versão do app está em [`android/`](../../android/README.md); o que ela cumpre deste plano, com medidas, está em [evidence/2026-12-23-app-nativo.md](evidence/2026-12-23-app-nativo.md), e a troca do motor V2 por um novo no [ADR 0001](adr/0001-motor-novo.md).
**Issue mestre:** [#115](https://github.com/robertosljunior/lingo-app/issues/115).
**Baseline histórico:** [`77e6623e669cd4fcea88f677b62951036375b1b3`](https://github.com/robertosljunior/lingo-app/tree/77e6623e669cd4fcea88f677b62951036375b1b3) (merge do #113, 28/09/2026).

## Decisão de produto

O Lingo passa a ter uma linha de desenvolvimento **Android nativa em Kotlin + Jetpack Compose**, centrada em aprendizado de pronúncia, compreensão, produção e conversação. O diferencial é combinar avaliação acústica verdadeira com o motor de planejamento e evidências pedagógicas V2/V3 já construído. É um produto original; referências comerciais servem para entender funcionalidades, não para copiar interface, ativos, conteúdo ou tecnologia proprietária.

A estratégia muda na camada de execução e UX, não no compromisso com aprendizagem coerente, adaptativa e variada. **Android primeiro, offline-first, perfis e dados locais, sem API paga obrigatória e sem backend obrigatório.** Instalação interna antes de qualquer distribuição. O PWA legado continua no repositório, funcionando e consultável; nenhuma migração destrutiva.

## O que a nova estratégia deve solucionar

1. Escutar a fala real, detectar erros fonéticos confiáveis e devolver feedback acionável. Acerto de transcrição **não** é acerto de pronúncia.
2. Preservar o modelo de conhecimento e a progressão de habilidades com evidências auditáveis; não reduzir tudo a uma nota.
3. Gerar e selecionar atividades diferentes, coerentes, contextualizadas e apropriadas ao objetivo. Mais candidatos não garantem variedade visível.
4. Manter histórico completo por perfil, recuperar sessão interrompida, oferecer revisão com novos exemplos e medir evolução individual.
5. Permitir prática guiada e conversa contextual sem interromper a cada pequeno erro; corrigir prioritariamente após a fala.
6. Usar áudio, síntese, NLP e inferência local nativos quando adequados. Quando um recurso não existir ou for inconclusivo, declarar indisponível/não avaliado.

## Como trabalhar a partir deste plano

| Documento | Responsabilidade |
|---|---|
| [01-history-baseline.md](01-history-baseline.md) | História e fatos do legado; evidências do PR #113; dívidas ainda abertas |
| [02-architecture.md](02-architecture.md) | Decisões arquiteturais, fronteiras, dados, contratos, estratégia de portabilidade |
| [03-acoustic-poc.md](03-acoustic-poc.md) | PoC independente de pronúncia, benchmark e gate GO/NO-GO |
| [04-roadmap.md](04-roadmap.md) | Ordem de entrega, dependências, status e issues individuais |
| [05-task-execution.md](05-task-execution.md) | Protocolo por task/PR, template de execução e evidências |

**Primeira task:** [AND-00 #116](https://github.com/robertosljunior/lingo-app/issues/116) — congelar a base e matriz de portabilidade. Iniciar somente após aprovação do PR de planejamento. Ao concluir, [AND-01 #117](https://github.com/robertosljunior/lingo-app/issues/117) cria o esqueleto Kotlin/CI. O primeiro grande gate é [AND-07 #123](https://github.com/robertosljunior/lingo-app/issues/123): sem validação acústica, não promover o motor e não iniciar o port do produto.

## Limites

- Não reescrever nem mover o PWA agora. Novo código ficará em `android/`. Não remover `src/`, `docs/`, `test-evidence/`, `e2e/`, `dist/`, branches, PRs anteriores ou deploy GitHub Pages.
- Não portar o OpenPronounce/Python inteiro. Python fica como laboratório, referência e ferramentas de preparação; Kotlin é o runtime do produto. Não treinar Wav2Vec2 do zero; avaliar pesos pré-treinados e licenciamento. Implementar o algoritmo de alinhamento/GOP independentemente.
- Não inventar notas de pronúncia, alinhamento, habilidade ou CEFR. Não afirmar equivalência de qualidade com referências comerciais sem evidência.
- Produção e calibração não são sinônimos; experimentos e corpus provisórios não ficam ativos por padrão.
- Acesso local aos dados, migração consentida e logs sem gravações pessoais. Não usar rede como fallback silencioso.
- Os thresholds de produto e orçamento de dispositivo descritos na PoC são **propostos para aprovação antes de medir**; não são resultados, promessa de desempenho ou mudança de currículo já autorizada.

O plano é versionado e o histórico existente é fonte de referência. O status de cada tarefa deve refletir evidência real, não apenas código ou ausência de erro de build.
