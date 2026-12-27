"""Gera a fixture sintetica de fatura de cartao em duas colunas (dados ficticios) para teste do parser.

Uso:
  python make-card-bill-fixtures.py <pasta-saida>

Saida:
  F15-fatura-cartao-duas-colunas.pdf    fatura de cartao ficticia no layout "Detalhamento da Fatura"
                                        em duas colunas: cartao titular e adicional, secoes
                                        "Pagamento e Demais Creditos", "Parcelamentos" e "Despesas",
                                        parcelas no formato dd/dd, compras em dolares com coluna US$,
                                        IOF sem data, estorno negativo dentro de Despesas, VALOR TOTAL
                                        por cartao e o Resumo da Fatura que fecha com as linhas.

Nenhum dado real e usado: banco, titular, cartoes, lojas, datas e valores sao inventados.
O arquivo real de referencia fica so no PC da equipa; este e o equivalente sanitizado, com a
mesma estrutura de texto que o pdftotext -layout extrai do arquivo real.
"""
import sys
from pathlib import Path

from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas

FONT = "Courier"
SIZE = 6.0
CHAR = 0.6 * SIZE          # avanco de um caractere do Courier
LEFT_X = 14.0
RIGHT_COL = 94             # coluna (em caracteres) onde comeca a coluna da direita
RIGHT_X = LEFT_X + RIGHT_COL * CHAR
LINE = 9.0
TOP = A4[1] - 40
BOTTOM = 44

# ---------------------------------------------------------------------------------------------
# Dados ficticios. Cada linha: (digito_compra, data_dd/mm, descricao, parcela_dd/dd, centavos R$, centavos US$)
# ---------------------------------------------------------------------------------------------
CARD_A = "TITULAR EXEMPLO - 1000 XXXX XXXX 1111"
CARD_B = "TITULAR EXEMPLO - 2000 XXXX XXXX 2222"
CARD_C = "@ TITULAR EXEMPLO - 1000 XXXX XXXX 3333"
CARD_D = "@ TITULAR EXEMPLO - 1000 XXXX XXXX 4444"

CREDITOS_A = [
    ("", "12/11", "LOJA DEVOLUCAO EXEMPLO", "", -5, None),
    ("", "18/11", "AJUSTE ESTORNO EXEMPLO", "", -10, None),
    ("", "28/11", "PAGAMENTO DE FATURA-INTERNET", "", -150000, None),
]
PARCELAMENTOS_A = [
    ("2", "15/10", "LOJA PARCELADA EXEMPLO A", "03/05", 10000, None),
    ("", "15/11", "LOJA PARCELADA EXEMPLO B", "02/12", 5000, None),
    ("", "16/11", "LOJA PARCELADA EXEMPLO C", "02/06", 2500, None),
]
DESPESAS_A = [
    ("3", "20/11", "COMPRA APROX EXEMPLO 123456789", "", 1250, None),
    ("", "22/11", "MERCADO EXEMPLO", "", 8000, None),
    ("", "24/11", "FARMACIA EXEMPLO", "", 990, None),
    ("", "27/11", "ANUIDADE DIFERENCIADA", "02/12", 3000, None),
    ("", "05/12", "POSTO EXEMPLO", "", 5550, None),
]
PARCELAMENTOS_B = [
    ("3", "04/10", "LOJA PARCELADA EXEMPLO D", "15/21", 12000, None),
]
CREDITOS_C = [
    ("", "07/12", "ESTORNO LOJA EXEMPLO", "", -2000, None),
    ("", "18/12", "DEVOLUCAO LOJA EXEMPLO", "", -1000, -200),
]
PARCELAMENTOS_C = [
    ("", "08/10", "LOJA EXEMPLO PARCELA E", "04/10", 4000, None),
    ("", "15/10", "LOJA EXEMPLO PARCELA F", "02/03", 7000, None),
    ("3", "19/11", "LOJA EXEMPLO PARCELA G", "02/03", 3300, None),
    ("", "05/12", "LOJA EXEMPLO PARCELA H", "01/06", 1000, None),
]
DESPESAS_C = [
    ("", "22/11", "RESTAURANTE EXEMPLO", "", 2500, None),
    ("", "28/11", "ASSINATURA EXEMPLO", "", 1990, None),
    ("", "03/12", "COMPRA EXTERIOR", "", 4000, 800),
    ("", "04/12", "ESTORNO COMPRA EXTERIOR", "", -4000, None),
    ("2", "11/12", "COMPRA INTERNACIONAL B", "", 3000, 450),
    ("3", "10/12", "COMPRA APROX EXEMPLO 2", "", 500, None),
    ("", "14/12", "CAFE EXEMPLO", "", 750, None),
    ("", "16/12", "MERCADO EXEMPLO B", "", 8880, None),
]
DESPESAS_C_P3 = [
    ("3", "18/12", "COMPRA APROX EXEMPLO 3", "", 1100, None),
    ("", "19/12", "LOJA EXEMPLO EXTERIOR C", "", 2000, 321),
]
PARCELAMENTOS_D = [
    ("", "27/01", "LOJA EXEMPLO PARCELA I", "11/12", 990, None),
    ("2", "28/02", "LOJA EXEMPLO PARCELA J", "09/10", 7500, None),
    ("", "01/06", "LOJA EXEMPLO PARCELA K", "07/10", 16000, None),
]
# Linhas sem data: o IOF entra depois da cotacao e herda a data da ultima linha datada da secao.
IOF_C = [("11/12", 120), ("16/12", 75)]
IOF_P3 = [("19/12", 60)]

DUE_DATE = "15/01/2027"
CLOSING = "22/12"
SALDO_ANTERIOR = 150000

DETAIL_HEADER = f"{'Compra Data Descrição':<43}{'Parcela':>10}{'R$':>14}{'US$':>8}"


def brl(cents: int) -> str:
    sign = "-" if cents < 0 else ""
    cents = abs(cents)
    reais, rest = divmod(cents, 100)
    return f"{sign}{reais:,}".replace(",", ".") + f",{rest:02d}"


def usd(cents: int) -> str:
    sign = "-" if cents < 0 else ""
    cents = abs(cents)
    reais, rest = divmod(cents, 100)
    return f"{sign}{reais},{rest:02d}"


def left_row(digit, date, desc, parcela, cents, usd_cents, width=92):
    """Linha da coluna esquerda: Compra Data Descricao Parcela R$ US$."""
    head = f"{digit:>3}     {date} {desc}" if digit else f"        {date} {desc}"
    assert len(head) <= 60, head
    line = f"{head:<60}"
    if parcela:
        line += f"{parcela:>6}"
    else:
        line += " " * 6
    value = brl(cents)
    line += f"{value:>17}"
    if usd_cents is not None:
        line += f"{usd(usd_cents):>8}"
    assert len(line) <= width, (len(line), line)
    return line


def right_row(digit, date, desc, parcela, cents, usd_cents, width=69):
    """Linha da coluna direita (a direita comeca no caractere RIGHT_COL da linha completa)."""
    head = f"{digit:>3}     {date} {desc}" if digit else f"        {date} {desc}"
    assert len(head) <= 41, head
    line = f"{head:<41}"
    if parcela:
        line += f"{parcela:>6}"
    else:
        line += " " * 6
    line += f"{brl(cents):>12}"
    if usd_cents is not None:
        line += f"{usd(usd_cents):>8}"
    assert len(line) <= width, (len(line), line)
    return line


class Sheet:
    def __init__(self, pdf):
        self.pdf = pdf
        self.y = TOP
        self.page_no = 1

    def draw(self, x, text):
        self.pdf.setFont(FONT, SIZE)
        self.pdf.drawString(x, self.y, text)

    def page_number(self):
        self.pdf.setFont(FONT, SIZE)
        self.pdf.drawString(RIGHT_X + 80 * CHAR, A4[1] - 26, f"{self.page_no}/4")

    def left(self, text):
        if self.y < BOTTOM:
            raise AssertionError("pagina cheia: " + text)
        self.draw(LEFT_X, text)
        self.y -= LINE

    def right(self, text):
        if self.y < BOTTOM:
            raise AssertionError("pagina cheia: " + text)
        self.draw(RIGHT_X, text)
        self.y -= LINE

    def break_page(self):
        self.page_number()
        self.pdf.showPage()
        self.page_no += 1
        self.y = TOP


def all_rows():
    return (CREDITOS_A + PARCELAMENTOS_A + DESPESAS_A + PARCELAMENTOS_B + CREDITOS_C + PARCELAMENTOS_C
            + DESPESAS_C + DESPESAS_C_P3 + PARCELAMENTOS_D)


def positives(rows):
    return sum(r[4] for r in rows if r[4] > 0)


def footer_right(rows, iof=()):
    iof = [v if isinstance(v, int) else v[1] for v in iof]
    """VALOR TOTAL impresso no pe do bloco: soma dos positivos (o estorno negativo nao entra)."""
    return sum(r[4] for r in rows if r[4] > 0) + sum(iof)


def footer_usd(rows):
    return sum(r[5] for r in rows if r[5] is not None and r[5] > 0)


def totals():
    rows = all_rows()
    iof = [v for _, v in IOF_C] + [v for _, v in IOF_P3]
    negativos = [r for r in rows if r[4] < 0]
    pagamentos = -sum(r[4] for r in negativos if "PAGAMENTO DE FATURA" in r[2])
    creditos = -sum(r[4] for r in negativos if "PAGAMENTO DE FATURA" not in r[2])
    desp_ext = sum(r[4] for r in rows if r[4] > 0 and r[5] is not None) + sum(iof)
    usd_ext = footer_usd(DESPESAS_C + DESPESAS_C_P3)
    desp_br = positives(rows) + sum(iof) - desp_ext
    saldo = SALDO_ANTERIOR + desp_br + desp_ext - pagamentos - creditos
    return dict(pagamentos=pagamentos, creditos=creditos, desp_br=desp_br, desp_ext=desp_ext,
                usd_ext=usd_ext, saldo=saldo, iof=iof)


T = totals()


def page1(sh):
    sh.left("   Olá, TITULAR EXEMPLO! Esta é a fatura do seu cartão BANCO EXEMPLO")
    sh.left("   MASTERCARD EXEMPLO contendo compras e pagamentos realizados até 22/12.")
    sh.left("")
    sh.left("                                                Total a Pagar          Vencimento              Seu limite é")
    sh.left(f"   realizados até {CLOSING}.")
    sh.left(f"                                                R$ {brl(T['saldo'])}                      {DUE_DATE}              R$50.000,00")
    sh.left("")
    sh.left("Opções de Pagamento até a Data de Vencimento")
    sh.left(f"   1 Pagamento Total        R${brl(T['saldo'])}")
    sh.left("")
    sh.left("Aviso: documento fictício gerado para teste de importação.")


def page2_left(sh):
    sh.break_page()
    sh.left(" Detalhamento da Fatura")
    sh.left(CARD_A)
    sh.left("Pagamento e Demais Créditos")
    sh.left(DETAIL_HEADER)
    for r in CREDITOS_A:
        sh.left(left_row(*r))
    sh.left("Parcelamentos")
    sh.left(DETAIL_HEADER)
    for r in PARCELAMENTOS_A:
        sh.left(left_row(*r))
    sh.left("Despesas")
    sh.left(DETAIL_HEADER)
    for r in DESPESAS_A:
        sh.left(left_row(*r))
    sh.left(f"{'VALOR TOTAL':<60}{brl(footer_right(PARCELAMENTOS_A + DESPESAS_A)):>17}  {usd(0):>6}")
    sh.left(CARD_B)
    sh.left("Parcelamentos")
    sh.left(DETAIL_HEADER)
    for r in PARCELAMENTOS_B:
        sh.left(left_row(*r))
    sh.left(f"{'VALOR TOTAL':<60}{brl(footer_right(PARCELAMENTOS_B)):>17}  {usd(0):>6}")
    sh.left(CARD_C)
    sh.left("Pagamento e Demais Créditos")
    sh.left(DETAIL_HEADER)
    for r in CREDITOS_C:
        sh.left(left_row(*r))


def page2_right(sh):
    y_left_end = sh.y
    sh.y = TOP
    sh.right("")
    sh.right("A PARTIR DE 99 DE FEVEREIRO DE 9999, A ANUIDADE DO SEU CARTAO EXEMPLO")
    sh.right("SERA DE 12X R$ 99,99 + IMPOSTOS. CONSULTE AS REGRAS DE ISENCAO.")
    sh.right("")
    sh.right("Parcelamentos")
    sh.right(DETAIL_HEADER[:60])
    for r in PARCELAMENTOS_C:
        sh.right(right_row(*r))
    sh.right("Despesas")
    sh.right(DETAIL_HEADER[:60])
    for r in DESPESAS_C:
        sh.right(right_row(*r))
        if r[2].startswith("COMPRA INTERNACIONAL B"):
            sh.right("                 COTAÇÃO DOLAR R$ 5,4321")
            sh.right(f"                 {'IOF DESPESA NO EXTERIOR':<30}{brl(IOF_C[0][1])}")
        if r[2].startswith("MERCADO EXEMPLO B"):
            sh.right("                 COTAÇÃO DOLAR R$ 5,4999")
            sh.right(f"                 {'IOF DESPESA NO EXTERIOR':<30}{brl(IOF_C[1][1])}")
    sh.y = min(sh.y, y_left_end) if False else sh.y


def page3(sh):
    sh.break_page()
    sh.left(" Detalhamento da Fatura")
    sh.left("Despesas")
    sh.left(DETAIL_HEADER)
    for r in DESPESAS_C_P3:
        sh.left(left_row(*r))
    sh.left("                 COTAÇÃO DOLAR R$ 5,4999")
    sh.left(f"                 {'IOF DESPESA NO EXTERIOR':<40}{brl(IOF_P3[0][1])}")
    sh.left(f"{'VALOR TOTAL':<60}{brl(footer_right(PARCELAMENTOS_C + DESPESAS_C + DESPESAS_C_P3, T['iof'])):>17}  {usd(footer_usd(PARCELAMENTOS_C + DESPESAS_C + DESPESAS_C_P3)):>6}")
    sh.left(CARD_D)
    sh.left("Parcelamentos")
    sh.left(DETAIL_HEADER)
    for r in PARCELAMENTOS_D:
        sh.left(left_row(*r))
    sh.left(f"{'VALOR TOTAL':<60}{brl(footer_right(PARCELAMENTOS_D)):>17}  {usd(0):>6}")
    sh.left("")
    sh.left("Resumo da Fatura")
    sh.left(DETAIL_HEADER)
    itens = [
        ("Saldo Anterior", SALDO_ANTERIOR, None),
        ("(+) Total Despesas/Débitos no Brasil", T["desp_br"], None),
        ("(+) Total Despesas/Débitos no Exterior", T["desp_ext"], T["usd_ext"]),
        ("(-) Total de pagamentos", T["pagamentos"], None),
        ("(-) Total de créditos", T["creditos"], None),
        ("(=) Saldo Desta Fatura", T["saldo"], None),
    ]
    for label, value, usd_value in itens:
        line = f"        {label:<45}{brl(value):>15}"
        if usd_value is not None:
            line += f"{usd(usd_value):>8}"
        sh.left(line)
    sh.left("")
    sh.left("Saldo total consolidado de obrigações futuras")
    sh.left("        Compras parceladas com e sem juros: operações de crédito e tarifas   1.234,56")


def page4(sh):
    sh.break_page()
    sh.left("Juros e Custo Efetivo Total (CET) para o próximo período")
    sh.left("Atenção Correntista: documento fictício de teste, sem dado real.")


def expected():
    rows = all_rows()
    iof = T["iof"]
    expenses = sum(1 for r in rows if r[4] > 0) + len(iof)
    incomes = sum(1 for r in rows if r[4] < 0)
    return {
        "total": expenses + incomes, "expenses": expenses, "incomes": incomes,
        "with_installment": sum(1 for r in rows if r[3]),
        "expense_cents": positives(rows) + sum(iof),
        "income_cents": -sum(r[4] for r in rows if r[4] < 0),
        "desp_br": T["desp_br"], "desp_ext": T["desp_ext"], "pagamentos": T["pagamentos"],
        "creditos": T["creditos"], "saldo_anterior": SALDO_ANTERIOR, "saldo_fatura": T["saldo"],
        "usd_ext": T["usd_ext"],
    }


def build(path: Path) -> None:
    pdf = canvas.Canvas(str(path), pagesize=A4)
    pdf.setTitle("Fatura de cartao ficticia - teste Finance Control")
    pdf.setAuthor("Finance Control fixtures")
    sh = Sheet(pdf)
    page1(sh)
    page2_left(sh)
    page2_right(sh)
    page3(sh)
    page4(sh)
    sh.page_number()
    pdf.save()


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    target = out / "F15-fatura-cartao-duas-colunas.pdf"
    build(target)
    print(f"{target.name}: {target.stat().st_size} bytes")
    print("esperado:", expected())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
