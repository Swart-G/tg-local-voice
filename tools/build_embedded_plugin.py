#!/usr/bin/env python3
"""Build a self-contained plugin; the embedded archive is code, never an installed APK."""
import base64
import hashlib
import io
from pathlib import Path
import zipfile
ROOT = Path(__file__).resolve().parents[1]

def bundle(source):
    apk = ROOT / 'embedded/build/outputs/apk/release/embedded-release-unsigned.apk'
    inputs = [ROOT / 'build.gradle.kts', ROOT / 'settings.gradle.kts']
    for module in ('asr', 'embedded'):
        inputs.extend((ROOT / module / 'src').rglob('*'))
        inputs.extend((ROOT / module).glob('*.kts'))
        inputs.extend((ROOT / module).glob('*.pro'))
    if not apk.exists() or any(p.is_file() and p.stat().st_mtime > apk.stat().st_mtime for p in inputs):
        raise SystemExit('Embedded APK is missing/stale. Run ./gradlew :embedded:assembleRelease successfully first.')
    buf = io.BytesIO()
    with zipfile.ZipFile(apk) as origin, zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED) as target:
        for name in sorted(origin.namelist()):
            if name.endswith('.dex') or name.startswith('META-INF/services/') or name.endswith('.properties'):
                info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                target.writestr(info, origin.read(name))
    data = buf.getvalue()
    b64 = base64.b64encode(data).decode()
    payload = '\nENGINE_SHA256 = '+repr(hashlib.sha256(data).hexdigest())+'\nENGINE_BASE64 = (\n'
    payload += '\n'.join(repr(b64[i:i+120]) for i in range(0, len(b64), 120))+'\n)\n'
    return source + '\n' + (ROOT / 'ayugram/transcript_archive.py').read_text() + '\n' + (ROOT / 'ayugram/embedded_loader.py').read_text() + payload

if __name__ == '__main__':
    import argparse
    p=argparse.ArgumentParser()
    p.add_argument('--source', type=Path, default=ROOT/'ayugram/local_voice.plugin')
    p.add_argument('--output', type=Path, default=ROOT/'artifacts/local_voice.plugin')
    p.add_argument('--probe', action='store_true', help='Bundle the temporary synthetic device suite instead')
    args=p.parse_args()
    source = args.source.read_text()
    if args.probe:
        source = (ROOT/'tools/embedded_probe.plugin').read_text()
        fixture = base64.b64encode((ROOT/'bridge-test/src/main/assets/sample.ogg').read_bytes()).decode()
        source += '\nSAMPLE = ' + repr(fixture) + '\n'
        if args.output == ROOT/'artifacts/local_voice.plugin':
            args.output = ROOT/'artifacts/local_voice_embedded_probe.plugin'
    result=bundle(source)
    compile(result, str(args.output), 'exec')
    args.output.write_text(result)
    print(f'{args.output}: {len(result.encode())} bytes')
