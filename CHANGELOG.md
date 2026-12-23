# Changelog

## [Unreleased]

### Added

- publicação versionada de imagem Docker multiarch no GHCR, com SBOM e proveniência.
- importação de extratos no layout do Mercado Pago, com a direção (Entrada/Saída) escrita depois do valor.
- importação de extratos de conta com as colunas Valor e Saldo, que o Itaú usa para listar receitas sem sinal.

### Fixed

- PDFs de extrato protegidos apenas por criptografia RC4 com senha de usuário vazia passam a ser aceitos.
- PDF realmente protegido por senha devolve `PDF_PASSWORD_REQUIRED` com instrução de como resolver, em vez de "arquivo ilegível".
- o estágio de build da imagem instala o poppler, para os testes de extração rodarem no CI.
- extratos com as colunas Valor e Saldo deixam de perder as receitas sem sinal, e o saldo de fechamento do dia nunca vira lançamento.

## [0.1.0] - 2026-08-13

### Added

- CRUD de receitas e despesas isolado por usuário;
- categorias padrão e personalizadas;
- orçamentos mensais com cálculo de consumo;
- recorrências semanais, mensais e anuais com materialização idempotente;
- metas financeiras com ledger de aportes e vínculo auditável com receitas;
- resumo mensal, tendências e projeção de fluxo de caixa;
- PostgreSQL com sete migrations Flyway e validação de schema pelo Hibernate;
- logs JSON com correlação distribuída;
- OpenAPI, Swagger UI e proteção de contrato no CI;
- imagem Docker com build e testes Maven integrados.

[Unreleased]: https://github.com/Matheus22003/finance-control-finance-service/compare/v0.1.0...develop
[0.1.0]: https://github.com/Matheus22003/finance-control-finance-service/releases/tag/v0.1.0
