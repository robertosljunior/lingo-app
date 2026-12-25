# ADR 0003 — Voz nova vem em pacote opcional, e só quando alguém pede

**Data:** 24/12/2026 · **Situação:** aceito; em uso desde a 0.5.0-beta · **Tarefas:** V05-08, V05-11, V05-12

## Contexto

As vozes de hoje pesam 276 MB e são essenciais: sem elas o app não fala. Uma voz melhor pesa mais 161 MB
(Phonon inteiro), e a do Qwen muito mais. Quem está contente não deve baixar nada, e quem quer experimentar
precisa poder voltar.

O catálogo tem dois sinais. `required` diz se o app vive sem o pacote. `extra` marca um arquivo que o app
busca **sozinho** depois. Se todos os arquivos de um pacote novo forem `extra`, ele conta como pronto estando
vazio, e o app o baixa sem perguntar.

## Decisão

- Cada motor novo é um pacote à parte, com `required = false` e nenhum arquivo `extra`.
- O download começa por um toque, depois de mostrar tamanho, licença e espaço. Terminar de baixar não liga
  nada.
- Os endereços apontam para uma revisão fixa, com tamanho e SHA-256 de cada arquivo.
- As vozes novas valem para o celular inteiro; a do Qwen, para cada perfil. Os arquivos são do aparelho. Apagar o pacote avisa os outros perfis e volta
  todos à voz de sempre.
- Este projeto não publica nada para isso: os arquivos vêm de quem os fez.

## Alternativas

- *Trocar as vozes de hoje de uma vez.* Só depois que gente escolher às cegas, pessoa por pessoa.
- *Voz pela internet.* O app funciona sem rede e sem serviço pago.

## Consequências

- O conserto automático de arquivos não pode baixar um pacote que o aluno não pediu. É preciso testar isso.
- Se o endereço de fora sumir, quem já baixou continua; quem não baixou fica com a voz de hoje.
- Uma pessoa sem voz no motor novo (hoje Olivia, Rohan, Aoife, Isla, Arjun e Dorothy) continua com a dela, também em grupo.

## Como voltar atrás

Desligar a chave vale na frase seguinte. Apagar o pacote devolve o espaço.
