# P0 · Voz natural e rostos em movimento

[Plano mestre](README.md) · [Protocolo e evidências](validacao.md)

O aluno precisa reconhecer o mesmo interlocutor em fala lenta, diálogo normal e chamada em grupo. Uma voz mais bonita que troca “can't” por “can” perde a comparação.

A [triagem](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-08.md) favoreceu Phonon em 31 de 39 decisões de três ouvintes da mesma casa. A [beta](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-41.md) oferece o pacote opcional para 14 de 20 personagens. Ainda faltam escuta independente e aparelho físico. O [exame de rostos](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-31.md) foi feito em imagens calculadas. Aproveitar as correções e testar o movimento real.

## Trabalho em ordem de dependência

| ID | Depende de | Entrega | Critério de conclusão |
|---|---|---|---|
| P0-01 | — | Fixar os commits de controle e candidato, APK, perfis sintéticos e equipamentos. Reconciliar PRs abertos e a beta. | Manifesto reproduzível com 0.4, 0.5 e alterações posteriores, hashes, opções, rotas, 20 fichas e lista de lacunas. |
| P0-02 | P0-01 | Instrumentar início, fila, primeiro som audível, fim, cancelamento, quadro e boca por participante. | Relógio monotônico, tempos frios/quentes separados e exportação sem texto, áudio ou nome. Testar retomada, troca de saída e ausência de marca temporal. |
| P0-03 | P0-01 | Reproduzir a comparação por voz com frases inéditas e balanceadas. | Comparar negativas, preços, datas, perguntas, nomes, sotaque, contrações e ritmo lento. Ouvir às cegas e publicar empates e falhas por voz. |
| P0-04 | P0-03 | Refinar a leitura por grupos de sentido, sílaba forte e ligação. | Mesma frase em três velocidades. Reter leitura neutra quando perder palavra, identidade ou foco. Excluir exemplos problemáticos via VoiceBlocks. |
| P0-05 | P0-02 P0-03 | Validar VoiceDesk, Phonon e a chave Qwen existente por perfil. | Desligado não baixa nem carrega. Cobrir falta de espaço, pacote inválido, modo avião, medição recusada, remoção e retorno à voz aprovada. |
| P0-06 | P0-02 | Conferir Actor, FaceMix e FaceView nos 20 rostos. | Gravar apenas avatares de teste. Examinar íris, piscadas, cabelo, acessórios, fundo, dentes, borda da boca e escuta. Isolar cada defeito por pessoa. |
| P0-07 | P0-06 | Sincronizar LipTrack e transições com o áudio efetivamente reproduzido. | Medir início, pausas, oclusão de /p b m/, fim, interrupção e retomada. Sem boca residual, salto de olhar ou movimento idêntico simultâneo. |
| P0-08 | P0-04 P0-05 P0-07 | Homologar por pessoa, motor e rota. | Matriz com decisão, motivo, memória, calor, bateria, atrasos e reversão testada. Bloqueios humanos ou físicos permanecem explícitos. |

## Onde mudar e como escolher

Seguir [Line](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/voice/Line.kt) → [VoiceDesk](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/speech/VoiceDesk.kt) → [Stage](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/talk/Stage.kt) → [LipTrack](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/talk/LipTrack.kt). Usar amostras tocadas descontando latência da saída, reiniciar a âncora após troca de dispositivo e interpolar a pose entre amostras. Reduzir a amplitude nos contornos instáveis. Permitir imagem estática por pessoa. Nunca atrasar som para esconder quadros perdidos.

Conservar as opções atuais. Phonon e Qwen têm habilitação, tamanho e elegibilidade próprios. O [Qwen local](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-15.md) fica em prévia nos aparelhos que não passam no teste. Validar custo com a conversa inteira e o reconhecedor carregado. A promoção segue [V05-02](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-02.md) e [validação](validacao.md). Reprovação de um personagem preserva sua voz anterior.

A direção emocional fica no P3. Neste ciclo só entra o que melhora clareza, continuidade da identidade e movimento neutro. Guardar pares de referência para que o P3 possa medir se a interpretação estragou a dicção.
