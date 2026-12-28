"""Pure per-client TMB/1 state machine."""

import json
import re
import time

import protocol
import pids
from engine import Engine

# Mode 06, worst first: monitor, test, value, min, max and unit (null: raw numbers); all null: not run yet.
TEST_RESULTS = [
    ["A4", "0C", 132, None, 120, ""], ["21", "81", 0.62, None, 0.7, ""], ["42", "82", 0.85, 0.3, 2, "A"],
    ["01", "05", 0.045, None, 0.1, "s"], ["E1", "90", 1184, None, 4096, None], ["3C", "83", None, None, None, "Pa"],
]


class Session:
    def __init__(self, engine: Engine, unsupported: set[str] | None = None):
        self.engine = engine
        self.pids = ["0C", "0D", "05", "42"]
        self.rate_ms = 200
        self.started = False
        self.unsupported = {p.upper() for p in unsupported or set()}
        self.seq = 0
        self.rx = self.tx = self.err = 0

    def handle(self, line: str, now: float) -> list[str]:
        command, args = protocol.parse_command(line)
        self.rx += 1
        if command != command.upper():
            return [protocol.error(command.upper(), "invalid_command")]
        if command == "PING" and not args:
            return [protocol.pong()]
        if command == "PIDS":
            joined = "".join(args)
            if len(args) != 1 or not protocol.PID_LIST_RE.fullmatch(joined):
                return [protocol.error(command, "invalid_pids")]
            self.pids = joined.upper().split(",")
            return [protocol.ok(command)]
        if command == "RATE":
            if len(args) != 1 or not args[0].isdigit() or not 100 <= int(args[0]) <= 5000:
                return [protocol.error(command, "invalid_rate")]
            self.rate_ms = int(args[0])
            return [protocol.ok(command)]
        if command in ("START", "STOP") and not args:
            self.started = command == "START"
            return [protocol.ok(command)] + ([self.diagnostics("connect", now)] if self.started else [])
        if command == "DIAG" and len(args) <= 1:
            return [self.diagnostics(args[0] if args else "manual", now), protocol.ok(command)]
        if command == "DTC" and not args:
            return [protocol.dtc_line(self.engine.stored, self.engine.pending), protocol.ok(command)]
        return [protocol.error(command, "unknown_command")]

    def diagnostics(self, reason: str, now: float) -> str:
        """ECU snapshot: the PIDs this car reports, its codes and self-tests (PID 01 and, for this cycle, 41)."""
        supported = sorted(set(self.engine.values(now)) - self.unsupported)
        names = ("misfire", "fuel_system", "components", "catalyst", "o2_sensor", "o2_heater")
        monitors = [{"name": name, "available": True, "complete": True} for name in names]
        cycle = [{"name": name, "available": name != "catalyst", "complete": name != "o2_sensor"} for name in names]
        snapshot = {
            "t": round(time.time() * 1000), "reason": reason, "adapter": "fake-bridge", "mil_on": bool(self.engine.stored),
            "dtc_count": len(self.engine.stored), "monitors": monitors, "cycle_monitors": cycle, "supported_pids": supported,
            "values": {}, "dtcs": {"stored": self.engine.stored, "pending": self.engine.pending, "permanent": []},
        }
        if reason in ("connect", "manual", "before_clear"):
            snapshot["test_results"] = TEST_RESULTS
        return "DIAG " + json.dumps(snapshot, separators=(",", ":"))

    def next_sample(self, now: float) -> str | None:
        if not self.started:
            return None
        values = self.engine.values(now)
        # PIDs the simulated engine does not model are answered "NA", like a real ECU without that PID.
        encoded = [(pid, "NA" if pid in self.unsupported or pid not in values else (pids.encode(pid, values[pid]) or "NA"))
                   for pid in self.pids]
        self.seq += 1
        self.tx += 1
        return protocol.sample(self.seq, round(now * 1000), encoded)
