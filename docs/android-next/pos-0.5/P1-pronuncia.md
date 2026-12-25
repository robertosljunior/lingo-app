# P1 · Pronúncia do inglês para brasileiros

[Plano mestre](README.md) · [Protocolo e evidências](validacao.md)

Fazer uma correção útil e localizada, com possibilidade de abstenção. O [ensaio de tônica](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-21.md) detectou 24% dos erros com 2% de alarme. A referência de onde cai a força continua disponível. Julgar a produção do aluno depende de evidência adicional.

Exemplo de retorno em PT-BR ao praticar “I need to leave”. Se houver evidência confiável de troca, reproduzir “live / leave”, mostrar a dica da vogal e convidar a repetir “to leave” dentro de uma frase diferente. Se o ambiente estiver ruidoso, oferecer nova tentativa sem registrar erro.

## Trabalho em ordem de dependência

| ID | Depende de | Entrega | Critério de conclusão |
|---|---|---|---|
| P1-01 | P0-01 | Congelar avaliador, pesos, alinhamento, limites atuais e amostras externas. | Reproduzir decisões atuais com Bench e hábitos por som. Separar sotaque aceitável, falha de transcrição, ruído e desvio audível. |
| P1-02 | P1-01 | Preparar coleta e anotação locais segundo o protocolo PT-BR. | Ferramenta de pseudonimização, dois anotadores cegos, desempate e exclusão ensaiados com dados artificiais antes de qualquer convite. |
| P1-03 | P1-01 | Construir conjunto de desenvolvimento com direitos de treino separados do piloto. | Manifesto de licença, consentimento, variante, ruído e partição. Nenhum locutor, sessão ou frase reservada cruza partições. |
| P1-04 | P1-03 | Comparar o avaliador atual, limiares calibrados e uma cabeça pequena com representações congeladas. | Registrar ablações, curvas de precisão/cobertura, latência e tamanho. Só avançar por família com ganho em validação à mesma taxa de falso alarme. |
| P1-05 | P1-01 | Separar ritmo, ligação, foco e tônica em trilhas independentes. | Casos com hesitação, fronteira de sentido, redução e homógrafo. Uma pausa intencional ou variante válida não cria dívida. |
| P1-06 | P1-04 P1-05 | Rodar o candidato em paralelo, sem efeito no histórico. | Paridade Python/Kotlin em referências permitidas. Em divergência, comparar alinhamento e motivo antes de alterar pesos ou limites. |
| P1-07 | P1-02 P1-06 | Avaliar uma vez no piloto reservado por som e modalidade. | Publicar tabela AND-07, intervalos, abstenções e desacordos. Sem amostra suficiente a função continua educativa. |
| P1-08 | P1-07 | Conectar apenas correções aprovadas à aula, relatório, treino auditivo e revisão. | Uma pista por tentativa, exemplo verificado e transferência para frase nova. Rollback restaura o avaliador anterior sem recalcular histórico. |

## Matriz fonética e pedagógica

| Alvo | Contraste ou frase | Verificação |
|---|---|---|
| Vogais | ship/sheep, bed/bad | Separar duração de qualidade acústica e velocidade |
| Consoantes | think/this, hat/rat, sing/sin | Cobrir início, meio e fim quando aplicável. Aceitar variantes regionais inteligíveis |
| Estrutura silábica | school, stopped, next week | Testar vogal de apoio, encontros, coda e soltura fraca |
| Fala encadeada | pick it up, want to, did you | Comparar pausa indevida com pausa entre duas ideias |
| Tônica | ho-TEL, TA-ble, CI-ne-ma, RE-cord/to re-CORD | Última, penúltima, antepenúltima e classe gramatical. Marcar oxítona, paroxítona e proparoxítona como analogia em português |
| Foco | I asked for **two** tickets / I asked for two **tickets** | Ensinar contraste com exemplo auditivamente validado. Aceitar foco diferente se o contexto permitir |

Conferir [PronunciationAssessor](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/speech/PronunciationAssessor.kt), [LinksHeard](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/speech/LinksHeard.kt), StrongSyllable, SentencePlan, SoundDiagnosis, EarTraining e [Study](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/data/Study.kt). Calibrar confiança por som, qualidade do trecho e cobertura de alinhamento. Manter o melhor candidato em sombra até a decisão humana. A validade na leitura não autoriza correção na conversa livre.

Seguir o [piloto original](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/piloto-pt-br.md). No mínimo dez adultos no exame, três regiões, 200 trechos e 100 de ajuste de outras quatro pessoas. Leitura e fala livre separadas. Guardar somente no disco local protegido, apagar mediante pedido ou até 90 dias após relatório. Proibido usar essas gravações no treino, no GitHub ou no Colab. Se faltarem dados autorizados para especialização, fechar apenas a infraestrutura e listar as famílias pendentes.
