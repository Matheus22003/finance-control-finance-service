# Finance Control - Finance Service

[English](README.md) | **Português (Brasil)**

[![CI](https://github.com/Matheus22003/finance-control-finance-service/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Matheus22003/finance-control-finance-service/actions/workflows/ci.yml)

Microserviço responsável pelo domínio financeiro pessoal: receitas, despesas, categorias, recorrências, orçamentos, metas, conversões atômicas, resumos mensais, projeções e relatórios históricos. Ele é consumido somente pelo BFF dentro da arquitetura do Finance Control.

## Posição na arquitetura

Este serviço é interno: não emite nem valida JWT e não deve ser acessado por
clientes. O [`finance-control-bff`](https://github.com/Matheus22003/finance-control-bff)
é a única fachada pública; o banco deste domínio é isolado dos demais.

```mermaid
flowchart LR
    Clients[Web e mobile] -->|HTTPS /api/v1| BFF[BFF: autenticação e autorização]
    BFF -->|HTTP interno + identidade do usuário| Finance[Finance Service]
    BFF -->|HTTP interno| Debt[Debt Service]
    BFF --> BffDb[(PostgreSQL do BFF)]
    Finance --> FinanceDb[(PostgreSQL do Finance)]
    Debt --> DebtDb[(PostgreSQL do Debt)]
```

Cada serviço acessa somente o próprio banco. `X-Finance-Control-User-Id` é um
header interno de escopo do usuário, não uma credencial; a rede deve impedir
acesso direto de clientes a este serviço.

### Mapa do projeto

| Repositório | Papel |
|---|---|
| [`finance-control-frontend`](https://github.com/Matheus22003/finance-control-frontend) | Cliente web Angular |
| [`finance-control-mobile`](https://github.com/Matheus22003/finance-control-mobile) | Cliente nativo Expo |
| [`finance-control-bff`](https://github.com/Matheus22003/finance-control-bff) | API pública e agregação |
| `finance-control-finance-service` | Receitas, despesas, categorias, orçamento, recorrências, metas e projeções |
| [`finance-control-debt-service`](https://github.com/Matheus22003/finance-control-debt-service) | Pessoas, grupos, dívidas e pagamentos |
| [`finance-control-infra`](https://github.com/Matheus22003/finance-control-infra) | PostgreSQL, redes, Compose e deploy |
| [`finance-control-docs`](https://github.com/Matheus22003/finance-control-docs) | Contratos, arquitetura e operação |

Para executar o serviço integrado, use o Compose do repositório de infraestrutura;
para entender os contratos públicos, consulte `finance-control-docs`.

### Estado operacional atual (18/12/2026)

Na topologia atual de produção a custo zero, o Finance Service roda no ZimaOS com seu próprio banco PostgreSQL `17` local e isolado (`17.12`: `fc_finance`, sem porta `5432` exposta no host). O Neon permanece intacto apenas como reserva e não é o banco primário ativo. O serviço é consumido exclusivamente via BFF pelo cliente web Angular na Vercel e pelo APK Android interno `1.0.1` (`versionCode 6`, validado em Android em 18/12/2026).

## Stack

- Java `21`
- Spring Boot `4.0.3`
- Spring MVC
- Spring Data JPA com Hibernate
- PostgreSQL JDBC `42.7.10`
- Flyway `11.14.1`
- Spring Boot Actuator
- springdoc OpenAPI `3.0.3`
- Maven `3.9.12`
- Docker

## Endpoints

| Método | Caminho | Descrição |
|---|---|---|
| `GET` | `/health` | Estado da aplicação |
| `GET` | `/health/liveness` | Estado do processo no grupo de liveness do Actuator |
| `GET` | `/health/readiness` | Estado do grupo de readiness do Actuator |
| `GET` | `/api/v1/finance/incomes` | Lista receitas |
| `GET` | `/api/v1/finance/incomes/{id}` | Consulta uma receita |
| `GET` | `/api/v1/finance/incomes/{id}/goal-allocations` | Detalha as metas e os aportes que consomem a receita |
| `POST` | `/api/v1/finance/incomes` | Cria uma receita |
| `PUT` | `/api/v1/finance/incomes/{id}` | Atualiza uma receita |
| `DELETE` | `/api/v1/finance/incomes/{id}` | Exclui uma receita |
| `GET` | `/api/v1/finance/expenses` | Lista despesas |
| `GET` | `/api/v1/finance/expenses/{id}` | Consulta uma despesa |
| `POST` | `/api/v1/finance/expenses` | Cria uma despesa |
| `PUT` | `/api/v1/finance/expenses/{id}` | Atualiza uma despesa |
| `DELETE` | `/api/v1/finance/expenses/{id}` | Exclui uma despesa |
| `POST` | `/api/v1/finance/transactions/{id}/conversion` | Converte atomicamente uma receita em despesa ou vice-versa (gera novo ID e exclui a origem) |
| `GET` | `/api/v1/finance/recurring-transactions` | Lista regras recorrentes |
| `POST` | `/api/v1/finance/recurring-transactions` | Cria uma recorrência semanal, mensal ou anual |
| `PUT` | `/api/v1/finance/recurring-transactions/{id}` | Atualiza, pausa ou reativa uma recorrência |
| `DELETE` | `/api/v1/finance/recurring-transactions/{id}` | Exclui a regra e mantém ocorrências já geradas |
| `GET` | `/api/v1/finance/budgets?month=yyyy-MM` | Retorna orçamento e consumo por categoria |
| `PUT` | `/api/v1/finance/budgets/{category}?month=yyyy-MM` | Define o limite mensal da categoria |
| `DELETE` | `/api/v1/finance/budgets/{category}?month=yyyy-MM` | Remove o limite da categoria |
| `GET` | `/api/v1/finance/categories` | Lista categorias de despesa |
| `POST` | `/api/v1/finance/categories` | Cria uma categoria personalizada |
| `PUT` | `/api/v1/finance/categories/{id}` | Renomeia uma categoria personalizada |
| `DELETE` | `/api/v1/finance/categories/{id}` | Exclui uma categoria personalizada sem vínculos |
| `GET` | `/api/v1/finance/summary?month=yyyy-MM` | Calcula o resumo mensal |
| `GET` | `/api/v1/finance/trends?month=yyyy-MM&months=6` | Retorna a evolução de receitas, despesas e saldo de 2 a 12 meses |
| `GET` | `/api/v1/finance/reports/overview?from=yyyy-MM&to=yyyy-MM` | Retorna a análise financeira histórica de um período mensal (padrão de 6 meses terminando no mês atual em UTC) |
| `GET` | `/api/v1/finance/goals` | Lista as metas financeiras do usuário |
| `POST` | `/api/v1/finance/goals` | Cria uma meta financeira |
| `GET` | `/api/v1/finance/goals/{id}` | Consulta uma meta financeira |
| `PUT` | `/api/v1/finance/goals/{id}` | Atualiza nome, objetivo e prazo |
| `DELETE` | `/api/v1/finance/goals/{id}` | Exclui uma meta financeira |
| `GET` | `/api/v1/finance/goals/{goalId}/contributions` | Lista o histórico de aportes da meta |
| `POST` | `/api/v1/finance/goals/{goalId}/contributions` | Registra um aporte manual ou vinculado a uma receita e recalcula o progresso |
| `DELETE` | `/api/v1/finance/goals/{goalId}/contributions/{contributionId}` | Remove um aporte e recalcula o progresso |
| `GET` | `/api/v1/finance/projections/cash-flow?months=6` | Projeta de 1 a 12 meses usando lançamentos registrados e recorrências futuras |
| `GET` | `/openapi/v1.json` | Documento OpenAPI |
| `GET` | `/swagger` | Swagger UI |

O endpoint interno `DELETE /api/v1/internal/account-data` exclui receitas, despesas, recorrências, orçamentos e metas privadas do usuário do header interno.

`POST /api/v1/finance/transactions/{id}/conversion` executa dentro de uma única transação de banco: cria o registro de destino com um novo ID e remove a transação de origem. `category` é obrigatório quando `targetType` é `EXPENSE` e deve ser `null` quando `targetType` é `INCOME`. Os metadados da ocorrência recorrente são preservados sem alterar a regra recorrente, e os snapshots dos aportes de metas permanecem no ledger enquanto o banco limpa `sourceIncomeId`. `GET /api/v1/finance/reports/overview` aceita os parâmetros opcionais `from` e `to` no formato `yyyy-MM`, com janela padrão de 6 meses terminando no mês atual em UTC.

O parâmetro `month` é opcional. Quando omitido, resumo, tendência e orçamento usam o mês atual em UTC. A tendência termina no mês de referência e aceita de 2 a 12 meses consecutivos.

As listagens aceitam filtros inclusivos: `from` e `to` no formato `yyyy-MM-dd`; despesas também aceitam `category`. Regras recorrentes materializam ocorrências vencidas de forma idempotente ao serem criadas, ao consultar dados do usuário e diariamente às `00:05`.

O valor atual de uma meta é controlado pelo ledger de aportes. A criação aceita um saldo inicial; depois disso, alterações de progresso usam os endpoints de `contributions`, preservando data e observação de cada movimentação. Um aporte pode informar `sourceIncomeId`; o serviço valida que a receita pertence ao mesmo usuário e grava um snapshot da descrição, valor e data para manter a rastreabilidade mesmo se a receita for alterada ou removida posteriormente.

Receitas retornam `goalAllocatedAmount` e `goalAvailableAmount`. A soma dos aportes vinculados nunca pode ultrapassar o valor da receita, inclusive em requisições concorrentes, e a receita não pode ser reduzida para um valor inferior ao que já está reservado em metas. Excluir um aporte libera novamente o respectivo valor.

Cada usuário possui as seis categorias padrão e pode criar categorias próprias. Os códigos são estáveis para preservar relatórios ao renomear; categorias padrão são protegidas e categorias personalizadas só podem ser excluídas quando não possuem despesas, orçamentos ou recorrências vinculadas.

O Finance Service não emite nem valida JWT. A autenticação é responsabilidade exclusiva do BFF, e no Docker Compose este serviço permanece em rede interna.
O endpoint de ciclo de vida é idempotente e recebe `X-Finance-Control-User-Id` somente pela rede interna.

## Observabilidade

Cada requisição recebe um UUID no header `X-Correlation-ID`. O serviço preserva
um valor válido propagado pelo BFF ou gera um novo, devolve-o na resposta e o
inclui nas respostas ProblemDetails. Os logs de console usam JSON no formato
Logstash e registram o ID de correlação, método, caminho, status HTTP e duração,
sem registrar payloads ou identificadores financeiros.

## Persistência

O schema é controlado exclusivamente pelo Flyway. O Hibernate usa `ddl-auto: validate` e não cria ou modifica tabelas automaticamente. Em produção, o serviço usa seu banco PostgreSQL `17` local e exclusivo no ZimaOS (Neon preservado apenas como reserva, custo zero).

Migrations atuais:

- `V1__create_finance_tables.sql`: tabelas `incomes` e `expenses`, constraints e índices.
- `V2__scope_finance_data_by_user.sql`: isolamento das receitas e despesas pelo proprietário.
- `V3__add_budgets_and_recurring_transactions.sql`: regras recorrentes, ocorrências e orçamentos mensais.
- `V4__add_financial_goals.sql`: metas financeiras isoladas por usuário, constraints e índice por prazo.
- `V5__add_financial_goal_contributions.sql`: ledger de aportes com backfill do saldo inicial, isolamento por usuário e atualização segura do progresso.
- `V6__link_goal_contributions_to_incomes.sql`: vínculo opcional com receitas e snapshot auditável da origem do aporte.
- `V7__add_custom_finance_categories.sql`: catálogo de categorias por usuário, backfill dos códigos padrão e integridade referencial para despesas, orçamentos e recorrências.

Variáveis de conexão:

| Variável | Valor local padrão |
|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/finance_control_finance` |
| `SPRING_DATASOURCE_USERNAME` | `finance_app` |
| `SPRING_DATASOURCE_PASSWORD` | `local_finance_password` |

## Execução local

Requer JDK `21`, Maven `3.9.12` e um PostgreSQL disponível com as credenciais configuradas.

```powershell
mvn --batch-mode --no-transfer-progress clean verify
mvn spring-boot:run
```

A aplicação escuta em `http://localhost:8081`. A porta pode ser alterada por `SERVER_PORT`.

Consulte os exemplos em [finance-control-finance-service.http](finance-control-finance-service.http),
o [contrato OpenAPI versionado](openapi/openapi-v1.json) e os
[controllers](src/main/java/com/financecontrol/finance/api) para os payloads e respostas.
Os padrões de conexão e porta estão em [application.yml](src/main/resources/application.yml).

## Docker Compose

Para o ambiente integrado, siga o [README de finance-control-infra](https://github.com/Matheus22003/finance-control-infra#readme),
incluindo os pré-requisitos, variáveis e comando Compose daquele repositório.

O Finance Service não publica uma porta no host nesse ambiente. As chamadas da aplicação passam pelo BFF.

## Testes

O [perfil de testes](src/test/resources/application-test.yml) usa H2 `2.4.240`
em modo de compatibilidade PostgreSQL e executa as migrations Flyway de
`src/main/resources/db/migration`, com validação do Hibernate. Os testes
automatizados com H2 não comprovam execução contra PostgreSQL `17` real (usado
em produção no ZimaOS, com Neon preservado apenas como reserva), semântica de
locks/concorrência desse banco, backup/restore ou entrega integrada via BFF. O
build da imagem também executa `mvn clean verify`.

```powershell
mvn --batch-mode --no-transfer-progress clean verify
docker build --tag finance-control-finance-service:local .
```

## Integração contínua

O workflow [ci.yml](.github/workflows/ci.yml) é executado em pushes e pull requests para
`main` e `develop`, além de permitir execução manual. A pipeline usa o próprio
Dockerfile, que fixa Maven `3.9.12` e Java `21`, para compilar o serviço, executar
os testes e validar a imagem final. Também valida o snapshot OpenAPI com oasdiff
e, nos PRs cuja base possui contrato, bloqueia breaking changes classificadas como erro.

O workflow [publish-image.yml](.github/workflows/publish-image.yml) publica
`ghcr.io/matheus22003/finance-control-finance-service` para `linux/amd64` e
`linux/arm64`, com SBOM e proveniência, em pushes para `main`/`develop`, tags `v*`
ou execução manual. `main` e `develop` recebem a tag da branch e
`sha-<12 primeiros caracteres>`; tags `v*` perdem o prefixo `v`; execução manual
em outra branch usa `manual-<12 caracteres>`.
O CI e a publicação são workflows separados; a publicação não espera o resultado
do workflow de CI. Não há filtro por caminho: um merge só de README em `main`
também pode publicar uma imagem. Um consumidor com atualização automática pode
implantá-la; publicação, implantação e migração de banco são operações distintas.

O [Dockerfile](Dockerfile) atual verifica `/health` no healthcheck. Esse health
global pode consultar o datasource; liveness/readiness não são prova de integridade
do banco. Use as [migrations versionadas](src/main/resources/db/migration)
e um ensaio PostgreSQL separado para decisões de migração.

## Versões diretas

Dependências:

- `org.springframework.boot:spring-boot-starter-web:4.0.3`
- `org.springframework.boot:spring-boot-starter-actuator:4.0.3`
- `org.springframework.boot:spring-boot-starter-validation:4.0.3`
- `org.springframework.boot:spring-boot-starter-data-jpa:4.0.3`
- `org.springframework.boot:spring-boot-starter-flyway:4.0.3`
- `org.flywaydb:flyway-database-postgresql:11.14.1`
- `org.postgresql:postgresql:42.7.10`
- `org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.3`
- `org.springframework.boot:spring-boot-starter-test:4.0.3`
- `com.h2database:h2:2.4.240`

Plugins Maven:

- `org.apache.maven.plugins:maven-compiler-plugin:3.14.1`
- `org.apache.maven.plugins:maven-surefire-plugin:3.5.4`
- `org.springframework.boot:spring-boot-maven-plugin:4.0.3`

Imagens Docker:

- Build: `maven:3.9.12-eclipse-temurin-21-alpine`
- Runtime: `eclipse-temurin:21.0.11_10-jre-alpine-3.23`

As imagens também estão fixadas por digest no Dockerfile.

## Contribuição e documentação

As versões acima podem ser conferidas no [pom.xml](pom.xml) e no [Dockerfile](Dockerfile).
Execute os checks antes de abrir PRs. Mudanças de API devem manter o contrato
OpenAPI e o BFF compatíveis. Mantenha `README.md` (inglês) e `README.pt-BR.md`
sincronizados, incluindo comandos, links e diagramas; os dois idiomas devem ser
revisados antes do merge.
