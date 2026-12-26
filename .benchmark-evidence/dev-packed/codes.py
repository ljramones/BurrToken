"""Exit codes agreed with bench/evaluation/overnight.py. Only these three permit a fresh window."""
IDLE_FAILED, DISPLAY_WAKE, POWER_LOSS = 71, 72, 73


class Interrupted(RuntimeError):
    def __init__(self, code, what):
        super().__init__(what)
        self.code = code


def classify(events):
    """Battery outranks a display wake. A system sleep alone is unexpected and stays unretryable."""
    if any('Using BATT' in e for e in events):
        return POWER_LOSS
    if any('Display is turned on' in e for e in events):
        return DISPLAY_WAKE
    return 1
