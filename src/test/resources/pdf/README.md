# Fixtures sintéticas de importação PDF

Nenhum arquivo desta pasta contém dado real. Todos foram gerados pelo script
`make-mp-pdf-fixtures.py`, com nomes, valores e documentos inventados.

## Mercado Pago, extrato simples

| Arquivo | O que representa | Resultado esperado |
|---|---|---|
| `F12a-mercado-pago-plano.pdf` | extrato em texto, sem criptografia | importa 8 itens |
| `F12b-mercado-pago-rc4-vazio.pdf` | o mesmo, criptografado em RC4 128 com senha de usuário vazia e cópia permitida | importa 8 itens |
| `F12c-mercado-pago-rc4-com-senha.pdf` | o mesmo, com senha de usuário real | `422 PDF_PASSWORD_REQUIRED` |

## Mercado Pago, layout real de valor e saldo

| Arquivo | O que representa | Resultado esperado |
|---|---|---|
| `F13-mercado-pago-valor-saldo.pdf` | layout do extrato de conta: data `dd-mm-aaaa`, colunas Valor e Saldo, descrição quebrada acima e abaixo da linha da data | importa 16 itens, o saldo nunca vira lançamento |
| `F13b-mercado-pago-valor-saldo-rc4.pdf` | o mesmo, criptografado em RC4 128 com senha de usuário vazia | importa 16 itens |

O `F13` reproduz o formato que o arquivo de teste do Mercado Pago usa: cada linha traz o valor da
transação (negativo nas saídas) e o saldo corrente. O valor importado é sempre o da transação; a
coluna de saldo é ignorada. Descrições longas aparecem em linhas acima e abaixo da linha da data.

## Extrato de conta com colunas Valor e Saldo

| Arquivo | O que representa | Resultado esperado |
|---|---|---|
| `F14-itau-valor-saldo-com-receitas.pdf` | extrato de conta: cada dia abre com uma linha datada que traz só o saldo de fechamento na coluna Saldo, seguida dos movimentos do dia na coluna Valor; despesa tem sinal negativo e receita vem sem sinal | importa 6 itens, sendo 3 receitas e 3 despesas, e nenhum saldo |

Nesse layout a linha sem descrição é o saldo de fechamento do dia, não um movimento. Antes da regra
de coluna, o parser descartava todas as linhas sem sinal, ou seja, perdia todas as receitas. Os
saldos de `F14` fecham: cada fechamento menos o anterior é exatamente a soma dos movimentos do dia.

## Fatura de cartão em duas colunas

| Arquivo | O que representa | Resultado esperado |
|---|---|---|
| `F15-fatura-cartao-duas-colunas.pdf` | fatura de cartão: bloco "Detalhamento da Fatura" em duas colunas, um bloco por cartão (titular e adicional), seções "Pagamento e Demais Créditos", "Parcelamentos" e "Despesas", datas sem ano, coluna de parcela `dd/dd`, coluna US$, IOF sem data e o "Resumo da Fatura" | importa 34 itens, sendo 28 despesas e 6 créditos, e a soma bate com os totais impressos no Resumo |

O `F15` reproduz o layout que o `pdftotext -layout` extrai da fatura real do teste de suporte: as
duas colunas da página saem na mesma linha de texto, então uma linha pode trazer dois lançamentos,
ou um lançamento e o título da seção seguinte. O parser acha as linhas pela data, aceita valor sem
sinal como despesa e valor negativo como crédito, mantém a parcela como está impressa e soma o IOF
de compras em dólar. O import falha com `422 PDF_TOTAL_MISMATCH` se as linhas não fecharem com o
Resumo, em vez de gravar números parciais.

A fatura real do caso de suporte tem dado pessoal e não entra no repositório: ela fica só no PC da
equipe e serve de conferência manual. Este `F15` é o equivalente sintético, com nomes, cartões,
lojas, datas e valores inventados.

## Como regerar

```bash
pip install pypdf reportlab
python src/test/resources/pdf/make-mp-pdf-fixtures.py src/test/resources/pdf
python src/test/resources/pdf/make-card-bill-fixtures.py src/test/resources/pdf
```

Os testes que usam estas fixtures estão em `PdfTextExtractorTests`, `StatementParserTests`,
`PdfImportServiceTests`, `CardBillParserTests` e `CardBillImportServiceTests`. O único teste que roda os PDFs de verdade é o de extração, e ele precisa do
poppler (`pdfinfo` e `pdftotext`); por isso o estágio de build da imagem Docker instala `poppler-utils`.
