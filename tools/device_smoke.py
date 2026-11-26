#!/usr/bin/env python3
"""Run a synthetic, local-only ASR check on one explicitly authorized ADB device.

Does not read Telegram data, change connectivity/settings, or claim NPU execution.
"""
import argparse
import json
import re
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "dev.local.voice"
PHRASE = "Привет. Это проверка локальной расшифровки голосового сообщения. Встречаемся завтра в десять утра возле метро."


def command(args, **kwargs):
    return subprocess.run(args, check=True, capture_output=True, **kwargs)


def adb(*args, **kwargs):
    return command(["adb", *args], **kwargs)


def private_file(name):
    result = subprocess.run(
        ["adb", "shell", "-T", "run-as", PACKAGE, "cat", f"files/{name}"],
        capture_output=True,
    )
    return result.stdout.decode("utf-8", errors="replace") if result.returncode == 0 else ""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--install", action="store_true", help="Install/update this project's debug APK")
    parser.add_argument("--case", choices=["speech", "invalid", "silence"], default="speech")
    parser.add_argument("--timeout", type=int, default=120)
    parser.add_argument("--format", choices=["opus", "wav", "pcm"], default="opus")
    parser.add_argument("--fixture", type=Path, help="Existing synthetic audio speaking the built-in PHRASE, instead of eSpeak")
    args = parser.parse_args()
    devices = [line.split() for line in adb("devices", text=True).stdout.splitlines()[1:] if line.strip()]
    if len(devices) != 1 or devices[0][1] != "device":
        states = ", ".join(parts[1] for parts in devices) or "not connected"
        sys.exit(f"Need exactly one authorized device; current state: {states}. No device changes made.")

    out = ROOT / "artifacts" / time.strftime("%Y%m%d-%H%M%S")
    out.mkdir(parents=True)
    audio_name = {"opus": "sample.ogg", "wav": "sample.wav", "pcm": "sample.pcm"}[args.format]
    audio = out / audio_name
    codec = {"opus": ["-ar", "48000", "-c:a", "libopus", "-b:a", "24k"],
             "wav": ["-ar", "16000", "-c:a", "pcm_s16le"],
             "pcm": ["-ar", "16000", "-c:a", "pcm_s16le", "-f", "s16le"]}[args.format]
    if args.case == "speech":
        if args.fixture:
            fixture = args.fixture.resolve(strict=True)
        else:
            fixture = out / "source.wav"
            command(["espeak-ng", "-v", "ru", "-s", "145", "-w", str(fixture), PHRASE])
        command(["ffmpeg", "-nostdin", "-y", "-loglevel", "error", "-i", str(fixture),
                 "-ac", "1", *codec, str(audio)])
        (out / "expected.txt").write_text(PHRASE + "\n")
    elif args.case == "silence":
        command(["ffmpeg", "-nostdin", "-y", "-loglevel", "error", "-f", "lavfi", "-i",
                 "anullsrc=r=48000:cl=mono", "-t", "2", *codec, str(audio)])
    else:
        audio.write_bytes(b"Not an audio file. Synthetic decoder error test.\n")

    if args.install:
        print(adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"), text=True).stdout.strip())
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "run-as", PACKAGE, "mkdir", "-p", "files")
    adb("shell", "run-as", PACKAGE, "rm", "-f", "files/diagnostics.txt", "files/sample-result.txt")
    # The shell expression is constant; no filenames or input are interpolated into it.
    adb("shell", f"run-as {PACKAGE} sh -c 'cat > files/{audio_name}'", input=audio.read_bytes())
    metadata = {"case": args.case, "format": args.format, "npu_verified": False}
    for key in ["ro.product.model", "ro.build.version.release", "ro.build.version.sdk",
                "ro.build.version.oneui", "ro.soc.model", "ro.hardware", "ro.boot.verifiedbootstate"]:
        metadata[key] = adb("shell", "getprop", key, text=True).stdout.strip()
    (out / "device.json").write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n")
    launch = adb("shell", "am", "start", "-W", "-S", "-n", f"{PACKAGE}/.MainActivity", "--ez", "run_sample", "true",
                 "--es", "sample_file", audio_name, text=True)
    (out / "launch.txt").write_text(launch.stdout)
    deadline = time.monotonic() + args.timeout
    previous = ""
    while time.monotonic() < deadline:
        diagnostics = private_file("diagnostics.txt")
        if diagnostics != previous:
            print(diagnostics[len(previous):], end="", flush=True)
            previous = diagnostics
            (out / "diagnostics.txt").write_text(diagnostics)
        if "inference_success;" in diagnostics or "error=" in diagnostics:
            break
        if any(f"feature_status={state}" in diagnostics for state in ["UNAVAILABLE", "DOWNLOADABLE", "DOWNLOADING"]):
            break
        time.sleep(1)
    result = private_file("sample-result.txt")
    if result:
        (out / "transcript.txt").write_text(result + "\n")
        print("Transcript:", result)
    print("Artifacts:", out)
    print("NPU execution is NOT established by this test; inspect runtime evidence separately.")
    if "feature_status=AVAILABLE" not in previous:
        sys.exit("Advanced is not ready. Download with the app if offered; no Basic fallback was attempted.")
    if args.case == "speech" and not result:
        sys.exit("No completed transcript; see diagnostics.")
    if args.case == "speech":
        normalize = lambda text: re.findall(r"[а-яёa-z0-9]+", text.lower().replace("ё", "е"))
        expected, actual = normalize(PHRASE), normalize(result)
        row = list(range(len(actual) + 1))
        for i, word in enumerate(expected, 1):
            new = [i]
            for j, other in enumerate(actual, 1):
                new.append(min(new[-1] + 1, row[j] + 1, row[j-1] + (word != other)))
            row = new
        wer = row[-1] / len(expected)
        (out / "accuracy.json").write_text(json.dumps({"word_error_rate": wer, "reference_words": len(expected)}) + "\n")
        print(f"Synthetic sample WER: {wer:.1%}")
        if wer > 0.25:
            sys.exit("Transcript differs materially from the reference; recognition quality check FAILED.")
    if args.case != "speech" and "error=" not in previous:
        sys.exit("Expected an explicit error for the negative test; review diagnostics.")


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as exc:
        sys.exit(f"Command failed ({exc.returncode}): {exc.stderr.decode(errors='replace') if isinstance(exc.stderr, bytes) else exc.stderr}")
