#!/usr/bin/env python3
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "build" / "verification" / "single-client"
DONE = "SPLICED_TERM_HARNESS_DONE"
FAILED = "SPLICED_TERM_HARNESS_FAILED"
HEI = "HadEnoughItems_1.12.2-4.29.15.jar"
HECH = "hecharacters-1.12.2-1.4.1.jar"
HECH_DIR = ROOT / "libs-unused"


def prepare(clean, gui_scale, pinyin):
    if clean and BASE.exists():
        shutil.rmtree(BASE)
    (BASE / "config").mkdir(parents=True, exist_ok=True)
    (BASE / "mods").mkdir(parents=True, exist_ok=True)
    # 拼音/中文 provider 名验收需要 zh_cn；普通非视觉矩阵保持 en_us，
    # 否则 A4/A29 的英文 "iron" 查询会因语言切换而失效。
    language = "zh_cn" if pinyin else "en_us"
    (BASE / "options.txt").write_text(
            f"guiScale:{gui_scale}\noverrideWidth:854\noverrideHeight:480\npauseOnLostFocus:false\n"
            f"soundCategory_master:0.0\ntutorialStep:none\nlang:{language}\n",
            encoding="utf-8")
    (BASE / "config" / "ae2enhanced.cfg").write_text(
        "# Configuration file\n\ngeneral {\n    terminal {\n"
        "        B:splicedTerminalHarnessAutoWorld=true\n"
        "        B:splicedTerminalTestHarness=true\n    }\n}\n", encoding="utf-8")
    shutil.copy2(ROOT / "run" / "mods" / HEI, BASE / "mods" / HEI)
    hech = HECH_DIR / HECH
    if pinyin and hech.is_file():
        shutil.copy2(hech, BASE / "mods" / HECH)
    elif pinyin:
        print("WARNING: HECh jar missing; pinyin search cannot be verified", file=sys.stderr)


def command():
    if os.name == "nt":
        return [os.environ.get("COMSPEC", "cmd.exe"), "/c", "gradlew.bat", "runClient",
                "-PclientRunDir=" + str(BASE), "-PclientUsername=DeveloperWP8",
                "-PclientUuid=00000000-0000-0000-0000-00000000a350"]
    return ["bash", "gradlew", "runClient", "-PclientRunDir=" + str(BASE),
            "-PclientUsername=DeveloperWP8", "-PclientUuid=00000000-0000-0000-0000-00000000a350"]


def main():
    global BASE
    parser = argparse.ArgumentParser(description="Run isolated HEI single-client and omni-tool acceptance")
    parser.add_argument("--clean", action="store_true")
    parser.add_argument("--timeout", type=int, default=600)
    parser.add_argument("--gui-scale", type=int, choices=(1, 2, 3, 4), default=1)
    parser.add_argument("--run-dir", type=Path)
    parser.add_argument("--visual-only", action="store_true")
    args = parser.parse_args()
    if args.run_dir is not None:
        BASE = args.run_dir.resolve()
    elif args.visual_only:
        BASE = ROOT / "build" / "verification" / f"single-client-visual-scale-{args.gui_scale}"
    elif args.gui_scale != 1:
        BASE = ROOT / "build" / "verification" / f"single-client-scale-{args.gui_scale}"
    prepare(args.clean, args.gui_scale, args.visual_only)
    environment = os.environ.copy()
    if args.visual_only:
        environment["JAVA_TOOL_OPTIONS"] = environment.get("JAVA_TOOL_OPTIONS", "") + " -Dae2e.spliced.visualOnly=true"
    stream = (BASE / "client.process.log").open("w", encoding="utf-8")
    process = subprocess.Popen(command(), cwd=str(ROOT), stdin=subprocess.PIPE,
            stdout=stream, stderr=subprocess.STDOUT, env=environment)
    try:
        deadline = time.time() + args.timeout
        while time.time() < deadline:
            log = read(BASE / "logs" / "latest.log") + read(BASE / "client.process.log")
            if DONE in log or FAILED in log:
                break
            if process.poll() is not None:
                raise RuntimeError("single client exited before acceptance completed")
            time.sleep(2)
        else:
            raise TimeoutError("single-client acceptance did not finish")
        failures = []
        if DONE not in log or FAILED in log:
            failures.append("missing clean harness completion")
        if "ACCEPT_ALL_DONE" not in log:
            failures.append("missing acceptance summary")
        failed_checks = re.findall(r"ACCEPT [^\r\n]+: FAIL[^\r\n]*", log)
        if failed_checks:
            failures.extend(failed_checks)
        checks = ("A25-screenshot", "A26-screenshot", "A27-screenshot", "A43-screenshot",
                  "A44-screenshot", "A45-screenshot", "A46-screenshot", "A47-screenshot",
                  "A48-screenshot", "A49-screenshot", "A50-screenshot", "A51-screenshot",
                  "A52-screenshot", "A53-screenshot", "A54-screenshot", "A55-screenshot",
                  "A56-screenshot", "A57-screenshot", "A58-screenshot", "A58-sort-icon",
                  "A65-occlusion-upgrade", "A65-occlusion-crafting_management",
                  "A65-occlusion-viewcell", "A65-occlusion-network_toolkit",
                  "A65-viewcell-gate", "A66-inventory-frame", "A57-teleport-without-card", "A67-toolkit-present", "A67-toolkit-hidden",
                  "A67-toolkit-restored", "A68-upgrade-normal", "A68-upgrade-shift",
                  "A68-upgrade-illegal", "A69-teleport-card-install", "A70-storage-slot-limit", "A70-storage-page",
                  "A70-storage-all", "A70-storage-store", "A70-transfer-hints", "A70-pd-gui",
                  "A70-pd-rules-pixels", "A70-pd-preset-pixels", "A70-pd-layout-pixels",
                  "A70-pd-rules-actions", "A70-pd-button-contrast", "A70-pd-preview-roles",
                  "A70-pd-preview-change", "A70-pd-layout-actions", "A71-jei-ctrl-crafting",
                  "A71-jei-plain-encode", "A71-jei-ctrl-processing", "A71-nae2-absent-no-fake",
                  "A70-pd-rules-shot", "A70-pd-preset-shot", "A70-pd-layout-shot") if args.visual_only else (
                "A2", "A23", "A24", "A25-crafting-clear", "A25-pattern-geometry", "A25-interface",
                "A25-interface-take", "A25-interface-put", "A25-interface-hidden",
                "A29-transfer", "A30-D4", "A32", "A33", "A34", "A35")
        for check in checks:
            if not re.search(r"ACCEPT " + re.escape(check) + r": PASS", log):
                failures.append("missing PASS for " + check)
        if args.visual_only:
            for image in ("spliced-default.png", "spliced-amount.png", "spliced-settings.png",
                          "spliced-rows-columns.png", "spliced-settings-closed.png",
                          "spliced-list-interface.png", "spliced-workspace-pattern.png",
                          "spliced-rail.png", "spliced-crafting-status.png", "spliced-return.png",
                          "spliced-settings-drag.png", "spliced-interface-search.png",
                          "spliced-interface-collapse.png", "spliced-merge-outputs.png",
                          "spliced-direct-craft.png", "spliced-side-drag.png",
                          "spliced-side-drag-persist.png", "spliced-interface-teleport.png",
                          "spliced-sort-icons.png", "spliced-occlusion-upgrade.png",
                          "spliced-occlusion-crafting_management.png", "spliced-occlusion-viewcell.png",
                          "spliced-occlusion-network_toolkit.png", "personal-dimension-rules.png",
                          "personal-dimension-preset.png", "personal-dimension-layout.png"):
                if not (BASE / image).is_file():
                    failures.append("missing visual evidence " + image)
        if failures:
            raise RuntimeError("\n".join(failures))
        print("SPLICED_VISUAL_PASS framebuffer matrix" if args.visual_only else
                "SINGLE_CLIENT_PASS HEI terminal matrix and A32-A35 real ring conversion/config GUI verified")
        return 0
    except Exception as error:
        print("SINGLE_CLIENT_FAILED " + str(error), file=sys.stderr)
        return 1
    finally:
        if process.poll() is None:
            if os.name == "nt":
                subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            else:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
        stream.close()


def read(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except FileNotFoundError:
        return ""


if __name__ == "__main__":
    sys.exit(main())
