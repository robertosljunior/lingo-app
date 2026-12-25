# O que sai do celular, o que fica e de quem é cada parte

Conferido no código em 24/12/2026, commit 7e1c59a, e de novo na 0.5.0-beta. Vale para o app Android; o PWA tem as próprias regras. Quem muda rede, permissão, gravação ou pacote atualiza esta página no mesmo PR.

## O que sai

| Quando | Para onde | O que vai |
|---|---|---|
| O app baixa os modelos | `github.com` e `huggingface.co`, endereços fixos em `models.json` | o pedido do arquivo. O servidor vê o endereço de rede, como em qualquer visita. Os dois entregam os arquivos por servidores de distribuição próprios. O app se apresenta só como “Android”, sem modelo nem versão |
| O dono toca em “Enviar o registro” | o app que ele escolher | modelo do celular, versão, memória, falhas e notas técnicas. Nada do que foi dito ou escrito |
| O dono faz uma cópia de segurança | o lugar que ele escolher | o perfil inteiro: **nome, frases ditas, notas e histórico**. Sem gravações |

Não há conta, anúncio, estatística, serviço de falhas nem nuvem. O backup automático do Android está desligado, também na troca de aparelho. O único lugar do código que abre uma conexão é `ModelStore.kt`. Depois de baixar, tudo funciona em modo avião; é assim que os celulares virtuais testam.

## O que fica

| O quê | Onde | Por quanto tempo |
|---|---|---|
| Perfis, frases, notas, aulas, revisões | banco no espaço do app | até apagar o perfil |
| Gravações da fala | pasta do app, uma chave por perfil | 30 dias; desligar a chave apaga as que existem |
| Imagem da câmera | da câmera direto para a tela | nunca é guardada |
| Falas dos personagens | memória | até fechar o app |
| Registro técnico | pasta do app: as quatro últimas vezes, até 300 mil letras cada | até o app ser aberto mais quatro vezes |
| Falhas | pasta do app, até doze | até tocar em “Apagar os registros” |

| Permissão | Para quê | Sem ela |
|---|---|---|
| Internet, estado da rede | baixar modelos, e só pelo Wi-Fi se o dono não disser o contrário | o app usa o que já tem |
| Microfone | ouvir o aluno | não há ligação falada |
| Câmera | o aluno se ver na ligação | ligação sem câmera |
| Serviço e aviso de download | baixar com a tela apagada | o download para com o app |

## O que a 0.5 muda

- Vozes novas e Qwen são pacotes baixados por toque, dos mesmos dois lugares. Nenhuma permissão nova.
- O texto da conversa é falado no próprio celular. Nenhuma frase vai para um servidor de voz.
- Nada do aluno serve para treinar, escolher voz ou adivinhar sentimento. A intenção de um personagem vem da cena.
- Na escuta às cegas guarda-se a escolha, não a voz nem o nome de quem escutou. A página é privada, do dono do app, e só tem vozes sintéticas.
- O nome do aluno é dito como em casa. A forma de escrever isso para a voz é calculada no celular e fica só num arquivo temporário do app.

## O que vai para as máquinas de teste

GitHub Actions e Colab recebem só gravações públicas, vozes sintéticas e o código. Nunca gravação, conversa, nome ou cópia da família. O repositório é público: nada disso entra nele, nem em issue ou PR. Pesos e áudios ficam fora do Git, salvo redes pequenas do próprio app, com sha256.

## Licenças desta rodada

A lista completa do que está no app é [android/LICENCAS.md](../../android/LICENCAS.md). Abaixo, o que esta rodada trouxe. As licenças foram lidas nas páginas de origem em 24/12/2026.

| Parte | Licença | Situação |
|---|---|---|
| Phonon 31M, pesos e vozes ([gradium/phonon-31m-en](https://huggingface.co/gradium/phonon-31m-en), convertido em [onnx-community](https://huggingface.co/onnx-community/phonon-31m-en-ONNX)) | Apache-2.0. Os irmãos de 40M são CC BY-NC: não usar | pacote opcional |
| [Qwen3-TTS 0.6B Base](https://huggingface.co/Qwen/Qwen3-TTS-12Hz-0.6B-Base) e a [conversão para ONNX](https://huggingface.co/Yofardev/qwen3-tts-0.6b-base-onnx) | Apache-2.0 | pacote opcional, só por Opções |
| [BiRefNet lite](https://huggingface.co/onnx-community/BiRefNet_lite-ONNX), que recorta as pessoas | MIT | só no laboratório |
| [LaMa](https://huggingface.co/Carve/LaMa-ONNX), que completa a parede | Apache-2.0 | só no laboratório |
| Pontos do rosto, do LivePortrait | MIT | só no laboratório |
| Marcas de tempo do LibriSpeech, para a rede da sílaba forte | CC BY 4.0 | só no treino |

O Pocket TTS, que faz as vozes de Grace e Marcus, proíbe imitar a voz de alguém sem consentimento. As duas vêm de gravações da VCTK, feitas para isso, e não representam ninguém conhecido.

As licenças de possíveis dados de treino estão na [V05-32](evidence/V05-32.md).
