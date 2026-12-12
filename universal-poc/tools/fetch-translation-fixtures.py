"""Fetch the pinned application model parts for Android integration tests."""
import concurrent.futures
import hashlib
import re
import sys
import urllib.request
from pathlib import Path

output = Path(sys.argv[1])
output.mkdir(parents=True, exist_ok=True)
model_class = Path("app/src/main/java/kz/translator/probe/LocalTranslation.java").read_text()
entries = re.findall(
    r'\b[A-Z_]+\("([^"]+)", (\d+),\s*"([a-f0-9]{64})",\s*"(https://[^"]+)"\)',
    model_class,
)
if len(entries) != 10:
    raise ValueError("Expected ten pinned commercial weight files")


def fetch(entry):
    name, size, checksum, url = entry
    path = output / name
    for attempt in range(3):
        try:
            digest = hashlib.sha256()
            with urllib.request.urlopen(url + "?download=true", timeout=45) as response:
                with path.open("wb") as target:
                    while chunk := response.read(1024 * 1024):
                        target.write(chunk)
                        digest.update(chunk)
            if digest.hexdigest() != checksum or path.stat().st_size != int(size):
                raise ValueError(f"Model integrity check failed: {name}")
            print(f"{name}: SHA-256 OK", flush=True)
            return
        except (OSError, ValueError):
            path.unlink(missing_ok=True)
            if attempt == 2:
                raise


with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
    list(pool.map(fetch, entries))
