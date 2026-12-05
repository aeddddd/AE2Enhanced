#!/usr/bin/env python3
"""Validate scenario run outputs: result.json, JUnit XML, and mod hashes.

Usage:
  python3 gradle/validate_scenario_results.py \
      --run-dir build/verification/scenario/storage-channel-a1b-a2 \
      --xml-dir build/test-results/scenario/storage-channel-a1b-a2

Exit 0 pass, 1 validation failure, 2 input error.
"""
import argparse
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

STATUSES = {"PASS", "FAIL", "SKIP", "ERROR", "TIMEOUT"}
REQUIRED = ("schema", "scenarioId", "module", "tier", "phase", "status", "worldId", "assertions")


class InputError(Exception):
    pass


def read_json(path):
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except OSError as exc:
        raise InputError(f"cannot read {path}: {exc}") from exc
    except ValueError as exc:
        raise InputError(f"invalid JSON in {path}: {exc}") from exc
    if not isinstance(data, dict):
        raise InputError(f"{path} must contain a JSON object")
    return data


def phase_ids(run_dir):
    manifest = run_dir / "scenario.json"
    if manifest.is_file():
        data = read_json(manifest)
        phases = data.get("phases")
        if isinstance(phases, list) and phases:
            return [str(phase.get("id")) for phase in phases if isinstance(phase, dict) and phase.get("id")]
    return sorted(path.name for path in run_dir.iterdir() if path.is_dir())


def validate_phase(run_dir, xml_dir, phase):
    problems = []
    phase_dir = run_dir / phase
    result_path = phase_dir / "result.json"
    if not result_path.is_file():
        return [f"{phase}: missing result.json ({result_path})"]
    result = read_json(result_path)
    for key in REQUIRED:
        if key not in result:
            problems.append(f"{phase}: result missing {key}")
    status = str(result.get("status"))
    if status not in STATUSES:
        problems.append(f"{phase}: unknown status {status}")
    elif status != "PASS":
        problems.append(f"{phase}: status={status}")
    assertions = result.get("assertions")
    if not isinstance(assertions, list) or not assertions:
        problems.append(f"{phase}: no assertions")
    else:
        for index, assertion in enumerate(assertions):
            if not isinstance(assertion, dict):
                problems.append(f"{phase}: assertion[{index}] is not an object")
                continue
            if assertion.get("status") != "PASS":
                problems.append(f"{phase}: assertion[{index}] {assertion.get('op')} status={assertion.get('status')}")
    hashes = phase_dir / "mods-sha256.txt"
    if result.get("tier") in {"T2", "T3"} and not hashes.is_file():
        problems.append(f"{phase}: missing mods-sha256.txt")
    else:
        if hashes.is_file():
            for number, line in enumerate(hashes.read_text(encoding="utf-8").splitlines(), start=1):
                if line.strip() and len(line.split()) < 2:
                    problems.append(f"{phase}: mods-sha256.txt line {number} has no digest")
    xml_path = xml_dir / f"{phase}.xml"
    if not xml_path.is_file():
        problems.append(f"{phase}: missing JUnit XML ({xml_path})")
    else:
        try:
            suite = ET.parse(xml_path).getroot()
        except ET.ParseError as exc:
            problems.append(f"{phase}: invalid JUnit XML: {exc}")
            return problems
        if suite.tag not in {"testsuite", "testsuites"}:
            problems.append(f"{phase}: XML root is {suite.tag}")
        if suite.tag == "testsuite":
            for attr in ("failures", "errors"):
                if suite.attrib.get(attr) not in (None, "0"):
                    problems.append(f"{phase}: XML {attr}={suite.attrib.get(attr)}")
            if suite.attrib.get("skipped") not in (None, "0"):
                problems.append(f"{phase}: XML skipped={suite.attrib.get('skipped')}")
    return problems


def _find(parent, node):
    while parent[node] != node:
        parent[node] = parent[parent[node]]
        node = parent[node]
    return node


def _union(parent, left, right):
    left_root = _find(parent, left)
    right_root = _find(parent, right)
    if left_root != right_root:
        parent[right_root] = left_root


def topology_problems(manifest, results):
    problems = []
    policy = manifest.get("worldIdPolicy") or "same"
    if policy not in ("same", "per-phase"):
        problems.append(f"unsupported worldIdPolicy {policy!r}")
    world_ids = {str(result.get("worldId")) for result in results.values() if result.get("worldId")}
    if not world_ids:
        problems.append("no phase reported a worldId")
    elif policy != "per-phase" and len(world_ids) > 1:
        problems.append(f"worldId differs across phases: {sorted(world_ids)}")

    roots = {phase: result.get("worldRoot") for phase, result in results.items() if result.get("worldRoot")}
    if roots:
        parent = {phase: phase for phase in results}
        for spec in manifest.get("phases") or []:
            world = spec.get("world") or {}
            source = world.get("from")
            if world.get("mode") == "reuse" and spec.get("id") in parent and source in parent:
                _union(parent, spec["id"], source)
        groups = {}
        for phase, root in roots.items():
            groups.setdefault(_find(parent, phase), []).append(root)
        group_roots = {}
        for group, group_root_list in groups.items():
            distinct = sorted(set(group_root_list))
            if len(distinct) > 1:
                problems.append(f"world roots differ inside reuse group {group}: {distinct}")
            group_roots[group] = distinct[0]
        if len(set(group_roots.values())) != len(group_roots):
            problems.append(f"world roots are not distinct across new/copy phases: {group_roots}")

    scopes = {phase: result.get("scopeId") for phase, result in results.items() if result.get("scopeId")}
    if scopes:
        missing = [phase for phase in results if not results[phase].get("scopeId")]
        if missing:
            problems.append(f"phases without scopeId evidence: {missing}")
        if len(set(scopes.values())) != len(scopes):
            problems.append(f"scope ids were reused across phases: {scopes}")
    return problems


def expectation_problems(manifest, results):
    problems = []
    expectations = manifest.get("expect")
    if not isinstance(expectations, list):
        return problems
    for expectation in expectations:
        if not isinstance(expectation, dict) or expectation.get("phase") is None:
            problems.append("expect: entry has no phase")
            continue
        phase = str(expectation["phase"])
        result = results.get(phase)
        if not result:
            problems.append(f"expect: phase {phase} has no result")
            continue
        assertions = result.get("assertions")
        if not isinstance(assertions, list):
            problems.append(f"expect: phase {phase} has no assertions")
            continue
        op = expectation.get("op")
        message_needle = expectation.get("messageContains")
        actual_needle = expectation.get("actualContains")
        matched = False
        for assertion in assertions:
            if not isinstance(assertion, dict) or assertion.get("status") != "PASS":
                continue
            if op is not None and str(assertion.get("op")) != str(op):
                continue
            if message_needle is not None and str(message_needle) not in str(assertion.get("message")):
                continue
            if actual_needle is not None and str(actual_needle) not in str(assertion.get("actual")):
                continue
            matched = True
            break
        if not matched:
            problems.append(
                f"expect: {phase} {op or '*'} message~{message_needle or '*'} "
                f"actual~{actual_needle or '*'} has no matching PASS assertion"
            )
    return problems


def validate(run_dir, xml_dir, manifest_path=None):
    if not run_dir.is_dir():
        raise InputError(f"run dir not found: {run_dir}")
    if not xml_dir.is_dir():
        raise InputError(f"XML dir not found: {xml_dir}")
    phases = phase_ids(run_dir)
    if not phases:
        raise InputError(f"no phases discovered in {run_dir}")
    problems = []
    results = {}
    for phase in phases:
        problems.extend(validate_phase(run_dir, xml_dir, phase))
        result_path = run_dir / phase / "result.json"
        if result_path.is_file():
            results[phase] = read_json(result_path)
    manifest = Path(manifest_path).resolve() if manifest_path else run_dir / "scenario.json"
    if manifest.is_file():
        manifest_data = read_json(manifest)
        scenario_id = manifest_data.get("id")
        for phase, result in results.items():
            if result.get("scenarioId") != scenario_id:
                problems.append(f"{phase}: scenarioId {result.get('scenarioId')} != {scenario_id}")
        if results:
            problems.extend(topology_problems(manifest_data, results))
            problems.extend(expectation_problems(manifest_data, results))
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description="Validate scenario run outputs")
    parser.add_argument("--run-dir", required=True)
    parser.add_argument("--xml-dir", required=True)
    parser.add_argument("--manifest", help="scenario manifest (default: <run-dir>/scenario.json)")
    args = parser.parse_args(argv)
    try:
        problems = validate(Path(args.run_dir).resolve(), Path(args.xml_dir).resolve(), args.manifest)
    except InputError as exc:
        print(f"validate_scenario_results: {exc}", file=sys.stderr)
        return 2
    for problem in problems:
        print(f"ERROR {problem}", file=sys.stderr)
    if problems:
        print(f"validate_scenario_results: {len(problems)} problem(s)", file=sys.stderr)
        return 1
    print("validate_scenario_results: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
