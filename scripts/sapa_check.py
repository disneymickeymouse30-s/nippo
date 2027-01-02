"""同梱のSA・PAの名前を、ドラぷらにある公式の一覧(NEXCO 3社、本四高速など)と照合する。

    curl -o list.html 'https://www.driveplaza.com/dp/SAPAServRes?HIGHWAY=AA'
    python scripts/sapa_check.py list.html

首都高と阪神高速はこの一覧にないので、次のページを見て確かめる。
https://www.shutoko-sv.jp/pa
https://www.hanshin-exp.co.jp/drivers/pa_guide/
"""
import html
import pathlib
import re
import sys
import unicodedata

SIDES = {"上": "上り", "下": "下り"}


def split(name):
    """「海老名SA(上り)」を「海老名SA」と「上り」に分ける。"""
    name, _, side = unicodedata.normalize("NFKC", name).strip().rstrip(")").partition("(")
    return name, SIDES.get(side, side)


ours = {}
data = pathlib.Path(__file__).parent.parent / "core/src/main/resources/sapa.tsv"
for line in data.read_text(encoding="utf-8").splitlines():
    if not line.startswith("#"):
        name, side = split(line.split("\t")[0])
        ours.setdefault(name, set()).add(side)

page = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
official = [split(html.unescape(x)) for x in re.findall(r'class="ttl-sapaName">\s*<a[^>]*>([^<]+)', page)]
if not official:
    sys.exit("一覧を読み取れない。ページの作りが変わったかもしれない。")

missing = [f"{name}({side})" for name, side in official if name not in ours]
# 上下の駐車場が1か所にまとまっているものは、向きなしで入れている。
wrong = [f"{name}({side})" for name, side in official if name in ours and not ours[name] & {side, ""}]
print(f"公式の{len(official)}か所のうち、名前がない: {missing or 'なし'}、向きが違う: {wrong or 'なし'}")
sys.exit(bool(missing or wrong))
