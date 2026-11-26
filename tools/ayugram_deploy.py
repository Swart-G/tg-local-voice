#!/usr/bin/env python3
"""Deploy only this plugin through AyuGram's opt-in loopback development server."""
import argparse
import ast
import codecs
import json
import pathlib
import socket
import subprocess
import time
import uuid

parser = argparse.ArgumentParser()
parser.add_argument("--install", action="store_true", help="Write and enable local_voice; otherwise ping only")
parser.add_argument("--status", action="store_true", help="Show local_voice state")
parser.add_argument("--source", type=pathlib.Path)
parser.add_argument("--plugin-id", default="local_voice")
parser.add_argument("--remove", action="store_true")
args = parser.parse_args()
port = subprocess.check_output(["adb", "forward", "tcp:0", "tcp:42690"], text=True).strip()
try:
    with socket.create_connection(("127.0.0.1", int(port)), timeout=10) as connection:
        connection.settimeout(20)
        buffer = ""
        utf8 = codecs.getincrementaldecoder("utf-8")()
        decoder = json.JSONDecoder()

        def request(command, quiet=False, **fields):
            global buffer
            key = str(uuid.uuid4())
            connection.sendall(json.dumps({"@": command, "#": key, **fields}, ensure_ascii=False).encode())
            while True:
                buffer = buffer.lstrip()
                try:
                    value, end = decoder.raw_decode(buffer)
                    buffer = buffer[end:]
                    if value.get("#") == key:
                        if not quiet:
                            print(json.dumps(value, ensure_ascii=False))
                        if value.get("error"):
                            raise RuntimeError("Plugin server returned an error")
                        return value
                except json.JSONDecodeError:
                    chunk = connection.recv(65536)
                    if not chunk:
                        raise ConnectionError("AyuGram closed the development connection")
                    buffer += utf8.decode(chunk)
                    if len(buffer) > 4_000_000:
                        raise RuntimeError("Unexpectedly large server response")

        request("ping")
        def wait_for_plugin(enabled=None, version=None):
            # Commands acknowledge queueing, not completion of the UI-thread loader.
            deadline = time.monotonic() + 30
            while time.monotonic() < deadline:
                state = request("get_plugins", quiet=True).get(args.plugin_id)
                if state and state.get("error"):
                    raise RuntimeError(str(state["error"]))
                if (state and (enabled is None or state.get("enabled") is enabled)
                        and (version is None or state.get("version") == version)):
                    return state
                time.sleep(0.5)
            raise TimeoutError("local_voice did not reach the expected state within 30 seconds")

        if args.remove:
            if request("get_plugins", quiet=True).get(args.plugin_id):
                request("disable_plugin", plugin_id=args.plugin_id)
                wait_for_plugin(enabled=False)
                request("remove_plugin", plugin_id=args.plugin_id)
                deadline = time.monotonic() + 30
                while request("get_plugins", quiet=True).get(args.plugin_id):
                    if time.monotonic() > deadline:
                        raise TimeoutError("Plugin was not removed")
                    time.sleep(0.5)
            print(json.dumps({args.plugin_id: "removed"}))
        elif args.install:
            source = (args.source or pathlib.Path(__file__).resolve().parents[1] / "artifacts/local_voice.plugin").read_text()
            if "EmbeddedLoader(context)" in source and "ENGINE_BASE64 = (" not in source:
                raise RuntimeError("Source has no bundled SDK; run tools/build_embedded_plugin.py first")
            version = next(ast.literal_eval(node.value) for node in ast.parse(source).body
                           if isinstance(node, ast.Assign)
                           and any(isinstance(target, ast.Name) and target.id == "__version__"
                                   for target in node.targets))
            if request("get_plugins", quiet=True).get(args.plugin_id):
                request("disable_plugin", plugin_id=args.plugin_id)
                wait_for_plugin(enabled=False)
            request("write_plugin", plugin_id=args.plugin_id, content=source)
            wait_for_plugin(version=version)
            request("enable_plugin", plugin_id=args.plugin_id)
            print(json.dumps({args.plugin_id: wait_for_plugin(enabled=True, version=version)}, ensure_ascii=False))
        elif args.status:
            print(json.dumps({args.plugin_id: request("get_plugins", quiet=True).get(args.plugin_id)}, ensure_ascii=False))
finally:
    subprocess.run(["adb", "forward", "--remove", f"tcp:{port}"], check=True)
