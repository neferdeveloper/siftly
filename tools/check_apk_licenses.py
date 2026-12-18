#!/usr/bin/env python3
"""Check the Siftly APK without installing or running it."""

from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"
LEGACY = {
    "c56ae6777ffa4a3febed9b092cca343f568fc4b71f37d58cabcd90efe2b80f97": "cop_bosaltma.mp3",
    "9f0cd4d1dedc8d4de9c33bf5587ae3137d5949de5652f43fdaa6bfd55e97f399": "saga_kaydirma.mp3",
    "d2394e5057ece753629af1ea573fa2c3498b11773126043620a7f0961d32381a": "sola_kaydirma.mp3",
}
CUES = ("siftly_swipe_keep.wav", "siftly_swipe_trash.wav", "siftly_empty_trash.wav")
LICENSES = (
    "APACHE-2.0.txt", "BLURVIEW-3.2.0.txt", "GLIDE-4.16.0.txt",
    "IMPERIAL_SCRIPT_OFL.txt", "KOTLINX-COROUTINES-1.7.3.txt", "LEXEND_OFL.txt",
    "MDI-SVG.txt", "ONNXRUNTIME-1.22.0-MIT.txt", "ONNXRUNTIME-1.22.0-THIRD-PARTY.txt",
    "SIFTLY-MIT.txt",
)


def check_apk(path):
    expected_licenses = {
        "assets/licenses/" + name: ASSETS / "licenses" / name for name in LICENSES
    }
    expected_licenses["assets/TinyCLIP-LICENSE.txt"] = ASSETS / "TinyCLIP-LICENSE.txt"
    expected_licenses["assets/licenses/THIRD_PARTY_NOTICES.md"] = ROOT / "THIRD_PARTY_NOTICES.md"
    cues = {sha256((ROOT / "app/src/main/res/raw" / cue).read_bytes()).hexdigest(): cue for cue in CUES}
    failures = []
    with ZipFile(path) as apk:
        entries = set(apk.namelist())
        for name, expected in expected_licenses.items():
            if name not in entries:
                failures.append(f"Missing notice: {name}")
            elif not expected.is_file():
                failures.append(f"Missing source notice: {expected.relative_to(ROOT)}")
            elif apk.read(name) != expected.read_bytes():
                failures.append(f"Unexpected notice content: {name}")

        # APK release builds can rename Android resources. Identify their content instead.
        for info in apk.infolist():
            if info.filename.startswith("res/") and not info.is_dir():
                basename = info.filename.rsplit("/", 1)[-1]
                if basename in LEGACY.values():
                    failures.append(f"Legacy audio included: {basename}")
                    continue
                digest = sha256(apk.read(info)).hexdigest()
                if digest in LEGACY:
                    failures.append(f"Legacy audio included: {LEGACY[digest]} ({info.filename})")
                cue = cues.pop(digest, None)
                if cue and info.compress_type != ZIP_STORED:
                    failures.append(f"SoundPool cue compressed: {cue} ({info.filename})")
        failures.extend(f"Missing synthesized cue: {cue}" for cue in cues.values())
    return failures


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="+")
    args = parser.parse_args()
    errors = 0
    for apk in args.apk:
        failures = check_apk(apk)
        errors += len(failures)
        if failures:
            for failure in failures:
                print(f"{apk}: {failure}")
        else:
            print(f"{apk}: licenses and synthesized cues verified")
    return bool(errors)


if __name__ == "__main__":
    raise SystemExit(main())
