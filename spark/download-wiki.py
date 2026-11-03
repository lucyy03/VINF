"""Download non-overlapping EN dump shards; verify Wikimedia SHA1 before publishing.
Standard library only; HTML/manifest extraction uses regex, never a page parser.
"""
import argparse
import hashlib
from pathlib import Path
import re
import urllib.request

BASE = "https://dumps.wikimedia.org/enwiki/latest/"


def request(url):
    return urllib.request.urlopen(urllib.request.Request(
        url, headers={"User-Agent": "MusicBrainzWikiCourseProject/1.0 (educational dump download)"}), timeout=120)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="wiki-input")
    parser.add_argument("--shards", type=int, default=2)
    args = parser.parse_args()
    if args.shards < 1:
        parser.error("--shards must be positive")
    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    with request(BASE) as response:
        listing = response.read().decode("utf-8")
    names = sorted(set(re.findall(
        r'href="(enwiki-latest-pages-articles-multistream\d+\.xml-p\d+p\d+\.bz2)"', listing)),
        key=lambda name: int(re.search(r"\.xml-p(\d+)", name).group(1)))[:args.shards]
    if len(names) != args.shards:
        raise RuntimeError("Not enough official non-overlapping shards found")
    with request(BASE + "enwiki-latest-sha1sums.txt") as response:
        sums = response.read().decode("utf-8")
    expected = {re.sub(r"^enwiki-\d{8}-", "enwiki-latest-", name): sha.lower() for sha, name in re.findall(
        r"(?m)^([a-fA-F0-9]{40})\s+\*?(\S+)\s*$", sums)}
    manifest = ["file\tbytes\tsha1\tsha256\tsource_url"]
    for name in names:
        if name not in expected:
            raise RuntimeError("Missing Wikimedia checksum: " + name)
        target = output / name
        partial = output / (name + ".partial")
        if not target.exists():
            print("Downloading", BASE + name, flush=True)
            with request(BASE + name) as response, partial.open("wb") as stream:
                while chunk := response.read(1024 * 1024):
                    stream.write(chunk)
            candidate = partial
        else:
            candidate = target
        sha1, sha256 = hashlib.sha1(), hashlib.sha256()
        with candidate.open("rb") as stream:
            while chunk := stream.read(1024 * 1024):
                sha1.update(chunk)
                sha256.update(chunk)
        if sha1.hexdigest() != expected[name]:
            raise RuntimeError("Checksum mismatch; file not published: " + str(candidate))
        if candidate == partial:
            partial.rename(target)
        manifest.append(f"{name}\t{target.stat().st_size}\t{sha1.hexdigest()}\t{sha256.hexdigest()}\t{BASE + name}")
        print("Verified", name, target.stat().st_size, "bytes", flush=True)
    (output / "download-manifest.tsv").write_text("\n".join(manifest) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
