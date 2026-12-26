"""Test recovery without accessing the Mac, the shared lock or launch services."""

import subprocess
import unittest

from overnight import (DISPLAY_WAKE, IDLE_FAILED, POWER_LOSS, Plan, input_idle_seconds, require_absent,
                       supervise)


class Host:
    def __init__(self, exits, observations=(True,)):
        self.exits = iter(exits)
        self.observations = iter(observations)
        self.clock = 0
        self.trace = []
        self.stop = False
        self.fail_cleanup = False

    def now(self):
        return self.clock

    def cancelled(self):
        return self.stop

    def wait(self, seconds):
        self.clock += seconds
        self.trace.append(("wait", seconds))

    def quiet(self):
        return next(self.observations, True)

    def released(self):
        self.trace.append("released")
        if self.fail_cleanup and len(self.trace) > 1:
            raise RuntimeError("runner missing")

    def window(self, number, cutoff):
        self.trace.append(("run", number))
        result = next(self.exits)
        if isinstance(result, Exception):
            raise result
        return result

    def record(self, state, **details):
        self.trace.append(state)


class OvernightTest(unittest.TestCase):
    plan = Plan(1000, 100, 3, 120)

    def test_wait_for_background_work(self):
        host = Host([0], [False, False, True])
        self.assertEqual(supervise(self.plan, host), "complete")
        self.assertEqual(host.trace, [("wait", 20), ("wait", 20), "released", ("run", 1), "released"])

    def test_fresh_window_only_after_verified_restoration(self):
        for failure in (IDLE_FAILED, DISPLAY_WAKE, POWER_LOSS):
            with self.subTest(failure=failure):
                host = Host([failure, 0])
                self.assertEqual(supervise(self.plan, host), "complete")
                self.assertEqual(host.trace, ["released", ("run", 1), "released", "interrupted",
                                              ("wait", 120), "released", ("run", 2), "released"])

    def test_missing_runner_prevents_retry(self):
        host = Host([IDLE_FAILED, 0])
        host.fail_cleanup = True
        with self.assertRaisesRegex(RuntimeError, "runner missing"):
            supervise(self.plan, host)
        self.assertNotIn(("run", 2), host.trace)

    def test_deadline_prevents_restart(self):
        host = Host([DISPLAY_WAKE])
        host.clock = 850
        self.assertEqual(supervise(self.plan, host), "cutoff")
        self.assertNotIn(("run", 2), host.trace)

    def test_busy_until_cutoff(self):
        host = Host([], [False] * 5)
        host.clock = 870
        self.assertEqual(supervise(self.plan, host), "cutoff")
        self.assertEqual(host.trace, [("wait", 20), ("wait", 20)])

    def test_no_retry_after_driver_exception(self):
        host = Host([ValueError("wrong digest")])
        with self.assertRaisesRegex(ValueError, "wrong digest"):
            supervise(self.plan, host)
        self.assertEqual(host.trace[-1], "released")

    def test_unrecognized_exit(self):
        host = Host([1])
        with self.assertRaisesRegex(RuntimeError, "status 1"):
            supervise(self.plan, host)
        self.assertEqual(host.trace[-1], "released")

    def test_probe_failure_is_not_idle(self):
        for status, out, err in [(3, "", ""), (1, "", "failed"), (0, "123", ""), (1, "123", "")]:
            with self.assertRaises(RuntimeError):
                require_absent(subprocess.CompletedProcess([], status, out, err), "worker")
        require_absent(subprocess.CompletedProcess([], 1, "", ""), "worker")

    def test_input_idle_uses_most_recent_event(self):
        self.assertEqual(input_idle_seconds('"HIDIdleTime" = 9000000000\n  "HIDIdleTime" = 2500000000'), 2.5)
        with self.assertRaisesRegex(RuntimeError, "unreadable"):
            input_idle_seconds("")

    def test_bounded_recovery(self):
        host = Host([POWER_LOSS] * 3)
        self.assertEqual(supervise(self.plan, host), "attempts exhausted")
        self.assertEqual(host.trace.count("released"), 6)

    def test_stop_during_preflight(self):
        host = Host([])
        host.stop = True
        self.assertEqual(supervise(self.plan, host), "cancelled")
        self.assertFalse(host.trace)


if __name__ == "__main__":
    unittest.main()
