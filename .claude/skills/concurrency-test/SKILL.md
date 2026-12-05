---
name: concurrency-test
description: Escreve ou revisa testes de concorrência com threads reais, latches e contagem de resultados. Use quando a tarefa envolver disparar requisições simultâneas contra o banco ou o serviço.
---

# Teste de concorrência

## Quando usar

Tarefas que exigem N threads disputando o mesmo recurso (uma conta, uma chave de idempotência) e verificando um invariante ao final: saldo não negativo, um único efeito, contagem exata de sucessos.

## Padrão obrigatório

1. **Pistola de largada.** `readyLatch` (N countDowns, um por thread) e `startLatch` (1 countDown). Cada thread faz `readyLatch.countDown()` e depois `startLatch.await()`. O teste só libera com `startLatch.countDown()` após `readyLatch.await()`.
2. **Fim com timeout.** `doneLatch.await(15, TimeUnit.SECONDS)`. Nunca esperar sem limite.
3. **Contadores atômicos por categoria**: `successCount`, `conflictCount` (`OptimisticLockingFailureException`), `insufficientBalanceCount` (quando aplicável) e `unexpectedCount` (`RuntimeException` genérica). Nenhuma exceção pode vazar silenciosamente.
4. **Mensagem de falha com placar.** Toda asserção recebe uma string `summary` com todos os contadores e o estado final. Sem isso, falhas não são diagnosticáveis.
5. **Asserções de invariante**, nesta ordem: completou no tempo; `unexpectedCount == 0`; soma das categorias == total de threads; contagem de sucessos; estado final; registros persistidos.

## Quando o teste faz commit

Se o teste usa `@Transactional(propagation = Propagation.NOT_SUPPORTED)` para que as threads enxerguem os dados, então:

- **Deve** declarar `@DirtiesContext`, porque os dados commitados não são revertidos pelo `@DataJdbcTest`.
- **Deve** explicar isso no Javadoc da classe. A justificativa é persistência entre testes, não concorrência entre threads.
- **Não** confie na ordem de execução para isolamento.

Verificação feita: uma cópia de `TransactionServiceConcurrencyTest` sem `@DirtiesContext` passou em duas execuções da suíte completa, sem falhas. Isso não prova que a anotação é dispensável, só que a ordem atual dos testes não expõe o vazamento. A regra continua valendo como contrato de isolamento.

## Critério de aceite

- A classe compila sem warnings novos.
- `mvn -q test -Dtest=<NomeDaClasse>` passa 10 vezes seguidas, sem falha.
- Uma falha, se ocorrer, mostra o placar completo na mensagem.
- Se o teste faz commit, `@DirtiesContext` e a justificativa no Javadoc estão presentes.

## Referência

`TransactionServiceConcurrencyTest` e `IdempotencyConcurrencyTest` seguem este padrão.
