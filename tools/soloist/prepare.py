"""Fetch only Square's pinned ARM64 runtime for a private -Psoloist=true build."""
import hashlib
import pathlib
import urllib.request

base = pathlib.Path(__file__).resolve().parent
dest = base.parents[1] / ".gradle/soloist/arm64-v8a"
revision = "d4a624329d7c83d0f444a03d1c2f678595d9e5d8"
url = f"https://raw.githubusercontent.com/Lelonio/Square/{revision}/app/src/soloist/jniLibs/arm64-v8a/"
dest.mkdir(parents=True, exist_ok=True)
for line in (base / "runtime.sha256").read_text().splitlines():
    digest, name = line.split()
    target = dest / name
    if target.exists() and hashlib.sha256(target.read_bytes()).hexdigest() == digest:
        continue
    with urllib.request.urlopen(url + name, timeout=30) as response:
        data = response.read(4 * 1024 * 1024)
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f"Unexpected digest for {name}")
    target.write_bytes(data)
print("Verified Square ARM64 runtime")
