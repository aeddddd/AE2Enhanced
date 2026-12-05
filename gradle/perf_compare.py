#!/usr/bin/env python3
"""Compare a T5 perf result with a baseline and enforce budgets/regressions.

Usage:
  python3 gradle/perf_compare.py --current build/reports/scenarios/.../perf.json \
      --baseline docs/planning/perf-baselines/.../storage-query.json
  python3 gradle/perf_compare.py --self-test

Exit codes: 0 pass, 1 regression/budget failure, 2 input/schema/machine error.
"""
import argparse
import json
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path

METRICS = ("p50Ms", "p95Ms", "p99Ms", "allocBytes")
REGRESSION_P95_PERCENT = 0.20
REGRESSION_P95_FLOOR_MS = 2.0
REGRESSION_ALLOC_PERCENT = 0.30


class InputError(Exception):
    pass


def load_json(path):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except OSError as exc:
        raise InputError(f"cannot read {path}: {exc}") from exc
    except ValueError as exc:
        raise InputError(f"invalid JSON in {path}: {exc}") from exc
    if not isinstance(data, dict):
        raise InputError(f"{path} must contain a JSON object")
    return data


def metric(data, name, path):
    metrics = data.get("metrics")
    if not isinstance(metrics, dict):
        raise InputError(f"{path} has no metrics object")
    value = metrics.get(name)
    if not isinstance(value, (int, float)) or isinstance(value, bool):
        raise InputError(f"{path} metrics.{name} must be numeric")
    return float(value)


def compare(current, baseline, allow_machine_mismatch=False):
    problems = []
    current_machine = current.get("machineClass")
    baseline_machine = baseline.get("machineClass")
    if not current_machine or not baseline_machine:
        raise InputError("both files must declare machineClass")
    if current_machine != baseline_machine and not allow_machine_mismatch:
        raise InputError(
            f"machineClass mismatch: current={current_machine} baseline={baseline_machine}; "
            "compare only within the same machine class"
        )
    current_profile = current.get("profilingMode") or "none"
    baseline_profile = baseline.get("profilingMode") or "none"
    if current_profile != baseline_profile:
        raise InputError(
            f"profilingMode mismatch: current={current_profile} baseline={baseline_profile}; "
            "compare only within the same profiling mode"
        )
    for name in METRICS:
        metric(current, name, "current")
        metric(baseline, name, "baseline")

    budget = current.get("budget") or {}
    if not isinstance(budget, dict):
        raise InputError("current.budget must be an object")
    for name, limit in budget.items():
        if name not in METRICS:
            problems.append(f"unknown budget metric {name}")
            continue
        if not isinstance(limit, (int, float)) or isinstance(limit, bool):
            problems.append(f"budget.{name} must be numeric")
            continue
        actual = metric(current, name, "current")
        if actual > float(limit):
            problems.append(f"budget {name}: {actual:.3f} > {float(limit):.3f}")

    current_p95 = metric(current, "p95Ms", "current")
    baseline_p95 = metric(baseline, "p95Ms", "baseline")
    p95_limit = baseline_p95 * (1.0 + REGRESSION_P95_PERCENT) + REGRESSION_P95_FLOOR_MS
    if current_p95 > p95_limit:
        problems.append(
            f"regression p95Ms: {current_p95:.3f} > {p95_limit:.3f} "
            f"(baseline {baseline_p95:.3f})"
        )

    current_alloc = metric(current, "allocBytes", "current")
    baseline_alloc = metric(baseline, "allocBytes", "baseline")
    alloc_limit = baseline_alloc * (1.0 + REGRESSION_ALLOC_PERCENT)
    if current_alloc > alloc_limit:
        problems.append(
            f"regression allocBytes: {current_alloc:.0f} > {alloc_limit:.0f} "
            f"(baseline {baseline_alloc:.0f})"
        )

    for name in ("scenario", "module"):
        if current.get(name) and baseline.get(name) and current.get(name) != baseline.get(name):
            problems.append(f"{name} mismatch: current={current.get(name)} baseline={baseline.get(name)}")
    return problems


def sample(machine="local-rtx4080", p95=20.0, alloc=1_000_000, budget=None):
    data = {
        "scenario": "storage-query",
        "module": "core.storage",
        "machineClass": machine,
        "profilingMode": "none",
        "metrics": {"p50Ms": p95 * 0.5, "p95Ms": p95, "p99Ms": p95 * 1.2, "allocBytes": alloc},
    }
    if budget is not None:
        data["budget"] = budget
    return data


def run_self_test():
    base = sample()
    cases = []

    cases.append(("same metrics pass", sample(), base, {}, 0))
    cases.append(("small regression pass", sample(p95=21.0, alloc=1_100_000), base, {}, 0))
    cases.append(("p95 regression fail", sample(p95=30.0), base, {}, 1))
    cases.append(("alloc regression fail", sample(alloc=1_400_000), base, {}, 1))
    cases.append(("budget fail", sample(p95=25.0, budget={"p95Ms": 24.0}), base, {}, 1))
    cases.append(("machine mismatch error", sample(machine="remote"), base, {}, 2))
    profiled = sample()
    profiled["profilingMode"] = "jfr"
    cases.append(("profiling mismatch error", profiled, base, {}, 2))
    cases.append(("missing metrics error", {"machineClass": "local-rtx4080", "metrics": {}}, base, {}, 2))

    with tempfile.TemporaryDirectory(prefix="ae2e-perf-") as tmp:
        for name, current, baseline, options, expected in cases:
            current_path = Path(tmp) / "current.json"
            baseline_path = Path(tmp) / "baseline.json"
            current_path.write_text(json.dumps(current), encoding="utf-8")
            baseline_path.write_text(json.dumps(baseline), encoding="utf-8")
            try:
                problems = compare(
                    load_json(current_path),
                    load_json(baseline_path),
                    allow_machine_mismatch=options.get("allow_machine_mismatch", False),
                )
                actual = 0 if not problems else 1
            except InputError:
                actual = 2
            if actual != expected:
                print(f"SELFTEST FAIL {name}: expected {expected}, got {actual}", file=sys.stderr)
                return 1
            print(f"SELFTEST PASS {name} (exit {actual})")
    return 0


def write_baseline(current, path):
    for name in METRICS:
        metric(current, name, "current")
    if not current.get("machineClass"):
        raise InputError("current.machineClass is required to write a baseline")
    baseline = {
        "schema": 1,
        "scenario": current.get("scenario"),
        "module": current.get("module"),
        "machineClass": current.get("machineClass"),
        "profilingMode": current.get("profilingMode") or "none",
        "samples": current.get("samples"),
        "build": current.get("build"),
        "metrics": {name: metric(current, name, "current") for name in METRICS},
        "generatedAt": datetime.now(timezone.utc).isoformat(),
    }
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    Path(path).write_text(json.dumps(baseline, indent=2), encoding="utf-8")
    return baseline


def main(argv=None):
    parser = argparse.ArgumentParser(description="Compare T5 perf result with baseline")
    parser.add_argument("--current")
    parser.add_argument("--baseline")
    parser.add_argument("--allow-machine-mismatch", action="store_true")
    parser.add_argument("--json-out")
    parser.add_argument("--write-baseline")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)

    if args.self_test:
        return run_self_test()
    if args.write_baseline:
        if not args.current:
            parser.error("--current is required with --write-baseline")
        try:
            baseline = write_baseline(load_json(args.current), args.write_baseline)
        except InputError as exc:
            print(f"perf_compare: {exc}", file=sys.stderr)
            return 2
        print(json.dumps(baseline, indent=2))
        return 0
    if not args.current or not args.baseline:
        parser.error("--current and --baseline are required unless --self-test/--write-baseline")

    try:
        current = load_json(args.current)
        baseline = load_json(args.baseline)
        problems = compare(current, baseline, args.allow_machine_mismatch)
    except InputError as exc:
        print(f"perf_compare: {exc}", file=sys.stderr)
        return 2

    result = {
        "scenario": current.get("scenario"),
        "module": current.get("module"),
        "machineClass": current.get("machineClass"),
        "status": "PASS" if not problems else "FAIL",
        "problems": problems,
        "current": current.get("metrics"),
        "baseline": baseline.get("metrics"),
    }
    if args.json_out:
        Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
        Path(args.json_out).write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
