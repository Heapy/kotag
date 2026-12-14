"""Read verified upstream data as text. Never execute downloaded fixtures."""
from base64 import b64decode
from hashlib import sha1
import json
from pathlib import Path
import re
import subprocess


def github(url):
    return json.loads(subprocess.check_output(["gh", "api", url]))


def fetch(item, root):
    repo, name, sha = item
    if name != Path(name).name or not re.fullmatch(r"[a-f0-9]{40}", sha):
        raise ValueError(f"Invalid lock entry for {name}")
    path = root / name
    data = path.read_bytes() if path.exists() else b64decode(github(f"repos/{repo}/git/blobs/{sha}")["content"])
    # Git blob IDs cover the original bytes, including CRs and embedded nulls.
    if sha1(f"blob {len(data)}\0".encode() + data).hexdigest() != sha:
        raise ValueError(f"{path} differs from upstream. Run ./gradlew clean and retry.")
    if not path.exists():
        path.write_bytes(data)
    return path


def literal(text):
    # JSON and Kotlin agree on string escapes except form feeds and interpolation.
    encoded = r"\u000c".join(json.dumps(part)[1:-1] for part in text.split("\f"))
    return '"' + encoded.replace("$", r"\$") + '"'
