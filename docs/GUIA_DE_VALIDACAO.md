# Guia técnico — Documentos e Validade

## Validar mudanças

Use JDK 17+ e Kotlin 2.1.0 ou compatível. A partir da raiz:

```sh
kotlinc Main.kt Tests.kt -no-reflect -include-runtime -d app.jar
java -jar app.jar --self-test
java -jar app.jar validar examples/documentos.tsv
java -jar app.jar listar 2026-11-08 examples/documentos.tsv
java -jar app.jar relatorio 2026-11-08 examples/documentos.tsv --sem-categorias
java -jar app.jar relatorio 2026-11-08 examples/documentos.tsv --formato diario-tsv
```

O [CI](../.github/workflows/ci.yml) também exercita o .ics e a compatibilidade da CLI. A presença de um teste no repositório não comprova que ele passou; registre o comando e o resultado da execução no PR.

## Cenários de regressão

- **Validação:** catálogo vazio com cabeçalho, data impossível, texto com controle ou separadores U+2028/U+2029, UTF-8 inválido, duplicatas e limite de arquivo. Títulos e categorias compostos apenas de marcas combinantes, espaços ou caracteres de formato devem ser recusados antes de consulta ou alteração; notas opcionais e Unicode gráfico legítimo são preservados. Não use cadastros reais.
- **Estabilidade da leitura:** a suíte Kotlin reproduz substituição do arquivo (quando a identidade está disponível), edição de mesmo tamanho, truncamento, crescimento e exclusão durante a coleta, sem alterar o dado produzido externamente; entradas maiores que 2 MB falham antes da leitura. A suíte CLI verifica diretórios, FIFO onde disponível e arquivos acima do limite, sem substituir o calendário anterior. A conferência de metadados não substitui uma captura transacional.
- **Somente leitura:** `validar`, `listar`, `relatorio`, `remover --simular` e `renovar ... --simular` não devem regravar o TSV. Use uma cópia temporária e compare os bytes antes e depois.
- **Alteração:** efetue cadastro, renovação e remoção numa cópia; confira o cabeçalho e valide novamente. Um comando inválido deve deixar o cadastro anterior intacto.
- **Calendário:** confira eventos de dia inteiro, escape, CRLF e notas omitidas quando solicitado. A importação num leitor real é uma verificação manual separada; comportamento de notificações depende do leitor.

## Critérios de revisão

- [ ] Código, exemplos e documentação refletem o mesmo comportamento.
- [ ] Casos de fronteira têm teste ou roteiro objetivo.
- [ ] Arquivos privados e calendários gerados não entram no versionamento.
- [ ] PR e checks são revisados antes de integração.

[Voltar ao README](../README.md) · [Arquitetura](../ARQUITETURA.md)


## Integração com processos reais

```sh
python3 tests/test_cli.py app.jar -v
```

A suíte inicia JVMs independentes sobre um cadastro fictício, confere o
resultado de cada escrita e valida a contagem e os títulos preservados.
Também compara os cinco registros da demonstração, verifica o SHA-256
inalterado durante consultas, testa links e sobrescrita e cobre 9.999,
10.000 e 10.001 documentos e 1.999.999, 2.000.000 e 2.000.001 bytes.
Sem dados reais, data de referência do teste fixada em 2026-12-31.
A suíte Kotlin também cobre a observação transitória de zero vínculos físicos antes
do lock durante troca atômica concorrente: o check sob lock continua exigindo
exatamente um vínculo; aliases reais são recusados em ambas as etapas.

## Corrigir várias linhas antes de tentar novamente

```sh
java -jar app.jar validar cadastro.tsv --diagnosticos
```

O modo é opcional e não abre o cadastro para escrita. Com cabeçalho
reconhecível, imprime um TSV com colunas `linha` e `problema`, sem os
valores. Os números incluem a linha do cabeçalho. Aponta a primeira falha de
cada linha, inclusive duplicatas de registros válidos. Se houver alguma,
retorna código 2 **com o diagnóstico em stdout**. Em um arquivo válido, sai
com 0 e emite apenas o cabeçalho. Erros globais (caminho, UTF-8 inválido,
cabeçalho, limites) interrompem antes da varredura, com erro em stderr.
Sem a opção, `validar` mantém o comportamento e a contagem anteriores.
