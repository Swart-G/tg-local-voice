# Bundled into the distributed .plugin by tools/build_embedded_plugin.py.
import base64
import hashlib
import os
import sys
import types
import tempfile
from java.lang import Class, ClassLoader
from android.os import Bundle
from dalvik.system import DexClassLoader


class EmbeddedLoader:
    def __init__(self, context):
        payload = base64.b64decode(ENGINE_BASE64)
        if hashlib.sha256(payload).hexdigest() != ENGINE_SHA256:
            raise RuntimeError("Повреждён встроенный движок")
        root = os.path.join(str(context.getCodeCacheDir().getAbsolutePath()), "local_voice")
        os.makedirs(root, mode=0o700, exist_ok=True)
        path = os.path.join(root, ENGINE_SHA256 + ".jar")
        valid = False
        if os.path.exists(path):
            with open(path, "rb") as saved:
                valid = hashlib.sha256(saved.read()).hexdigest() == ENGINE_SHA256
        if not valid:
            fd, temporary = tempfile.mkstemp(prefix="engine-", dir=root)
            try:
                # Android 14+: mark code read-only BEFORE writing; publish atomically.
                os.fchmod(fd, 0o400)
                with os.fdopen(fd, "wb") as output:
                    output.write(payload)
                    output.flush()
                    os.fsync(output.fileno())
                os.replace(temporary, path)
            finally:
                if os.path.exists(temporary):
                    os.unlink(temporary)
        # Boot parent isolates Kotlin/GMS/ML Kit from AyuGram's versions.
        # Reuse SDK statics and its global mutex across plugin reloads in this process.
        registry = sys.modules.setdefault("_local_voice_dex_registry", types.ModuleType("_local_voice_dex_registry"))
        if not hasattr(registry, "loaders"):
            registry.loaders = {}
        self.loader = registry.loaders.get(ENGINE_SHA256)
        if self.loader is None:
            self.loader = DexClassLoader(path, root, None, ClassLoader.getSystemClassLoader().getParent())
            registry.loaders[ENGINE_SHA256] = self.loader
        cls = self.loader.loadClass("dev.local.embedded.EmbeddedEngine")
        self.remote = cls.getMethod("connect", jarray(Class)([Context])).invoke(None, jarray(Object)([context]))

    def _send(self, kind, token="", path="", reply=None, text="", mode="", video=False):
        request = Message.obtain()
        request.what = kind
        request.replyTo = reply
        data = Bundle()
        data.putString("request_id", token)
        data.putString("path", path)
        data.putString("text", text)
        data.putString("mode", mode)
        data.putBoolean("video", video)
        request.setData(data)
        self.remote.send(request)

    def start(self, token, path, reply, video=False):
        self._send(1, token, path, reply, video=video)

    def edit(self, token, text, mode, reply):
        self._send(4, token, reply=reply, text=text, mode=mode)

    def cancel(self, token):
        self._send(2, token)

    def close(self):
        self._send(3)
