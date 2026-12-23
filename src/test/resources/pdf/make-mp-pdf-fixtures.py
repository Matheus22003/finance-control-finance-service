"""Gera fixtures sinteticas de extrato Mercado Pago (dados ficticios) para o parser B3.

Uso:
  python make-mp-pdf-fixtures.py <pasta-saida>

Saidas:
  F12a-mercado-pago-plano.pdf        extrato MP em texto, sem criptografia
  F12b-mercado-pago-rc4-vazio.pdf    mesmo extrato, RC4 128 com senha de usuario vazia
  F12c-mercado-pago-rc4-com-senha.pdf RC4 128 com senha de usuario real (deve falhar com erro claro)

Nenhum dado real e usado: nomes, valores e identificadores sao inventados.
"""
import sys
from pathlib import Path

from pypdf import PdfReader, PdfWriter
from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas

# Layout publico de extrato Mercado Pago: data dd/mm/aaaa, descricao, valor em R$,
# e o sinal vem no texto (Entrada/Saida) e/ou no proprio valor.
ROWS = [
    ("02/12/2026", "Recebimento de transferencia - MARIA EXEMPLO", "1.250,00", "Entrada"),
    ("03/12/2026", "Pagamento de conta - ENERGIA EXEMPLO SA", "184,90", "Saida"),
    ("05/12/2026", "Compra no debito - MERCADO FICTICIO LTDA", "76,35", "Saida"),
    ("07/12/2026", "Rendimento - CONTA REMUNERADA EXEMPLO", "12,48", "Entrada"),
    ("09/12/2026", "Pagamento de boleto - ESCOLA EXEMPLO", "420,00", "Saida"),
    ("11/12/2026", "Transferencia enviada - JOAO EXEMPLO", "95,00", "Saida"),
    ("14/12/2026", "Recebimento - CLIENTE EXEMPLO ME", "2.000,00", "Entrada"),
    ("16/12/2026", "Compra no debito - FARMACIA EXEMPLO", "58,20", "Saida"),
]

HEADER = [
    "Mercado Pago",
    "Extrato da conta - dados ficticios de teste",
    "Periodo: 01/12/2026 a 18/12/2026",
    "Titular: TITULAR EXEMPLO (documento ficticio)",
    "",
]


def draw_statement(path: Path) -> None:
    pdf = canvas.Canvas(str(path), pagesize=A4)
    width, height = A4
    y = height - 60

    def line(text: str, dy: int = 18, bold: bool = False) -> None:
        nonlocal y
        if y < 60:
            pdf.showPage()
            y = height - 60
        pdf.setFont("Helvetica-Bold" if bold else "Helvetica", 10)
        pdf.drawString(50, y, text)
        y -= dy

    for item in HEADER:
        line(item, bold=bool(item == "Mercado Pago"))
    line("")
    line("Data        Descricao                                              Valor        Tipo", bold=True)
    line("-" * 96)
    for date, description, amount, kind in ROWS:
        line(f"{date}  {description:<52} R$ {amount:>9}  {kind}")
    line("-" * 96)
    line("")
    line("Saldo final do periodo: R$ 3.502,03")
    line("Os valores acima sao ficticios e servem apenas para teste automatizado.")
    pdf.save()


def encrypt(source: Path, target: Path, user_password: str) -> None:
    reader = PdfReader(str(source))
    writer = PdfWriter(clone_from=reader)
    # RC4 128 (algoritmo Rev 3): o mesmo esquema observado no extrato real do Mercado Pago.
    writer.encrypt(user_password=user_password, owner_password="proprietario-ficticio",
                   algorithm="RC4-128", permissions_flag=0b111111111111)
    with target.open("wb") as handle:
        writer.write(handle)


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)

    plain = out / "F12a-mercado-pago-plano.pdf"
    draw_statement(plain)
    encrypt(plain, out / "F12b-mercado-pago-rc4-vazio.pdf", "")
    encrypt(plain, out / "F12c-mercado-pago-rc4-com-senha.pdf", "senha-ficticia")

    for name in ("F12a-mercado-pago-plano.pdf", "F12b-mercado-pago-rc4-vazio.pdf",
                 "F12c-mercado-pago-rc4-com-senha.pdf"):
        file = out / name
        print(f"{name}: {file.stat().st_size} bytes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
