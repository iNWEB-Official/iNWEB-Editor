#!/usr/bin/env python3
"""Advance SamVer one stage only after the caller's test gate succeeds."""

from __future__ import annotations

import argparse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
METADATA = ROOT / "versioning.properties"
STAGES = ("alpha", "beta", "latest", "stable")


def read_properties() -> dict[str, str]:
    values: dict[str, str] = {}
    for raw in METADATA.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip()
    return values


def write_properties(values: dict[str, str]) -> None:
    lines = [
        "# SamVer release metadata. The release script advances stage only after CI passes.",
        f"major={values['major']}",
        f"minor={values['minor']}",
        f"patch={values['patch']}",
        f"stage={values['stage']}",
        f"revision={values['revision']}",
        f"versionCode={values['versionCode']}",
        "",
    ]
    METADATA.write_text("\n".join(lines), encoding="utf-8")


def version_name(values: dict[str, str]) -> str:
    base = f"{values['major']}.{values['minor']}.{values['patch']}"
    if values["stage"] == "stable":
        return base
    return f"{base}-{values['stage']}.{values['revision']}"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tests-passed", action="store_true", help="required: set only after CI tests succeed")
    parser.add_argument("--approve-stable", action="store_true", help="human approval to promote Latest to Stable")
    parser.add_argument("--bump-patch", action="store_true", help="start the next Alpha cycle after a Stable release")
    args = parser.parse_args()

    if not args.tests_passed:
        parser.error("refusing to promote: --tests-passed is required after the test gate succeeds")

    values = read_properties()
    stage = values.get("stage", "alpha").lower()
    if stage not in STAGES:
        parser.error(f"unknown SamVer stage: {stage}")

    if stage == "stable":
        if not args.bump_patch:
            parser.error("Stable is the end of this cycle; use --bump-patch to start a new patch Alpha")
        values["patch"] = str(int(values["patch"]) + 1)
        values["stage"] = "alpha"
        values["revision"] = "1"
    elif stage == "latest":
        if not args.approve_stable:
            parser.error("Stable promotion requires --approve-stable after the protected reviewer gate")
        values["stage"] = "stable"
        values["revision"] = "1"
    else:
        values["stage"] = STAGES[STAGES.index(stage) + 1]
        values["revision"] = "1"

    values["versionCode"] = str(int(values.get("versionCode", "0")) + 1)
    write_properties(values)
    print(f"SamVer advanced to {version_name(values)} (versionCode {values['versionCode']})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
