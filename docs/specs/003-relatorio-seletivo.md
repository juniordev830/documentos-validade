# Filtrar o relatório de vencimentos

- `relatorio DATA ARQUIVO` aceita `--categoria NOME` e `--atencao`, combináveis entre si e com `--dias N`, com a mesma seleção de `listar`.
- Total, contagem por situação e por categoria refletem apenas a seleção. Sem resultados, todas as situações e o total são zero, sem categorias.
- Sem os novos filtros, a saída permanece idêntica; opções exclusivas de exportação continuam inválidas. A consulta não escreve no TSV.


## Formato diário de planejamento

- `relatorio ... --formato diario-tsv` produz quatro colunas TSV com validade,
  dias restantes, status e quantidade. Cada data selecionada aparece uma vez,
  em ordem crescente, com a contagem positiva dos documentos daquela validade.
- Aplica os mesmos filtros e regras temporais antes do agrupamento; valida todo
  o cadastro mesmo que um registro inválido esteja fora dos filtros.
- Seleção vazia produz somente cabeçalho. Não preenche datas sem registros nem
  exporta títulos, categorias ou notas. Não recebe paginação. Datas e contagens
  ainda são sensíveis; não é anonimização.
- Os formatos anteriores permanecem compatíveis; o cadastro não é modificado.
- O teste CLI verifica fronteiras, filtros, contagens, omissão de valores,
  rejeição de argumentos/entrada inválida e preservação dos bytes. A distribuição
  local também executa a consulta sem depender do clone.
