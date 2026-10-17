#!/usr/bin/env python3
"""Read-only audit of a phone over adb: where the storage and the memory go. It changes nothing on the phone.

    python3 scripts/phone-audit.py [-s SERIAL]

Needs `adb` on the PATH and USB debugging allowed on the phone.
"""

import argparse
import json
import re
import subprocess
import sys


def adb(serial: str | None, *args: str) -> str:
    cmd = ["adb", *(["-s", serial] if serial else []), *args]
    return subprocess.run(cmd, capture_output=True, text=True, timeout=120).stdout


def array(text: str, name: str) -> list:
    found = re.search(rf"^{name}: (\[.*\])", text, re.M)
    return json.loads(found.group(1)) if found else []


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("-s", dest="serial", help="the device, when more than one is connected")
    parser.add_argument("-n", dest="top", type=int, default=15, help="how many apps to list")
    args = parser.parse_args()

    disk = adb(args.serial, "shell", "dumpsys", "diskstats")
    if "Data-Free" not in disk:
        print("Could not read the phone. Is it connected and USB debugging allowed?", file=sys.stderr)
        return 1
    gb = 1e9
    print("STORAGE")
    print("  " + re.search(r"^Data-Free: .*", disk, re.M).group(0))
    for label in ("Photos", "Videos", "Audio", "Downloads", "Documents", "System", "Other"):
        found = re.search(rf"^{label} Size: (\d+)", disk, re.M)
        if found:
            print(f"  {label:10} {int(found.group(1)) / gb:6.1f} GB")
    names, app, data, cache = (array(disk, n) for n in ("Package Names", "App Sizes", "App Data Sizes", "Cache Sizes"))
    rows = sorted(((a + d + c, n, a, d, c) for n, a, d, c in zip(names, app, data, cache)), reverse=True)
    print(f"  {'Apps':10} {sum(r[0] for r in rows) / gb:6.1f} GB in {len(rows)} packages")
    print(f"\nLARGEST APPS (GB: total, program, data, cache)")
    for total, name, a, d, c in rows[: args.top]:
        print(f"  {total / gb:5.2f}  {a / gb:5.2f} {d / gb:5.2f} {c / gb:5.2f}  {name}")

    meminfo = adb(args.serial, "shell", "dumpsys", "meminfo")
    print("\nMEMORY")
    for line in re.findall(r"^ *(?:Total RAM|Free RAM|Used RAM|ZRAM):.*", meminfo, re.M):
        print(" ", line.strip())
    print(f"\nLARGEST PROCESSES (PSS)")
    block = meminfo.split("Total PSS by process:")[-1].split("Total PSS by OOM")[0]
    for line in block.strip().splitlines()[: args.top]:
        print(" ", line.strip()[:100])
    return 0


if __name__ == "__main__":
    sys.exit(main())
