#!/usr/bin/env python3
"""Builds the merged, compacted gzipped domain blocklist used by Android & Windows."""

from __future__ import annotations

import argparse
import gzip
import re
import urllib.request
from pathlib import Path
from typing import Iterable

DEFAULT_SOURCES = [
    ("HaGeZi NSFW", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/nsfw-onlydomains.txt"),
    ("StevenBlack Porn", "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts"),
]

_IGNORED_HOSTS = {
    "localhost",
    "localhost.localdomain",
    "local",
    "broadcasthost",
    "ip6-localhost",
    "ip6-loopback",
    "ip6-localnet",
    "ip6-mcastprefix",
    "ip6-allnodes",
    "ip6-allrouters",
    "ip6-allhosts",
    "0.0.0.0",
}

_DOMAIN_RE = re.compile(r"^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$")


def parse_domain_line(raw_line: str) -> str | None:
    """Extracts and normalizes a domain from hosts-file or domain-list syntax."""
    line = raw_line.split("#", 1)[0].strip().lower()
    if not line:
        return None

    parts = line.split()
    if len(parts) >= 2 and parts[0] in {"0.0.0.0", "127.0.0.1", "::", "::1"}:
        candidate = parts[1]
    elif len(parts) == 1:
        candidate = parts[0]
    else:
        return None

    candidate = candidate.strip(".")
    if candidate.startswith("*."):
        candidate = candidate[2:]
    if not candidate or candidate in _IGNORED_HOSTS:
        return None

    try:
        candidate = candidate.encode("idna").decode("ascii")
    except UnicodeError:
        return None

    if not _DOMAIN_RE.match(candidate):
        return None
    return candidate


def compact_domains(domains: Iterable[str]) -> list[str]:
    """Removes redundant subdomains when a parent domain is already blocked.

    Example: if both 'xvideos.com' and 'cdn.xvideos.com' are present, only
    'xvideos.com' is kept because matching is suffix-based.
    """
    unique = set(domains)
    # Sort shortest-label-depth first (reversed labels) so parents are visited before children
    by_reversed = sorted(unique, key=lambda d: tuple(reversed(d.split("."))))
    kept: set[str] = set()
    for domain in by_reversed:
        labels = domain.split(".")
        covered = False
        for i in range(1, len(labels) - 1):
            parent = ".".join(labels[i:])
            if parent in kept:
                covered = True
                break
        if not covered:
            kept.add(domain)
    return sorted(kept)


def parse_lines(lines: Iterable[str]) -> set[str]:
    result: set[str] = set()
    for line in lines:
        domain = parse_domain_line(line)
        if domain:
            result.add(domain)
    return result


def fetch_url_lines(url: str, timeout: int = 30) -> list[str]:
    req = urllib.request.Request(url, headers={"User-Agent": "SteadfastBlocklistBuilder/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read().decode("utf-8", errors="replace").splitlines()


def build(
    output_gz: Path,
    local_files: list[Path],
    include_remote: bool = True,
) -> tuple[int, int]:
    all_domains: set[str] = set()

    for path in local_files:
        if path.exists():
            all_domains |= parse_lines(path.read_text(encoding="utf-8").splitlines())

    if include_remote:
        for name, url in DEFAULT_SOURCES:
            print(f"Downloading {name} from {url} ...")
            lines = fetch_url_lines(url)
            parsed = parse_lines(lines)
            print(f"  Parsed {len(parsed):,} valid domains from {name}")
            all_domains |= parsed

    raw_count = len(all_domains)
    compacted = compact_domains(all_domains)
    output_gz.parent.mkdir(parents=True, exist_ok=True)
    payload = ("\n".join(compacted) + ("\n" if compacted else "")).encode("utf-8")
    with gzip.open(output_gz, "wb", compresslevel=9) as gz:
        gz.write(payload)

    return raw_count, len(compacted)


def main() -> None:
    here = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description="Build merged Steadfast blocklist.")
    parser.add_argument(
        "--output",
        type=Path,
        default=here / "domains.txt.gz",
        help="Output .txt.gz path",
    )
    parser.add_argument(
        "--offline",
        action="store_true",
        help="Build using only local doh-bypass-domains.txt and extra-blocklist.txt",
    )
    parser.add_argument(
        "--no-android-copy",
        action="store_true",
        help="Don't copy the result into android/app/src/main/assets/blocklist.bin",
    )
    args = parser.parse_args()

    local_files = [
        here / "doh-bypass-domains.txt",
        here / "extra-blocklist.txt",
    ]
    raw_count, compact_count = build(
        output_gz=args.output,
        local_files=local_files,
        include_remote=not args.offline,
    )
    size_kb = args.output.stat().st_size / 1024.0
    print(f"Wrote {args.output}: {compact_count:,} compacted domains (from {raw_count:,} raw), {size_kb:.1f} KB gzipped.")

    # Also refresh the Android app asset. Named .bin (not .gz) because Android's asset
    # packager may strip or decompress .gz files, which made the app fail to find it.
    android_asset = here.parent.parent / "android" / "app" / "src" / "main" / "assets" / "blocklist.bin"
    if android_asset.parent.is_dir() and not args.no_android_copy:
        android_asset.write_bytes(args.output.read_bytes())
        print(f"Copied to {android_asset}")


if __name__ == "__main__":
    main()
