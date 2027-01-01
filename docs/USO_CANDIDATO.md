# Documentos e Validade — candidato de validação local

Não é uma publicação ou autorização de distribuição. O projeto ainda não
declara licença própria. Consulte THIRD_PARTY.md e preserve os textos
KOTLIN-*.txt, que se aplicam ao runtime embarcado, não à aplicação.
A distribuição comercial requer decisão do proprietário e revisão final.

## Executar / Run locally

JDK ou runtime Java 17/21, sem compilador Kotlin ou acesso à internet.
Confira todos os arquivos de SHA256SUMS, por exemplo com
`sha256sum -c SHA256SUMS` em Linux, antes de usar. BUILD.json registra hashes
dos fontes e versões das ferramentas; não é assinatura digital nem prova
de autoria. Se o manifesto estiver ausente, não use a pasta incompleta.

From this folder, verify checksums, then run:

```sh
java -jar app.jar --self-test
java -jar app.jar --help
java -jar app.jar validar documentos-exemplo.tsv
java -jar app.jar relatorio 2026-11-08 documentos-exemplo.tsv --sem-categorias
java -jar app.jar relatorio 2026-11-08 documentos-exemplo.tsv --formato diario-tsv
java -jar app.jar relatorio 2026-11-08 documentos-exemplo.tsv --formato mensal-tsv
java -jar app.jar calendario 2026-11-08 documentos-exemplo.tsv --sem-notas --saida exemplo.ics
```

O exemplo é fictício. Crie cópias e backups do seu TSV em diretório local
confiável; consultas não alteram o cadastro. O relatório diário omite títulos, categorias e notas, mas datas e contagens ainda podem ser sensíveis. O relatório mensal omite também os dias individuais. Alterações detectáveis entre
a inspeção e o final da leitura são recusadas; mantenha o arquivo estável
antes de tentar novamente. Comandos de edição requerem
permissão para gravação, bloqueio e substituição atômica. Não remova o
arquivo de bloqueio durante operação. A exportação não informa nem envia
lembretes: importe o calendário no leitor escolhido. Títulos e categorias
podem aparecer mesmo sem notas. Não há criptografia, sincronização,
telemetria, serviço remoto ou garantia de compatibilidade com calendários
específicos. Código 0: sucesso; 2: uso/entrada/operação inválida.

For private records, keep local backups, review exported titles and
categories, and use a trusted directory. No calendar client or AI agent
compatibility is implied. This candidate is not the commercial Agensi skill.

Falha ao escrever stdout devolve código 2. Uma gravação anterior à confirmação pode já ter sido concluída; confira o cadastro ou o destino antes de repetir.
