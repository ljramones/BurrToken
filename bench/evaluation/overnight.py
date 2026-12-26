"""Supervise isolated, authorized M4 campaigns. Only the window driver may time work."""

import argparse
from dataclasses import dataclass
from datetime import datetime
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import time


ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT.parent / "split-work" / "tools"
MARKER = TOOLS.parent / "phase3" / "timing-window-active"
LOCK = "/tmp/dynamis-gpu-benchmark.lock"
HELPER = ROOT.parent / "ExpressoInference" / "scripts" / "with-benchmark-lock.py"
RUNNERS = ("expresso", "nnjava", "dynamis-ml-kernels", "dynamisgpu", "nnjava-bridge")
# These codes are part of the driver contract. Arbitrary errors are never retryable.
IDLE_FAILED, DISPLAY_WAKE, POWER_LOSS = 71, 72, 73
# Keyboard, trackpad or Touch ID input wakes the display and ends a window, so wait until the Mac is left alone.
UNATTENDED_SECONDS = 300
REASONS = {IDLE_FAILED: "idle failure", DISPLAY_WAKE: "display wake", POWER_LOSS: "power loss"}


@dataclass(frozen=True)
class Plan:
    cutoff: float
    minimum_seconds: int
    attempts: int
    recovery_seconds: int

    def fits(self, now):
        return now + self.minimum_seconds < self.cutoff


def supervise(plan, host):
    """One process owns recovery. Each attempt starts a new pilot and evidence tree."""
    for number in range(1, plan.attempts + 1):
        while plan.fits(host.now()):
            if host.cancelled():
                return "cancelled"
            if host.quiet():
                break
            host.wait(20)
        else:
            return "cutoff"

        host.released()
        if not plan.fits(host.now()) or host.cancelled():
            return "cancelled" if host.cancelled() else "cutoff"
        try:
            result = host.window(number, plan.cutoff)
        finally:
            # A failed restoration blocks any further attempt, even after a retryable exit.
            host.released()
        if result == 0:
            return "complete"
        if result not in REASONS:
            raise RuntimeError(f"Window {number} failed with status {result}")
        host.record("interrupted", attempt=number, reason=REASONS[result])
        if number == plan.attempts:
            return "attempts exhausted"
        if not plan.fits(host.now() + plan.recovery_seconds):
            return "cutoff"
        host.wait(plan.recovery_seconds)
    return "attempts exhausted"


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def probe(*args):
    return subprocess.run(args, capture_output=True, text=True, timeout=30)


def require_absent(result, name):
    if result.returncode != 1 or result.stdout.strip() or result.stderr.strip():
        raise RuntimeError(f"{name} is active or its probe failed")


def input_idle_seconds(registry):
    """Seconds since the last keyboard, trackpad or button event, from ioreg's IOHIDSystem entry."""
    values = [int(value) for value in re.findall(r'"HIDIdleTime" = (\d+)', registry)]
    if not values:
        raise RuntimeError("Input idle time unreadable")
    return min(values) / 1e9


class Mac:
    now = staticmethod(time.time)

    def __init__(self, out, driver, driver_digest):
        self.out = out
        self.driver = driver
        self.driver_digest = driver_digest
        self.stop = False
        spec = importlib.util.spec_from_file_location("host_idle", TOOLS / "require_cpu_idle.py")
        self.idle = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.idle)
        self.limits = json.loads((TOOLS / "cpu-idle-thresholds.json").read_bytes())
        if not self.limits["registered"] or self.limits["protocol"] != "v2":
            raise RuntimeError("Unregistered measurement protocol")

    def cancelled(self):
        return self.stop or (self.out / "STOP").exists()

    def interrupt(self, *_):
        self.stop = True

    def wait(self, seconds):
        end = time.monotonic() + seconds
        while not self.cancelled() and time.monotonic() < end:
            time.sleep(min(1, max(0, end - time.monotonic())))

    def record(self, state, **details):
        entry = dict(at=datetime.now().astimezone().isoformat(), state=state, **details)
        with (self.out / "history.jsonl").open("a") as log:
            print(json.dumps(entry), file=log)
        print(json.dumps(entry), flush=True)

    def quiet(self):
        battery = probe("/usr/bin/pmset", "-g", "batt")
        battery.check_returncode()
        if "AC Power" not in battery.stdout:
            self.record("waiting for AC")
            return False
        registry = probe("/usr/sbin/ioreg", "-c", "IOHIDSystem", "-r", "-d", "1")
        registry.check_returncode()
        untouched = input_idle_seconds(registry.stdout)
        if untouched < UNATTENDED_SECONDS:
            self.record("waiting for the Mac to be left alone", input_idle_seconds=round(untouched))
            return False
        # Read-only planning observation. Never admitted as a v2 launch check.
        try:
            top, load = self.idle.sample(self.limits["sample_s"], self.idle.ancestors())
        except RuntimeError as error:
            # macOS top occasionally prints an impossible negative CPU figure. Sample again later.
            if "unparsed top line" not in str(error):
                raise
            self.record("waiting after a garbled top line", error=str(error))
            return False
        self.record("preflight", busiest=top[0], load1=load[0])
        return (top[0]["avg_cpu"] <= self.limits["per_process_limit_pct"]
                and load[0] <= self.limits["load1_limit"])

    def released(self):
        if os.path.lexists(MARKER):
            raise RuntimeError("Timing marker present")
        if not Path(LOCK).is_file():
            raise RuntimeError("Shared lock file missing")
        require_absent(probe("/usr/sbin/lsof", LOCK), "GPU lock")
        require_absent(probe("/usr/bin/pgrep", "-f", "bin/Runner[.]Worker"), "CI worker")
        listeners = probe("/usr/bin/pgrep", "-f", "bin/Runner[.]Listener")
        listeners.check_returncode()
        services = probe("/bin/launchctl", "list")
        services.check_returncode()
        labels = {Path((Path.home() / "actions-runner" / name / ".service").read_text().strip()).stem
                  for name in RUNNERS}
        active = {line.split()[-1] for line in services.stdout.splitlines() if "actions.runner." in line}
        pids = {int(pid) for pid in listeners.stdout.split()}
        if len(pids) != 5 or len(labels) != 5 or active != labels or listeners.stderr or services.stderr:
            raise RuntimeError("Could not verify all five runner services and listeners")
        self.record("released", listeners=sorted(pids), marker=False, lock=False)

    def window(self, number, cutoff):
        if digest(self.driver) != self.driver_digest:
            raise RuntimeError("Window driver changed after authorization")
        work = self.out / f"window-{number:02d}"
        work.mkdir(mode=0o700)
        self.record("starting", attempt=number, directory=work.name)
        command = [sys.executable, HELPER, "--", "/usr/bin/caffeinate", "-i", "-s",
                   sys.executable, "-B", self.driver, "--out", work, "--cutoff", str(cutoff)]
        with (work / "controller.log").open("xb") as log:
            child = subprocess.Popen(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT,
                                     start_new_session=True)
            try:
                while child.poll() is None and self.now() < cutoff and not self.cancelled():
                    time.sleep(1)
            finally:
                if child.poll() is None:
                    # The driver must handle TERM, reap its children and restore CI in finally.
                    # Do not kill it during restoration or remove a marker belonging to it.
                    try:
                        os.killpg(child.pid, signal.SIGTERM)
                    except ProcessLookupError:
                        pass
                    child.wait(timeout=300)
        return child.returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--driver", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--return-by", type=datetime.fromisoformat, required=True)
    parser.add_argument("--minimum-seconds", type=int, required=True)
    parser.add_argument("--attempts", type=int, required=True)
    args = parser.parse_args()
    if args.return_by.utcoffset() is None or args.attempts < 1 or args.minimum_seconds < 1:
        parser.error("Specify a UTC offset and positive minimum duration and attempt count")
    if sys.platform != "darwin":
        parser.error("Requires the authorized Mac")
    os.umask(0o077)
    plan = Plan(args.return_by.timestamp() - 1800, args.minimum_seconds, args.attempts, 120)
    if not plan.fits(time.time()):
        parser.error("Insufficient time before the 30-minute handoff reserve")
    driver = args.driver.resolve(strict=True)
    out = args.out.resolve()
    out.mkdir(mode=0o700, parents=True, exist_ok=False)
    host = Mac(out, driver, digest(driver))
    for sig in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(sig, host.interrupt)
    host.record("plan", driver_sha256=host.driver_digest, **vars(plan))
    outcome = supervise(plan, host)
    host.record(outcome)
    return 0 if outcome == "complete" else 1


if __name__ == "__main__":
    sys.exit(main())
