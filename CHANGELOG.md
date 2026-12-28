# Changelog

## [Unreleased]

### Added

- idempotência de criação e controle de concorrência no ledger: os `POST` de despesas e receitas aceitam o cabeçalho opcional ``Idempotency-Key`` (UUID do cliente; reenvio igual devolve o mesmo lançamento e ``Idempotent-Replayed: true``; chave com corpo diferente devolve ``409 IDEMPOTENCY_KEY_REUSED``; validade de 7 dias); `PUT` e `DELETE` aceitam ``X-Expected-Updated-At`` e devolvem ``409 STALE_VERSION`` com o estado atual em ``current`` quando o lançamento mudou; ``updatedAt`` gravado com precisão de microssegundos.
- publicação versionada de imagem Docker multiarch no GHCR, com SBOM e proveniência.
- importação de extratos no layout do Mercado Pago, com a direção (Entrada/Saída) escrita depois do valor.
- importação de extratos de conta com as colunas Valor e Saldo, que o Itaú usa para listar receitas sem sinal.
- importação de faturas de cartão no layout "Detalhamento da Fatura" em duas colunas: compras, pagamentos, créditos e estornos com o sinal da fatura, parcelas identificadas como impressas (`(Parcela dd/dd)`), IOF de compras em dólar e datas sem ano fixadas pelo fechamento impresso; o import confere a soma com o "Resumo da Fatura" e falha com `PDF_TOTAL_MISMATCH` em vez de gravar números parciais.

### Fixed
- a contagem de linhas já no ledger passa a ser por ocorrência: duas linhas idênticas no arquivo com uma já salva gravam uma e ignoram uma, em vez de perder a segunda; zero e duas prévias também conferem, e o resultado não depende da ordem em que as escolhas são gravadas.
- reimportar um PDF já confirmado deixa de devolver o recibo antigo: o rascunho volta ao estado de revisão e os lançamentos já salvos aparecem como conflito, e confirmar não grava uma linha idêntica de novo (contador de ignorados inclui as que já estavam no ledger).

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
