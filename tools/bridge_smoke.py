#!/usr/bin/env python3
"""Exercise the real cross-UID protocol using a bundled synthetic OGG, no account."""
import json
import argparse
import pathlib
import subprocess
import time

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts" / ("bridge-" + time.strftime("%Y%m%d-%H%M%S"))
OUT.mkdir(parents=True)


def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=True)


parser = argparse.ArgumentParser()
parser.add_argument("cases", nargs="*", default=["success", "invalid", "no_grant", "cancel", "recovery"])
for case in parser.parse_args().cases:
    assert case in ("success", "invalid", "no_grant", "cancel", "recovery"), case
    # Each case owns the foreground before the optional cancellation input.
    args = ["shell", "am", "start", "-W", "-S", "-n", "dev.local.bridgetest/.BridgeTestActivity"]
    if case in ("invalid", "no_grant"):
        args.extend(["--ez", case, "true"])
    if case == "cancel":
        args.extend(["--ez", "long_sample", "true"])
    adb(*args)
    if case == "cancel":
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            diagnostics = adb("shell", "-T", "run-as", "dev.local.voice", "cat", "files/diagnostics.txt").stdout
            if "inference_start" in diagnostics:
                break
            time.sleep(0.1)
        assert "inference_start" in diagnostics, "Recognition did not start"
        time.sleep(0.5)
        activity = adb("shell", "dumpsys", "activity", "activities").stdout
        resumed = [line for line in activity.splitlines() if "ResumedActivity" in line]
        assert any("dev.local.voice/.MainActivity" in line for line in resumed), "Test no longer owns foreground"
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
    deadline = time.monotonic() + 45
    result = None
    while time.monotonic() < deadline:
        response = adb("shell", "-T", "run-as", "dev.local.bridgetest", "cat", "files/result.json", check=False)
        if response.returncode == 0:
            result = json.loads(response.stdout)
            break
        time.sleep(0.2)
    assert result is not None, f"{case}: no Activity result"
    (OUT / f"{case}.json").write_text(json.dumps(result, ensure_ascii=False, indent=2))
    if case in ("success", "recovery"):
        assert result["result_code"] == -1 and result["token_matches"], result
        assert result["engine"] == "google_advanced", result
        assert "возле метро" in result["text"] and "расшифровки" in result["text"], result
    else:
        assert result["result_code"] == 0 and not result.get("text"), result
    print(f"{case}: PASS ({result['elapsed_ms']} ms)", flush=True)
print(OUT)
