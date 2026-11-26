"""Private, atomic backup of text before an explicit AI edit. No network or telemetry."""
import hashlib
import json
import os
import tempfile


class TranscriptArchive:
    def __init__(self, root):
        self.root = root
        os.makedirs(root, mode=0o700, exist_ok=True)

    @staticmethod
    def digest(text):
        return hashlib.sha256(text.encode("utf-8")).hexdigest()

    def _path(self, identity):
        key = self.digest(":".join(str(value) for value in identity))
        return os.path.join(self.root, key + ".json")

    def read(self, identity, current):
        try:
            with open(self._path(identity), encoding="utf-8") as saved:
                data = json.load(saved)
            if (data.get("v") == 1 and isinstance(data.get("original"), str)
                    and 0 < len(data["original"]) <= 100_000
                    and self.digest(current) in data.get("known", [])):
                return data
        except (OSError, ValueError, TypeError):
            pass
        return None

    def remember(self, identity, current, replacement=None):
        data = self.read(identity, current) or dict(v=1, original=current, known=[])
        known = [self.digest(current)]
        if replacement is not None:
            known.append(self.digest(replacement))
        known.append(self.digest(data["original"]))
        data["known"] = list(dict.fromkeys(known))
        fd, temporary = tempfile.mkstemp(prefix="text-", dir=self.root)
        try:
            os.fchmod(fd, 0o600)
            with os.fdopen(fd, "w", encoding="utf-8") as output:
                json.dump(data, output, ensure_ascii=False)
                output.flush()
                os.fsync(output.fileno())
            os.replace(temporary, self._path(identity))
        finally:
            if os.path.exists(temporary): os.unlink(temporary)
        return data

    def discard(self, identity):
        try: os.unlink(self._path(identity))
        except FileNotFoundError: pass
