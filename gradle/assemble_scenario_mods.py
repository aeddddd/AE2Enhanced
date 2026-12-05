#!/usr/bin/env python3
"""Assemble a scenario mods directory from the versioned mod-source mapping.

Gradle's ``prepareScenario`` resolves ``requires.mods`` / ``requires.optional``
from ``src/verification/resources/test-architecture/mod-sources.tsv``.  This
script is the Gradle-free equivalent used by ``build/remote/scenario-bundle``
so a bundle can carry a different mod set per scenario manifest.

Usage:
  python3 gradle/assemble_scenario_mods.py \
      --repo-root . \
      --manifest src/verification/resources/scenarios/projecte-emc-offline.json \
      --output build/remote/scenario-bundle/mods \
      --verification-jar build/libs/AE2Enhanced-ServerSmoke-1.7.9.0.jar

Mapping contract (same as Gradle):
  - columns: module_id, mod_ids, jar_globs, source_dirs, status, notes
  - mod_ids is comma-separated; jar_globs/source_dirs are semicolon-separated
  - "<version>" expands to mod_version from gradle.properties; if the repository
    declares no version it falls back to the fnmatch wildcard "*"
  - "同上" inherits the jar_globs/source_dirs of the previous data row
  - source_dirs are relative to the repository root
  - "Gradle cache" is reported but never scanned
  - globs are matched with fnmatch against the jar file name, or against the
    repository-relative path when the glob contains "/"

Exit codes: 0 assembled, 1 assembly failed, 2 input error.
"""

from __future__ import annotations

import argparse
import fnmatch
import hashlib
import json
import os
import re
import shutil
import sys
from collections import OrderedDict
from pathlib import Path

EXIT_OK = 0
EXIT_ASSEMBLY_FAILED = 1
EXIT_INPUT_ERROR = 2

MOD_SOURCES_DEFAULT = "src/verification/resources/test-architecture/mod-sources.tsv"
SAME_AS_ABOVE = "同上"
MOD_ALIASES = {"ae2-uel": "appliedenergistics2"}


class InputError(Exception):
    """Bad CLI input, manifest, or mapping."""


class AssemblyError(Exception):
    """A required mod or artifact could not be resolved or copied."""


def canonical_mod_id(raw: str) -> str:
    return MOD_ALIASES.get(raw.strip(), raw.strip())


def read_json_object(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except OSError as exc:
        raise InputError(f"cannot read manifest {path}: {exc}") from exc
    except ValueError as exc:
        raise InputError(f"invalid JSON in manifest {path}: {exc}") from exc
    if not isinstance(data, dict):
        raise InputError(f"manifest {path} must contain a JSON object")
    return data


def manifest_mods(manifest: dict, key: str) -> list[str]:
    requires = manifest.get("requires", {})
    if requires is None:
        return []
    if not isinstance(requires, dict):
        raise InputError("manifest 'requires' must be an object")
    raw = requires.get(key, [])
    if raw is None:
        return []
    if not isinstance(raw, list):
        raise InputError(f"manifest 'requires.{key}' must be a list")
    mods = []
    for item in raw:
        if not isinstance(item, str):
            raise InputError(f"manifest 'requires.{key}' entries must be strings")
        mod_id = canonical_mod_id(item)
        if mod_id:
            mods.append(mod_id)
    return mods


def project_version(repo_root: Path) -> str | None:
    properties = repo_root / "gradle.properties"
    if properties.is_file():
        try:
            for line in properties.read_text(encoding="utf-8").splitlines():
                stripped = line.strip()
                if not stripped or stripped.startswith(("#", "!")) or "=" not in stripped:
                    continue
                key, value = stripped.split("=", 1)
                if key.strip() == "mod_version":
                    value = value.strip()
                    if value:
                        return value
        except OSError as exc:
            raise InputError(f"cannot read {properties}: {exc}") from exc
    build_gradle = repo_root / "build.gradle"
    if build_gradle.is_file():
        try:
            text = build_gradle.read_text(encoding="utf-8")
        except OSError as exc:
            raise InputError(f"cannot read {build_gradle}: {exc}") from exc
        match = re.search(r"^\s*version\s*=\s*['\"]([^'\"]+)['\"]", text, re.MULTILINE)
        if match:
            return match.group(1)
    return None


def split_cell(value: str) -> list[str]:
    return [item.strip() for item in value.split(";") if item.strip()]


def add_unique(items: list[str], values: list[str]) -> None:
    for value in values:
        if value not in items:
            items.append(value)


def parse_mod_sources(path: Path, version: str) -> "OrderedDict[str, dict]":
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError as exc:
        raise InputError(f"cannot read mod source mapping {path}: {exc}") from exc

    entries: "OrderedDict[str, dict]" = OrderedDict()
    inherited_globs: list[str] | None = None
    inherited_dirs: list[str] | None = None

    for index, line in enumerate(lines):
        if index == 0:
            continue
        trimmed = line.strip()
        if not trimmed or trimmed.startswith("#"):
            continue
        cells = [cell.strip() for cell in line.split("\t")]
        if len(cells) < 5:
            raise InputError(
                f"{path.name} line {index + 1} has {len(cells)} columns, expected at least 5"
            )

        globs_cell: str | None = cells[2]
        dirs_cell: str | None = cells[3]
        if globs_cell == SAME_AS_ABOVE:
            globs_cell = ";".join(inherited_globs) if inherited_globs is not None else None
        if dirs_cell == SAME_AS_ABOVE:
            dirs_cell = ";".join(inherited_dirs) if inherited_dirs is not None else None

        globs = [] if globs_cell is None else [
            glob.replace("<version>", version) for glob in split_cell(globs_cell)
        ]
        dirs = [] if dirs_cell is None else split_cell(dirs_cell)
        inherited_globs = globs
        inherited_dirs = dirs

        for raw_id in cells[1].split(","):
            mod_id = canonical_mod_id(raw_id)
            if not mod_id:
                continue
            entry = entries.setdefault(
                mod_id,
                {"globs": [], "dirs": [], "modules": [], "statuses": []},
            )
            add_unique(entry["globs"], globs)
            add_unique(entry["dirs"], dirs)
            add_unique(entry["modules"], [cells[0]])
            add_unique(entry["statuses"], [cells[4]])

    return entries


def relative_posix(path: Path, repo_root: Path) -> str:
    try:
        return Path(os.path.relpath(path, repo_root)).as_posix()
    except ValueError:
        return path.as_posix()


def resolve_mod_jars(entry: dict, repo_root: Path) -> tuple["OrderedDict[str, Path]", list[str]]:
    jars: "OrderedDict[str, Path]" = OrderedDict()
    searched: list[str] = []

    for token in entry["dirs"]:
        if token.lower() == "gradle cache":
            searched.append("Gradle cache (not scanned)")
            continue

        directory = Path(token)
        if not directory.is_absolute():
            directory = repo_root / token
        if not directory.is_dir():
            searched.append(f"{token} (missing: {directory})")
            continue
        searched.append(str(directory))

        try:
            candidates = sorted(
                (
                    candidate
                    for candidate in directory.iterdir()
                    if candidate.is_file() and candidate.name.lower().endswith(".jar")
                ),
                key=lambda candidate: candidate.name,
            )
        except OSError as exc:
            raise InputError(f"cannot list {directory}: {exc}") from exc

        for candidate in candidates:
            relative = relative_posix(candidate, repo_root)
            matched = False
            for glob in entry["globs"]:
                target = relative if "/" in glob else candidate.name
                if fnmatch.fnmatchcase(target, glob):
                    matched = True
                    break
            if matched and candidate.name not in jars:
                jars[candidate.name] = candidate

    return jars, searched


def missing_mapping_error(mod_id: str, mapping_path: Path, entries: dict) -> AssemblyError:
    known = ", ".join(sorted(entries)) or "(none)"
    return AssemblyError(
        f"required mod '{mod_id}' has no entry in {mapping_path}\n"
        f"  module: (no mapping)\n"
        f"  status: (no mapping)\n"
        f"  lookup dirs: (none)\n"
        f"  jar globs: (none)\n"
        f"  known mod ids: {known}"
    )


def missing_jar_error(
    mod_id: str, entry: dict, searched: list[str], mapping_path: Path
) -> AssemblyError:
    modules = ", ".join(entry["modules"]) or "(none)"
    statuses = "/".join(entry["statuses"]) or "(none)"
    lookup = searched or ["(mapping declares no lookup directory)"]
    lookup_lines = "\n".join(f"  {item}" for item in lookup)
    globs = "; ".join(entry["globs"]) or "(none)"
    return AssemblyError(
        f"required mod '{mod_id}' has no matching jar "
        f"(module {modules}, status {statuses})\n"
        f"  lookup dirs:\n{lookup_lines}\n"
        f"  jar globs: {globs}\n"
        f"  mapping: {mapping_path}"
    )


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    try:
        with path.open("rb") as handle:
            for chunk in iter(lambda: handle.read(1024 * 1024), b""):
                digest.update(chunk)
    except OSError as exc:
        raise AssemblyError(f"cannot hash {path}: {exc}") from exc
    return digest.hexdigest()


def log(message: str) -> None:
    print(f"assemble_scenario_mods: {message}", flush=True)


def run(args: argparse.Namespace) -> int:
    repo_root = Path(args.repo_root).expanduser().resolve()
    if not repo_root.is_dir():
        raise InputError(f"--repo-root is not a directory: {repo_root}")

    manifest_path = Path(args.manifest).expanduser().resolve()
    manifest = read_json_object(manifest_path)
    scenario_id = str(manifest.get("id") or manifest_path.stem)
    required_mods = manifest_mods(manifest, "mods")
    optional_mods = manifest_mods(manifest, "optional")

    if args.mod_sources:
        mapping_path = Path(args.mod_sources).expanduser().resolve()
    else:
        mapping_path = repo_root / MOD_SOURCES_DEFAULT
    if not mapping_path.is_file():
        raise InputError(f"mod source mapping is missing: {mapping_path}")

    version = project_version(repo_root)
    if version is None:
        version = "*"
        print(
            "assemble_scenario_mods: warning: no mod_version in gradle.properties or "
            "build.gradle; expanding <version> to '*'",
            file=sys.stderr,
            flush=True,
        )

    entries = parse_mod_sources(mapping_path, version)

    verification_jar = Path(args.verification_jar).expanduser().resolve()
    if not verification_jar.is_file():
        raise InputError(f"verification jar is missing: {verification_jar}")

    output = Path(args.output).expanduser().resolve()
    if output.exists() and not output.is_dir():
        raise InputError(f"--output exists but is not a directory: {output}")

    selected: "OrderedDict[str, Path]" = OrderedDict()

    def add_jar(origin: str, jar: Path) -> None:
        if jar.name in selected:
            log(f"scenario {scenario_id} mod {jar.name} already selected; skipping duplicate from {origin}")
            return
        selected[jar.name] = jar
        log(f"scenario {scenario_id} mod {jar.name} <- {jar} ({origin})")

    add_jar("verification", verification_jar)

    for mod_id in required_mods:
        entry = entries.get(mod_id)
        if entry is None:
            raise missing_mapping_error(mod_id, mapping_path, entries)
        jars, searched = resolve_mod_jars(entry, repo_root)
        if not jars:
            raise missing_jar_error(mod_id, entry, searched, mapping_path)
        for jar in jars.values():
            add_jar(f"required:{mod_id}", jar)

    for mod_id in optional_mods:
        entry = entries.get(mod_id)
        if entry is None:
            log(f"scenario {scenario_id} optional mod {mod_id} has no mapping; skipped")
            continue
        jars, _searched = resolve_mod_jars(entry, repo_root)
        if not jars:
            log(f"scenario {scenario_id} optional mod {mod_id} has no matching jar; skipped")
            continue
        for jar in jars.values():
            add_jar(f"optional:{mod_id}", jar)

    try:
        output.mkdir(parents=True, exist_ok=True)
    except OSError as exc:
        raise InputError(f"cannot create output directory {output}: {exc}") from exc

    for name, jar in selected.items():
        destination = output / name
        try:
            if destination.exists() and destination.resolve() == jar.resolve():
                continue
            shutil.copy2(jar, destination)
        except OSError as exc:
            raise AssemblyError(f"cannot copy {jar} to {destination}: {exc}") from exc

    hash_lines = [f"{name}  {sha256_file(output / name)}" for name in sorted(selected)]
    hash_path = output / "mods-sha256.txt"
    try:
        hash_path.write_text(
            "".join(f"{line}\n" for line in hash_lines),
            encoding="utf-8",
        )
    except OSError as exc:
        raise AssemblyError(f"cannot write {hash_path}: {exc}") from exc

    log(f"scenario {scenario_id} assembled {len(selected)} jar(s) into {output}")
    for name in sorted(selected):
        log(f"  {name}")
    log(f"scenario {scenario_id} wrote {hash_path}")
    return EXIT_OK


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Assemble a scenario mods directory from the versioned mod-source mapping.",
    )
    parser.add_argument("--repo-root", required=True, help="repository root containing libs/, build/libs/ and gradle.properties")
    parser.add_argument("--manifest", required=True, help="scenario manifest JSON")
    parser.add_argument("--output", required=True, help="mods directory to populate")
    parser.add_argument("--verification-jar", required=True, help="scenario verification mod jar (always copied)")
    parser.add_argument(
        "--mod-sources",
        help=f"mod source TSV (default: <repo-root>/{MOD_SOURCES_DEFAULT})",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        return run(args)
    except InputError as exc:
        print(f"assemble_scenario_mods: input error: {exc}", file=sys.stderr)
        return EXIT_INPUT_ERROR
    except AssemblyError as exc:
        print(f"assemble_scenario_mods: assembly failed: {exc}", file=sys.stderr)
        return EXIT_ASSEMBLY_FAILED


if __name__ == "__main__":
    sys.exit(main())
