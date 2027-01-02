"""OpenStreetMapのデータから、SA・PAの名前と敷地を取り出す。

    pip install osmium shapely
    python scripts/sapa.py japan-latest.osm.pbf > core/src/main/resources/sapa.tsv

japan-latest.osm.pbf は https://download.geofabrik.de/asia/japan.html などから取る。
SA・PAが増えたときは、これで作り直す。
"""
import collections
import math
import re
import sys
import unicodedata

import osmium
from shapely.geometry import Point, Polygon

SAPA = re.compile(r"(?<![A-Za-z])[SP]A(?![A-Za-z])")

# 元データの名前の誤りと、公式の呼び名と違うもの。
RENAME = {
    "船川原PA(下り)": "船河原PA(下り)",
    "本輪西展望所": "本輪西展望所(上り)",
    "川口PA(上り)": "川口ハイウェイオアシス(上り)",
    "市川PA(西向き)": "市川PA(西行き)",
    # 阪神高速は「上り・下り」を使わず、元データの付け方も場所によって逆なので、公式の呼び方にする。
    "中島PA(上り)": "中島PA(泉佐野方面)",
    "中島PA(下り)": "中島PA(神戸方面)",
    "泉大津PA(上り)": "泉大津PA(北行き)",
    "泉大津PA(下り)": "泉大津PA(南行き)",
    "前開PA(上り)": "前開PA(東行き)",
    "前開PA(下り)": "前開PA(西行き)",
    "白川PA(上り)": "白川PA(西行き)",
    "白川PA(下り)": "白川PA(東行き)",
    # 同じ建物の1階と3階で、GPSでは区別できない。
    "京橋PA(上り)": "京橋PA",
    "京橋PA(下り)": "京橋PA",
    # 片方向にしかない。
    "朝潮橋PA(上り)": "朝潮橋PA",
    "尼崎PA(上り)": "尼崎PA",
    "南芦屋浜PA(下り)": "南芦屋浜PA",
    "弁天町ミニPA(上り)": "弁天町ミニPA",
    "湊町PA(上り)": "湊町PA",
    "森小路ミニPA(上り)": "森小路ミニPA",
}

# 名前がないもの、常設ではないもの、高速道路のものと確かめられないもの。
SKIP = {"PA", "臨時PA", "槍ノ尾SA"}

# 敷地がSA・PAとして登録されていないもの。駐車場などの形で補う。
EXTRA = {
    "本吉PA": [
        "38.80176,141.53794 38.80200,141.53765 38.80220,141.53767 38.80246,141.53799 38.80229,141.53848 38.80216,141.53854",
    ],
    "津軽石PA": [
        "39.58346,141.93366 39.58317,141.93381 39.58404,141.93468 39.58410,141.93427",
        "39.58482,141.93571 39.58418,141.93511 39.58407,141.93506 39.58404,141.93533 39.58407,141.93544 39.58457,141.93592 39.58481,141.93588 39.58486,141.93580",
    ],
    "浪板PA": [
        "39.38905,141.93680 39.38871,141.93721 39.38935,141.93804 39.38966,141.93766",
    ],
    "高石PA": [
        "34.54186,135.43483 34.54050,135.43392 34.54040,135.43406 34.54179,135.43501",
    ],
    "天龍峡PA": [
        "35.43671,137.81456 35.43535,137.81353 35.43502,137.81341 35.43471,137.81352 35.43455,137.81362 35.43437,137.81382 35.43372,137.81493 35.43324,137.81587 35.43337,137.81581 35.43350,137.81563 35.43365,137.81554 35.43397,137.81551 35.43434,137.81554 35.43463,137.81568 35.43479,137.81588 35.43542,137.81616 35.43565,137.81638 35.43587,137.81638 35.43594,137.81630 35.43609,137.81583",
    ],
    "二丈PA": [
        "33.49547,130.05298 33.49536,130.05300 33.49552,130.05468 33.49566,130.05443",
    ],
}


def clean(raw):
    """「伊予灘ＳＡ（上り）」「錦秋湖サービスエリア」を「伊予灘SA(上り)」「錦秋湖SA」にそろえる。"""
    name = re.sub(r"\s", "", unicodedata.normalize("NFKC", raw))
    name = name.replace("サービスエリア", "SA").replace("パーキングエリア", "PA").replace("驒", "騨")
    if name in RENAME:
        return RENAME[name]
    # 「はわいSA・道の駅はわい」のような併記は、SA・PAの方だけにする。
    return next((part for part in re.split("[;/・]", name) if SAPA.search(part)), None)


def base(name):
    return re.sub(r"\(.*", "", name)


def read(path):
    """名前ごとの敷地の一覧と、敷地のない(点だけの)ものの一覧。"""
    areas, points = collections.defaultdict(list), {}
    tags = osmium.filter.TagFilter(("highway", "services"), ("highway", "rest_area"))
    for o in osmium.FileProcessor(path).with_areas(tags).with_filter(tags):
        name = clean(o.tags.get("name") or o.tags.get("name:ja") or "")
        if not name or name in SKIP:
            continue
        if o.is_node():
            points[name] = Point(o.location.lon, o.location.lat)
        elif o.is_area():
            areas[name] += [Polygon([(n.lon, n.lat) for n in ring]) for ring in o.outer_rings()]
    return areas, points


def tidy(areas, points):
    for name, shape in EXTRA.items():
        areas[name] += [Polygon([tuple(map(float, v.split(",")))[::-1] for v in s.split()]) for s in shape]
    known = {base(name) for name in areas}
    for name, p in points.items():
        if base(name) not in known:
            circle = p.buffer(1, 3).exterior.coords  # 半径30mの円
            k = 30 / 111_320
            areas[name].append(Polygon(
                [(p.x + (x - p.x) * k / math.cos(math.radians(p.y)), p.y + (y - p.y) * k) for x, y in circle]
            ))
    sided = collections.defaultdict(list)
    for name, shapes in areas.items():
        if name != base(name):
            sided[base(name)] += shapes
    for name, shapes in sorted(areas.items()):
        shapes = [s.buffer(0) if not s.is_valid else s for s in shapes]
        for i, s in enumerate(shapes):
            # 同じ名前の敷地の中にある建物と、上り・下りの両方をまとめて囲んだものは使わない。
            if any(i != j and t.covers(s) and (j < i or not s.covers(t)) for j, t in enumerate(shapes)):
                continue
            if any(s.distance(t) < 0.005 for t in sided.get(name, [])):
                continue
            yield name, s


def main(path):
    with osmium.io.Reader(path) as reader:
        date = reader.header().get("osmosis_replication_timestamp")
    print("# 全国の高速道路と有料道路のSA・PA。名前と、敷地の頂点(緯度,経度)。scripts/sapa.py で作った。")
    print(f"# © OpenStreetMap contributors (ODbL 1.0) https://www.openstreetmap.org/copyright {date}")
    for name, shape in tidy(*read(path)):
        ring = shape.simplify(0.00002).exterior.coords[:-1]
        print(name + "\t" + " ".join(f"{lat:.5f},{lng:.5f}" for lng, lat in ring))


main(sys.argv[1])
