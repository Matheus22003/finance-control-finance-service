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

## Como regerar

```bash
pip install pypdf reportlab
python src/test/resources/pdf/make-mp-pdf-fixtures.py src/test/resources/pdf
```

Os testes que usam estas fixtures estão em `PdfTextExtractorTests`, `StatementParserTests` e
`PdfImportServiceTests`. O único teste que roda os PDFs de verdade é o de extração, e ele precisa do
poppler (`pdfinfo` e `pdftotext`); por isso o estágio de build da imagem Docker instala `poppler-utils`.
