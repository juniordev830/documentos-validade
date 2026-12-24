# Contribuição / Contributing

Use uma branch a partir da `main`, com alterações independentes e um objetivo por commit. No PR, explique o efeito, os comandos executados e os riscos de compatibilidade. Não inclua cadastros reais, arquivos .ics pessoais, JARs de teste nem dados comerciais privados.

```sh
kotlinc Main.kt Tests.kt -no-reflect -include-runtime -d app.jar
java -jar app.jar --self-test
python3 tests/test_cli.py app.jar -v
```

Use datas explícitas e arquivos temporários nos testes. Mantenha os dois cabeçalhos TSV e os comandos legados; quando mudar um contrato, descreva a migração. Não presuma autorização para publicar uma versão ou alterar a licença.

Use a topic branch and focused commits. Run the same Kotlin and command-line suites locally and include results, compatibility notes and synthetic fixtures in the PR. Do not commit generated binaries, private commercial material or real records.
