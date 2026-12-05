#!/usr/bin/env python3
"""Validate the test module matrix against source paths and scenario registry.

Usage:
  python3 gradle/validate_test_modules.py [--root .]

Exit 0 pass, 1 validation failure, 2 input error.
"""
import argparse
import sys
from pathlib import Path

MATRIX_HEADER = [
    "module_id", "group", "name", "paths", "main_files", "test_files",
    "current_tiers", "target_tiers", "manual", "perf", "priority", "notes",
]
REGISTRY_HEADER = ["scenario_id", "module_id", "tier", "status", "entry", "evidence", "notes"]
TIERS = {"T0", "T1", "T2", "T3", "T4", "T5"}
GROUPS = {"core", "integration"}
MANUAL = {"-", "visual", "input", "client", "content", "multi"}
PERF = {"-", "partial", "required"}
PRIORITIES = {"P0", "P1", "P2", "P3"}
MOD_SOURCES_HEADER = ["module_id", "mod_ids", "jar_globs", "source_dirs", "status", "notes"]
MOD_STATUSES = {"present", "missing-jar", "staged", "partial"}
SPECIAL_MODULES = {"runner"}


class InputError(Exception):
    pass


def read_tsv(path, header):
    try:
        lines = [line for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    except OSError as exc:
        raise InputError(f"cannot read {path}: {exc}") from exc
    if not lines:
        raise InputError(f"{path} is empty")
    actual = lines[0].split("\t")
    if actual != header:
        raise InputError(f"{path} header {actual} != {header}")
    rows = []
    for number, line in enumerate(lines[1:], start=2):
        cells = line.split("\t")
        if len(cells) != len(header):
            raise InputError(f"{path}:{number} has {len(cells)} columns, expected {len(header)}")
        rows.append(dict(zip(header, cells)))
    return rows


def tier_set(value):
    parts = []
    for chunk in value.split(","):
        chunk = chunk.strip()
        if chunk == "-":
            continue
        chunk = chunk.split("(", 1)[0].strip()
        if chunk.startswith("T") and "/" in chunk:
            parts.extend(chunk.split("/"))
        elif chunk:
            parts.append(chunk)
    return set(parts)


def manual_set(value):
    parts = set()
    for chunk in value.replace("+", ",").split(","):
        chunk = chunk.strip()
        if chunk:
            parts.add(chunk)
    return parts


def load_asset(root, resource_name, docs_name, header, problems):
    resource = root / "src/verification/resources/test-architecture" / resource_name
    docs = root / "docs/planning" / docs_name
    rows_resource = read_tsv(resource, header) if resource.is_file() else None
    rows_docs = read_tsv(docs, header) if docs.is_file() else None
    if rows_resource is None and rows_docs is None:
        raise InputError(f"missing both {resource} and {docs}")
    if rows_resource is not None and rows_docs is not None and rows_resource != rows_docs:
        problems.append(f"test architecture drift: {resource} != {docs}")
    return rows_resource if rows_resource is not None else rows_docs


def validate(root):
    problems = []
    matrix = load_asset(root, "module-matrix.tsv", "test-module-matrix.tsv", MATRIX_HEADER, problems)
    registry = load_asset(root, "scenario-registry.tsv", "test-scenario-registry.tsv", REGISTRY_HEADER, problems)
    mod_sources = load_asset(root, "mod-sources.tsv", "test-mod-sources.tsv", MOD_SOURCES_HEADER, problems)
    ids = set()
    registered = {row["module_id"] for row in registry if row["module_id"] not in SPECIAL_MODULES}
    all_paths = "\n".join(row["paths"] for row in matrix)

    for row in matrix:
        module_id = row["module_id"]
        if module_id in ids:
            problems.append(f"duplicate module_id {module_id}")
        ids.add(module_id)
        if row["group"] not in GROUPS:
            problems.append(f"{module_id}: unknown group {row['group']}")
        if not tier_set(row["current_tiers"]).issubset(TIERS):
            problems.append(f"{module_id}: unknown current_tiers {row['current_tiers']}")
        if not tier_set(row["target_tiers"]).issubset(TIERS):
            problems.append(f"{module_id}: unknown target_tiers {row['target_tiers']}")
        if not manual_set(row["manual"]).issubset(MANUAL):
            problems.append(f"{module_id}: unknown manual value {row['manual']}")
        if row["perf"] not in PERF:
            problems.append(f"{module_id}: unknown perf value {row['perf']}")
        if row["priority"] not in PRIORITIES:
            problems.append(f"{module_id}: unknown priority {row['priority']}")
        if module_id not in registered:
            problems.append(f"{module_id}: no scenario registry row")

    mod_source_ids = set()
    for row in mod_sources:
        module_id = row["module_id"]
        if module_id in mod_source_ids:
            problems.append(f"duplicate mod-sources module_id {module_id}")
        mod_source_ids.add(module_id)
        if module_id not in ids:
            problems.append(f"mod-sources module {module_id} is not in the module matrix")
        if row["status"] not in MOD_STATUSES:
            problems.append(f"{module_id}: unknown mod-source status {row['status']}")

    source_root = root / "src/main/java/com/github/aeddddd/ae2enhanced"
    if not source_root.is_dir():
        raise InputError(f"source root not found: {source_root}")
    for child in sorted(source_root.iterdir()):
        if child.is_dir():
            if f"{child.name}/" not in all_paths:
                problems.append(f"source path not assigned in matrix: {child.name}/")
        elif child.suffix == ".java":
            if child.name not in all_paths:
                problems.append(f"root source not assigned in matrix: {child.name}")

    integration_root = source_root / "integration"
    if integration_root.is_dir():
        for child in sorted(integration_root.iterdir()):
            if child.is_dir() and f"integration/{child.name}/" not in all_paths:
                problems.append(f"integration subdir not assigned in matrix: integration/{child.name}/")

    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description="Validate test module matrix")
    parser.add_argument("--root", default=".")
    args = parser.parse_args(argv)
    try:
        problems = validate(Path(args.root).resolve())
    except InputError as exc:
        print(f"validate_test_modules: {exc}", file=sys.stderr)
        return 2
    for problem in problems:
        print(f"ERROR {problem}", file=sys.stderr)
    if problems:
        print(f"validate_test_modules: {len(problems)} problem(s)", file=sys.stderr)
        return 1
    print("validate_test_modules: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
