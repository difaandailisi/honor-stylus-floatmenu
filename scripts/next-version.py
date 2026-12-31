#!/usr/bin/env python3
"""按版本命名规则（AGENTS.md 不变量 36）递增 versionCode 并派生 versionName。

用法：
    python scripts/next-version.py            # 递增 APP_VERSION_CODE 并写回 build.gradle.kts
    python scripts/next-version.py --dry-run  # 只预览，不修改文件
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GRADLE = ROOT / "app" / "build.gradle.kts"
BASE_CODE = 10
STEP_PER_MINOR = 5
LETTER_COUNT = 26


def version_name_for(code: int) -> str:
    if code < BASE_CODE:
        raise ValueError(f"versionCode must be >= {BASE_CODE}")
    step = code - BASE_CODE
    if step == 0:
        return "3.0"
    minor = (step - 1) // STEP_PER_MINOR
    letter = chr(ord("A") + (step - 1) % LETTER_COUNT)
    return f"3.{minor}{letter}"


def main() -> int:
    dry_run = "--dry-run" in sys.argv
    text = GRADLE.read_text(encoding="utf-8")
    match = re.search(r"val APP_VERSION_CODE\s*=\s*(\d+)", text)
    if not match:
        print("ERROR: APP_VERSION_CODE not found in app/build.gradle.kts", file=sys.stderr)
        return 1
    current = int(match.group(1))
    nxt = current + 1
    name = version_name_for(nxt)
    print(f"versionCode: {current} -> {nxt}")
    print(f"versionName: {version_name_for(current)} -> {name}")
    print(f"APK(debug):  BatteryAnalyzer-v{name}-debug.apk")
    print(f"APK(release): BatteryAnalyzer-v{name}-release.apk")
    if not dry_run:
        updated = text[:match.start(1)] + str(nxt) + text[match.end(1):]
        GRADLE.write_text(updated, encoding="utf-8")
        print(f"updated: {GRADLE}")
        print("next: python scripts/check-architecture.py && gradlew.bat :app:testDebugUnitTest ...")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
