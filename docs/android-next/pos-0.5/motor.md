# Como a conversa decide e ganha voz

[Voltar ao P3](P3-conversa.md) · [Casos](cenarios.tsv)

## Uma situação, três conversas

| Situação | Resposta audível | Direção |
|---|---|---|
| Beto termina “Let's start with one store.” | Ana diz “Good call, Beto. We could try the smallest one first.” | Aprovação curta, pausa leve e uma contribuição própria |
| Beto ainda está explicando o custo | Ana murmura “Mm-hmm.” Beto continua | Escuta discreta, sem tomar partido |
| Ana entra antes da hora com “But what about…” | Beto diz “Let me finish this thought, Ana, then it's your turn.” Ana recua. Ele termina “We'd only need one team. Ana, go ahead.” Ana retoma “What about weekend coverage?” | Firmeza breve, queda de intensidade e olhar para Ana. Evitar repetir o começo já ouvido |
| Ana prefere outro caminho | “I see your point. I'm worried one store won't tell us enough.” | Discordância específica, sem riso |
| Um amigo conta que levou o bolo à festa errada | Risada curta. “Oh no! Did they at least share it?” | Riso só depois de confirmada a brincadeira |
| O grupo comemora uma conquista | “Nice, nice! You got it!” | Mais energia. Riso comemorativo opcional se o tema permitir |
| A reunião chega a uma decisão | “Okay, next item. Who owns the pilot?” | Neutro, curto. Lembrar a decisão da loja |
| O aluno precisa de tempo | “Take your time. Want a hint?” | Aguardar. Mostrar também “Mais tempo” e “Pular” |
| O aluno já respondeu duas vezes sem indicar a decisão, em simulação sob pressão | “I'm still not following. Be direct. Do we go ahead or not?” | Firme, em pausa confirmada, uma vez por item. Aceitar esclarecimento, saída ou nova tentativa |

## Contrato proposto

Um coordenador puro em Kotlin recebe fatos e eventos tipados. O aplicativo fornece relógio, áudio, interfaces e persistência. O modelo livre pode sugerir texto. O coordenador controla quem recebe permissão de falar.

- Entrada por oportunidade · sessão e geração, IDs de turno, participante, destinatário, origem, posição audível em ms, quem fala, fim provável, modo, ajuda, fato confirmado, risco de encobrir palavra, pendência e capacidades do motor. Sem deduzir emoção, personalidade ou competência do aluno pela voz ou rosto.
- Saída · ação, locutor, alvo, ID da ideia, intenção, intensidade, janela de início, duração máxima, prioridade, chave de cancelamento e motivo. Ação de silêncio é válida. Mapear a Cue, Join, Intent e Line somente após verificar a geração e a janela novamente.
- Idempotência · uma decisão por sessão, geração, turno e oportunidade. Uma única fonte de verdade para roteiro, resposta livre e reações. Cancelar também o preenchimento de espera se uma fala substantiva já estiver pronta.
- Fato · autor, proposição estruturada, objeto, polaridade, estado proposto/aceito/recusado, turno de origem e validade. Só consolidar a parte efetivamente ouvida. Um “aham” não aprova o orçamento.

Exemplo de saída para um retorno de escuta entre personagens. Os tempos são fictícios e relativos ao áudio de Beto.

```json
{
  "schema": 1, "generation": 3, "turn": "t7", "opportunity": 2,
  "action": "listen", "speaker": "ana", "target": "beto",
  "floorBefore": "beto", "floorAfter": "beto", "idea": "pilot_1",
  "intent": "PLAIN", "strength": 0.2, "earliestMs": 1850,
  "latestMs": 2050, "maxDurationMs": 330, "reason": "safe_clause_gap"
}
```

## Posse da palavra

| Estado e evento | Decisão | Invariante |
|---|---|---|
| Livre, pergunta dirigida | Reservar a vez do destinatário | Não convocar dois ao mesmo tempo |
| Falando, pausa interna segura | Escolher escuta discreta, gesto ou silêncio | Ouvinte não assume a vez |
| Fim confirmado | Resolver primeiro promessa, depois pergunta, continuação ou convite ao aluno | Não completar por cima da última palavra |
| Dois personagens disputam | Se o primeiro já concluiu, ceder. Caso contrário, guardar a ideia do segundo, pedir um instante e concluir uma oração | Uma reparação por colisão. Impedir réplica em cadeia |
| Passagem de palavra | Consumir o compromisso ao conceder a vez. Se o convidado recusar, liberar | Expirar na troca de assunto, saída ou fim |
| Aluno pede a palavra | Interromper canais, preservar início capturado e ouvir | Pedido explícito supera qualquer compromisso. Se o tema continuar, retomar a pendência depois |
| Pausa, saída ou mudança de perfil | Invalidar geração, cancelar filas e limpar expressão | Nenhum evento antigo toca depois |

Prioridade proposta em empate · parar/pausar, aluno, proteção didática, promessa, pergunta direta, roteiro necessário, reação opcional. Rodar com semente fixa nos testes. Variar apenas entre candidatos relevantes. Começar com no máximo uma reação incidental por turno, intervalo global de 8 s, sem a mesma gravação nas últimas cinco reações e convite ao aluno após duas contribuições substantivas consecutivas do grupo. Reparações não consomem convite. Em falta de candidato, ouvir. Ajustar esses valores em desenvolvimento e congelar antes do exame.

## Modos e memória

- **Casual** permite cumplicidade, humor e objeção leve. Ana pode explorar detalhes e Beto resumir. Inverter esses papéis no teste. A personalidade altera preferências, nunca muda fatos.
- **Reunião** usa pauta, responsável, pendências e decisão. Após silêncio além da espera adaptada ao nível, oferecer ajuda uma vez. Avançar com confirmação ou regra de tempo aceita antes da simulação. Marcar item pendente e permitir voltar.
- **Sob pressão** exige perfil adulto, adesão explícita e simulação identificada. Para cobrar objetividade, exigir duas respostas completas, inteligíveis e fora da pergunta, confiança suficiente e ausência de pedido de ajuda. Tempo sozinho nunca basta. Em dúvida, pedir esclarecimento. Sem humilhação, gritos ou ironia sobre o inglês. Sair imediatamente pelo controle de conforto.
- Guardar em RAM os últimos atos, posição de cada personagem, tópico, perguntas e promessas. Persistir entre sessões apenas fatos permitidos e confirmados pela pessoa, com origem, validade, perfil e personagem, usando Study.known e o mecanismo de esquecimento. Nada de ficção atribuída ao aluno. Ao reabrir, perguntar se a decisão continua válida. Não persistir inferências emocionais. Para criança, manter modo acolhedor e memória de cena temporária.

## Execução de áudio e rosto

1. Calcular janelas no áudio tocado. Proteger negações, números, nomes, sílaba ou palavra em estudo, legendas repetidas e correções. Sem alinhamento confiável, esperar o fim. Não esperar um sintetizador atrasado para encaixar um “hmm”.
2. Pré-carregar variantes pequenas por personagem. Testar reações de 150–450 ms e nível secundário inicialmente 9 dB abaixo da voz principal, com entrada e saída suaves e margem de pico. Medir inteligibilidade e saturação. Não acelerar artificialmente uma risada. Alternar timbre só com identidade aprovada.
3. Usar atuação autorizada do mesmo personagem primeiro. Testar fala expressiva só quando a capacidade for real. Combinar curva de energia, velocidade, pausa e entonação com direção de olhar e sorriso. Se indisponível, escolher fala neutra, aceno ou silêncio. A chave de cache distingue variante, motor, versão, idioma e estilo efetivamente aplicado. Nunca sintetizar instruções ou etiquetas.
4. Usar relógio por canal para boca e legenda. Fala de apoio não muda o enquadramento principal. Cancelar canais com rampa curta, limpar visemas e fechar boca. Interromper tarefas pendentes e descartar respostas tardias.
5. Respeitar a verificação de fones e a opção de interrupção. Manter botão manual no alto-falante. Distinguir “mm”, tosse, eco e fala sustentada. Se houver contaminação, excluir o trecho da avaliação e oferecer repetição sem perda. Não habilitar escuta simultânea em novas rotas antes de medir eco e perda de início de palavra.
6. Em Opções por perfil, separar conversa dinâmica, reações sonoras, sobreposição, interpretação vocal e intensidade da reunião. Novidades desligadas inicialmente. Pressão nunca herdada. Sem sobreposição, só respostas após o fim. Sem som de reação, admitir gesto. Sem dinâmica, voltar ao comportamento anterior, inclusive o que o roteiro original já contém. Qwen é independente.
