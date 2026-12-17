# Desempenho: linha de base da CLI em revisão

Medição com Kotlin 2.1.0, OpenJDK 21.0.13.1, Linux x86-64 e JIT aquecida.
JVM com `-Xms32m -Xmx256m`; 4 aquecimentos e mediana de 9 chamadas por fase,
mesmo processo. Cadastro artificial em disco local; não mede inicialização
da JVM, E/S de exportação nem uma máquina Android. Os cenários são medidos
separadamente: ler já inclui validar, e relatório/renderização incluem trabalho
interno próprio. Não some as colunas. Resultados em milissegundos.

| Documentos | Bytes na entrada | Ler/validar | Classificar | Ordenar | Relatório | Renderizar ICS |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 626 | 0,651 | 0,007 | 0,006 | 0,205 | 0,753 |
| 100 | 5.999 | 1,561 | 0,047 | 0,093 | 0,543 | 1,052 |
| 1.000 | 60.608 | 2,404 | 0,115 | 0,318 | 0,996 | 6,296 |
| 5.000 | 307.317 | 7,523 | 0,451 | 1,031 | 3,697 | 19,738 |
| 10.000 | 615.706 | 7,193 | 0,270 | 2,108 | 4,324 | 62,867 |

Pico de memória residente: **328.064 KiB**, global para a JVM do benchmark,
não tamanho do heap por operação. O volume, a JIT e a coleta de lixo podem
produzir valores não monotônicos em medições curtas. Renderização do ICS foi
a etapa mais demorada no maior cenário. Não houve comparação A/B suficiente
para alegar ganho de performance. Os testes de integração validam separadamente
os limites de 10.000 entradas e 2.000.000 bytes.

```sh
kotlinc Main.kt Tests.kt -include-runtime -d app.jar
kotlinc -cp app.jar tests/Benchmark.kt -d benchmark.jar
java -Xms32m -Xmx256m -cp app.jar:benchmark.jar BenchmarkKt
```

Em Windows, o separador de classpath é ponto e vírgula. Os números acima
não são uma garantia de latência nem de consumo de memória em outros ambientes.
