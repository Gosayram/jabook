#!/usr/bin/env python3
"""Android Auto on the jabook-auto emulator: real Android Auto + Desktop Head Unit (DHU).

    python3 tools/emulator/android_auto.py [--screen 720p|1080p|800x480] [--night] [--rotary]
                                           [--aa-bundle test_results/android_auto.apk]
    make dhu DHU_SCREEN=1080p DHU_NIGHT=1

Steps (each is skipped when already done, so it is safe to rerun):
 1. The AVD ships only a 1.2.x "stub" Android Auto and Play calls the full app incompatible:
    install the full split bundle (.apkm/.apks zip of base + split_config.*.apk) over it.
    Android itself rejects a bundle not signed with Google's key (update of a system package).
 2. Notification access for Android Auto (it hangs on first projection without it).
 3. Developer mode + "Start head unit server" — Android Auto has no adb hook for these, so the
    script drives its settings UI; if a step can't be found it says what to tap by hand.
 4. `adb emu redir add tcp:5277:5277` instead of `adb forward`: a forward dies with any adb
    transport hiccup and kills the projection, the emulator redirect does not.
 5. Launch DHU with a stock SDK config (+ night mode / rotary input on request).
"""

import argparse
import pathlib
import re
import subprocess
import sys
import tempfile
import time
import zipfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from jabook_auto import SDK, SERIAL, adb  # noqa: E402

PKG = "com.google.android.projection.gearhead"
SETTINGS = f"{PKG}/.companion.settings.DefaultSettingsActivity"
NOTIFICATION_LISTENER = f"{PKG}/com.google.android.gearhead.notifications.SharedNotificationListenerManager$ListenerService"
DHU_DIR = SDK / "extras/google/auto"
COMMAND_FILE = pathlib.Path("/tmp/jabook-dhu.cmd")  # fixed path: macOS gettempdir() is a per-user /var/folders dir
SCREENS = {"800x480": "default.ini", "720p": "default_720p.ini", "1080p": "default_1080p.ini"}
NODE = re.compile(r"<node [^>]*>")
ATTR = re.compile(r' (?:text|content-desc)="([^"]*)"')
BOUNDS = re.compile(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')


def ui_nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/aa-ui.xml")
    xml = adb("shell", "cat", "/sdcard/aa-ui.xml")
    nodes = []
    for match in NODE.finditer(xml):
        attrs = match.group(0)
        bounds = BOUNDS.search(attrs)
        if not bounds:
            continue
        x1, y1, x2, y2 = map(int, bounds.groups())
        # A node carries both text and content-desc (icons: text="" + content-desc="More options").
        for label in ATTR.findall(attrs):
            if label:
                nodes.append((label, ((x1 + x2) // 2, (y1 + y2) // 2)))
    return nodes


def find(pattern, scrolls=0):
    """Center of the first node whose text/description matches; scrolls the list down up to `scrolls` times."""
    rx = re.compile(pattern)
    for attempt in range(scrolls + 1):
        for text, center in ui_nodes():
            if rx.search(text):
                return center
        if attempt < scrolls:
            adb("shell", "input", "swipe", "540", "1800", "540", "700", "250")
            time.sleep(0.8)
    return None


def wait_for(pattern, timeout=8.0):
    """find() polled until the node shows up: activities and menus appear asynchronously."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        center = find(pattern)
        if center:
            return center
        time.sleep(0.7)
    return None


def tap(center, times=1):
    for _ in range(times):
        adb("shell", "input", "tap", str(center[0]), str(center[1]))
        time.sleep(0.15 if times > 1 else 1.0)


def installed_version():
    out = adb("shell", "dumpsys", "package", PKG)
    match = re.search(r"versionName=(\S+)", out)
    return match.group(1) if match else ""


def ensure_full_android_auto(bundle):
    version = installed_version()
    if version and "stub" not in version:
        print(f"Android Auto {version}")
        return
    if not bundle:
        sys.exit(
            f"Android Auto here is only the stub ({version or 'missing'}). Download the arm64-v8a bundle "
            "(.apkm/.apks) and pass --aa-bundle PATH (make dhu AA_BUNDLE=PATH)."
        )
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(bundle) as archive:
        apks = [n for n in archive.namelist() if n.endswith(".apk") and "/" not in n]
        if "base.apk" not in apks:
            sys.exit(f"{bundle}: no base.apk inside — not a split bundle")
        archive.extractall(tmp, members=apks)  # flat names only, nothing outside tmp
        # Keep only the splits this device can use; unknown ABIs/locales would fail the install.
        keep = [a for a in apks if a == "base.apk" or not re.search(r"armeabi|x86", a)]
        print(f"Installing Android Auto from {bundle} ({', '.join(keep)}) ...")
        result = subprocess.run(
            ["adb", "-s", SERIAL, "install-multiple", "-r", *[str(pathlib.Path(tmp) / a) for a in keep]],
            capture_output=True, text=True,
        )
        if "Success" not in result.stdout:
            sys.exit(f"install failed: {result.stdout.strip()} {result.stderr.strip()}")
    print(f"Android Auto {installed_version()}")


def ensure_unknown_sources():
    """Android Auto hides apps not installed from Play (our adb dev build) unless Developer settings →
    Unknown sources is on. The row's checkbox is a sibling node, matched by vertical position."""
    adb("shell", "am", "start", "-n", SETTINGS)
    more = wait_for(r"^More options$")
    if not more:
        return
    tap(more)
    dev = wait_for(r"^Developer settings$", timeout=4)
    if not dev:
        return
    tap(dev)
    row = wait_for(r"^Unknown sources$", timeout=5) or find(r"^Unknown sources$", scrolls=4)
    if row:
        xml = adb("shell", "cat", "/sdcard/aa-ui.xml")
        for node in NODE.findall(xml):
            bounds = BOUNDS.search(node)
            if 'checkable="true"' in node and 'checked="false"' in node and bounds:
                y1, y2 = int(bounds.group(2)), int(bounds.group(4))
                if y1 <= row[1] <= y2:
                    tap(((int(bounds.group(1)) + int(bounds.group(3))) // 2, (y1 + y2) // 2))
                    print("Enabled Android Auto → Unknown sources")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")


def head_unit_server_running():
    return ":5277" in adb("shell", "ss -tln 2>/dev/null || netstat -tln")


def ensure_head_unit_server():
    # Always restart: after a DHU disconnect the server keeps listening but stops accepting
    # (connections pile up in the backlog and the next DHU "connects" to a dead projection).
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)

    def open_menu_item():
        adb("shell", "am", "start", "-S", "-n", SETTINGS)  # -S: fresh, scrolled to the top
        more = wait_for(r"^More options$")
        if not more:
            return None
        tap(more)
        return wait_for(r"Start head unit server", timeout=4)

    start = open_menu_item()
    if not start:
        # Developer mode is off: "Version" sits at the very bottom; 10 taps + "Allow development settings? → OK".
        adb("shell", "input", "keyevent", "KEYCODE_BACK")  # close the overflow menu
        version = find(r"^Version", scrolls=10)
        if version:
            tap(version, times=10)
            ok = wait_for(r"^(OK|ОК)$", timeout=4)
            if ok:
                tap(ok)
            start = open_menu_item()
    if start:
        tap(start)
        for _ in range(10):
            if head_unit_server_running():
                break
            time.sleep(1)
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
    if not head_unit_server_running():
        sys.exit(
            "Head unit server is not running. On the emulator: Android Auto settings → scroll to Version, "
            "tap it 10×, then ⋮ → Start head unit server; rerun this script."
        )
    print("Head unit server listening on 5277")


def accept_first_run(timeout=45.0):
    """The first projection waits on the phone: "Welcome to Android Auto → Continue" + runtime
    permission dialogs ("When safe, check your phone" on the car). Tap through them (test device)."""
    prompts = r"^(Continue|Allow|While using the app|Got it|Accept)$"
    deadline = time.monotonic() + timeout
    idle = 0
    while time.monotonic() < deadline and idle < 6:
        center = find(prompts)
        if center:
            tap(center)
            idle = 0
        else:
            idle += 1
            time.sleep(1.5)


def dhu_config(screen, night):
    configs = [DHU_DIR / "config" / SCREENS[screen]]
    if night:
        night_ini = pathlib.Path(tempfile.gettempdir()) / "jabook-dhu-night.ini"
        night_ini.write_text("[sensors]\nnight_mode = true\n")
        configs.append(night_ini)
    return configs


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--screen", choices=sorted(SCREENS), default="1080p")
    parser.add_argument("--night", action="store_true", help="start in night mode (console: day / night)")
    parser.add_argument("--rotary", action="store_true", help="rotary-controller input instead of touch")
    parser.add_argument("--aa-bundle", type=pathlib.Path, help="full Android Auto split bundle to replace the stub")
    args = parser.parse_args()

    if SERIAL not in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout:
        sys.exit(f"{SERIAL} is not running: make auto-emu DEVICE=android-auto")
    ensure_full_android_auto(args.aa_bundle)
    # Single-quoted: adb joins args into one device-shell line, which would expand "$ListenerService".
    adb("shell", f"cmd notification allow_listener '{NOTIFICATION_LISTENER}'")
    ensure_head_unit_server()
    ensure_unknown_sources()
    adb("emu", "redir", "add", "tcp:5277:5277")

    dhu = DHU_DIR / "desktop-head-unit"
    if not dhu.exists():
        subprocess.run([SDK / "cmdline-tools/latest/bin/sdkmanager", "extras;google;auto"], stdin=subprocess.DEVNULL, check=True)
    dhu.chmod(0o755)
    cmd = [str(dhu)]
    for config in dhu_config(args.screen, args.night):
        cmd += ["-c", str(config)]
    if args.rotary:
        cmd += ["-i", "rotary"]
    print("DHU console: day | night | screenshot f.png (after 'focus video') | dpad … | tap x y | quit")
    # DHU reads its console from stdin and must run from its own dir (bundled libusb).
    if sys.stdin.isatty():
        dhu_proc = subprocess.Popen(cmd, cwd=DHU_DIR)
        accept_first_run()
        dhu_proc.wait()
        return
    # No terminal (background/CI): EOF on stdin would quit DHU at once. Feed it lines appended
    # to COMMAND_FILE instead, e.g. `echo night >> /tmp/jabook-dhu.cmd`.
    COMMAND_FILE.write_text("")
    print(f"No terminal: send console commands with  echo <cmd> >> {COMMAND_FILE}")
    dhu_proc = subprocess.Popen(cmd, cwd=DHU_DIR, stdin=subprocess.PIPE, text=True)
    assert dhu_proc.stdin is not None
    accept_first_run()
    with COMMAND_FILE.open() as commands:
        while dhu_proc.poll() is None:
            line = commands.readline()
            if not line:
                time.sleep(0.3)
                continue
            dhu_proc.stdin.write(line)
            dhu_proc.stdin.flush()


if __name__ == "__main__":
    main()
