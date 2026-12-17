# Gravar uma exportação de calendário localmente

Redirecionar a saída do terminal pode truncar um calendário anterior antes
de o programa detectar um TSV inválido. A opção de saída torna a gravação
responsabilidade do exportador.

## Critérios de aceitação

- `calendario DATA origem.tsv --saida destino.ics` mantém CRLF e os filtros
  existentes, grava no diretório de destino e imprime confirmação, não o ICS.
- O conteúdo é montado e validado antes de escrever; falhas de leitura,
  validação ou preparação não truncam uma exportação anterior.
- O destino deve terminar em `.ics`. Recusa o arquivo de origem ou um
  apontamento para ele, links simbólicos no destino e diretórios inexistentes.
  Opções ausentes, repetidas ou usadas em outro comando falham normalmente.
- Sem a opção, inclusive no formato legado, a saída ICS segue no terminal.
  A operação é local; não importa eventos nem sincroniza calendários.


## Contrato de proteção contra sobrescrita

Um nome novo é obrigatório por padrão. Para substituir calendário existente,
combine `--saida` e `--sobrescrever`. Origem e destino não podem apontar ao
mesmo arquivo. A falha de validação ou falta de suporte ao método de gravação
não autoriza alternativa não atômica. Links simbólicos são rejeitados. Use
um diretório local sob controle do operador.
