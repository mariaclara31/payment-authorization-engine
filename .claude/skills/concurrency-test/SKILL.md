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
4. **Mensagem de falha com placar.** Toda asserção recebe uma string `summary` com todos os contadores, o estado final e a primeira exceção inesperada (`firstUnexpected`, guardada numa `ConcurrentLinkedQueue<Throwable>`). Contar a exceção sem guardar qual foi deixa a falha sem diagnóstico.
5. **Asserções de invariante**, nesta ordem: completou no tempo; `unexpectedCount == 0`; soma das categorias == total de threads; contagem de sucessos; estado final; registros persistidos.

## Quando o teste faz commit

Threads reais usam conexões próprias e não enxergam dados não commitados. Por isso o teste precisa commitar o setup.

- **Deve** usar `@CommittingPostgresDataJdbcTest`, sozinha. Ela desliga a transação do teste e faz `TRUNCATE` de todas as tabelas depois de cada método.
- **Não** combine `@PostgresDataJdbcTest` com `@Transactional(propagation = NOT_SUPPORTED)` na classe. O `@DataJdbcTest` traz o próprio `@Transactional`, e na classe vence o que for declarado primeiro. Um erro de ordem faz as threads não enxergarem os dados (`AccountNotFoundException` em todas).
- **Não** use `@DirtiesContext` para isolamento. O PostgreSQL é um container único, compartilhado por todos os contextos. Descartar o contexto não apaga o banco.
- **Não** confie na ordem de execução para isolamento.

Histórico: com H2 em memória, o `@DirtiesContext` isolava porque o banco morria com o contexto. A migração para PostgreSQL com Testcontainers tornou essa regra inválida.

## Critério de aceite

- A classe compila sem warnings novos.
- `mvn -q test -Dtest=<NomeDaClasse>` passa 10 vezes seguidas, sem falha.
- Uma falha, se ocorrer, mostra o placar completo na mensagem.
- Se o teste faz commit, usa `@CommittingPostgresDataJdbcTest` e explica no Javadoc por que precisa commitar.

## Referência

`TransactionServiceConcurrencyTest` e `IdempotencyConcurrencyTest` seguem este padrão. O contrato das anotações é protegido por `TestAnnotationContractTest`.
