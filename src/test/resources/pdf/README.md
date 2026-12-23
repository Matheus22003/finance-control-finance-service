# Fixtures sintéticas de importação PDF

Nenhum arquivo desta pasta contém dado real. Todos foram gerados pelo script
`make-mp-pdf-fixtures.py`, com nomes, valores e documentos inventados.

## Mercado Pago

| Arquivo | O que representa | Resultado esperado |
|---|---|---|
| `F12a-mercado-pago-plano.pdf` | extrato no layout do Mercado Pago, em texto e sem criptografia | importa 8 itens |
| `F12b-mercado-pago-rc4-vazio.pdf` | o mesmo extrato, criptografado em RC4 128 com senha de usuário vazia e cópia permitida, como o arquivo real do Mercado Pago | importa 8 itens |
| `F12c-mercado-pago-rc4-com-senha.pdf` | o mesmo extrato, com senha de usuário real | `422 PDF_PASSWORD_REQUIRED` |

O layout reproduzido tem a data no início da linha, a descrição, o valor em reais e a
direção escrita por extenso depois do valor (`Entrada` ou `Saída`), que é o formato do
extrato de conta do Mercado Pago.

## Como regerar

```bash
pip install pypdf reportlab
python src/test/resources/pdf/make-mp-pdf-fixtures.py src/test/resources/pdf
```

Os testes que usam estas fixtures estão em `PdfTextExtractorTests` e em
`PdfImportServiceTests`. Eles precisam do poppler (`pdfinfo` e `pdftotext`) instalado,
por isso o estágio de build da imagem Docker também instala `poppler-utils`.
