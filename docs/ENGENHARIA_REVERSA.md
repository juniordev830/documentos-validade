# Engenharia reversa e estudo — Documentos e Validade

## Objetivo e fluxo

Controle de vencimentos e exportação iCalendar. Main.kt adapta entradas de terminal ao cadastro e às saídas de calendário; `readTsvBytes` limita e confere a estabilidade observável da leitura. Tests.kt cobre validação, operações TSV, consultas, relatórios e iCalendar.

**Tecnologias identificadas** · Kotlin.

**Revisão inicial deste guia** · `ccd1f924a2fd`. Para o fluxo atual, consulte a [arquitetura](../ARQUITETURA.md).

## Mapa do código

| Caminho | Papel de leitura | Símbolos selecionados |
| --- | --- | --- |
| [Main.kt](../Main.kt) | Implementação | `executeCommand`, `readDocuments`, `readTsvBytes`, `tsvFingerprint`, `listDocuments`, `renderCalendar`, `saveDocuments` |
| [Tests.kt](../Tests.kt) | Implementação | `assertThat`, `assertEquals`, `assertFails`, `fixture`, `testValidation`, `testTsv`, `testMutations`, `testStatusAndReport`, `testCalendar` |

## Configuração e referências

Referências existentes: [ARQUITETURA.md](../ARQUITETURA.md), [docs/GUIA_DE_VALIDACAO.md](GUIA_DE_VALIDACAO.md).

## Roteiro de estudo e desenvolvimento

1. Comece pelo fluxo descrito acima e localize seus pontos de entrada no mapa. Acompanhe uma entrada válida até a transformação ou a resposta.
2. Abra um teste relacionado ao fluxo e descreva qual regra ele protege. Compare o tratamento esperado para entradas válidas, inválidas e nos limites.
3. Ao adicionar uma regra, determine qual módulo controla o dado e cubra o caso nesse nível. Em seguida, confira o efeito no comando e na saída do terminal.

**Pergunta de entrevista**

Qual é a diferença entre informar uma data de vencimento e criar uma notificação no calendário do usuário?

## Testes versionados

Arquivos para começar a leitura dos cenários de teste: [Tests.kt](../Tests.kt).

Os comandos e versões de runtime usados no CI ficam em [.github/workflows/ci.yml](../.github/workflows/ci.yml).

[Voltar ao README](../README.md).
