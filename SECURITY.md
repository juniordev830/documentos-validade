# Segurança e privacidade

Reporte vulnerabilidades privadamente ao mantenedor por um canal já autorizado; não cole cadastros, calendários, títulos, caminhos particulares ou credenciais em uma issue pública. Inclua versão, sistema e uma reprodução com dados fictícios.

## Modelo de uso

- Processe apenas cadastros explicitamente autorizados, em diretório local sob seu controle.
- UTF-8 estrito, até 2.000.000 bytes e 10.000 documentos. O programa valida colunas, datas, controles e separadores Unicode de linha/parágrafo (U+2028 e U+2029), duplicatas e lembretes. Controles explícitos de direção bidirecional (U+061C, U+200E/U+200F, U+202A–U+202E e U+2066–U+2069) são recusados sem ecoar os valores; não substituem cuidados na visualização de texto Unicode.
- A CLI recusa links simbólicos na entrada, saída e ancestrais. A inspeção de ancestrais não substitui isolamento de um diretório cujo conteúdo terceiros possam alterar.
- Edições recusam nomes reservados à trava, travas não vazias e múltiplos vínculos físicos quando a contagem Unix é disponível. A contagem de zero vínculos observada no cadastro antes da trava pode ser transitória durante troca atômica cooperativa; sob a trava a contagem deve ser exatamente um. Novas travas POSIX são privadas (0600); não alteramos permissões das travas preexistentes. Os cadastros permanecem em texto claro: use diretório privado e proteção de disco adequada; permissões Windows não foram validadas.
- A leitura recusa arquivos acima do limite antes de abrir e mudanças observáveis de identidade, tamanho ou datas entre a inspeção inicial e final. Nem todos os provedores informam identidade ou resolução temporal suficiente; não é proteção contra um escritor hostil nem uma captura atômica.
- Para edições concorrentes, todos os escritores devem usar a mesma versão e o mesmo caminho de cadastro. Não apague o arquivo de bloqueio lateral durante uso. Uma conferência do conteúdo original antes da publicação recusa mudanças externas detectadas, inclusive a criação ou remoção do cadastro; não elimina a janela entre a conferência e a troca. Faça backups antes de edições importantes.
- A substituição de calendários recusa múltiplos vínculos físicos quando a contagem Unix está disponível, evitando que dois nomes do mesmo arquivo passem a apontar para versões diferentes da exportação. Exportação inclui títulos e categorias; a opção `--sem-notas` só omite notas. Para totais sem identificação, use `relatorio --sem-categorias`. Importar um .ics em um serviço pode transferir seus dados para esse provedor.
- Arquivos em rede, sincronização concorrente por terceiros, falhas de energia e diferenças entre sistemas de arquivos não estão cobertos por promessa de integridade absoluta. Não há telemetria.

# Security in English

Use a maintainer-approved private channel and a synthetic reproducer. Avoid public disclosures containing personal records or calendar exports. Work in a trusted local directory, keep the shared lock file in place during use, use a count-only report for private registers, and inspect a calendar before sharing or importing it.
