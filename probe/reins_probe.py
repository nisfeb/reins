#!/usr/bin/env python3
"""reins_probe.py: lightweight local health probe and watcher-only lick daemon.

Runs in two modes from the same zero-dependency Python 3 stdlib code:
  --once    Run configured checks once and print structured JSON to stdout.
            Used by reins-harness on session hosts (foundation, beast) and CLI testing.
  --daemon  Connect to the local comet's %reins lick socket as a watcher-only host,
            sending machine health and check heartbeats every intervalS seconds.
            Used by reins-watcher.service on watcher-only hosts (e.g. beelink).
"""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
import json
import os
from pathlib import Path
import select
import signal
import socket
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request

PROTOCOL = 22
DEFAULT_CONFIG_PATH = os.path.expanduser("~/.config/reins/checks.json")
DEFAULT_STATE_PATH = os.path.expanduser("~/.config/reins/probe-state.json")
MAX_DETAIL_LEN = 180


# ---- Urbit jam/cue + lick newt framing (matches harness/src/jamcue.ts) -----

def _int_to_bytes_le(n: int) -> bytes:
    if n == 0:
        return b""
    return n.to_bytes((n.bit_length() + 7) // 8, "little")


def _bytes_le_to_int(b: bytes) -> int:
    return int.from_bytes(b, "little") if b else 0


class _BitWriter:
    __slots__ = ("_bytes", "_cur", "_off")

    def __init__(self) -> None:
        self._bytes = bytearray()
        self._cur = 0
        self._off = 0

    def bit(self, b: int) -> None:
        if b:
            self._cur |= 1 << self._off
        self._off += 1
        if self._off == 8:
            self._bytes.append(self._cur)
            self._cur = 0
            self._off = 0

    def num(self, n: int, length: int) -> None:
        nb = _int_to_bytes_le(n)
        nlen = len(nb)
        for i in range(length):
            bi = i >> 3
            val = (nb[bi] >> (i & 7)) & 1 if bi < nlen else 0
            self.bit(val)

    def to_int(self) -> int:
        if self._off > 0:
            self._bytes.append(self._cur)
        return _bytes_le_to_int(bytes(self._bytes))


class _BitReader:
    __slots__ = ("_bytes", "pos", "bound")

    def __init__(self, n: int) -> None:
        self._bytes = _int_to_bytes_le(n)
        self.pos = 0
        self.bound = len(self._bytes) * 8

    def bit(self) -> int:
        bi = self.pos >> 3
        b = (self._bytes[bi] >> (self.pos & 7)) & 1 if bi < len(self._bytes) else 0
        self.pos += 1
        return b

    def num(self, length: int) -> int:
        out = bytearray((length + 7) // 8)
        blen = len(self._bytes)
        for i in range(length):
            bi = self.pos >> 3
            if bi < blen and ((self._bytes[bi] >> (self.pos & 7)) & 1):
                out[i >> 3] |= 1 << (i & 7)
            self.pos += 1
        return _bytes_le_to_int(bytes(out))


def _mat(w: _BitWriter, a: int) -> None:
    if a == 0:
        w.bit(1)
        return
    b = a.bit_length()
    c = b.bit_length()
    for _ in range(c):
        w.bit(0)
    w.bit(1)
    w.num(b & ((1 << (c - 1)) - 1), c - 1)
    w.num(a, b)


def _rub(r: _BitReader) -> int:
    c = 0
    while r.bit() == 0:
        c += 1
        if r.pos > r.bound:
            raise ValueError("cue: ran off end")
    if c == 0:
        return 0
    lowers = r.num(c - 1)
    b = lowers | (1 << (c - 1))
    return r.num(b)


def jam(noun) -> int:
    w = _BitWriter()
    stack = [noun]
    while stack:
        cur = stack.pop()
        if isinstance(cur, int):
            w.bit(0)
            _mat(w, cur)
        elif isinstance(cur, tuple) and len(cur) == 2:
            w.bit(1)
            w.bit(0)
            stack.append(cur[1])
            stack.append(cur[0])
        else:
            raise TypeError(f"not a noun: {type(cur)}")
    return w.to_int()


def cue(n: int):
    r = _BitReader(n)
    refs: dict[int, object] = {}

    def go():
        start = r.pos
        if r.bit() == 0:
            a = _rub(r)
            refs[start] = a
            return a
        if r.bit() == 0:
            head = go()
            tail = go()
            cell = (head, tail)
            refs[start] = cell
            return cell
        at = _rub(r)
        if at not in refs:
            raise ValueError(f"cue: bad backref {at}")
        return refs[at]

    return go()


def string_to_cord(s: str) -> int:
    return _bytes_le_to_int(s.encode("utf-8"))


def cord_to_string(n: int) -> str:
    return _int_to_bytes_le(n).decode("utf-8", errors="replace")


def frame_noun(noun) -> bytes:
    body = _int_to_bytes_le(jam(noun))
    return b"\x00" + struct.pack("<I", len(body)) + body


def deframe_noun(buf: bytes):
    if len(buf) < 5:
        return None
    length = struct.unpack("<I", buf[1:5])[0]
    if len(buf) < 5 + length:
        return None
    body = buf[5 : 5 + length]
    return cue(_bytes_le_to_int(body)), buf[5 + length :]


def encode_event(ev_id: str, event: dict) -> bytes:
    payload = json.dumps({"v": 1, "id": ev_id, "kind": "event", "body": event}, separators=(",", ":"))
    return frame_noun((string_to_cord("reins"), string_to_cord(payload)))


def decode_lick_noun(noun) -> dict | None:
    if not isinstance(noun, tuple) or len(noun) != 2:
        return None
    mark, val = noun
    if not isinstance(mark, int) or not isinstance(val, int):
        return None
    if cord_to_string(mark) != "reins":
        return None
    try:
        parsed = json.loads(cord_to_string(val))
    except json.JSONDecodeError:
        return None
    return parsed if isinstance(parsed, dict) else None


# ---- Config loading (JSON native; optional YAML if PyYAML installed) -------

def _expand(p: str) -> str:
    return os.path.expanduser(p)


def load_checks_config(path: str) -> dict:
    p = Path(_expand(path))
    if not p.exists():
        return {"name": socket.gethostname().split(".")[0], "role": "host", "intervalS": 60, "checks": []}
    raw_text = p.read_text(encoding="utf-8")
    if p.suffix.lower() in (".yaml", ".yml"):
        try:
            import yaml  # type: ignore
        except ImportError as exc:
            raise RuntimeError(f"{p} is YAML but PyYAML is not installed; use JSON or install python3-yaml") from exc
        data = yaml.safe_load(raw_text)
    else:
        data = json.loads(raw_text)
    if not isinstance(data, dict):
        raise ValueError(f"{p}: config must be a JSON/YAML object")
    name = str(data.get("name") or socket.gethostname().split(".")[0]).strip()
    role = str(data.get("role") or "host").strip().lower()
    if role not in ("host", "watcher"):
        role = "host"
    interval = data.get("intervalS", 60)
    try:
        interval_s = max(10, int(interval))
    except (TypeError, ValueError):
        interval_s = 60
    checks = data.get("checks")
    if not isinstance(checks, list):
        checks = []
    out = {
        "name": name,
        "role": role,
        "intervalS": interval_s,
        "checks": [c for c in checks if isinstance(c, dict)],
    }
    if isinstance(data.get("pier"), str) and data["pier"].strip():
        out["pier"] = _expand(data["pier"].strip())
    if isinstance(data.get("stateFile"), str) and data["stateFile"].strip():
        out["stateFile"] = _expand(data["stateFile"].strip())
    return out


# ---- Utility helpers -------------------------------------------------------

def _clean_detail(text: str) -> str:
    single = " ".join(text.replace("\r", " ").replace("\n", " ").split())
    cleaned = "".join(ch for ch in single if 32 <= ord(ch) <= 126)
    if len(cleaned) > MAX_DETAIL_LEN:
        return cleaned[: MAX_DETAIL_LEN - 3] + "..."
    return cleaned


def _run_cmd(argv: list[str], timeout_s: float, *, shell: bool = False) -> tuple[int, str, str, bool]:
    """Run a subprocess in its own process group and hard-kill the group on timeout."""
    proc = subprocess.Popen(
        argv if not shell else argv[0],
        shell=shell,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        start_new_session=True,
    )
    try:
        out, err = proc.communicate(timeout=timeout_s)
        return proc.returncode, out or "", err or "", False
    except subprocess.TimeoutExpired:
        try:
            os.killpg(proc.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        try:
            proc.communicate(timeout=1)
        except Exception:
            pass
        return -1, "", f"timeout after {timeout_s:g}s", True


def _load_state(path: str) -> dict:
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def _save_state(path: str, state: dict) -> None:
    p = Path(path)
    try:
        p.parent.mkdir(parents=True, exist_ok=True)
        tmp = p.with_name(f".{p.name}.{os.getpid()}.tmp")
        tmp.write_text(json.dumps(state, separators=(",", ":")) + "\n", encoding="utf-8")
        os.chmod(tmp, 0o600)
        os.replace(tmp, p)
    except Exception:
        pass


# ---- Check implementations -------------------------------------------------

@dataclass
class CheckResult:
    id: str
    name: str
    severity: str  # "critical" | "warn"
    status: str    # "ok" | "warn" | "fail"
    detail: str
    latency_ms: int | None = None

    def to_dict(self) -> dict:
        d: dict[str, object] = {
            "id": self.id,
            "name": self.name,
            "severity": self.severity,
            "status": self.status,
            "detail": _clean_detail(self.detail),
        }
        if self.latency_ms is not None:
            d["latencyMs"] = max(0, int(self.latency_ms))
        return d


def _fail_status(severity: str) -> str:
    return "warn" if severity == "warn" else "fail"


def check_http(spec: dict) -> CheckResult:
    cid = str(spec.get("id", "http"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    url = str(spec.get("url", ""))
    timeout_s = float(spec.get("timeoutS", 5))
    expect = spec.get("expectStatus", 200)
    expected = set(expect) if isinstance(expect, list) else {int(expect)}
    t0 = time.monotonic()
    # Bypass HTTP_PROXY for loopback targets so local probes never hit a proxy.
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    req = urllib.request.Request(url, method="GET")
    try:
        with opener.open(req, timeout=timeout_s) as resp:
            code = getattr(resp, "status", resp.getcode())
        lat = int((time.monotonic() - t0) * 1000)
        if code in expected:
            return CheckResult(cid, name, sev, "ok", f"HTTP {code}", lat)
        return CheckResult(cid, name, sev, _fail_status(sev), f"HTTP {code} (expected {sorted(expected)})", lat)
    except urllib.error.HTTPError as exc:
        code = exc.code
        try:
            exc.close()
        except Exception:
            pass
        lat = int((time.monotonic() - t0) * 1000)
        if code in expected:
            return CheckResult(cid, name, sev, "ok", f"HTTP {code}", lat)
        return CheckResult(cid, name, sev, _fail_status(sev), f"HTTP {code}", lat)
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        lat = int((time.monotonic() - t0) * 1000)
        reason = getattr(exc, "reason", exc)
        return CheckResult(cid, name, sev, _fail_status(sev), f"unreachable: {reason}", lat)


def check_docker(spec: dict, state: dict, now: float) -> CheckResult:
    cid = str(spec.get("id", "docker"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    containers = [str(c) for c in spec.get("containers", []) if str(c).strip()]
    timeout_s = float(spec.get("timeoutS", 5))
    max_restarts = max(1, int(spec.get("maxRestartsInWindow", 2)))
    window_s = max(60, int(spec.get("restartWindowS", 600)))
    if not containers:
        return CheckResult(cid, name, sev, "ok", "no containers configured", 0)
    t0 = time.monotonic()
    fmt = "{{.Name}}\t{{.State.Status}}\t{{.State.Running}}\t{{.State.Restarting}}\t{{.RestartCount}}\t{{.State.StartedAt}}"
    try:
        rc, out, err, timed_out = _run_cmd(["docker", "inspect", "--format", fmt, *containers], timeout_s)
    except FileNotFoundError:
        return CheckResult(cid, name, sev, _fail_status(sev), "docker binary not found", 0)
    lat = int((time.monotonic() - t0) * 1000)
    if timed_out:
        return CheckResult(cid, name, sev, _fail_status(sev), err, lat)

    seen: dict[str, tuple[str, bool, bool, int, str]] = {}
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) < 5:
            continue
        cname = parts[0].lstrip("/")
        status = parts[1]
        running = parts[2].lower() == "true"
        restarting = parts[3].lower() == "true"
        try:
            restarts = int(parts[4])
        except ValueError:
            restarts = 0
        started_at = parts[5] if len(parts) > 5 else ""
        seen[cname] = (status, running, restarting, restarts, started_at)

    docker_state = state.setdefault("docker", {})
    problems: list[str] = []
    for cname in containers:
        info = seen.get(cname)
        if info is None:
            problems.append(f"{cname}: missing")
            continue
        status, running, restarting, restarts, started_at = info
        prev = docker_state.get(cname, {})
        prev_count = prev.get("restarts")
        prev_started = prev.get("startedAt")
        events: list[float] = [ts for ts in prev.get("events", []) if isinstance(ts, (int, float)) and now - ts <= window_s]
        if prev_count is not None and restarts > prev_count:
            events.append(now)
        elif prev_started and started_at and started_at != prev_started and running:
            # Caught a restart even if Docker reset RestartCount or policy restarted container
            events.append(now)
        docker_state[cname] = {"restarts": restarts, "startedAt": started_at, "events": events[-20:]}

        if restarting:
            problems.append(f"{cname}: restarting (count={restarts})")
        elif not running:
            problems.append(f"{cname}: {status}")
        elif len(events) >= max_restarts:
            problems.append(f"{cname}: crash-looping ({len(events)} restarts in {window_s // 60}m)")

    if problems:
        return CheckResult(cid, name, sev, _fail_status(sev), "; ".join(problems), lat)
    if rc != 0 and len(seen) < len(containers):
        return CheckResult(cid, name, sev, _fail_status(sev), err or "docker inspect failed", lat)
    return CheckResult(cid, name, sev, "ok", f"{len(containers)}/{len(containers)} running", lat)


def check_systemd(spec: dict) -> CheckResult:
    cid = str(spec.get("id", "systemd"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    scope = str(spec.get("scope", "user")).lower()
    units = [str(u) for u in spec.get("units", []) if str(u).strip()]
    timeout_s = float(spec.get("timeoutS", 5))
    if not units:
        return CheckResult(cid, name, sev, "ok", "no units configured", 0)
    cmd = ["systemctl"] + (["--user"] if scope == "user" else []) + ["is-active", *units]
    t0 = time.monotonic()
    try:
        rc, out, err, timed_out = _run_cmd(cmd, timeout_s)
    except FileNotFoundError:
        return CheckResult(cid, name, sev, _fail_status(sev), "systemctl not found", 0)
    lat = int((time.monotonic() - t0) * 1000)
    if timed_out:
        return CheckResult(cid, name, sev, _fail_status(sev), err, lat)
    lines = [l.strip() for l in out.splitlines() if l.strip()]
    if len(lines) < len(units) and rc != 0:
        detail = err.strip() or (lines[0] if lines else f"systemctl exit {rc}")
        return CheckResult(cid, name, sev, _fail_status(sev), detail, lat)
    bad = []
    for unit, st in zip(units, lines):
        if st != "active":
            bad.append(f"{unit}: {st}")
    if bad:
        return CheckResult(cid, name, sev, _fail_status(sev), "; ".join(bad), lat)
    return CheckResult(cid, name, sev, "ok", f"{len(units)}/{len(units)} active", lat)


def _usb_devices_present(sysfs_root: str = "/sys/bus/usb/devices") -> set[str]:
    found: set[str] = set()
    root = Path(sysfs_root)
    if not root.is_dir():
        return found
    for entry in root.iterdir():
        vid_file = entry / "idVendor"
        pid_file = entry / "idProduct"
        if vid_file.is_file() and pid_file.is_file():
            try:
                vid = vid_file.read_text(encoding="utf-8").strip().lower()
                pid = pid_file.read_text(encoding="utf-8").strip().lower()
                found.add(f"{vid}:{pid}")
            except OSError:
                continue
    return found


def check_path(spec: dict) -> CheckResult:
    cid = str(spec.get("id", "path"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    paths = [str(p) for p in spec.get("paths", []) if str(p).strip()]
    usb_ids = [str(u).strip().lower() for u in spec.get("usb", []) if str(u).strip()]
    sysfs_root = str(spec.get("sysfsRoot", "/sys/bus/usb/devices"))
    t0 = time.monotonic()
    missing: list[str] = []
    for p in paths:
        if not os.path.exists(_expand(p)):
            missing.append(f"missing {os.path.basename(p) or p}")
    if usb_ids:
        present = _usb_devices_present(sysfs_root)
        for uid in usb_ids:
            if uid not in present:
                missing.append(f"USB {uid} not found")
    lat = int((time.monotonic() - t0) * 1000)
    total = len(paths) + len(usb_ids)
    if missing:
        return CheckResult(cid, name, sev, _fail_status(sev), "; ".join(missing), lat)
    return CheckResult(cid, name, sev, "ok", f"{total}/{total} present", lat)


def check_disk(spec: dict) -> CheckResult:
    cid = str(spec.get("id", "disk"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    path = _expand(str(spec.get("path", "/")))
    warn_pct = int(spec.get("warnPct", 85))
    crit_pct = int(spec.get("critPct", 95))
    t0 = time.monotonic()
    try:
        st = os.statvfs(path)
    except OSError as exc:
        return CheckResult(cid, name, sev, _fail_status(sev), f"statvfs {path}: {exc}", 0)
    lat = int((time.monotonic() - t0) * 1000)
    used_blocks = st.f_blocks - st.f_bfree
    denom = used_blocks + st.f_bavail
    used_pct = round((used_blocks * 100) / denom) if denom > 0 else 0
    free_gb = (st.f_bavail * st.f_frsize) / (1024 ** 3)
    detail = f"{used_pct}% used ({free_gb:.1f}G free)"
    if used_pct >= crit_pct:
        return CheckResult(cid, name, "critical", "fail", detail, lat)
    if used_pct >= warn_pct:
        return CheckResult(cid, name, sev, "warn", detail, lat)
    return CheckResult(cid, name, sev, "ok", detail, lat)


def check_freshness(spec: dict, now: float) -> CheckResult:
    cid = str(spec.get("id", "freshness"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    pattern = _expand(str(spec.get("glob", "")))
    max_age_h = float(spec.get("maxAgeHours", 26))
    timeout_s = float(spec.get("timeoutS", 5))
    if not pattern:
        return CheckResult(cid, name, sev, _fail_status(sev), "no glob configured", 0)
    # Run glob + stat in a child process with hard kill so an unreachable NFS mount
    # never hangs the probe daemon.
    helper = (
        "import glob, json, os, sys; "
        "files = glob.glob(sys.argv[1]); "
        "best = None\n"
        "for f in files:\n"
        "  try:\n"
        "    mt = os.path.getmtime(f)\n"
        "    if best is None or mt > best[0]: best = (mt, os.path.basename(f))\n"
        "  except OSError: pass\n"
        "print(json.dumps({'mtime': best[0], 'name': best[1]} if best else None))"
    )
    t0 = time.monotonic()
    rc, out, err, timed_out = _run_cmd([sys.executable, "-c", helper, pattern], timeout_s)
    lat = int((time.monotonic() - t0) * 1000)
    if timed_out:
        return CheckResult(cid, name, sev, _fail_status(sev), f"timeout after {timeout_s:g}s (mount unreachable?)", lat)
    if rc != 0:
        return CheckResult(cid, name, sev, _fail_status(sev), err or f"exit {rc}", lat)
    try:
        newest = json.loads(out.strip() or "null")
    except json.JSONDecodeError:
        return CheckResult(cid, name, sev, _fail_status(sev), "bad freshness helper output", lat)
    if not newest:
        return CheckResult(cid, name, sev, _fail_status(sev), f"no files matching {os.path.basename(pattern)}", lat)
    age_h = max(0.0, (now - float(newest["mtime"])) / 3600.0)
    if age_h > max_age_h:
        return CheckResult(cid, name, sev, _fail_status(sev), f"newest {age_h:.1f}h old (max {max_age_h:g}h)", lat)
    return CheckResult(cid, name, sev, "ok", f"newest {age_h:.1f}h ago ({newest['name']})", lat)


def check_command(spec: dict) -> CheckResult:
    cid = str(spec.get("id", "command"))
    name = str(spec.get("name", cid))
    sev = "warn" if spec.get("severity") == "warn" else "critical"
    cmd = spec.get("command")
    timeout_s = float(spec.get("timeoutS", 5))
    warn_codes = set(int(c) for c in spec.get("warnExitCodes", [1]))
    if not cmd:
        return CheckResult(cid, name, sev, _fail_status(sev), "no command configured", 0)
    t0 = time.monotonic()
    try:
        if isinstance(cmd, list):
            rc, out, err, timed_out = _run_cmd([str(x) for x in cmd], timeout_s, shell=False)
        else:
            rc, out, err, timed_out = _run_cmd([str(cmd)], timeout_s, shell=True)
    except FileNotFoundError as exc:
        return CheckResult(cid, name, sev, _fail_status(sev), str(exc), 0)
    lat = int((time.monotonic() - t0) * 1000)
    if timed_out:
        return CheckResult(cid, name, sev, _fail_status(sev), err, lat)
    msg = (out.strip() or err.strip() or f"exit {rc}").splitlines()[0]
    if rc == 0:
        return CheckResult(cid, name, sev, "ok", msg, lat)
    if rc in warn_codes or sev == "warn":
        return CheckResult(cid, name, sev, "warn", msg, lat)
    return CheckResult(cid, name, sev, "fail", msg, lat)


def run_check(spec: dict, state: dict, now: float) -> CheckResult:
    typ = str(spec.get("type", "")).lower()
    try:
        if typ == "http":
            return check_http(spec)
        if typ == "docker":
            return check_docker(spec, state, now)
        if typ == "systemd":
            return check_systemd(spec)
        if typ == "path":
            return check_path(spec)
        if typ == "disk":
            return check_disk(spec)
        if typ == "freshness":
            return check_freshness(spec, now)
        if typ == "command":
            return check_command(spec)
        cid = str(spec.get("id", "unknown"))
        return CheckResult(cid, str(spec.get("name", cid)), "warn", "warn", f"unknown check type: {typ}", 0)
    except Exception as exc:
        cid = str(spec.get("id", "error"))
        sev = "warn" if spec.get("severity") == "warn" else "critical"
        return CheckResult(cid, str(spec.get("name", cid)), sev, _fail_status(sev), f"probe error: {exc}", 0)


def run_all_checks(config: dict, state_path: str | None = None, now: float | None = None) -> dict:
    now_ts = time.time() if now is None else now
    sp = state_path or config.get("stateFile") or DEFAULT_STATE_PATH
    state = _load_state(sp)
    specs = config.get("checks", [])
    results: list[CheckResult] = []
    if specs:
        # Run docker checks sequentially against shared state dict; all others concurrently.
        # Actually each check mutates only its own key or nothing, and docker checks are few,
        # so copy results in original config order.
        with ThreadPoolExecutor(max_workers=min(8, max(1, len(specs)))) as pool:
            futs = [pool.submit(run_check, s, state, now_ts) for s in specs]
            results = [f.result() for f in futs]
    _save_state(sp, state)
    return {
        "name": config["name"],
        "role": config["role"],
        "intervalS": config["intervalS"],
        "at": int(now_ts),
        "checks": [r.to_dict() for r in results],
    }


# ---- Machine health metrics (mirrors harness/src/reports.ts) ---------------

def _meminfo_kb() -> tuple[int, int]:
    total = 0
    avail = 0
    try:
        for line in Path("/proc/meminfo").read_text(encoding="utf-8").splitlines():
            if line.startswith("MemTotal:"):
                total = int(line.split()[1])
            elif line.startswith("MemAvailable:"):
                avail = int(line.split()[1])
    except Exception:
        pass
    return total, avail


def _pier_mb(pier: str | None) -> int:
    if not pier:
        return 0
    real = os.path.realpath(_expand(pier))
    rc, out, _, timed_out = _run_cmd(["du", "-sm", real], 60)
    if timed_out or rc != 0:
        return 0
    try:
        return int(out.split()[0])
    except (ValueError, IndexError):
        return 0


def _comet_status() -> str:
    try:
        _, out, _, timed_out = _run_cmd(["systemctl", "--user", "is-active", "reins-comet"], 5)
        return "" if timed_out else out.strip()
    except FileNotFoundError:
        return ""


def _repo_version() -> tuple[str, str]:
    repo_root = Path(__file__).resolve().parent.parent
    version = "0.2.100"
    props = repo_root / "client" / "gradle.properties"
    if props.is_file():
        for line in props.read_text(encoding="utf-8").splitlines():
            if line.startswith("reins.versionName="):
                version = line.split("=", 1)[1].strip()
                break
    sha = "watcher"
    try:
        rc, out, _, timed_out = _run_cmd(["git", "-C", str(repo_root), "rev-parse", "--short", "HEAD"], 5)
        if not timed_out and rc == 0 and out.strip():
            sha = out.strip()
    except FileNotFoundError:
        pass
    return version, sha


def _host_uptime_s() -> float | None:
    try:
        return float(Path("/proc/uptime").read_text(encoding="utf-8").split()[0])
    except Exception:
        return None


def machine_health_payload(started_at: float, pier_mb: int, comet: str) -> dict:
    total_kb, avail_kb = _meminfo_kb()
    try:
        load1 = int(round(os.getloadavg()[0] * 100))
    except OSError:
        load1 = 0
    try:
        st = os.statvfs(os.path.expanduser("~"))
        disk_free_mb = (st.f_bavail * st.f_frsize) // (1024 * 1024)
    except OSError:
        disk_free_mb = 0
    return {
        "cores": os.cpu_count() or 1,
        "load1": max(0, load1),
        "memTotalMb": total_kb // 1024,
        "memFreeMb": avail_kb // 1024,
        "diskFreeMb": max(0, disk_free_mb),
        "liveSessions": 0,
        "accounts": [],
        "pierMb": max(0, pier_mb),
        "uptimeS": max(0, int(time.monotonic() - started_at)),
        "comet": comet,
    }


# ---- Watcher-only lick daemon ----------------------------------------------

class WatcherDaemon:
    def __init__(self, sock_path: str, config_path: str, pier: str | None = None, state_path: str | None = None) -> None:
        if len(sock_path.encode("utf-8")) > 107:
            raise ValueError(f"lick socket path exceeds 107 bytes: {sock_path}")
        self.sock_path = sock_path
        self.config_path = config_path
        self.pier = pier
        self.state_path = state_path
        self.started_at = time.monotonic()
        self.ev_id = 0
        self.stop_requested = False
        self.pier_mb = 0
        self.pier_at = 0.0
        self.version, self.sha = _repo_version()

    def _send(self, sock: socket.socket, event: dict) -> None:
        self.ev_id += 1
        sock.sendall(encode_event(f"ev-{self.ev_id}", event))

    def _handle_incoming(self, sock: socket.socket, msg: dict) -> None:
        if msg.get("kind") != "request":
            return
        req_id = str(msg.get("id", ""))
        body = msg.get("body")
        if not isinstance(body, dict):
            return
        sid = body.get("sid")
        err_ev: dict[str, object] = {
            "type": "error",
            "reqId": req_id,
            "msg": "watcher-only host does not run interactive sessions",
        }
        if isinstance(sid, dict):
            err_ev["sid"] = sid
        self._send(sock, err_ev)

    def _send_tick(self, sock: socket.socket) -> int:
        cfg = load_checks_config(self.config_path)
        cfg["role"] = "watcher"
        now_mono = time.monotonic()
        if self.pier_at == 0.0 or now_mono - self.pier_at >= 300.0:
            self.pier_at = now_mono
            self.pier_mb = _pier_mb(self.pier or cfg.get("pier"))
        comet = _comet_status()
        self._send(sock, {"type": "report", "kind": "machine", "body": machine_health_payload(self.started_at, self.pier_mb, comet)})
        boot_grace_s = int(cfg.get("bootGraceS", 120))
        uptime_s = _host_uptime_s()
        if boot_grace_s > 0 and uptime_s is not None and uptime_s < boot_grace_s:
            return min(int(cfg["intervalS"]), max(5, int(boot_grace_s - uptime_s) + 1))
        payload = run_all_checks(cfg, self.state_path)
        self._send(sock, {"type": "report", "kind": "watchdog", "body": payload})
        return int(cfg["intervalS"])

    def run(self) -> None:
        backoff = 1.0
        last_err = ""
        while not self.stop_requested:
            sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
            try:
                sock.connect(self.sock_path)
                sock.setblocking(False)
                backoff = 1.0
                last_err = ""
                print(f"[reins-watcher] connected to {self.sock_path}", flush=True)
                self._send(
                    sock,
                    {
                        "type": "hello",
                        "version": 1,
                        "drivers": ["watcher"],
                        "agents": [],
                        "live": [],
                        "harness": {"version": self.version, "sha": self.sha, "protocol": PROTOCOL},
                    },
                )
                interval_s = self._send_tick(sock)
                next_tick = time.monotonic() + interval_s
                buf = b""
                while not self.stop_requested:
                    wait = max(0.2, min(1.0, next_tick - time.monotonic()))
                    readable, _, _ = select.select([sock], [], [], wait)
                    if readable:
                        chunk = sock.recv(65536)
                        if not chunk:
                            raise ConnectionResetError("lick socket closed")
                        buf += chunk
                        while True:
                            res = deframe_noun(buf)
                            if res is None:
                                break
                            noun, buf = res
                            msg = decode_lick_noun(noun)
                            if msg:
                                self._handle_incoming(sock, msg)
                    if time.monotonic() >= next_tick:
                        interval_s = self._send_tick(sock)
                        next_tick = time.monotonic() + interval_s
            except Exception as exc:
                msg = str(exc)
                if msg != last_err:
                    print(f"[reins-watcher] lick socket: {msg} (retrying)", file=sys.stderr, flush=True)
                    last_err = msg
            finally:
                try:
                    sock.close()
                except Exception:
                    pass
            if not self.stop_requested:
                deadline = time.monotonic() + backoff
                while not self.stop_requested and time.monotonic() < deadline:
                    time.sleep(min(0.5, deadline - time.monotonic()))
                backoff = min(backoff * 2.0, 30.0)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="reins local health probe and watcher daemon")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--once", action="store_true", help="Run checks once and print JSON to stdout")
    mode.add_argument("--daemon", action="store_true", help="Run as watcher-only lick daemon")
    parser.add_argument("--config", default=os.environ.get("REINS_CHECKS_CONFIG", DEFAULT_CONFIG_PATH))
    parser.add_argument("--state-file", default=os.environ.get("REINS_PROBE_STATE", None))
    parser.add_argument("--pier", default=os.environ.get("REINS_PIER", None))
    parser.add_argument("--socket", default=os.environ.get("REINS_SOCKET", None))
    args = parser.parse_args(argv)

    cfg = load_checks_config(args.config)
    if args.once:
        out = run_all_checks(cfg, args.state_file)
        print(json.dumps(out))
        return 0

    pier = args.pier or cfg.get("pier")
    sock_path = args.socket or (f"{_expand(pier)}/.urb/dev/reins/reins.sock" if pier else None)
    if not sock_path:
        print("set --socket, --pier, REINS_SOCKET, REINS_PIER, or pier in checks.json", file=sys.stderr)
        return 2

    daemon = WatcherDaemon(sock_path, args.config, pier=pier, state_path=args.state_file)

    def _stop(_sig, _frame):
        daemon.stop_requested = True

    signal.signal(signal.SIGTERM, _stop)
    signal.signal(signal.SIGINT, _stop)
    daemon.run()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
