# Alterações

## Em revisão
- Relatório mensal TSV (`--formato mensal-tsv`) consolida contagens por mês e situação sem dias individuais ou identificação.
- Relatório diário em TSV (`--formato diario-tsv`) agrupa datas e quantidades após filtros, sem títulos, categorias ou notas.
- Lista datas, dias restantes e status sem títulos ou categorias com `listar --sem-identificacao`, preservando filtros, páginas e cadastro.
- Exporta calendário de datas distintas com `--somente-datas`, sem identificação dos documentos, contagens ou alarmes, preservando os filtros e o cadastro.
- Recusa componentes intermediários inexistentes ou não diretórios antes de normalizar caminhos.
- Evita falsa recusa de escritores cooperantes quando a pré-verificação observa zero vínculos no inode retirado por uma troca atômica; o check sob lock segue estrito.
- Rejeita alterações detectáveis durante a leitura TSV, verificando tamanho, identidade e datas antes/depois da coleta; arquivos acima do limite são recusados antes de abrir.
- Recusa controles explícitos de direção bidirecional em campos e filtros de categoria, preservando escrita RTL comum e cadastro original.

- Detecta falhas de escrita na saída e orienta verificar o cadastro antes de repetir alterações.

- As prévias de remoção e renovação recusam nomes reservados à trava e múltiplos vínculos físicos detectáveis, como a edição real, sem gravar nem criar travas.

- A remoção simulada verifica o tamanho serializado do cadastro resultante, inclusive quando um TSV legado cresce ao ser convertido para o formato estendido.

- Prévia de renovação com `--simular`, usando as mesmas regras de identidade, data, duplicatas e tamanho do TSV da edição real, sem criar arquivos.

- Recusa separadores Unicode de linha/parágrafo U+2028/U+2029 nos campos de texto, preservando linha TSV e diagnósticos sem valores privados.

- A substituição de calendários recusa destinos com aliases físicos em sistemas que fornecem a contagem Unix, preservando todos os nomes e dados anteriores.

- Recusa aliases físicos em edições quando a contagem Unix está disponível, reserva o nome da trava e cria novas travas POSIX privadas; testes de preservação e permissões.

- Elimina a reflexão Kotlin não utilizada do JAR e verifica a identidade da biblioteca padrão embarcada; o candidato local inclui avisos originais e inventário de terceiros, sem licenciar o código autoral.

- Receita local de candidato reproduzível com manifesto SHA-256, metadados, guia bilíngue e teste de execução fora do clone. Nenhuma publicação comercial.

- Serializa edições da CLI sobre um mesmo cadastro com bloqueio lateral persistente.
- Recusa caminhos simbólicos e sobrescrita acidental de calendários; `--sobrescrever` opta pela substituição.
- Usa a data real de geração UTC em `DTSTAMP`, mantendo datas de dia inteiro, UIDs estáveis e formato legado.
- Adiciona `--help` e regressões em processos reais, limites, privacidade e preservação de arquivos.
- Documentação PT/EN separa a CLI existente de uma possível aplicação Android.
