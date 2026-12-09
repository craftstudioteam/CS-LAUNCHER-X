#!/usr/bin/env python3
"""Verify the actual dynamic JNI exports of the bundled fallback engine.

A name appearing in a library's strings or non-exported symbols is not enough
for Android's dynamic linker. This validates ELF architecture and defined,
externally visible dynamic symbols. It does not prove that a library is playable.
"""
import argparse
import re
import subprocess
from pathlib import Path

PREFIX = "Java_com_craftstudio_cslauncher_engine_horizon_HorizonNative_"
METHOD = re.compile(r"\bstatic\s+native\s+[\w\[\]]+\s+(native\w+)\s*\(")


def expected_symbols(binding: str) -> set[str]:
    methods = set(METHOD.findall(binding))
    if len(methods) < 10:
        raise ValueError("Could not read the HorizonNative methods")
    return {PREFIX + m for m in methods} | {"ANativeActivity_onCreate"}


def dynamic_exports(readelf_output: str) -> set[str]:
    symbols = set()
    for line in readelf_output.splitlines():
        fields = line.split()
        # Num Value Size Type Bind Vis Ndx Name
        if len(fields) < 8 or not fields[0].endswith(":"):
            continue
        if fields[3] != "FUNC" or fields[4] not in ("GLOBAL", "WEAK"):
            continue
        if fields[5] not in ("DEFAULT", "PROTECTED") or fields[6] == "UND":
            continue
        symbols.add(fields[7].split("@", 1)[0])
    return symbols


def validate(library: Path, binding: Path) -> None:
    header = subprocess.check_output(["readelf", "-h", str(library)], text=True)
    if not re.search(r"Class:\s+ELF64\b", header) or not re.search(r"Machine:\s+AArch64\b", header):
        raise ValueError("Expected an ELF64 AArch64 library")
    table = subprocess.check_output(["readelf", "--dyn-syms", "--wide", str(library)], text=True)
    missing = sorted(expected_symbols(binding.read_text(encoding="utf-8")) - dynamic_exports(table))
    if missing:
        raise ValueError("Missing exported symbols: " + ", ".join(missing))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("library", type=Path)
    parser.add_argument("binding", type=Path)
    args = parser.parse_args()
    try:
        validate(args.library, args.binding)
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"CS Engine ELF verification failed: {error}\n")
    print("Verified ARM64 ELF and all declared CS host dynamic exports")


if __name__ == "__main__":
    main()
