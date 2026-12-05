#!/usr/bin/env python3
import argparse
import hashlib
import json
import os
import subprocess
import sys
import time
from pathlib import Path

SCENARIOS = [
    "storage-perf",
    "crafting-perf",
    "central-physical-perf",
    "central-virtual-perf",
    "central-fluid-perf",
    "assembly-real-perf",
    "assembly-fluid-perf",
    "assembly-virtual-perf",
    "assembly-pattern-scale-perf",
    "chunk-power-node-perf",
    "compressed-chunk-power-node-perf",
]


def digest_file(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def worktree_hash(root):
    files = [root / "build.gradle", root / "gradle.properties"]
    for directory in (root / "src", root / "gradle"):
        files.extend(path for path in directory.rglob("*")
                     if path.is_file() and "__pycache__" not in path.parts and path.suffix != ".pyc")
    digest = hashlib.sha256()
    for path in sorted(files, key=lambda item: item.relative_to(root).as_posix()):
        digest.update(path.relative_to(root).as_posix().encode("utf-8"))
        with path.open("rb") as source:
            for chunk in iter(lambda: source.read(1024 * 1024), b""):
                digest.update(chunk)
    return digest.hexdigest()


def invoke(command, cwd, env, log_path=None):
    if log_path is None:
        return subprocess.call(command, cwd=str(cwd), env=env)
    with log_path.open("w", encoding="utf-8") as log:
        process = subprocess.Popen(command, cwd=str(cwd), env=env, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True)
        for line in process.stdout:
            sys.stdout.write(line)
            log.write(line)
        return process.wait()


def scenario_status(path):
    if not path.is_file():
        return "MISSING"
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError, TypeError) as error:
        return f"ERROR({type(error).__name__})"
    phases = data.get("phases") if isinstance(data, dict) else None
    if not isinstance(phases, list):
        return data.get("status", "UNKNOWN") if isinstance(data, dict) else "UNKNOWN"
    statuses = [str(phase.get("status", "UNKNOWN")) for phase in phases]
    return "PASS" if statuses and all(status == "PASS" for status in statuses) else "+".join(statuses)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Run the first stress baseline batch serially without retries.")
    parser.add_argument("--scenario", action="append", choices=SCENARIOS, help="run only this scenario; repeatable")
    parser.add_argument("--local", action="store_true", help="use local scenarioTest instead of the remote host")
    args = parser.parse_args(argv)
    root = Path(__file__).resolve().parent.parent
    selected = args.scenario or SCENARIOS
    env = os.environ.copy()
    if not args.local and not env.get("AE2E_SSH_PASS"):
        print("AE2E_SSH_PASS is required for remote execution", file=sys.stderr)
        return 78

    if not args.local:
        print("[stress] building the exact test artifacts once")
        if invoke(["./gradlew", "reobfJar", "reobfVerificationJar"], root, env) != 0:
            return 1

    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=str(root), text=True).strip()
    tree_hash = worktree_hash(root)
    artifact = root / "build/libs/AE2Enhanced-1.7.9.0.jar"
    if not artifact.is_file():
        print(f"missing artifact: {artifact}", file=sys.stderr)
        return 1
    failures = []
    for scenario in selected:
        print(f"[stress] START {scenario}", flush=True)
        manifest = root / f"src/verification/resources/scenarios/{scenario}.json"
        identity = {
            "gitCommit": commit,
            "worktreeContentHash": tree_hash,
            "artifactSha256": digest_file(artifact),
            "scenarioSha256": digest_file(manifest),
        }
        run_id = f"remote-{scenario}-{time.strftime('%Y%m%dT%H%M%SZ', time.gmtime())}"
        run_env = env.copy()
        run_env.update({"AE2E_SCENARIO_ID": scenario, "AE2E_RUN_ID": run_id,
                        "AE2E_WATCHDOG_SECONDS": "900"})
        if run_env.get("AE2E_JFR") == "1":
            run_env["AE2E_PERF_PROFILING_MODE"] = "jfr"
        if args.local:
            rc = invoke(["./gradlew", "scenarioTest", f"-Pscenario={scenario}"], root, run_env)
            result_path = root / f"build/verification/scenario/{scenario}/A1/result.json"
            perf = root / f"build/verification/scenario/{scenario}/A1/evidence/perf.json"
            fetched = perf.parent
        else:
            bundle = root / "build/remote/scenario-bundle"
            rc = invoke([str(bundle / "assemble-bundle.sh")], root, run_env)
            if rc == 0:
                (bundle / "build-identity.json").write_text(json.dumps(identity, indent=2), encoding="utf-8")
                log_path = root / f"build/remote/stress-batch/{run_id}.log"
                log_path.parent.mkdir(parents=True, exist_ok=True)
                rc = invoke([str(bundle / "remote-roundtrip.sh")], root, run_env, log_path)
            fetched = root / f"build/remote/scenario-runs/{run_id}"
            result_path = fetched / "results.json"
            perf = fetched / "perf.json"
        status = scenario_status(result_path)
        if rc != 0 or status != "PASS" or not perf.is_file():
            failures.append((scenario, rc, status))
            print(f"[stress] FAIL {scenario} rc={rc} status={status} perf={perf.is_file()}", flush=True)
            continue
        if run_env.get("AE2E_JFR") == "1":
            jfr = fetched / "perf.jfr"
            if not jfr.is_file() or jfr.stat().st_size == 0:
                failures.append((scenario, rc, "JFR_MISSING"))
                print(f"[stress] FAIL {scenario} JFR evidence missing", flush=True)
                continue
            print(f"[stress] JFR {scenario} {jfr}", flush=True)
        machine = json.loads(perf.read_text(encoding="utf-8"))["machineClass"]
        module = json.loads(manifest.read_text(encoding="utf-8"))["module"]
        candidate = root / f"build/perf-baselines/{module}/{scenario}-{machine}.json"
        candidate.parent.mkdir(parents=True, exist_ok=True)
        rc = invoke(["python3", str(root / "gradle/perf_compare.py"), "--current", str(perf),
                     "--write-baseline", str(candidate)], root, run_env)
        if rc != 0:
            failures.append((scenario, rc, "BASELINE_WRITE"))
            continue
        print(f"[stress] BASELINE {scenario} {candidate}", flush=True)
    print(f"[stress] DONE total={len(selected)} failures={len(failures)}")
    for failure in failures:
        print(f"[stress] FAILED {failure}", file=sys.stderr)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
