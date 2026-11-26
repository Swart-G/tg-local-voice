#!/usr/bin/env python3
"""Exercise the bound service from a separate UID using only synthetic fixtures."""
import datetime
import json
import pathlib
import subprocess
import time

root = pathlib.Path(__file__).resolve().parents[1]
out = root / 'artifacts' / ('stream-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S'))
out.mkdir(parents=True)
for case in ('success', 'no_grant', 'invalid', 'cancel', 'recovery'):
    subprocess.run(['adb', 'shell', 'am', 'force-stop', 'dev.local.bridgetest'], check=True)
    subprocess.run(['adb', 'shell', 'run-as', 'dev.local.bridgetest', 'rm', '-f', 'files/stream-result.json'], check=True)
    cmd = ['adb', 'shell', 'am', 'start', '--user', '0', '-n', 'dev.local.bridgetest/.StreamTestActivity']
    if case in ('no_grant', 'invalid', 'cancel'): cmd += ['--ez', case, 'true']
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL)
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        result = subprocess.run(['adb', 'shell', 'run-as', 'dev.local.bridgetest', 'cat', 'files/stream-result.json'], capture_output=True, text=True)
        if result.returncode == 0:
            data = json.loads(result.stdout)
            break
        time.sleep(.3)
    else: raise TimeoutError(case)
    (out / (case + '.json')).write_text(json.dumps(data, ensure_ascii=False, indent=2))
    assert not data['activity_paused'], (case, 'Activity unexpectedly left foreground')
    if case in ('success', 'recovery'):
        assert data['type'] == 103 and data['partials'] > 0 and data.get('text'), data
        assert data['first_partial_ms'] < data['elapsed_ms'], data
    elif case == 'cancel':
        assert data['type'] == 105 and data['partials'] > 0 and 'text' not in data, data
    else:
        assert data['type'] == 104 and 'text' not in data, data
    print(case, {key: value for key, value in data.items() if key != 'text'}, flush=True)
print('Saved:', out)
