#!/usr/bin/env python3
"""Audit test coverage: module target tiers vs passing scenario registry rows.

Usage:
  python3 gradle/audit_test_coverage.py [--root .] [--fail-on-gap]

T4 is excluded from the target set by design.
Exit 0 unless --fail-on-gap and gaps exist; 2 on input errors.
"""
import argparse
import sys
from pathlib import Path

MATRIX_HEADER = [
    "module_id", "group", "name", "paths", "main_files", "test_files",
    "current_tiers", "target_tiers", "manual", "perf", "priority", "notes",
]
REGISTRY_HEADER = ["scenario_id", "module_id", "tier", "status", "entry", "evidence", "notes"]
TIERS = ("T0", "T1", "T2", "T3", "T4", "T5")
GLOBAL_TIERS = {"T0", "T1"}
COVERING_STATUSES = {"passing-local", "passing-remote", "existing"}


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


def load_asset(root, resource_name, docs_name, header):
    resource = root / "src/verification/resources/test-architecture" / resource_name
    docs = root / "docs/planning" / docs_name
    if resource.is_file():
        return read_tsv(resource, header)
    if docs.is_file():
        return read_tsv(docs, header)
    raise InputError(f"missing both {resource} and {docs}")


def tier_set(value):
    result = set()
    for chunk in value.split(","):
        chunk = chunk.strip()
        if chunk == "-":
            continue
        chunk = chunk.split("(", 1)[0].strip()
        if "/" in chunk:
            result.update(part.strip() for part in chunk.split("/") if part.strip())
        elif chunk:
            result.add(chunk)
    return {tier for tier in result if tier in TIERS}


def audit(root):
    matrix = load_asset(root, "module-matrix.tsv", "test-module-matrix.tsv", MATRIX_HEADER)
    registry = load_asset(root, "scenario-registry.tsv", "test-scenario-registry.tsv", REGISTRY_HEADER)
    by_module = {}
    for row in registry:
        by_module.setdefault(row["module_id"], []).append(row)

    gaps = []
    t5_problems = []
    baseline_root = root / "src/verification/resources/perf-baselines"
    for row in matrix:
        module_id = row["module_id"]
        target = tier_set(row["target_tiers"]) - {"T4"} - GLOBAL_TIERS
        covered = set()
        statuses = {}
        for candidate in by_module.get(module_id, []):
            tier = tier_set(candidate["tier"])
            status = candidate["status"]
            for value in tier:
                statuses.setdefault(value, set()).add(status)
                if status in COVERING_STATUSES:
                    covered.add(value)
        missing = sorted(target - covered)
        if missing:
            gaps.append({
                "module_id": module_id,
                "name": row["name"],
                "target": sorted(target),
                "missing": missing,
                "statuses": {tier: sorted(statuses.get(tier, [])) for tier in missing},
            })
        if "T5" in target:
            t5_rows = [r for r in by_module.get(module_id, []) if "T5" in tier_set(r["tier"])]
            passing = [r for r in t5_rows if r["status"] in COVERING_STATUSES]
            if not passing:
                t5_problems.append(f"{module_id}: no passing T5 scenario")
                continue
            module_dir = baseline_root / f"core.{row['name']}"
            baselines = sorted(module_dir.glob("*.json")) if module_dir.is_dir() else []
            if not baselines:
                t5_problems.append(f"{module_id}: no baseline under {module_dir}")
            remote = any(r["status"] == "passing-remote" for r in passing) or any(
                "build/remote/scenario-runs" in (r["evidence"] + " " + r["notes"]) for r in passing
            )
            if not remote:
                t5_problems.append(f"{module_id}: no remote T5 run recorded")
    return gaps, t5_problems


def main(argv=None):
    parser = argparse.ArgumentParser(description="Audit module test coverage")
    parser.add_argument("--root", default=".")
    parser.add_argument("--fail-on-gap", action="store_true")
    args = parser.parse_args(argv)
    try:
        gaps, t5_problems = audit(Path(args.root).resolve())
    except InputError as exc:
        print(f"audit_test_coverage: {exc}", file=sys.stderr)
        return 2
    if not gaps and not t5_problems:
        print("audit_test_coverage: OK (all T2/T3/T5 target tiers have passing coverage; T0/T1 are global)")
        return 0
    if gaps:
        print("module_id\tname\ttarget_tiers\tmissing_tiers\tknown_statuses")
        for gap in gaps:
            statuses = ";".join(f"{tier}={','.join(values) or '-'}" for tier, values in gap["statuses"].items())
            print(f"{gap['module_id']}\t{gap['name']}\t{','.join(gap['target'])}\t"
                  f"{','.join(gap['missing'])}\t{statuses}")
    if t5_problems:
        print("T5 problems:")
        for problem in t5_problems:
            print(f"  {problem}")
    print(f"audit_test_coverage: {len(gaps)} module(s) with tier gaps, "
          f"{len(t5_problems)} T5 problem(s)", file=sys.stderr)
    return 1 if args.fail_on_gap else 0


if __name__ == "__main__":
    sys.exit(main())
