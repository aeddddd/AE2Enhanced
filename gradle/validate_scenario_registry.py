#!/usr/bin/env python3
"""Validate the scenario registry against module matrix and scenario manifests.

Usage:
  python3 gradle/validate_scenario_registry.py [--root .]

Checks:
  - registry header and unique scenario ids
  - module ids exist in the module matrix (runner aliases allowed)
  - tier/status values are known
  - passing/in-progress scenarios have a manifest with matching id/module/tier
  - manifest ids are unique and every manifest is registered
  - blocked statuses carry a note
Exit 0 pass, 1 validation failure, 2 input error.
"""
import argparse
import json
import sys
from pathlib import Path

REGISTRY_HEADER = ["scenario_id", "module_id", "tier", "status", "entry", "evidence", "notes"]
MOD_SOURCES_HEADER = ["module_id", "mod_ids", "jar_globs", "source_dirs", "status", "notes"]
MATRIX_HEADER = [
    "module_id", "group", "name", "paths", "main_files", "test_files",
    "current_tiers", "target_tiers", "manual", "perf", "priority", "notes",
]
STATUSES = {
    "passing-local", "passing-remote", "in-progress", "planned",
    "blocked-t3", "blocked-missing-jar", "existing",
}
MANIFEST_REQUIRED = {"passing-local", "passing-remote", "in-progress"}
TIERS = {"T0", "T1", "T2", "T3", "T4", "T5"}
SPECIAL_MODULES = {"runner"}


class InputError(Exception):
    pass


def read_tsv(path, header):
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError as exc:
        raise InputError(f"cannot read {path}: {exc}") from exc
    lines = [line for line in lines if line.strip()]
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


def module_map(matrix_rows):
    mapping = {}
    for row in matrix_rows:
        module_id = row["module_id"]
        group = row["group"]
        name = row["name"]
        mapping[module_id] = {name, f"{group}.{name}"}
    return mapping


def manifest_module_allowed(module_id, module_string, mapping):
    if module_id in SPECIAL_MODULES:
        return module_string in {"runner", "verification.runner"}
    return module_string in mapping.get(module_id, set())


def load_manifests(root):
    manifests = {}
    for path in sorted((root / "src/verification/resources/scenarios").glob("*.json")):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            raise InputError(f"cannot parse {path}: {exc}") from exc
        if not isinstance(data, dict):
            raise InputError(f"{path} must contain a JSON object")
        scenario_id = data.get("id")
        if not scenario_id:
            raise InputError(f"{path} has no id")
        if scenario_id in manifests:
            raise InputError(f"duplicate manifest id {scenario_id}: {path} and {manifests[scenario_id]['path']}")
        data["_path"] = str(path)
        manifests[scenario_id] = data
    return manifests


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


def phase_ops(manifest, phase_id):
    for spec in manifest.get("phases") or []:
        if not isinstance(spec, dict) or str(spec.get("id")) != str(phase_id):
            continue
        ops = set()
        for group in ("setup", "actions", "asserts", "stopping", "stopped"):
            for verb in spec.get(group) or []:
                if isinstance(verb, dict) and verb.get("op") is not None:
                    ops.add(str(verb["op"]))
        return ops
    return None


def resource_problems(root, scenario_id, manifest):
    problems = []
    resources = manifest.get("resources")
    if resources is None:
        return problems
    if not isinstance(resources, list):
        return [f"{scenario_id}: resources must be a list"]
    for index, entry in enumerate(resources):
        if not isinstance(entry, dict) or not entry.get("from") or not entry.get("to"):
            problems.append(f"{scenario_id}: resources[{index}] needs from and to")
            continue
        source = (root / str(entry["from"])).resolve()
        try:
            source.relative_to(root)
        except ValueError:
            problems.append(f"{scenario_id}: resources[{index}] from escapes repo root: {entry['from']}")
            continue
        if not source.is_file():
            problems.append(f"{scenario_id}: resources[{index}] source missing: {entry['from']}")
        target = Path(str(entry["to"]))
        if target.is_absolute() or ".." in target.parts:
            problems.append(f"{scenario_id}: resources[{index}] to must be relative without ..: {entry['to']}")
    return problems


def validate(root):
    problems = []
    matrix_rows = load_asset(root, "module-matrix.tsv", "test-module-matrix.tsv", MATRIX_HEADER, problems)
    registry_rows = load_asset(root, "scenario-registry.tsv", "test-scenario-registry.tsv", REGISTRY_HEADER, problems)
    mod_sources = load_asset(root, "mod-sources.tsv", "test-mod-sources.tsv", MOD_SOURCES_HEADER, problems)
    mapping = module_map(matrix_rows)
    manifests = load_manifests(root)

    mod_status = {}
    for row in mod_sources:
        for mod_id in row["mod_ids"].split(","):
            mod_id = mod_id.strip()
            if mod_id:
                mod_status.setdefault(mod_id, set()).add(row["status"])

    seen = set()
    for row in registry_rows:
        scenario_id = row["scenario_id"]
        if scenario_id in seen:
            problems.append(f"duplicate registry scenario_id {scenario_id}")
        seen.add(scenario_id)
        if row["module_id"] not in mapping and row["module_id"] not in SPECIAL_MODULES:
            problems.append(f"{scenario_id}: unknown module_id {row['module_id']}")
        if not all(part in TIERS for part in row["tier"].split("/")):
            problems.append(f"{scenario_id}: unknown tier {row['tier']}")
        if row["status"] not in STATUSES:
            problems.append(f"{scenario_id}: unknown status {row['status']}")
        if row["status"].startswith("blocked") and not row["notes"].strip():
            problems.append(f"{scenario_id}: blocked status requires a note")
        manifest = manifests.get(scenario_id)
        if row["status"] in MANIFEST_REQUIRED:
            if manifest is None:
                problems.append(f"{scenario_id}: status={row['status']} but no manifest")
                continue
            if not manifest_module_allowed(row["module_id"], str(manifest.get("module")), mapping):
                problems.append(
                    f"{scenario_id}: manifest module {manifest.get('module')} does not match module {row['module_id']}"
                )
            if str(manifest.get("tier")) != row["tier"]:
                problems.append(f"{scenario_id}: manifest tier {manifest.get('tier')} != registry {row['tier']}")

    for scenario_id, manifest in manifests.items():
        if scenario_id not in seen:
            problems.append(f"manifest {scenario_id} ({manifest['_path']}) is not in the registry")
            continue
        row = next(row for row in registry_rows if row["scenario_id"] == scenario_id)
        if row["status"] not in MANIFEST_REQUIRED:
            problems.append(f"manifest {scenario_id} exists but registry status is {row['status']}")
        requires = manifest.get("requires") or {}
        for mod in requires.get("mods") or []:
            key = "appliedenergistics2" if mod in {"ae2-uel", "ae2uel"} else str(mod).strip()
            statuses = mod_status.get(key)
            if not statuses:
                problems.append(f"{scenario_id}: required mod {mod} has no mod-sources row")
            elif all(status == "missing-jar" for status in statuses):
                problems.append(f"{scenario_id}: required mod {mod} only maps to missing jars")
        expectations = manifest.get("expect")
        if expectations is not None:
            if not isinstance(expectations, list):
                problems.append(f"{scenario_id}: expect must be a list")
            else:
                for index, expectation in enumerate(expectations):
                    if not isinstance(expectation, dict) or expectation.get("phase") is None:
                        problems.append(f"{scenario_id}: expect[{index}] has no phase")
                        continue
                    phase = str(expectation["phase"])
                    ops = phase_ops(manifest, phase)
                    if ops is None:
                        problems.append(f"{scenario_id}: expect[{index}] references unknown phase {phase}")
                    elif expectation.get("op") is not None and str(expectation["op"]) not in ops:
                        problems.append(
                            f"{scenario_id}: expect[{index}] op {expectation['op']} is not declared in phase {phase}"
                        )
                    if expectation.get("messageContains") is None and expectation.get("actualContains") is None:
                        problems.append(f"{scenario_id}: expect[{index}] needs messageContains or actualContains")
        problems.extend(resource_problems(root, scenario_id, manifest))

    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description="Validate scenario registry")
    parser.add_argument("--root", default=".")
    args = parser.parse_args(argv)
    root = Path(args.root).resolve()
    try:
        problems = validate(root)
    except InputError as exc:
        print(f"validate_scenario_registry: {exc}", file=sys.stderr)
        return 2
    for problem in problems:
        print(f"ERROR {problem}", file=sys.stderr)
    if problems:
        print(f"validate_scenario_registry: {len(problems)} problem(s)", file=sys.stderr)
        return 1
    print("validate_scenario_registry: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
