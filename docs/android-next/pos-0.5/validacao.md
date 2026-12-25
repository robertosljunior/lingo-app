# Protocolo de decisão e reversão

[Plano mestre](README.md) · [Casos do P3](cenarios.tsv)

## Critérios herdados

Manter [V05-02](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-02.md), [piloto brasileiro](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/piloto-pt-br.md) e [roteiro físico](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-39.md). São condições de aprovação. Nenhum valor desta página representa medição nova.

| Frente | Passa quando | Resultado se faltar prova |
|---|---|---|
| P0 voz | 24 pares inéditos, pelo menos 12 pessoas e 6 ouvintes por par. Entre decisões, preferência ≥60% e limite inferior do IC95% >50%. Perda de clareza ≤0,2/5 e zero troca crítica de negação, valor ou tônica | Manter voz atual individualmente |
| P0 Qwen | Desligado, zero bytes do motor baixados ou carregados, espera p95 e pico de memória até 10% acima da 0.4. Ligado em chamada, frase inédita offline, aquecido, primeiro som p95 ≤1,5 s, fator de tempo real p95 <1 e acréscimo do turno ≤20% | Prévia identificada ou indisponível |
| P0 rosto | 20 rostos vistos em movimento, nenhum defeito grave, intervalo entre quadros p95 ≤50 ms e diferença absoluta boca–som p95 ≤100 ms | Corrigir ou usar foto por personagem |
| P1 por som e trilha | ≥20 casos, kappa ≥0,60, precisão ≥80%, detecção ≥50%, falsos alarmes ≤5% e cobertura ≥80%. Reportar IC95% por pessoa | Treino sem diagnóstico |
| P1 ligação e tônica | Ligações com detecção ≥80% e falso alarme em nativos ≤3%, por velocidade. Para iniciar piloto de tônica, detecção ≥40%, alarmes ≤2% em aprovados e ≤1,5% em nativos | Explicar sem nota. Aprovar no laboratório ainda exige validar brasileiros |
| P0/P3 foco e estilo | Foco reconhecido por ≥80%. Intenção reconhecida por ≥75%, com neutro entre alternativas, preservando clareza | Fala neutra |

Separar omissões por incerteza. Precisão = acertos positivos / alertas emitidos. Detecção = acertos positivos / desvios reais, incluindo os que ficaram sem julgamento. Falso alarme = alertas incorretos / casos aceitáveis. Cobertura = decisões / casos elegíveis. Denominador vazio é “sem dados”.

## Metas novas propostas para congelar antes dos ensaios

- **P2** · 100 ciclos automatizados de toque rápido, voltar e retomar por fluxo crítico. Zero duplicação, travamento, perda de histórico ou troca de perfil. Toque até resposta visual local p95 ≤100 ms. Comparar com a beta no mesmo aparelho. Piloto com pelo menos 10 pessoas, ≥9 completam aula e encontram a revisão sem ajuda. Registrar compreensão da dica e retorno em D1 e D7 separadamente.
- **P3 regras** · converter cada linha do TSV em teste com eventos, relógio virtual e sementes fixas. Cobrir os 32 casos e 1.000 sequências geradas por modo. Zero execução de ação proibida, compromisso duplicado, nota contaminada, pressão indevida ou vazamento. Com áudio válido, toda promessa recebe passagem ou cancelamento justificado.
- **P3 áudio** · testar pedido de vez → silêncio dos personagens p95 ≤200 ms a partir do comando ou confirmação da voz. Informar separadamente o tempo desde o primeiro som do aluno. Zero pico digital saturado e zero palavra protegida encoberta nos casos de referência. Novas reações não aumentam em mais de 10% a espera p95 pela primeira resposta substantiva.
- **P3 modelo** · primeiro piloto com pelo menos 30 conversas reservadas por modo e 100 oportunidades positivas por classe avaliada. Precisão de sinais curtos ≥85% e detecção ≥50%. Exigir menos entradas indevidas que as regras, com intervalo de 95% da diferença inteiramente favorável e sem aumentar cortes do aluno. Se as regras já não erram nesse indicador, mantê-las. Meta de pacote ≤5 MB e inferência p95 ≤20 ms na CPU do aparelho de referência.
- **P3 escuta** · comparar roteiro atual, regras e depois modelo em pares, uma variável por vez. Medir naturalidade, pertinência, espaço para o aluno, sensação de pressão e compreensão do conteúdo. Aplicar amostragem e preferência de P0, com cenas inteiras inéditas. Intervalos por ouvinte e cena. Proibir promoção por média global quando um modo falha.

## Como executar e registrar

1. Conferir instruções do repositório e tarefas Gradle na base integrada. Executar testes de core e app, build de depuração, validações de conteúdo e verificação dos links. Cobrir GroupTalk, Stage, interrupção, LessonFlow, revisões e perfis. Emulador serve para regressão funcional.
2. No celular, usar cópia de segurança, instalação sobre a versão anterior, condições fria e aquecida, 15 minutos por rota de alto-falante, fone e Bluetooth. Incluir modo avião, pouca memória, suspensão, retomada e falhas de pacote. Relatar modelo, SO, RAM, temperatura e bateria antes/depois. Medir sincronismo contra o som externo em teste controlado, sem gravar o aluno. Sem instrumento, marcar não medido.
3. Iniciar com opções desligadas. Ligar uma por vez. Comparar também voz nova com grupo, leitura lenta com retomada e ajuda com pressão. Em cada falha, desligar a função, descartar filas e conferir perfis, agenda, histórico e XP. [Reversão da beta](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-38.md).
4. Uma ficha por tarefa em pasta de evidências ao implementar. Registrar ID, SHA de controle e candidato, aparelho, comando ou procedimento, opções, semente, amostra e denominadores, resultado esperado e observado, incerteza, falhas, caminho de reversão e parecer. Para testes humanos, publicar agregados. Proibido anexar áudio, identificação ou transcrição pessoal.
5. Estados possíveis são aprovado, experimental, pendente ou reprovado. Documentar limitações e atualizar arquitetura, decisões e histórico a cada mudança real. Sem evidência física, humana ou de treino, manter a respectiva decisão pendente.
