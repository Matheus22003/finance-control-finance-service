"""Gera fixtures sinteticas de extrato Mercado Pago (dados ficticios) para o parser B3.

Uso:
  python make-mp-pdf-fixtures.py <pasta-saida>

Saidas:
  F12a-mercado-pago-plano.pdf          extrato MP, texto, sem criptografia
  F12b-mercado-pago-rc4-vazio.pdf      o mesmo, RC4 128 com senha de usuario vazia
  F12c-mercado-pago-rc4-com-senha.pdf  o mesmo, com senha de usuario real (deve falhar com erro claro)
  F13-mercado-pago-valor-saldo.pdf     layout real: data dd-mm-aaaa, colunas Valor e Saldo,
                                       descricao quebrada em mais de uma linha
  F13b-mercado-pago-valor-saldo-rc4.pdf o mesmo, RC4 128 com senha de usuario vazia

Nenhum dado real e usado: nomes, valores e identificadores sao inventados.
"""
import sys
from pathlib import Path

from pypdf import PdfReader, PdfWriter
from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas

# Extrato simples: data dd/mm/aaaa, descricao, valor e direcao escrita por extenso.
SIMPLE = [
    ("02/12/2026", "Recebimento de transferencia - MARIA EXEMPLO", "1.250,00", "Entrada"),
    ("03/12/2026", "Pagamento de conta - ENERGIA EXEMPLO SA", "184,90", "Saida"),
    ("05/12/2026", "Compra no debito - MERCADO FICTICIO LTDA", "76,35", "Saida"),
    ("07/12/2026", "Rendimento - CONTA REMUNERADA EXEMPLO", "12,48", "Entrada"),
    ("09/12/2026", "Pagamento de boleto - ESCOLA EXEMPLO", "420,00", "Saida"),
    ("11/12/2026", "Transferencia enviada - JOAO EXEMPLO", "95,00", "Saida"),
    ("14/12/2026", "Recebimento - CLIENTE EXEMPLO ME", "2.000,00", "Entrada"),
    ("16/12/2026", "Compra no debito - FARMACIA EXEMPLO", "58,20", "Saida"),
]

# Extrato no layout real do Mercado Pago. Cada item tem a data com hifen, a descricao da propria
# linha (pode ser vazia), linhas de descricao acima e abaixo, o valor da transacao (negativo nas
# saidas) e o saldo corrente. Assim como no arquivo real, quase toda linha traz descricao propria.
BALANCE = [
    ("01-12-2026", "Rendimentos", [], [], "3,00", "2.500,00"),
    ("01-12-2026", "", ["Pagamento de conta BANCO"], ["BRADESCARD S A"], "-44,97", "2.455,03"),
    ("02-12-2026", "Rendimentos", [], [], "2,00", "2.457,03"),
    ("03-12-2026", "", ["Pix enviado Claudia Exemplo de"], ["Moura"], "-20,00", "2.437,03"),
    ("04-12-2026", "Dinheiro retirado Salario", [], [], "116,00", "2.553,03"),
    ("04-12-2026", "", ["Pagamento de fatura Cartao"], ["de credito"], "-116,52", "2.436,51"),
    ("07-12-2026", "Dinheiro reservado Salario", [], [], "-180,00", "2.256,51"),
    ("08-12-2026", "", ["Transferencia recebida"], ["MERCADO FICTICIO BRASIL LTDA"], "41,83", "2.298,34"),
    ("09-12-2026", "Rendimentos", [], [], "1,00", "2.299,34"),
    ("11-12-2026", "", ["Pix recebido MARIA EXEMPLO de"], ["OLIVEIRA FICTICIA"], "221,00", "2.520,34"),
    ("11-12-2026", "Dinheiro reservado Salario", [], [], "-221,00", "2.299,34"),
    ("15-12-2026", "Pix recebido LOJA EXEMPLO", [], [], "465,00", "2.764,34"),
    ("15-12-2026", "", ["Pix enviado Carlos Exemplo dos"], ["Santos Ficticios"], "-50,00", "2.714,34"),
    ("17-12-2026", "Rendimentos", [], [], "6,00", "2.720,34"),
    ("18-12-2026", "", ["Pagamento com Pix"], ["PAGUEFY EXEMPLO LTDA"], "-39,90", "2.680,44"),
    ("21-12-2026", "", ["Pagamento com Pix"], ["PAGUEFY EXEMPLO LTDA"], "-45,60", "2.634,84"),
]

# Extrato de conta no layout do Itau: cada dia abre com uma linha datada que traz o saldo de
# fechamento na coluna Saldo, seguida dos movimentos do dia na coluna Valor. Despesa tem sinal
# negativo e receita vem sem sinal. A descricao pode cair na linha de baixo.
ITAU = [
    ("18/12/2026", None, "14.001,10"),
    ("18/12/2026", "PIX ENVIADO|MATHEUS EXEMPLO|SIMOES", "-2.260,00"),
    ("18/12/2026", "SALARIO|BARUERI", "2.262,46"),
    ("17/12/2026", None, "13.998,64"),
    ("17/12/2026", "PIX RECEBIDO|ARTHUR EXEMPLO", "80,00"),
    ("17/12/2026", "PIX ENVIADO|CICLANO EXEMPLO", "-130,00"),
    ("16/12/2026", None, "14.048,64"),
    ("16/12/2026", "ENTRADA|COR RENDIMENTO EXEMPLO11", "8,93"),
    ("16/12/2026", "PAGAMENTO DE BOLETO|ENERGIA EXEMPLO SA", "-184,90"),
]

HEADER = [    "Mercado Pago",
    "Extrato da conta - dados ficticios de teste",
    "Periodo: 01/12/2026 a 21/12/2026",
    "Titular: TITULAR EXEMPLO (documento ficticio)",
    "",
]


def draw_simple(path: Path) -> None:
    pdf = canvas.Canvas(str(path), pagesize=A4)
    width, height = A4
    y = height - 60

    def line(text: str, dy: int = 18) -> None:
        nonlocal y
        if y < 60:
            pdf.showPage()
            y = height - 60
        pdf.setFont("Helvetica", 10)
        pdf.drawString(50, y, text)
        y -= dy

    for item in HEADER:
        line(item)
    line("")
    line("Data        Descricao                                              Valor        Tipo")
    line("-" * 96)
    for date, description, amount, kind in SIMPLE:
        line(f"{date}  {description:<52} R$ {amount:>9}  {kind}")
    line("-" * 96)
    line("")
    line("Saldo final do periodo: R$ 3.502,03")
    pdf.save()


def draw_balance(path: Path) -> None:
    pdf = canvas.Canvas(str(path), pagesize=A4)
    width, height = A4
    y = height - 55

    def line(text: str, dy: int = 14) -> None:
        nonlocal y
        if y < 55:
            pdf.showPage()
            y = height - 55
        pdf.setFont("Helvetica", 9)
        pdf.drawString(45, y, text)
        y -= dy

    line("EXTRATO DE CONTA")
    line("TITULAR EXEMPLO")
    line("CPF/CNPJ: 00000000000  Agencia: 1  Conta: 00000000000")
    line("Periodo: De 01-12-2026 al 21-12-2026")
    line("")
    line("Entradas: R$ 3.000,00")
    line("Saldo inicial: R$ 2.500,00                                    Saldo final: R$ 2.608,84")
    line("Saidas: R$ -400,00")
    line("")
    line("DETALHE DOS MOVIMENTOS")
    line("")
    line("Data         Descricao                        ID da operacao          Valor          Saldo")
    line("-" * 96)
    for date, description, above, below, amount, balance in BALANCE:
        for fragment in above:
            line(f"             {fragment}")
        line(f"{date}   {description:<31} {100000000000:>13} {('R$ ' + amount):>16} {('R$ ' + balance):>16}")
        for fragment in below:
            line(f"             {fragment}")
    line("-" * 96)
    line("")
    line("Data de geracao: 22-12-2026")
    pdf.save()


def draw_itau(path: Path) -> None:
    """Layout de conta com colunas Valor e Saldo e uma linha de saldo no comeco de cada dia."""
    pdf = canvas.Canvas(str(path), pagesize=A4)
    width, height = A4
    y = height - 55

    def line(text: str, dy: int = 14) -> None:
        nonlocal y
        if y < 55:
            pdf.showPage()
            y = height - 55
        pdf.setFont("Courier", 9)
        pdf.drawString(45, y, text)
        y -= dy

    line("BANCO EXEMPLO S.A. - extrato ficticio de teste")
    line("Conta: 00000-0  Periodo: 01/12/2026 a 21/12/2026")
    line("")
    line(f"{'Data':<14}{'Lancamentos':<24}{'Descricao':<28}{'Valor (R$)':>18}{'Saldo (R$)':>22}")
    line("-" * 100)
    for date, description, amount in ITAU:
        if description is None:
            line(f"{date:<84}{amount:>18}")
            continue
        parts = description.split("|")
        line(f"{date:<14}{parts[0]:<24}{(parts[1] if len(parts) > 1 else ''):<28}{amount:>18}")
        for extra in parts[2:]:
            line(f"{'':<38}{extra}")
    line("-" * 100)
    pdf.save()


def encrypt(source: Path, target: Path, user_password: str) -> None:
    writer = PdfWriter(clone_from=PdfReader(str(source)))
    # RC4 128 (algoritmo Rev 3): o mesmo esquema do extrato real do Mercado Pago.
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
    draw_simple(plain)
    encrypt(plain, out / "F12b-mercado-pago-rc4-vazio.pdf", "")
    encrypt(plain, out / "F12c-mercado-pago-rc4-com-senha.pdf", "senha-ficticia")

    balance = out / "F13-mercado-pago-valor-saldo.pdf"
    draw_balance(balance)
    encrypt(balance, out / "F13b-mercado-pago-valor-saldo-rc4.pdf", "")

    draw_itau(out / "F14-itau-valor-saldo-com-receitas.pdf")

    for file in sorted(out.glob("F1*.pdf")):
        print(f"{file.name}: {file.stat().st_size} bytes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
