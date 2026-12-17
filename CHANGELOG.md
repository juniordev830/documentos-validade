# Alterações

## Em revisão

- Serializa edições da CLI sobre um mesmo cadastro com bloqueio lateral persistente.
- Recusa caminhos simbólicos e sobrescrita acidental de calendários; `--sobrescrever` opta pela substituição.
- Usa a data real de geração UTC em `DTSTAMP`, mantendo datas de dia inteiro, UIDs estáveis e formato legado.
- Adiciona `--help` e regressões em processos reais, limites, privacidade e preservação de arquivos.
- Documentação PT/EN separa a CLI existente de uma possível aplicação Android.
