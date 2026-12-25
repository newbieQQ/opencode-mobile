#!/usr/bin/env python3
import json
import re
import sys

VERSION = re.compile(r"^(?:android/v|android/V|v|V)?([0-9]+)\.([0-9]+)\.([0-9]+)$")
DIGITS = re.compile(r"^[0-9]+$")


def parse(value: str):
    match = VERSION.match(value)
    if not match:
        raise ValueError(f"Unparseable version: {value!r}")
    return tuple(int(part) for part in match.groups())


def releases_from(path: str):
    payload = json.loads(open(path, encoding="utf-8").read())
    if not isinstance(payload, list):
        raise ValueError("Releases JSON must be an array")
    releases = []
    for item in payload:
        if isinstance(item, list):
            releases.extend(item)
        else:
            releases.append(item)
    return releases


def main(argv):
    if len(argv) < 2:
        print("Usage: myoc-versions.py <normalize|compare|duplicates|version-codes> ...", file=sys.stderr)
        return 2
    command = argv[1]
    try:
        if command == "normalize":
            if len(argv) != 3:
                raise ValueError("normalize requires <version>")
            print(".".join(str(part) for part in parse(argv[2])))
            return 0
        if command == "compare":
            if len(argv) != 4:
                raise ValueError("compare requires <a> <b>")
            a = parse(argv[2])
            b = parse(argv[3])
            print(-1 if a < b else (1 if a > b else 0))
            return 0
        if command == "duplicates":
            if len(argv) != 5:
                raise ValueError("duplicates requires <candidate-version> <candidate-tag> <releases.json>")
            candidate = parse(argv[2])
            candidate_tag = argv[3]
            matches = set()
            for release in releases_from(argv[4]):
                if release.get("draft") is not False:
                    continue
                tag = release.get("tag_name")
                if not isinstance(tag, str) or tag == candidate_tag:
                    continue
                try:
                    existing = parse(tag)
                except ValueError:
                    continue
                if existing == candidate:
                    matches.add(tag)
            for tag in sorted(matches):
                print(tag)
            return 0
        if command == "version-codes":
            if len(argv) != 4:
                raise ValueError("version-codes requires <candidate> <latest>")
            if not DIGITS.match(argv[2]) or not DIGITS.match(argv[3]):
                raise ValueError("versionCode values must be decimal integers")
            candidate = int(argv[2])
            latest = int(argv[3])
            if candidate > latest:
                print("ok")
                return 0
            print(f"versionCode {candidate} is not greater than {latest}", file=sys.stderr)
            return 1
        raise ValueError(f"Unknown command: {command!r}")
    except (OSError, ValueError, json.JSONDecodeError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
