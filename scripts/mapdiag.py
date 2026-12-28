#!/usr/bin/env python3
"""調査用: OpenFreeMapの地名が出ない条件を切り分ける。"""
import os, sys, time
sys.argv = [sys.argv[0], *sys.argv[1:]]
src = open("scripts/e2e.py").read().split("\ntry:\n    main()")[0]
exec(src)


def prefs(**k):
    b = "".join(f'<boolean name=\\"{n}\\" value=\\"true\\"/>' for n, v in k.items() if v)
    x = f'<map><boolean name=\\"setupSeen\\" value=\\"true\\"/><string name=\\"map\\">OPEN_FREE_MAP</string>{b}</map>'
    sh(f"am force-stop {PKG}")
    sh(f"run-as {PKG} mkdir -p shared_prefs")
    sh(f"run-as {PKG} sh -c 'echo \"{x}\" > shared_prefs/settings.xml'")


def anim(v):
    for n in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        sh(f"settings put global {n} {v}")


def look(name):
    sh("logcat -c")
    sh(f"am start -W -n {PKG}/.MainActivity")
    tap("履歴")
    tap("停車")
    time.sleep(20)
    shot(name)
    log = sh("logcat -d -v brief")
    print(name, [l for l in log.splitlines() if re.search(r"^[WE]/(Mbgl|libEGL|OpenGLRenderer|AndroidRuntime)|GPU Identifier", l)][:15], flush=True)


threading.Thread(target=feed, daemon=True).start()
for i, (variant, apk) in enumerate((("opengl", sys.argv[1]), ("vulkan", sys.argv[2]))):
    adb("uninstall", PKG)
    adb("install", "-g", apk, check=True, timeout=180)
    prefs()
    sh(f"am start -W -n {PKG}/.MainActivity")
    speed[0] = 12
    tap("運行開始")
    time.sleep(25)
    tap("運行終了")
    tap("終了する")
    for label, a, g in (("base", 0, False), ("anim", 1, False), ("noglyph", 0, True)):
        anim(a)
        prefs(noLocalGlyph=g)
        try:
            look(f"{variant}-{label}")
        except Exception as e:
            print("失敗", variant, label, e, flush=True)
