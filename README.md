# Documentos e Validade

[English quick start](README.en.md)

**Navegação** · [Funcionalidades](#funcionalidades) · [Requisitos e compilação](#requisitos-e-compilação) · [Comandos](#comandos) · [Código e estudo](docs/ENGENHARIA_REVERSA.md)

Ferramenta de linha de comando em Kotlin para cadastrar documentos, acompanhar vencimentos e exportar lembretes para calendários compatíveis com iCalendar (RFC 5545).

## Funcionalidades

- Cadastro, alteração e remoção de documentos em arquivo TSV, com gravação temporária e substituição atômica quando suportada.
- Importação compatível com o formato original de duas colunas (titulo/validade).
- Formato estendido com categoria, notas e antecedência do lembrete.
- Listagem ordenada com dias restantes e situação: VENCIDO, VENCE_HOJE, PROXIMO e EM_DIA.
- Relatório por categoria e por situação, com janela configurável de vencimentos próximos.
- Calendário .ics com identificadores estáveis, escape de texto, CRLF, dobra de linhas UTF-8 e alarmes opcionais.
- Validação de datas, tamanho de campos, caracteres de controle, duplicações e limite de arquivo.

## Arquitetura e fluxo do cadastro

```mermaid
flowchart TD
    subgraph MAPA["Cadastro local · Main.kt"]
        CLI("Comandos<br/>executeCommand")
        TSV("Cadastro TSV<br/>examples/documentos.tsv")
        Read("Caminho válido, leitura limitada e UTF-8<br/>checkedPath / readTsvBytes / parseDocuments")
        Edit("Edição sob bloqueio e conferência dos dados<br/>editDocuments")
        Query("Filtros e totais<br/>listDocuments / buildReport")
        ICS("Eventos iCalendar<br/>renderCalendar")
        Save("Caminho válido, destino sem aliases e troca atômica<br/>checkedPath / replaceLocalFile")
        CLI -->|"consulta"| Read
        CLI -->|"simula"| Preview("Prévia sem escrita<br/>previewEdit + serializeDocuments")
        CLI -->|"altera"| Edit
        TSV -->|"fornece dados"| Read
        Edit -->|"lê sob bloqueio"| Read
        Read -->|"classifica"| Query
        Preview -->|"valida caminho e lê"| Read
        Query -->|"seleciona eventos"| ICS
        Query -->|"lista normal ou sem identificação"| Listing("TSV de consulta<br/>validade / dias / status")
        Query -->|"agrupa datas e conta"| Daily("TSV diário<br/>validade / dias / status / quantidade")
        Query -->|"agrupa mês e status"| Monthly("TSV mensal<br/>mês / total / contagens por status")
        Edit -->|"valida, compara versão e grava"| Save
        ICS -.->|"saída em arquivo"| Save
    end
    classDef input fill:#DCECFB,stroke:#587B9A,color:#172C42
    classDef domain fill:#FBE8D7,stroke:#A07146,color:#462D1A
    classDef data fill:#DDF2E6,stroke:#498467,color:#193B2C
    classDef output fill:#F7DFE8,stroke:#9B6280,color:#43243A
    class CLI,TSV input
    class Read,Save data
    class Edit,Query,Preview domain
    class ICS,Listing,Daily,Monthly output
    style MAPA fill:#e4e8fb,stroke:#9b8cba,color:#232642
    linkStyle default stroke:#51466e,stroke-width:2px
```

Fontes do mapa: [CLI e regras locais](Main.kt), [cadastro TSV fictício](examples/documentos.tsv)
e [verificações do projeto](Tests.kt). O lock cobre toda a mutação, inclusive
a publicação; exportar um calendário não edita o cadastro.

O [código Kotlin](Main.kt) executa os comandos sobre um TSV local; ao
cadastrar o primeiro documento, pode partir de um cadastro vazio. A
consulta não modifica o cadastro. O calendário é gerado no terminal ou
em um arquivo separado: os lembretes dependem de importá-lo em um
aplicativo de calendário. A [arquitetura](ARQUITETURA.md) separa a CLI atual da proposta móvel
com Compose e Room, que não é requisito do projeto.

## Requisitos e compilação

JDK 17+ e compilador Kotlin 2.1.0. A validação local desta edição usou JDK 17 e 21; não foi feita em todas as versões. Na raiz do projeto:

~~~sh
kotlinc Main.kt Tests.kt -no-reflect -include-runtime -d app.jar
java -jar app.jar --self-test
java -jar app.jar --help
# Verifique um backup TSV sem exibir títulos, categorias ou notas.
java -jar app.jar validar examples/documentos.tsv
~~~

A suíte automatizada executa verificações de validação, importação, persistência, comandos, classificações, relatório e iCalendar. O workflow em .github/workflows/ci.yml também valida os comandos reais contra examples/documentos.tsv.

### Candidato de distribuição local (validação)

Com Python 3, Kotlin 2.1.0, JDK 17 ou 21 disponíveis no PATH, execute:

```sh
python3 scripts/build_candidate.py build/candidato
(cd build/candidato && sha256sum -c SHA256SUMS)
java -jar build/candidato/app.jar --self-test
```

Crie antes o diretório pai `build/` (por exemplo, `mkdir -p build`).
`KOTLINC` pode apontar para o compilador instalado. O script não baixa
dependências, não publica e não sobrescreve pastas existentes. Produz JAR
autônomo, guia bilíngue, exemplo fictício, metadados, hashes e avisos do runtime.
Use a distribuição oficial Kotlin 2.1.0 com os arquivos de licença intactos.
A receita exclui o runtime de reflexão, desnecessário à CLI. Veja o
[inventário de terceiros](docs/THIRD_PARTY.md). Execute
`python3 tests/test_candidate.py -v` para reconstruir duas vezes no mesmo
ambiente e verificar igualdade de bytes, integridade e execução independente
do clone. Isso não promete igualdade entre diferentes JDKs ou plataformas.

O candidato é exclusivamente de validação local; a [licença do projeto](#testes-e-contribuição)
ainda exige decisão do proprietário, e a revisão final dos direitos e
da segurança é necessária antes de uma publicação comercial. O pacote Agensi é distinto.

## Comandos

O comando `validar` verifica todo o TSV local sem alterar o arquivo e mostra
apenas a quantidade de documentos válidos. Um cadastro com apenas o cabeçalho
retorna zero; arquivo ausente ou inválido é erro.

~~~sh
# Mantém o comando original da primeira versão
java -jar app.jar 2026-11-08 examples/documentos.tsv > validade.ics

# Exportação explícita
java -jar app.jar calendario 2026-11-08 examples/documentos.tsv --saida validade.ics
java -jar app.jar calendario 2026-11-08 examples/documentos.tsv --categoria "Geral" --atencao --dias 60 --sem-notas --saida validade-selecionada.ics

# Consultar vencimentos e relatórios (janela padrão: 30 dias)
java -jar app.jar listar 2026-11-08 examples/documentos.tsv
java -jar app.jar listar 2026-11-08 examples/documentos.tsv --dias 60
java -jar app.jar listar 2026-11-08 examples/documentos.tsv --categoria "Geral" --atencao --dias 60
java -jar app.jar relatorio 2026-11-08 examples/documentos.tsv
java -jar app.jar relatorio 2026-11-08 examples/documentos.tsv --categoria "Geral" --atencao --dias 60
~~~

Antes de excluir, acrescente `--simular` ao comando `remover`. A
simulação verifica o título, a validade e o limite em bytes do TSV que
resultaria da remoção, sem gravar nem criar a trava. Um cadastro legado
pode crescer ao passar para cinco colunas; a prévia recusa o resultado se
ultrapassar 2 MB. Se o alvo não existir, retorna erro como a remoção normal.
A prévia recusa nomes reservados à trava e aliases físicos quando a contagem
Unix está disponível; não reserva a alteração nem verifica permissões de escrita. Rode
de novo sem a opção apenas para efetivar a exclusão.

### Experimentar a edição sem tocar nos seus dados

Em Bash, execute na raiz do clone depois de compilar. O exemplo cria um
cadastro fictício em um diretório novo, preservando o TSV de exemplo e
qualquer cadastro existente.

~~~sh
(
  set -e
  demo="$(mktemp -d)"
  registro="$demo/documentos.tsv"
  java -jar app.jar adicionar "$registro" "Documento fictício" 2027-01-15 "Pessoal" "Renovar" 30
  java -jar app.jar atualizar "$registro" "Documento fictício" 2027-01-15 "Documento fictício" 2027-02-01 "Pessoal" "Renovado" 30
  java -jar app.jar listar 2027-02-01 "$registro"
  java -jar app.jar remover "$registro" "Documento fictício" 2027-02-01 --simular
  java -jar app.jar remover "$registro" "Documento fictício" 2027-02-01
  java -jar app.jar validar "$registro"
)
~~~

A listagem deve mostrar o documento com validade em `2027-02-01` e status
`VENCE_HOJE`. Após a remoção, a validação deve informar zero documentos.
Em `atualizar`, o primeiro par título/data identifica o registro atual;
o segundo fornece os novos valores.

Na listagem, `--categoria NOME` procura uma categoria exata sem distinguir maiúsculas de minúsculas. `--atencao` mostra vencidos, vencimentos na data de consulta e os próximos dentro de `--dias` (30 por padrão). Os filtros podem ser combinados em qualquer ordem e não alteram o TSV.

Use `--lembrete-ativo` em `listar`, `relatorio` ou `calendario` para ver
documentos cujo período de lembrete individual já começou. Ele inclui do
primeiro dia do lembrete até o vencimento, ambos inclusive; exclui documentos
vencidos e os que têm antecedência zero (sem alarme). A janela geral
`--dias` ainda controla a classificação. Se combinar com `--atencao`,
o documento precisa atender aos dois filtros. A consulta não envia lembretes.

~~~sh
java -jar app.jar adicionar exemplo-lembretes.tsv "Documento fictício" 2027-01-10 "Equipe" "" 10
java -jar app.jar listar 2026-12-31 exemplo-lembretes.tsv --lembrete-ativo
~~~

Use `--validade-entre INÍCIO FIM`, nos comandos `listar`, `relatorio` e
`calendario`, para selecionar vencimentos em um período. As duas datas
(`AAAA-MM-DD`) são incluídas e podem ser iguais. A data de consulta
continua definindo o status e o lembrete, independentemente do período.

`listar`, `relatorio` e `calendario` aceitam `--status vencido|vence-hoje|proximo|em-dia`
para selecionar uma situação exata. A situação usa a data de referência do
comando e a janela de `--dias`; outros filtros continuam sendo aplicados em
conjunto. A exportação e os formatos de saída não mudam.

```sh
java -jar app.jar listar 2026-11-08 examples/documentos.tsv --validade-entre 2026-11-01 2026-11-30
```

Em `listar`, use `--limite N` para ver a primeira página, ou adicione
`--pagina N` (começando em 1). A paginação é aplicada após todos os filtros
e a ordenação por validade e título. Uma página além do resultado mantém
apenas o cabeçalho TSV; sem essas opções, a lista continua completa.

Para compartilhar uma lista sem títulos ou categorias, use:

```bash
java -jar app.jar listar 2026-12-31 examples/documentos.tsv --status proximo --sem-identificacao
```

O resultado é TSV de consulta com `validade`, `dias_restantes` e `status`.
Os filtros e a paginação continuam iguais e o cadastro não é alterado. Há uma
linha por documento, portanto datas e quantidades continuam potencialmente
sensíveis. Para divulgar exclusivamente contagens, use o relatório agregado.

O comando `relatorio` aceita os mesmos filtros de `listar`. Os totais por
situação e categoria refletem apenas os documentos selecionados. Categorias
que diferem só por maiúsculas e minúsculas, como `Pessoal` e `PESSOAL`, somam
em uma linha, com a grafia do primeiro documento dessa categoria na ordem de
listagem (validade, depois título). O TSV não é modificado.

Use `relatorio ... --sem-categorias` para compartilhar apenas contagens por
situação, sem nomes de categorias, títulos nem notas. Os filtros continuam
valendo; sem essa opção, a divisão por categoria permanece no relatório.

A exportação explícita com `calendario` aceita os mesmos filtros de
`listar`. Use `--sem-notas` para omitir as notas do .ics mantendo os
lembretes. Títulos e categorias continuam no arquivo; confira-os antes
de compartilhar. Para um calendário de datas sem identificação dos documentos, use
`calendario 2026-12-31 examples/documentos.tsv --status proximo --somente-datas`.
Os filtros são aplicados primeiro; a saída agrupa cada data em um único evento
de dia inteiro chamado Vencimento, com UID estável derivado só da data (distinto
dos UIDs de documentos). Não exporta títulos, categorias, notas, quantidade de
documentos ou alarmes individuais. As datas em si podem revelar informações;
não trate o arquivo como anonimização absoluta. Sem opções, a exportação continua completa e
compatível com o comando antigo. A data de referência do calendário deve ter
ano de 0001 a 9999, assim como as referências de listagem, relatórios e os
limites do filtro por validade. Todas exigem exatamente AAAA-MM-DD, sem sinal
ou ano com mais de quatro dígitos. Datas cadastradas continuam limitadas a
1900–9998. Entradas inválidas são recusadas sem substituir um arquivo existente. Veja a
[especificação](docs/specs/001-calendario-seletivo.md).

Prefira `--saida destino.ics` a redirecionar a saída com `>` quando quiser
preservar uma exportação anterior se o TSV estiver inválido. O programa só
substitui o arquivo depois de preparar a exportação inteira e não permite usar
o TSV como destino. Veja os [critérios da gravação](docs/specs/002-gravar-calendario-local.md).

Para **adiar a validade sem redigitar os dados do documento**, use `renovar`.
Informe o título e a validade atual para identificar o registro. O comando
preserva a grafia original, a categoria, as notas e a antecedência do lembrete.
A nova validade precisa ser posterior à atual. Se já existir um documento com
o mesmo título na nova data, o cadastro permanece intacto. Para corrigir uma
data para trás ou mudar outros campos, use `atualizar`.

Acrescente `--simular` ao final de `renovar` para verificar antecipadamente
a identidade atual, a nova data, duplicatas e o limite em bytes do cadastro
resultante, sem criar uma trava nem modificar o TSV. A simulação valida um
retrato dos dados e as restrições do caminho de edição (nome reservado e aliases
físicos quando verificáveis); não reserva a alteração nem garante permissões de escrita.
A execução real verifica tudo novamente sob bloqueio.

Para experimentar a renovação e conferir o lembrete sem tocar no cadastro
habitual, execute na raiz do clone em Bash:

~~~sh
(
  set -e
  demo="$(mktemp -d)"
  trap 'rm -rf -- "$demo"' EXIT
  registro="$demo/documentos.tsv"
  java -jar app.jar adicionar "$registro" "Documento fictício" 2027-01-15 "Pessoal" "Renovar" 30
  java -jar app.jar renovar "$registro" "Documento fictício" 2027-01-15 2028-01-15 --simular
  java -jar app.jar renovar "$registro" "Documento fictício" 2027-01-15 2028-01-15
  java -jar app.jar listar 2028-01-15 "$registro"
  java -jar app.jar calendario 2028-01-15 "$registro" --sem-notas --saida "$demo/validade.ics"
  grep -E '^(DTSTART;VALUE=DATE|TRIGGER):' "$demo/validade.ics"
)
~~~

A listagem mostra `Documento fictício` na categoria `Pessoal` com validade
`2028-01-15` e status `VENCE_HOJE`. O calendário usa
`DTSTART;VALUE=DATE:20280115` e mantém o alarme de 30 dias
(`TRIGGER:-P30D`). A opção `--sem-notas` não exporta a nota do cadastro.
O cadastro e o calendário do exemplo são descartados ao sair.

**Importante:** os comandos de edição modificam o TSV informado. Faça backup dos dados reais antes de editar. As datas são ISO 8601 (AAAA-MM-DD). Os argumentos de texto com espaços devem ser colocados entre aspas.

### Identificadores dos eventos

Documentos com `|` no título ou na categoria recebem agora identificadores
distintos, sem misturar campos. Se você já importou um calendário com esses
documentos, o aplicativo de calendário pode mostrar o evento antigo e o novo.
Os identificadores dos demais documentos não mudam. Filtrar a exportação ou
omitir notas não muda os identificadores dos eventos selecionados.

## Formato de arquivo

Formato legado:

~~~tsv
titulo	validade
CNH	2027-01-15
~~~

Formato estendido:

~~~tsv
titulo	validade	categoria	notas	lembrete_dias
CNH	2027-01-15	Pessoal	Renovar	30
~~~

Títulos são únicos por combinação de nome (ignorando maiúsculas/minúsculas) e validade. Caracteres de controle, incluindo tabulação, e separadores Unicode de linha/parágrafo (U+2028 e U+2029) são rejeitados nos campos de texto. Isso mantém cada registro TSV em uma única linha também para leitores que reconhecem esses separadores. Controles explícitos de direção bidirecional (U+061C, U+200E/U+200F, U+202A–U+202E e U+2066–U+2069) também são recusados para evitar reorganizar visualmente datas, estados ou rótulos. Títulos e categorias exigem pelo menos uma letra, número, símbolo ou pontuação; marcas combinantes isoladas e caracteres de formato sozinhos não formam um rótulo. Notas opcionais mantêm seu conteúdo. Letras de escrita da direita para a esquerda e emojis com ZWJ continuam aceitos. Cadastros antigos contendo tais caracteres são rejeitados com diagnóstico da linha; não são reescritos automaticamente. Limites: título 80 caracteres, categoria 40, notas 200, antecedência 0–365 dias e até 10.000 registros.

`lembrete_dias` deve ser um inteiro de 0 a 365 no formato estendido.
Um valor que não pode ser interpretado como inteiro é indicado pela
linha e pelo campo, sem mostrar o conteúdo da célula. Linhas em branco no
arquivo e documentos duplicados também indicam o número da linha, contando
o cabeçalho como linha 1. Para duplicatas, o erro informa também a linha da
primeira ocorrência, sem imprimir o título.

## Organização

- Main.kt: regras de negócio, leitura/gravação TSV, CLI e geração iCalendar.
- Tests.kt: testes de regressão sem dependências adicionais.
- examples/documentos.tsv: dados fictícios para experimentar os comandos.
- .github/workflows/ci.yml: compilação, testes e validação de integração.

Não envia notificações, não acessa calendários e não transmite dados pela rede. O calendário exportado pode ser importado manualmente no aplicativo de preferência. Consulte a [arquitetura](ARQUITETURA.md) para distinguir a implementação atual das ideias futuras.

Licença: ainda não definida.

Linhas vazias dentro de um TSV agora são tratadas como entrada malformada em vez de ignoradas silenciosamente; a quebra final de linha e catálogos vazios continuam válidos. Na gravação, destinos que já são links simbólicos são recusados para evitar substituições inesperadas do arquivo de registro.

## Código e roteiro de estudo

Qual é a diferença entre informar uma data de vencimento e criar uma notificação no calendário do usuário? O [guia de engenharia reversa](docs/ENGENHARIA_REVERSA.md) reúne o mapa dos módulos e uma pergunta técnica baseada no projeto.

Mantido por [João Junior](https://github.com/juniordev830).


## Diagnóstico de linhas inválidas

Use `java -jar app.jar validar cadastro.tsv --diagnosticos` para encontrar a
primeira falha de cada linha em uma única consulta, sem exibir títulos,
categorias, notas ou valores inválidos. Consulte o
[contrato de saída](docs/GUIA_DE_VALIDACAO.md#corrigir-várias-linhas-antes-de-tentar-novamente)
antes de automatizar o comando: problemas de linha dão código 2 com uma
tabela TSV; falhas globais saem em stderr.

## Integridade e privacidade

- Componentes intermediários do caminho devem ser diretórios existentes, inclusive antes de `..`. A normalização não transforma um caminho inválido em outro cadastro ou destino; a operação falha sem alterar os arquivos.

- Antes e depois da leitura, a CLI confere tamanho, identidade e datas do arquivo quando fornecidos pelo sistema (também ctime em Unix). Entradas acima de 2 MB são recusadas antes da coleta e a leitura permanece limitada. Se uma alteração detectável ocorrer, a operação falha antes de usar os dados; releia e tente novamente. Isso não constitui uma captura transacional: mantenha o cadastro e o diretório sob controle, sem editores ou sincronização simultâneos.

- Os quatro comandos de edição mantêm um bloqueio exclusivo, do início da leitura à troca do arquivo, em `.<nome>.documentos.lock`, ao lado do TSV. Esse arquivo auxiliar fica no disco para que processos diferentes usem o mesmo bloqueio; não o exclua durante operações. O bloqueio é cooperativo: editores externos ou versões antigas não participam. Antes da publicação, as edições conferem novamente os bytes lidos (ou a ausência inicial do arquivo), recusando uma alteração externa detectada. A comparação e a troca não são uma operação indivisível; não edite simultaneamente por fora da CLI.
- Nas edições, nomes reservados ao bloqueio não podem ser usados como cadastro. Quando o sistema fornece a contagem de links Unix, a CLI recusa cadastros e travas com múltiplos vínculos físicos, evitando que a troca atômica deixe outro nome com dados antigos. A pré-verificação recusa aliases reais; se uma troca atômica concorrente expuser momentaneamente o inode retirado com zero vínculos, a decisão definitiva de identidade aguarda o bloqueio e exige um único vínculo novamente. A trava deve estar vazia; novas travas são criadas com modo 0600 em sistemas POSIX. Consultas continuam somente leitura. Em outros sistemas, use um único nome de arquivo e permissões locais privadas.
- A edição valida e grava em um temporário no mesmo diretório, sincroniza o conteúdo, e só então troca o nome de forma atômica. Sem suporte do sistema de arquivos, falha sem aplicar a edição. Não há garantia contra perda de energia nem para diretórios compartilhados com pessoas não confiáveis.
- `calendario --saida` cria um novo `.ics`: para substituir deliberadamente, acrescente `--sobrescrever`. A criação exige suporte a hard links no destino; a substituição exige troca atômica. Não use um vínculo ou o próprio cadastro como destino. Assim como nas edições, a substituição do calendário recusa destinos com múltiplos vínculos físicos quando a contagem Unix está disponível; remova o alias deliberadamente ou escolha um novo nome.
- Consultas e `remover --simular` ou `renovar --simular` não gravam o TSV. Use `relatorio --sem-categorias` para totais sem títulos, notas ou categorias. `calendario --sem-notas` omite notas, mas conserva títulos e categorias. O CLI não envia dados ou alertas pela rede.
- O calendário usa eventos de dia inteiro, fim exclusivo e horário de criação em UTC. Importe-o em um aplicativo para usar os lembretes. A conformidade estrutural foi validada com um analisador independente; Google Calendar, Outlook e Apple Calendar não foram testados.

## Testes e contribuição

Execute `java -jar app.jar --self-test` e `python3 tests/test_cli.py app.jar -v` antes de propor mudanças. Os testes usam cadastros fictícios e incluem entradas no limite, concorrência de processos e preservação do TSV; veja [guia de validação](docs/GUIA_DE_VALIDACAO.md) e [orientações de contribuição](CONTRIBUTING.md). Erros de uso, validação e operação saem com código 2; sucesso com 0. Não envie cadastros reais em issues ou PRs. Consulte a [política de segurança](SECURITY.md).

Não há arquivo de licença declarado neste repositório. O acesso público não constitui licença explícita de distribuição comercial.

## Desempenho observado

No cenário sintético de 10.000 documentos, a mediana aquecida foi 7,193 ms
para ler e validar, e 62,867 ms para renderizar o calendário em memória.
Veja a [tabela completa e o comando reproduzível](docs/DESEMPENHO.md).

### Relatório em JSON, CSV, Markdown ou TSV diário/mensal

Acrescente `--formato json`, `--formato csv` ou `--formato markdown` ao comando `relatorio`. Os três formatos são agregados: mostram a data de referência, a janela e as contagens sem títulos, categorias ou notas. Os filtros já existentes continuam válidos; para consultar documentos individuais, use `listar`. Sem `--formato`, o texto anterior permanece igual.

Para planejar a carga de renovações por dia sem compartilhar títulos, categorias
ou notas, use:

```sh
java -jar app.jar relatorio 2026-12-31 examples/documentos.tsv --dias 30 --atencao --formato diario-tsv
```

O resultado TSV tem cabeçalho `validade	dias_restantes	status	quantidade`
(colunas separadas por TAB). Há uma linha por data de validade distinta da
seleção, em ordem crescente, com contagem inteira; datas sem documentos não
aparecem. A janela e o status são calculados a partir da mesma data de referência
e os filtros são combinados antes do agrupamento, inclusive `--lembrete-ativo`.
Se a seleção estiver vazia, retorna somente o cabeçalho. O cadastro inteiro é
validado e permanece intacto. Esse formato não mostra categorias, mesmo sem
`--sem-categorias`; não aceita paginação, reservada a `listar`. Datas e contagens
podem ser sensíveis e não garantem anonimização.

Para planejar carga mensal sem expor dias individuais, use:

```sh
java -jar app.jar relatorio 2026-12-31 examples/documentos.tsv --dias 30 --formato mensal-tsv
```

O TSV mensal contém as colunas `mes`, `total`, `vencidos`, `vencem_hoje`,
`proximos` e `em_dia`. Cada linha representa um mês civil (AAAA-MM) em ordem
cronológica, com a soma dos quatro estados igual ao total. Filtros e janela
são aplicados antes da agregação; meses sem registros não aparecem. O relatório
valida o TSV inteiro, não altera o cadastro e não revela títulos, categorias,
notas nem datas individuais. A seleção vazia retorna apenas o cabeçalho.
Mesmo contagens mensais podem ser sensíveis.

Para triagem automatizada, `validar ARQUIVO.tsv --diagnosticos-json` devolve linha, situação e motivo, sem copiar valores. `DATA_NAO_IDENTIFICADA` indica validade vazia; `DADOS_INCONSISTENTES`, outros erros. Código 2 com JSON indica linhas que precisam de revisão; erros gerais continuam no stderr. O cadastro TSV nunca é alterado.

A CLI verifica falhas de escrita em stdout e retorna código 2, em vez de confirmar sucesso sem emitir o relatório. Se uma confirmação falhar após uma alteração ou exportação em arquivo, os dados já podem estar gravados: confira o cadastro ou o destino antes de repetir.
