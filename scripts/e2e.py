#!/usr/bin/env python3
"""エミュレーターで1回の運行を通しで記録し、結果を検証する。

画面を消してDozeを強制した状態で 走行→停車(5分超)→走行 を再現し、
途中でアプリのプロセスを強制終了し、最後に端末の再起動も行う。
停車するのは海老名SA(下り)の中で、SAの名前が記録に付くことも確かめる。
"""
import base64, csv, io, os, re, sqlite3, subprocess, sys, tempfile, threading, time, unicodedata
from datetime import datetime

PKG = "jp.nippo.unko"
OUT = "e2e-out"
os.makedirs(OUT, exist_ok=True)
pos = [35.4306, 139.3905]  # 海老名SA(下り)の約900m西。東へ走ると敷地を通る
SA_LNG = 139.4006  # 敷地の中ほど
speed = [0.0]  # 東向き m/s
running = True
failures = []


def adb(*a, check=False, timeout=60):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return ""
    if check and r.returncode:
        raise RuntimeError(f"adb {a}: {r.stderr.decode()}")
    return r.stdout.decode(errors="replace")


def sh(cmd, **k):
    return adb("shell", cmd, **k)


def feed():
    while running:
        t = time.time()
        adb("emu", "geo", "fix", f"{pos[1]:.6f}", f"{pos[0]:.6f}", timeout=10)
        time.sleep(max(0, 1 - (time.time() - t)))
        pos[1] += speed[0] * (time.time() - t) / 90_400


def note(ok, msg):
    print(f"::{'notice' if ok else 'error'}::{'OK' if ok else 'NG'} {msg}", flush=True)
    if not ok:
        failures.append(msg)


def dump():
    sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
    xml = sh("cat /sdcard/ui.xml")
    # エミュレーター側の「応答していません」が重なったら待機を選ぶ
    m = re.search(r'resource-id="android:id/aerr_wait"[^>]*bounds="\[(\d+),(\d+)\]', xml)
    if m:
        print("::notice::システムの応答なし表示を閉じた:", re.findall(r'text="([^"]+)"', xml), flush=True)
        sh(f"input tap {int(m[1]) + 40} {int(m[2]) + 40}")
        time.sleep(2)
        return dump()
    return xml


def tap(text, tries=15, last=False, attr="(?:text|content-desc)"):
    """文字を含む部品を押す。複数あれば最初のもの、[last] なら最後のもの。"""
    for _ in range(tries):
        m = re.findall(r'%s="[^"]*%s[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % (attr, re.escape(text)), dump())
        if m:
            x1, y1, x2, y2 = map(int, m[-1 if last else 0])
            sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
            time.sleep(2)
            return
        time.sleep(1)
    shot("fail")
    print("表示中の文字:", re.findall(r'text="([^"]+)"', dump()))
    print(sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'"))
    raise RuntimeError(f"「{text}」が画面にない")


def enter(text):
    """開いている画面の入力欄に書く。adbから送れるのは英数字だけ。"""
    tap("android.widget.EditText", attr="class")
    sh(f"input text {text}")
    time.sleep(1)


def scroll():
    """画面より下にある部品を出す。全部が収まっているときは何も起きない。"""
    sh("input swipe 540 1900 540 900 300")
    time.sleep(2)


def ready():
    """初回の準備画面を閉じる。"""
    time.sleep(3)
    scroll()
    tap("準備完了")


def read_all(swipes=3):
    """詳細の一覧を下まで送りながら、表示された文字を集める。"""
    xml = dump()
    for _ in range(swipes):
        sh("input swipe 540 2100 540 1500 400")
        time.sleep(1)
        xml += dump()
    return xml


def top(text):
    """その文字の部品のうち、いちばん上にあるものの高さ。"""
    found = re.findall(r'text="%s"[^>]*bounds="\[\d+,(\d+)\]' % re.escape(text), dump())
    return min(map(int, found), default=10**6)


def show(name, image, quality=55):
    buf = io.BytesIO()
    image.convert("RGB").save(buf, "JPEG", quality=quality)
    print(f"IMG {name} {base64.b64encode(buf.getvalue()).decode()}", flush=True)


def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    try:
        from PIL import Image
        image = Image.open(f"{OUT}/{name}.png").convert("RGB")
        image.thumbnail((800, 800))  # 横向きの画面も縦横の比を保つ
        show(name, image)
    except Exception as e:  # noqa: BLE001  画像はあくまで参考。検証は続ける
        print("画像を出力できない:", e)


def route_visible(name, bottom=0.5):
    """経路の線の色(濃紺)が、地図の範囲(画面の上から[bottom]まで)に横長に写っているか。"""
    from PIL import Image
    im = Image.open(f"{OUT}/{name}.png").convert("RGB")
    w, h = im.size
    px = im.load()
    best = 0
    for y in range(h // 10, int(h * bottom), 2):
        n = sum(abs(px[x, y][0] - 27) + abs(px[x, y][1] - 46) + abs(px[x, y][2] - 110) < 40 for x in range(0, w, 4))
        best = max(best, n / (w / 4))
    note(best > 0.4, f"経路の線が見える ({name}: 横幅の{best:.0%})")


def db():
    # 前回のコピーの一時ファイルと混ざらないよう、毎回新しい場所に置く
    d = tempfile.mkdtemp(dir=OUT)
    for suffix in ("", "-wal"):
        with open(f"{d}/unko.db{suffix}", "wb") as f:
            f.write(subprocess.run(["adb", "exec-out", "run-as", PKG, "cat", f"databases/unko.db{suffix}"], capture_output=True).stdout)
    return sqlite3.connect(f"{d}/unko.db")


def points():
    c = db()
    return [r[0] for r in c.execute("select t from point where tripId=(select max(id) from trip) order by t")]


def sleep_device():
    sh("dumpsys battery unplug")
    sh("input keyevent 223")
    time.sleep(2)
    sh("dumpsys deviceidle force-idle deep")
    return sh("dumpsys deviceidle get deep").strip()


def wake():
    sh("dumpsys deviceidle unforce")
    sh("dumpsys battery reset")
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    time.sleep(2)


def service_running():
    return "RecordingService" in sh(f"dumpsys activity services {PKG}")


def main():
    global running
    adb("install", "-r", "-g", sys.argv[1], check=True, timeout=180)
    sh(f"dumpsys deviceidle whitelist +{PKG}")
    sh("cmd location set-location-enabled true")
    adb("shell", "run-as", PKG, "mkdir", "-p", "shared_prefs")
    sh(f"""run-as {PKG} sh -c 'echo "<map><boolean name=\\"setupSeen\\" value=\\"true\\"/></map>" > shared_prefs/settings.xml'""")
    threading.Thread(target=feed, daemon=True).start()

    sh(f"am start -W -n {PKG}/.MainActivity")
    time.sleep(3)
    shot("1-home")
    speed[0] = 12
    tap("運行開始")
    time.sleep(8)
    shot("2-driving")
    note(service_running(), "開始を押すと記録サービスが動く")

    mode = sleep_device()
    note(mode == "IDLE", f"画面オフでDozeに入った ({mode})")
    while pos[1] < SA_LNG:
        time.sleep(0.5)
    speed[0] = 0
    stopped = time.time()
    time.sleep(120)

    pid = sh(f"pidof {PKG}").strip()
    print("強制終了:", pid, sh(f"su 0 kill -9 {pid} 2>&1"))
    killed = time.time()
    while time.time() - killed < 90 and (not service_running() or sh(f"pidof {PKG}").strip() in ("", pid)):
        time.sleep(2)
    newpid = sh(f"pidof {PKG}").strip()
    note(newpid not in ("", pid), f"強制終了後、自動で {time.time() - killed:.0f} 秒以内に再開した")

    time.sleep(max(0, 330 - (time.time() - stopped)))
    speed[0] = 12
    moved = time.time()
    time.sleep(60)
    mode = sh("dumpsys deviceidle get deep").strip()
    p = points()
    span = (p[-1] - p[0]) / 1000
    biggest = max((b - a) / 1000 for a, b in zip(p, p[1:]))
    note(biggest < 60, f"スリープ中の測位 {len(p)}件 / {span:.0f}秒、最大の間隔 {biggest:.1f}秒 (Doze={mode})")

    wake()
    sh(f"am start -W -n {PKG}/.MainActivity")
    time.sleep(3)
    shot("3-driving-again")

    before = len(p)
    adb("reboot")
    time.sleep(10)
    adb("wait-for-device", timeout=180)
    for _ in range(120):
        if sh("getprop sys.boot_completed").strip() == "1":
            break
        time.sleep(1)
    for _ in range(60):
        if service_running():
            break
        time.sleep(1)
    time.sleep(25)
    n = len(points())
    note(service_running() and n > before, f"端末の再起動後、画面を開かずに再開した (測位 {before}→{n}件)")

    speed[0] = 0
    wake()
    sh("am start -W -n %s/.MainActivity" % PKG)
    time.sleep(4)
    tap("運行終了")
    shot("4-confirm")
    tap("終了する")
    time.sleep(2)
    note(not service_running(), "運行終了で記録サービスが止まる")
    c = db()
    start, end, dist, drive, stop = c.execute("select startedAt, endedAt, distanceM, driveMs, stopMs from trip").fetchone()
    minutes = end // 60000 - start // 60000
    note((drive + stop) // 60000 == minutes, f"集計: {dist:.0f}m 走行{drive // 60000}分 停車{stop // 60000}分 (時計の表示では{minutes}分間)")
    note(1800 < dist < 3300, f"距離が妥当 ({dist:.0f}m)")

    tap("履歴")
    shot("5-history")
    tap("停車")
    time.sleep(12)
    shot("6-detail")
    route_visible("6-detail")
    full_screen_map()
    text = read_all()
    shot("6-detail-list")
    note(all(w in text for w in ("走行1", "停車1", "Googleマップで開く")), "詳細に走行と停車とリンクが並ぶ")
    note("海老名SA(下り)" in text, "SAに停車すると、SAの名前が付く")
    note(exported_stop(moved - stopped)[5] == "海老名SA(下り)", "CSVにもSAの名前が入る")
    print("::notice::住所の表示:", sorted(set(re.findall(r'text="([^"]*(?:[都道府県]|住所)[^"]*)"', text))))
    tap("Googleマップで開く")
    time.sleep(4)
    acts = sh("dumpsys activity activities")
    links = re.findall(r"dat=https://\S*google\S*", acts)
    focus = " ".join(sh("dumpsys window | grep mCurrentFocus").split())
    text = logs()
    print("動作記録:", *text, sep="\n  ")
    note(any("アプリが止まった" in t for t in text), "動作記録に強制終了が残る")
    note(any("記録を再開" in t for t in text), "動作記録に再開が残る")
    note(bool(links) and PKG not in focus, f"リンクがGoogleマップを開く ({links[:1]} {focus})")
    shot("7-maps")


def full_screen_map():
    """開いている詳細画面の地図を全画面にして、元に戻す。"""
    tap("地図を全画面にする")
    time.sleep(3)
    shot("6-full")
    xml = dump()
    note("全画面を閉じる" in xml and "走行1" not in xml, "地図を全画面にできる")
    route_visible("6-full", 0.75)
    sh("input swipe 540 1200 540 2100 300")  # 地図を動かしてから、経路全体に戻す
    time.sleep(1)
    tap("経路全体を表示")
    shot("6-full-whole")
    route_visible("6-full-whole", 0.75)
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    time.sleep(8)
    shot("6-full-landscape")
    note("全画面を閉じる" in dump(), "横向きにしても全画面のまま")
    route_visible("6-full-landscape", 0.85)
    sh("settings put system user_rotation 0")
    time.sleep(8)
    sh("input keyevent 4")
    time.sleep(3)
    note("走行1" in dump(), "戻る操作で全画面を閉じて、一覧に戻る")
    tap("地図を全画面にする")
    tap("全画面を閉じる")
    note("走行1" in dump(), "閉じるボタンで一覧に戻る")


def exported_stop(actual):
    """開いている詳細画面からCSVを書き出し、停車の長さを秒の単位で確かめる。"""
    tap("メニュー")
    tap("CSV(表計算)で書き出す")
    time.sleep(3)
    rows = csv.reader(io.StringIO(sh(f"run-as {PKG} sh -c 'cat cache/export/*.csv'")))
    row = next(r for r in rows if r[0] == "停車1")
    start, end = (datetime.strptime(v, "%Y/%m/%d %H:%M:%S") for v in row[1:3])
    error = (end - start).total_seconds() - actual
    note(abs(error) < 25, f"停車時間の誤差 {error:+.0f}秒 (実際 {actual:.0f}秒)")
    sh("input keyevent 4")  # 共有先の一覧を閉じる
    time.sleep(2)
    return row


def finish_trip():
    tap("運行終了")
    tap("終了する")
    time.sleep(2)


def names(apk):
    """車種、地点名、月の集計、PDF、履歴の削除。配布用ビルドで通しで使う。"""
    adb("install", "-g", apk, check=True, timeout=180)
    sh(f"dumpsys deviceidle whitelist +{PKG}")
    sh("cmd location set-location-enabled true")
    threading.Thread(target=feed, daemon=True).start()
    sh(f"am start -W -n {PKG}/.MainActivity")
    ready()
    tap("設定")
    for name in ("2t-Truck", "HiAce"):
        tap("車種を追加")
        enter(name)
        shot(f"20-enter-{name}")
        tap("追加する")
    shot("21-vehicles")
    tap("戻る")
    xml = dump()
    note("2t-Truck" in xml and "HiAce" not in xml, "最初に登録した車種が、スタート画面の初期値になる")
    tap("設定")
    tap("HiAceを上へ")
    shot("21-vehicles-reordered")
    tap("戻る")
    xml = dump()
    note("2t-Truck" in xml and "HiAce" not in xml, "車種を並べ替えても、初期値は変わらない")
    tap("2t-Truck")
    shot("22-vehicle-menu")
    note(top("HiAce") < top("2t-Truck"), "プルダウンが並べ替えた順になる")
    tap("HiAce")
    speed[0] = 12
    tap("運行開始")
    time.sleep(30)
    note("HiAce" in dump(), "選んだ車種で記録する")
    speed[0] = 0
    time.sleep(5)
    finish_trip()
    xml = dump()
    note("待機中" in xml and "2t-Truck" in xml and "HiAce" not in xml, "終了すると、スタート画面が初期状態に戻る")
    shot("23-finished")

    tap("履歴")
    note("HiAce" in dump(), "履歴に車種が出る")
    shot("24-history")
    tap("停車")
    time.sleep(8)
    scroll()
    tap("地点名を登録", last=True)  # 到着した場所
    enter("Souko-A")
    shot("25-place")
    tap("登録する")
    note("Souko-A" in dump(), "記録済みの地点に名前を登録できる")
    for _ in range(2):
        tap("戻る")
    tap("運行開始")  # 同じ場所から次の運行
    time.sleep(15)
    finish_trip()
    tap("履歴")
    tap("停車")
    time.sleep(8)
    shot("26-named")
    note("Souko-A" in read_all(1), "次の運行でも、登録した名前が自動で付く")

    tap("戻る")
    tap("集計とPDF")
    shot("27-month")
    xml = dump()
    note("HiAce" in xml and "2t-Truck" in xml and "日別" in xml, "月の集計に車種別と日別が出る")
    for button in ("月報をPDFにする", "日報PDF"):
        tap(button)
        tap("この端末に保存", tries=30)
        shot("28-saved" if button == "日報PDF" else "28-saved-month")
        tap("閉じる")
    pdfs()
    delete_history()


def delete_history():
    """履歴を選んで削除できる。月の集計画面から始める。"""
    def rows():
        return len(re.findall(r'text="走行 [^"]*停車 [^"]*"', dump()))

    tap("戻る")
    note(rows() == 2, "削除する前は、運行が2件ある")
    tap("選んで削除")
    tap("停車")
    shot("30-history-select")
    tap("1件を削除")
    shot("31-history-confirm")
    tap("削除する")
    note(rows() == 1, "選んだ運行だけを削除できる")
    tap("選んで削除")
    tap("すべて選択")
    tap("1件を削除")
    tap("削除する")
    note("まだ記録がありません" in dump(), "すべて選んで削除できる")
    shot("32-history-empty")


def pdfs():
    """「ダウンロード」に保存したPDFを取り出し、文字と見た目を確かめる。"""
    import pypdfium2
    text = {}
    for file in sh("ls /sdcard/Download").splitlines():
        if not file.endswith(".pdf"):
            continue
        adb("pull", f"/sdcard/Download/{file}", f"{OUT}/{file}", check=True)
        pdf = pypdfium2.PdfDocument(f"{OUT}/{file}")
        kind = "daily" if "日報" in file else "monthly"
        # 取り出した文字は見た目が同じ別の文字(部首)になっているので、普通の漢字に直す
        text[kind] = unicodedata.normalize("NFKC", "".join(page.get_textpage().get_text_range() for page in pdf))
        show(f"29-pdf-{kind}", pdf[0].render(scale=1.5).to_pil(), 70)
        print(f"PDF {file}: {len(pdf)}ページ\n{text[kind]}")
    note("HiAce" in text.get("monthly", "") and "2t-Truck" in text.get("monthly", ""), "月報をPDFで保存できる")
    note("Souko-A" in text.get("daily", ""), "日報をPDFで保存でき、地点名が載る")
    found = re.findall(r"([\d.]+)km (\d+)分 (\d+)分", text.get("monthly", "").split("運行別")[-1])
    *rows, total = [[round(float(v) * 10) for v in r] for r in found] or [None]
    note(len(rows) == 2 and [sum(c) for c in zip(*rows)] == total, f"月報の内訳を足すと合計になる ({found})")


def logs():
    return [r[0] for r in db().execute("select text from log order by t")]


def gps_backup():
    """Googleの位置情報サービスを止めても、画面を消したまま端末のGPSで 走行→停車→走行 を記録できる。"""
    adb("install", "-r", "-g", sys.argv[1], check=True, timeout=180)
    sh(f"dumpsys deviceidle whitelist +{PKG}")
    sh("cmd location set-location-enabled true")
    threading.Thread(target=feed, daemon=True).start()
    sh(f"am start -W -n {PKG}/.MainActivity")
    ready()
    speed[0] = 12
    tap("運行開始")
    time.sleep(20)
    before = len(points())
    print("Google停止:", sh("su 0 pm disable-user --user 0 com.google.android.gms 2>&1; su 0 am force-stop com.google.android.gms 2>&1"))
    note("com.google.android.gms" in sh("pm list packages -d"), "Googleの位置情報サービスを止めた")
    mode = sleep_device()
    note(mode == "IDLE", f"画面オフでDozeに入った ({mode})")
    time.sleep(60)
    speed[0] = 0
    stopped = time.time()
    time.sleep(330)
    speed[0] = 12
    moved = time.time()
    time.sleep(60)
    speed[0] = 0
    p = points()
    biggest = max((b - a) / 1000 for a, b in zip(p, p[1:]))
    note(len(p) > before + 50 and biggest < 60, f"GPSだけで記録が続いた (測位 {before}→{len(p)}件、最大の間隔 {biggest:.1f}秒)")
    sh("su 0 pm enable com.google.android.gms")
    wake()
    sh(f"am start -W -n {PKG}/.MainActivity")
    time.sleep(3)
    tap("運行終了")
    tap("終了する")
    dist, = db().execute("select distanceM from trip").fetchone()
    note(1100 < dist < 2600, f"距離が妥当 ({dist:.0f}m)")
    tap("履歴")
    tap("停車")
    time.sleep(8)
    exported_stop(moved - stopped)
    for _ in range(2):
        tap("戻る")
    text = logs()
    print("動作記録:", *text, sep="\n  ")
    note(any("GPSを直接利用(" in t for t in text), "動作記録に切り替えが残る")
    note(any("深いスリープに入った" in t for t in text), "動作記録にスリープが残る")
    tap("設定")
    shot("12-settings")
    tap("動作記録を見る")
    shot("13-log")


def offline_map():
    """通信できず、地図の控えもない状態でも、経路の線と一覧は見られる。"""
    for _ in range(2):
        tap("戻る")
    tap("設定")
    tap("OpenFreeMap")
    sh("svc wifi disable; svc data disable")
    adb("root")
    time.sleep(3)
    sh(f"am force-stop {PKG}; rm -f /data/data/{PKG}/files/mbgl-offline.db*")
    sh(f"am start -W -n {PKG}/.MainActivity")
    tap("履歴")
    tap("停車")
    time.sleep(12)
    shot("11-offline")
    route_visible("11-offline")
    sh("svc wifi enable; svc data enable")
    note("Googleマップで開く" in dump(), "通信なしでも詳細を開ける")
    force_stopped()


def release_smoke(apk):
    """縮小処理をかけた配布用ビルドでも、記録と地図が動くことを確かめる。"""
    adb("uninstall", PKG)
    adb("install", "-g", apk, check=True, timeout=180)
    sh(f"dumpsys deviceidle whitelist +{PKG}")
    threading.Thread(target=feed, daemon=True).start()
    sh(f"am start -W -n {PKG}/.MainActivity")
    ready()
    speed[0] = 12
    tap("運行開始")
    time.sleep(30)
    tap("運行終了")
    tap("終了する")
    tap("履歴")
    tap("停車")
    time.sleep(12)
    shot("8-release-detail")
    route_visible("8-release-detail")
    xml = dump()
    kms = [float(x) for x in re.findall(r"([\d.]+)km", xml)]
    note("Googleマップで開く" in xml, "配布用ビルドで記録と詳細表示が動く")
    note(bool(kms) and max(kms) < 1.5, f"距離が妥当 ({kms})")
    for _ in range(2):
        tap("戻る")
    tap("設定")
    tap("地理院地図")
    shot("9-settings")
    tap("動作記録を見る")
    note("運行終了" in dump(), "配布用ビルドで動作記録を表示できる")
    tap("戻る")
    tap("戻る")
    tap("履歴")
    tap("停車")
    time.sleep(12)
    shot("10-gsi")
    route_visible("10-gsi")
    offline_map()


def force_stopped():
    """運行中に強制停止されたら、次に開いたときに知らせて記録を再開する。"""
    sh(f"am force-stop {PKG}; am start -W -n {PKG}/.MainActivity")
    tap("運行開始")
    time.sleep(8)
    sh(f"am force-stop {PKG}")
    time.sleep(5)
    note(not service_running(), "強制停止で記録が止まる")
    sh(f"am start -W -n {PKG}/.MainActivity")
    time.sleep(6)
    note("強制停止されました" in dump(), "強制停止されたことを画面で知らせる")
    note(service_running(), "開くと記録を再開する")
    shot("14-force-stopped")
    tap("準備画面を開く")
    shot("15-setup")
    sh("input keyevent 4")
    time.sleep(2)
    note("強制停止されました" not in dump(), "確かめた後は知らせを消す")
    tap("運行終了")
    tap("終了する")
    sh(f"dumpsys deviceidle whitelist -{PKG}; am force-stop {PKG}; am start -W -n {PKG}/.MainActivity")
    tap("運行開始")
    note("電池の設定が済んでいません" in dump() and not service_running(), "電池の設定が未完了なら開始前に確かめる")
    shot("16-battery")


try:
    sh("settings put global hide_error_dialogs 1")  # ホーム画面の応答なし表示などを重ねない
    {"trip": main, "backup": gps_backup, "release": lambda: release_smoke(sys.argv[1]), "names": lambda: names(sys.argv[1])}[sys.argv[2]]()
except Exception as e:  # noqa: BLE001
    note(False, f"中断: {e}")
finally:
    running = False
    with open(f"{OUT}/logcat.txt", "w") as f:
        f.write(sh("logcat -d -v time"))
    for line in re.findall(r".*(?: E/AndroidRuntime| W/Recording|Mbgl|ANR in).*", open(f"{OUT}/logcat.txt").read())[-60:]:
        print(line)
sys.exit(1 if failures else 0)
