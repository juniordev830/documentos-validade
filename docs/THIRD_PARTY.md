# Avisos do runtime / Runtime notices

O candidato local inclui somente a biblioteca padrão JVM Kotlin 2.1.0,
embarcada pelo compilador com `-no-reflect -include-runtime`.
O JDK permanece instalado separadamente; compilador, kotlin-reflect,
JDK e demais dependências do compilador não são distribuídos no candidato.

Fonte: [distribuição oficial 2.1.0](https://github.com/JetBrains/kotlin/releases/tag/v2.1.0).
O CI verifica o ZIP do compilador pelo SHA-256
`b6698d5728ad8f9edcdd01617d638073191d8a03139cc538a391b4e3759ad297`.
O script exige a stdlib e os textos originais da mesma distribuição,
verifica seus hashes e compara as 941 entradas de runtime presentes no
JAR com a stdlib original, byte a byte. O compilador omite metadados
de manifesto, módulos Kotlin e JPMS; o JAR gerado não contém o runtime de reflexão.

| Componente / Component | Origem / Origin | Licença / License |
| --- | --- | --- |
| Kotlin stdlib JVM 2.1.0 | JetBrains s.r.o. e contribuidores, copyright 2010–2024 | Apache 2.0 |
| Derivações nas coleções | GWT, Google Inc., 2007–08 | Apache 2.0 |
| Derivações unsigned | Guava Authors, 2011 | Apache 2.0 |
| Derivações matemáticas JVM | Boost special math functions, Eric Ford e Hubert Holin, 2001 | Boost Software License 1.0 |

Os arquivos `KOTLIN-LICENSE.txt`, `KOTLIN-COPYRIGHT.txt`,
`KOTLIN-NOTICE.txt` e `KOTLIN-BOOST-LICENSE.txt` vêm, sem alterações, de
`license/` no ZIP oficial; GWT e Guava usam o mesmo texto Apache 2.0.
A origem dessas derivações consta no
[inventário oficial da versão](https://github.com/JetBrains/kotlin/blob/v2.1.0/license/README.md).
O aviso NOTICE do compilador é mantido integralmente, embora o compilador
não esteja incluído. Conserve esses avisos e THIRD_PARTY.md ao copiar o candidato.

This inventory and its accompanying notices refer solely to the bundled
third-party Java/Kotlin runtime, not the authored application. They are not
a license grant for this project. Its owner has not declared a project
license, and commercial distribution remains pending an explicit decision
and final rights/security review. No JAR or notice is uploaded by the build script.
The Agensi skill is a distinct package and is not covered by this inventory.
