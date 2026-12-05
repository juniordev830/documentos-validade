# 001: exportação seletiva de calendário

## Objetivo

Exportar apenas o grupo e o período necessários e, por opção, não levar
as notas do TSV para o aplicativo de calendário.

## Aceitação

- `calendario` aceita os mesmos filtros de categoria, atenção e janela de
  dias de `listar`. Com os mesmos filtros, os documentos são os mesmos.
- `--sem-notas` omite a descrição formada pelas notas, sem retirar os
  lembretes solicitados. Os títulos e as categorias ainda aparecem: isto
  não é anonimização. A opção é exclusiva de `calendario`.
- Saídas sem opções permanecem iguais, inclusive a sintaxe antiga.
  Filtro vazio produz calendário válido sem eventos e não altera o TSV.
- Teste automatizado verifica os eventos e um processo real da CLI
  confere o arquivo gerado e preserva a entrada.
