# Lingo para Android · plano da v0.5 beta

[Issue mestre #137](https://github.com/robertosljunior/lingo-app/issues/137) · [42 tarefas](tarefas.md) · [Arquitetura e engenharia atuais](../arquitetura-e-engenharia.md) · [Critérios de entrega](04-validacao-e-entrega.md)

**Situação em 25/12/2026 — executado.** A 0.5.0-beta está na `main` e publicada. O que foi aprovado, o que ficou como experiência, o que foi reprovado e o que ainda espera um celular de verdade está no [parecer](../evidence/V05-41.md) e na [matriz das 42 tarefas](../evidence/V05-00.md). O texto abaixo é o plano, como foi escrito antes.

**Situação em 24/12/2026 — planejamento para o Opus 5.6 em Max Effort.** A referência inspecionada é a [0.3.0, commit 38bfaef](https://github.com/robertosljunior/lingo-app/tree/38bfaef19518bd2fa58602f92ed399aaac407bd5). A 0.4 está reservada aos modelos em treinamento. As funcionalidades descritas nesta pasta são propostas para a 0.5 beta. Esta entrega não instalou modelos nem alterou o aplicativo.

## Instrução curta para o Opus 5.6 Max Effort

> No repositório robertosljunior/lingo-app, leia este plano e a issue #137. Comece por V05-00. Primeiro conclua a 0.4 em linha separada com os modelos em treinamento que passarem nos testes. Depois implemente a 0.5 beta por dependências, com Qwen opcional desligado por padrão. Atualize documentação, issues e evidências a cada PR. Avance nas tarefas independentes se alguma estiver bloqueada. Não faça merge nem publique releases ou pesos.

## O que o aluno deve perceber

Durante uma ligação, o personagem faz uma pergunta, espera e reage no ritmo da conversa. Ao pedir que repita, o aluno ouve o mesmo conteúdo de forma mais clara. Uma mudança de intenção pode mudar a entonação sem trocar a identidade da voz. Olhos, lábios e contorno continuam estáveis mesmo em grupo. Na aula, o aluno pode ouvir a frase e descobrir qual sílaba tem mais força. Só recebe correção do que foi medido com confiança.

Em **Opções → Conversa → Usar voz Qwen (beta)**, o aluno pode comparar duas leituras, solicitar o pacote e ligar ou desligar o teste por perfil. Desligado é o padrão. A experiência central continua disponível sem o pacote, inclusive offline. A chave controla apenas a voz de saída. A conversa livre continua independente.

## Comece aqui

1. Busque as referências remotas, inspecione o estado da árvore de trabalho e localize o plano nesta pasta. Se ele ainda estiver no ramo `docs/android-v05-beta`, leia-o com `git show origin/docs/android-v05-beta:docs/android-next/v0.5-beta/README.md`. Para alterar os documentos em um PR de implementação, incorpore os arquivos do plano uma única vez, conciliando mudanças da 0.4. Não substitua READMEs mais recentes por cópias antigas.
2. Leia o [mapa do código](../arquitetura-e-engenharia.md), o [ADR do motor nativo](../adr/0001-motor-novo.md), as [evidências de 0.3](../evidence/2026-12-24-terceira-rodada.md) e a [fila](tarefas.md). Comece por **V05-00**. O plano Android Next original documenta a história. A 0.5 tem fila própria.
3. Faça primeiro uma reprodução do que incomoda e preserve uma referência comparável. Inicie o teste do Qwen cedo, pelo risco de conversão e desempenho. O trabalho de rostos e o de tônica de referência podem avançar independentemente.
4. Trabalhe em branches separadas da linha de treinamento. Use PRs pequenos e revisáveis por mudança coesa. Registre versão, comandos, resultado, limitações e próxima tarefa no [modelo de evidência](modelo-evidencia.md). Atualize a issue do lote e o mapa de engenharia quando o contrato mudar.
5. Mantenha intactos o PWA, o histórico e os arquivos dos usuários. A entrega técnica termina com PRs e evidências. Merge, release, assinatura de distribuição, publicação de pesos e contratação de infraestrutura ficam com o mantenedor.

## Passagem da 0.4 para a 0.5

| Verificar | Referência de partida | O que registrar em V05-00 e V05-03 |
|---|---|---|
| Código | 0.3.0, versionCode 4, PR #136 | SHA efetivo da 0.4, tag ou PR candidato identificado, merge-base, diferenças e pendências |
| Modelos | Catálogo v2, quatro pacotes essenciais e `mind` opcional, arquivos extras e recursos no APK | Nome, finalidade, origem, revisão, licença, hash, arquivos auxiliares, contrato de entrada/saída, aparelhos medidos e aprovação de cada modelo |
| Dados | Room v2, migração 1 → 2, preferências por perfil e do aparelho | Esquema e formato de backup reais da 0.4, chaves, IDs, restauração e testes de atualização |
| Aula e fala | Destaque lexical existente. Diagnóstico de tônica não homologado e escuta das junções desligada segundo a terceira rodada | O que a 0.4 habilitou, em quais perfis e sob quais critérios. Medir novamente os pontos afetados |
| Desempenho | Relatórios anteriores em emulador | APK, versões de pacote, medições físicas com/sem Gemma, frio/quente, áudio e rostos da 0.4 |
| Distribuição | Pré-lançamento interno arm64. Emulador x86_64 | Chave compatível, próximo versionCode livre, migração e reversão. Não assumir que a numeração de hoje ainda vale |

**Entrega anterior, sob responsabilidade do Opus.** Se a 0.4 ainda não existir, preparar uma branch e um PR próprios a partir do trabalho de treinamento já existente. Localizar os jobs, checkpoints e critérios originais sem interromper nem duplicar execuções. Comparar cada candidato com a 0.3 em dados reservados. Usar os modelos aprovados, com seus arquivos auxiliares, testes de compatibilidade, migração, catálogo, licenças e notas da versão. Registrar os rejeitados e as pendências. Preservar na 0.4 a experiência de voz em uso, salvo mudanças já pertencentes a essa versão. Qwen e as novas funções desta pasta entram na 0.5.

Se a 0.4 não estiver acessível, registrar isso e avançar em tarefas independentes usando a base disponível, identificada como provisória. Não inventar tag, refazer treinamento, copiar pesos da 0.3 como 0.4 ou publicar uma 0.5 sobre uma base incerta. Repetir o ensaio decisivo na 0.4 efetiva e reconciliar os PRs antes da integração. Evitar dependência entre o modelo que **ouve** e o que **fala** sem evidência de contrato compartilhado.

## Entregas e ordem de execução

| Lote | GitHub | Especificação | Fila |
|---|---|---|---|
| A · P0 | [#138](https://github.com/robertosljunior/lingo-app/issues/138) | [Base, dependências e diagnóstico](#passagem-da-04-para-a-05) | [V05-00 a V05-03](tarefas.md#v05-00) |
| B · P0 | [#139](https://github.com/robertosljunior/lingo-app/issues/139) | [Vozes, comparação e integração dos motores](01-voz-e-qwen.md) | [V05-04 a V05-08](tarefas.md#v05-04) |
| C · P0 | [#140](https://github.com/robertosljunior/lingo-app/issues/140) | [Qwen3-TTS local e controle em Opções](01-voz-e-qwen.md) | [V05-09 a V05-15](tarefas.md#v05-09) |
| D · P1 | [#141](https://github.com/robertosljunior/lingo-app/issues/141) | [Prosódia lexical, ritmo e fala conectada](02-prosodia-e-expressoes.md) | [V05-16 a V05-21](tarefas.md#v05-16) |
| E · P1 | [#142](https://github.com/robertosljunior/lingo-app/issues/142) | [Direção vocal, emoções e coerência de cena](02-prosodia-e-expressoes.md) | [V05-22 a V05-25](tarefas.md#v05-22) |
| F · P0 | [#143](https://github.com/robertosljunior/lingo-app/issues/143) | [Rostos, sincronismo e interface de chamada](03-rostos-e-interface.md) | [V05-26 a V05-31](tarefas.md#v05-26) |
| G · P2 | [#144](https://github.com/robertosljunior/lingo-app/issues/144) | [Lingo Voice, treinamento e expansão do elenco](01-voz-e-qwen.md) | [V05-32 a V05-36](tarefas.md#v05-32) |
| H · P0 | [#145](https://github.com/robertosljunior/lingo-app/issues/145) | [Qualidade, documentação viva e entrega da beta](04-validacao-e-entrega.md) | [V05-37 a V05-41](tarefas.md#v05-37) |

**Prioridade.** P0 cobre o diagnóstico, a estabilidade, o teste Qwen e a entrega. P1 cobre a experiência pedagógica e expressiva da beta. P2 inclui a especialização e a expansão que exigem evidência ou recursos adicionais. A prioridade orienta a ordem e não elimina entregas.

- **Primeiro corte verificável** — mesmas falas com o motor padrão, histórico preservado e reprodução dos sintomas. Preparar em paralelo o diagnóstico de faces, as regras da tônica e a prova de inferência do Qwen.
- **Segundo corte** — caminho completo Opções → prévia → ligação → desligar → motor original. Testar cancelamento, falha e modo avião antes de ampliar para outros perfis e personagens.
- **Terceiro corte** — validar aulas, ritmo, emoções possíveis e sincronismo dos rostos. Executar os testes conjuntos, inclusive enquanto o Gemma está carregado.
- **Expansão** — piloto com vozes representativas, grupos e todo o elenco. Acompanhamento por personagem e aparelho. A especialização de Pocket só avança se os dados e o ganho esperado justificarem o custo.
- **Candidato à beta** — consolidar decisões por capacidade e por dispositivo. Uma prova negativa é útil, mas não equivale a entregar a função. Se Qwen não rodar, registrar a pendência de integração e não apresentar o escopo completo como concluído.

## Decisões e limites

- O motor padrão é o da **0.4 aceita** até que um candidato o supere. Nenhuma dependência de API paga ou síntese remota. A escolha entre modo guiado e livre é independente.
- Para ensinar, priorizar clareza, preservação de palavras, sotaques legítimos e consistência entre legenda, voz e correção. Expressividade é opcional conforme a capacidade do motor.
- O aluno controla a velocidade e o movimento. Não usar câmera nem voz dele para detectar sentimentos, treinar identidades ou personalizar timbre. Toda identidade nova é fictícia e usa material autorizado.
- Não alterar notas, revisão, níveis ou evidências para melhorar resultados de testes. Não reabrir a migração V2/V3 do PWA. Preservar [as limitações já conhecidas](../evolucao.md) até existir resultado novo.
- Cada PR atualiza o que está implementado, o que ficou em laboratório e o que não funcionou. O [caderno inicial de casos](casos.tsv) é uma base para regressão, não um conjunto de homologação independente.
