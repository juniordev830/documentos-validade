# Arquitetura — Documentos e Validade

## Implementação atual

A aplicação é uma CLI Kotlin/JVM. Processa cadastros TSV no disco, acompanha vencimentos e gera calendários iCalendar. Não tem servidor, banco, interface gráfica nem integração com contas de calendário.

| Responsabilidade | Onde está | O que faz |
| --- | --- | --- |
| Entrada e comandos | [Main.kt](Main.kt) · `main`, `executeCommand` | Interpreta argumentos, escolhe o fluxo e encaminha resultados ou erros. |
| Domínio | [Main.kt](Main.kt) · `Document`, `validateCollection`, `listDocuments` | Valida os campos e a chave de cadastro, classifica vencimentos e filtra consultas. |
| Persistência local | [Main.kt](Main.kt) · `readDocuments`, `saveDocuments` | Limita a leitura, confere metadados do arquivo antes e depois, valida UTF-8 e estrutura TSV; alterações são escritas em temporário no mesmo diretório. |
| Exportação | [Main.kt](Main.kt) · `renderCalendar`, `foldIcsLine` | Gera .ics com datas de dia inteiro, identificadores estáveis, texto escapado e dobra de linhas por octetos. |
| Validação automatizada | [Tests.kt](Tests.kt), [CI](.github/workflows/ci.yml) | Exercita regras e comandos com dados fictícios, sem contas ou serviços externos. |

O [mapa do README](README.md#arquitetura-e-fluxo-do-cadastro) mostra como as partes se conectam. A listagem `--sem-identificacao` projeta validade, dias restantes e status após filtros e paginação, mantendo uma linha por documento. O relatório diário TSV usa a mesma seleção de `listDocuments`, agrega os resultados por validade e emite contagens, sem valores de identificação. O relatório mensal agrupa por YearMonth e situação após os mesmos filtros, sem dias individuais. Consultas e simulações de remoção ou renovação não regravam o cadastro; implantação móvel não é requisito para usar o executável.

## Proposta histórica, fora da versão atual

Kotlin, Jetpack Compose, Room e iCalendar foram propostos para uma organização móvel de documentos, vencimentos e lembretes. A CLI já permite cadastrar títulos e validades, acompanhar vencimentos e exportar eventos; Compose e Room não foram implementados. Uma eventual versão móvel deverá definir separadamente persistência, migração, notificações e privacidade, com demonstrações e testes próprios.

## Como verificar

Use o [guia de validação](docs/GUIA_DE_VALIDACAO.md) com um TSV fictício. A compilação e a suíte CLI são aplicáveis à implementação atual; importar um .ics em um leitor concreto é uma verificação separada.


## Transação em arquivo local

`executeCommand` separa consulta de mutação. A remoção ou renovação simulada usa `previewEdit` para aplicar as mesmas restrições de caminho, transformação e serialização da edição real aos dados lidos, sem adquirir a trava ou publicar; é uma verificação pontual, não uma reserva. `editDocuments` mantém o lock
lateral durante leitura, validação, transformação e escrita. A identidade da
transação é o caminho do cadastro; processos que editam outros nomes ou não
usam o mesmo lock não são cobertos. O editor reserva os nomes laterais, exige trava vazia e recusa aliases físicos em provedores Unix com contagem de links; novos locks POSIX têm modo 0600. Antes de publicar uma edição, o programa compara os bytes originais (ou a ausência inicial) para rejeitar mudanças externas detectadas. Essa conferência não é atômica com a troca. A leitura também confere identidade, tamanho e datas observáveis antes/depois da coleta, inclusive ctime em Unix; não garante captura transacional. O diretório deve permanecer sob controle do usuário. `replaceLocalFile` prepara e sincroniza
um temporário no destino; em seguida, cria o nome novo sem sobrescrever ou
substitui atomicamente quando a operação foi autorizada. A substituição recusa destinos com múltiplos links físicos quando o provedor informa a contagem Unix. O calendário é
renderizado integralmente antes de qualquer gravação e usa UTC apenas no
`DTSTAMP`; vencimentos continuam datas civis. No modo `--somente-datas`, após aplicar os filtros, o renderizador projeta somente as datas distintas em eventos genéricos, sem campos privados nem alarmes; os UIDs usam um domínio de chaves separado. O design mantém dois arquivos
Kotlin compiláveis diretamente e não exige framework ou serviço.

A camada de entrada/saída verifica o indicador de falha do PrintStream em stdout, sem repetir mutações já executadas.
