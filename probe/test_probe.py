#!/usr/bin/env python3
"""Unit tests for probe/reins_probe.py."""

from __future__ import annotations

from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import socket
import tempfile
import threading
import time
import unittest
from unittest import mock

import reins_probe as rp


class JamCueTests(unittest.TestCase):
    def test_jam_cue_roundtrip_atoms_and_cells(self) -> None:
        cases = [
            0,
            1,
            2,
            42,
            (0, 0),
            (1, (2, 3)),
            (rp.string_to_cord("reins"), rp.string_to_cord('{"v":1,"kind":"event"}')),
        ]
        for noun in cases:
            self.assertEqual(rp.cue(rp.jam(noun)), noun)

    def test_frame_deframe_event_roundtrip(self) -> None:
        raw = rp.encode_event("ev-7", {"type": "hello", "version": 1, "drivers": ["watcher"]})
        got = rp.deframe_noun(raw + b"trailing")
        self.assertIsNotNone(got)
        noun, rest = got
        self.assertEqual(rest, b"trailing")
        msg = rp.decode_lick_noun(noun)
        self.assertEqual(msg["id"], "ev-7")
        self.assertEqual(msg["kind"], "event")
        self.assertEqual(msg["body"]["type"], "hello")


class CheckTests(unittest.TestCase):
    def test_http_ok_and_error_status(self) -> None:
        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                code = 200 if self.path == "/ok" else 503
                self.send_response(code)
                self.end_headers()
                self.wfile.write(b"hi")

            def log_message(self, *_args):
                pass

        srv = HTTPServer(("127.0.0.1", 0), Handler)
        port = srv.server_address[1]
        th = threading.Thread(target=srv.serve_forever, daemon=True)
        th.start()
        try:
            r_ok = rp.check_http({"id": "ha", "name": "HA", "url": f"http://127.0.0.1:{port}/ok", "expectStatus": 200})
            self.assertEqual(r_ok.status, "ok")
            self.assertIn("200", r_ok.detail)
            self.assertIsNotNone(r_ok.latency_ms)

            r_bad = rp.check_http({"id": "ha", "name": "HA", "url": f"http://127.0.0.1:{port}/bad", "expectStatus": 200})
            self.assertEqual(r_bad.status, "fail")
            self.assertIn("503", r_bad.detail)
        finally:
            srv.shutdown()
            srv.server_close()

    def test_docker_running_stopped_and_crashloop(self) -> None:
        state: dict = {}
        spec = {
            "id": "core-docker",
            "name": "Core Docker",
            "containers": ["homeassistant", "mosquitto"],
            "maxRestartsInWindow": 2,
            "restartWindowS": 600,
        }
        ok_out = "/homeassistant\trunning\ttrue\tfalse\t0\t2026-12-16T10:00:00Z\n/mosquitto\trunning\ttrue\tfalse\t0\t2026-12-16T10:00:00Z\n"
        with mock.patch.object(rp, "_run_cmd", return_value=(0, ok_out, "", False)):
            r1 = rp.check_docker(spec, state, 1000.0)
            self.assertEqual(r1.status, "ok")
            self.assertEqual(r1.detail, "2/2 running")

        # 1st restart: still running, under threshold (2)
        bump1 = "/homeassistant\trunning\ttrue\tfalse\t1\t2026-12-16T10:01:00Z\n/mosquitto\trunning\ttrue\tfalse\t0\t2026-12-16T10:00:00Z\n"
        with mock.patch.object(rp, "_run_cmd", return_value=(0, bump1, "", False)):
            r2 = rp.check_docker(spec, state, 1060.0)
            self.assertEqual(r2.status, "ok")

        # 2nd restart within window: crash-loop!
        bump2 = "/homeassistant\trunning\ttrue\tfalse\t2\t2026-12-16T10:02:00Z\n/mosquitto\trunning\ttrue\tfalse\t0\t2026-12-16T10:00:00Z\n"
        with mock.patch.object(rp, "_run_cmd", return_value=(0, bump2, "", False)):
            r3 = rp.check_docker(spec, state, 1120.0)
            self.assertEqual(r3.status, "fail")
            self.assertIn("crash-looping", r3.detail)

        # Container stopped
        stopped = "/homeassistant\texited\tfalse\tfalse\t2\t2026-12-16T10:02:00Z\n/mosquitto\trunning\ttrue\tfalse\t0\t2026-12-16T10:00:00Z\n"
        with mock.patch.object(rp, "_run_cmd", return_value=(0, stopped, "", False)):
            r4 = rp.check_docker(spec, state, 2000.0)
            self.assertEqual(r4.status, "fail")
            self.assertIn("homeassistant: exited", r4.detail)

    def test_systemd_active_and_failed(self) -> None:
        spec = {"id": "ai", "name": "AI", "severity": "warn", "scope": "user", "units": ["wyoming-beast.service", "unifi-face-ai.service"]}
        with mock.patch.object(rp, "_run_cmd", return_value=(0, "active\nactive\n", "", False)):
            r = rp.check_systemd(spec)
            self.assertEqual(r.status, "ok")
        with mock.patch.object(rp, "_run_cmd", return_value=(3, "active\nfailed\n", "", False)):
            r = rp.check_systemd(spec)
            self.assertEqual(r.status, "warn")
            self.assertIn("unifi-face-ai.service: failed", r.detail)

    def test_path_and_usb_sysfs(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            dev = Path(td) / "zwa2"
            dev.write_text("ok")
            usb = Path(td) / "usb" / "1-3"
            usb.mkdir(parents=True)
            (usb / "idVendor").write_text("0bda\n")
            (usb / "idProduct").write_text("2838\n")

            r_ok = rp.check_path({"id": "usb", "paths": [str(dev)], "usb": ["0bda:2838"], "sysfsRoot": str(Path(td) / "usb")})
            self.assertEqual(r_ok.status, "ok")

            r_miss = rp.check_path({"id": "usb", "paths": [str(dev), str(Path(td) / "nope")], "usb": ["1234:5678"], "sysfsRoot": str(Path(td) / "usb")})
            self.assertEqual(r_miss.status, "fail")
            self.assertIn("missing nope", r_miss.detail)
            self.assertIn("USB 1234:5678 not found", r_miss.detail)

    def test_disk_thresholds(self) -> None:
        fake = mock.MagicMock(f_blocks=100, f_bfree=10, f_bavail=10, f_frsize=1024 ** 3)  # 90% used
        with mock.patch.object(os, "statvfs", return_value=fake):
            r = rp.check_disk({"id": "disk", "path": "/", "warnPct": 85, "critPct": 95})
            self.assertEqual(r.status, "warn")
            self.assertIn("90% used", r.detail)

        fake_crit = mock.MagicMock(f_blocks=100, f_bfree=3, f_bavail=3, f_frsize=1024 ** 3)  # 97% used
        with mock.patch.object(os, "statvfs", return_value=fake_crit):
            r = rp.check_disk({"id": "disk", "path": "/", "warnPct": 85, "critPct": 95})
            self.assertEqual(r.status, "fail")
            self.assertEqual(r.severity, "critical")

    def test_freshness_fresh_stale_and_missing(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            f = Path(td) / "backup_1.tar"
            f.write_text("x")
            now = time.time()
            os.utime(f, (now - 3600, now - 3600))
            r = rp.check_freshness({"id": "bak", "severity": "warn", "glob": f"{td}/*.tar", "maxAgeHours": 26}, now)
            self.assertEqual(r.status, "ok")

            os.utime(f, (now - 30 * 3600, now - 30 * 3600))
            r_stale = rp.check_freshness({"id": "bak", "severity": "warn", "glob": f"{td}/*.tar", "maxAgeHours": 26}, now)
            self.assertEqual(r_stale.status, "warn")
            self.assertIn("30.0h old", r_stale.detail)

            r_none = rp.check_freshness({"id": "bak", "severity": "warn", "glob": f"{td}/*.nope", "maxAgeHours": 26}, now)
            self.assertEqual(r_none.status, "warn")
            self.assertIn("no files", r_none.detail)

    def test_command_ok_warn_fail_and_timeout(self) -> None:
        r_ok = rp.check_command({"id": "c1", "command": [os.sys.executable, "-c", "print('healthy')"]})
        self.assertEqual(r_ok.status, "ok")
        self.assertEqual(r_ok.detail, "healthy")

        r_warn = rp.check_command({"id": "c2", "command": [os.sys.executable, "-c", "import sys; print('warm'); sys.exit(1)"]})
        self.assertEqual(r_warn.status, "warn")

        r_fail = rp.check_command({"id": "c3", "command": [os.sys.executable, "-c", "import sys; print('boom'); sys.exit(2)"]})
        self.assertEqual(r_fail.status, "fail")

        r_to = rp.check_command({"id": "c4", "command": [os.sys.executable, "-c", "import time; time.sleep(5)"], "timeoutS": 0.2})
        self.assertEqual(r_to.status, "fail")
        self.assertIn("timeout", r_to.detail)


class WatcherDaemonTests(unittest.TestCase):
    def test_daemon_sends_hello_machine_watchdog_and_refuses_start(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sock_path = os.path.join(td, "reins.sock")
            cfg_path = os.path.join(td, "checks.json")
            state_path = os.path.join(td, "state.json")
            Path(cfg_path).write_text(json.dumps({
                "name": "beelink-test",
                "role": "watcher",
                "intervalS": 60,
                "checks": [{"id": "ok-cmd", "name": "OK", "type": "command", "command": ["true"]}],
            }))

            received: list[dict] = []
            srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
            srv.bind(sock_path)
            srv.listen(1)

            def serve() -> None:
                conn, _ = srv.accept()
                conn.settimeout(5)
                buf = b""
                sent_req = False
                while len(received) < 4:
                    chunk = conn.recv(65536)
                    if not chunk:
                        break
                    buf += chunk
                    while True:
                        res = rp.deframe_noun(buf)
                        if res is None:
                            break
                        noun, buf = res
                        msg = rp.decode_lick_noun(noun)
                        if msg:
                            received.append(msg)
                    if len(received) >= 3 and not sent_req:
                        sent_req = True
                        req_payload = json.dumps({
                            "v": 1,
                            "id": "req-1",
                            "kind": "request",
                            "body": {"action": "start", "sid": {"controller": "~fus", "key": "0v1"}, "agentId": "echo", "cwd": "/tmp", "opts": "{}"},
                        })
                        conn.sendall(rp.frame_noun((rp.string_to_cord("reins"), rp.string_to_cord(req_payload))))
                conn.close()

            th = threading.Thread(target=serve, daemon=True)
            th.start()

            daemon = rp.WatcherDaemon(sock_path, cfg_path, state_path=state_path)
            dth = threading.Thread(target=daemon.run, daemon=True)
            dth.start()
            th.join(timeout=6)
            daemon.stop_requested = True
            dth.join(timeout=3)
            srv.close()

            types = [m["body"]["type"] for m in received]
            self.assertEqual(types[:3], ["hello", "report", "report"])
            self.assertEqual(received[0]["body"]["drivers"], ["watcher"])
            self.assertEqual(received[1]["body"]["kind"], "machine")
            self.assertEqual(received[2]["body"]["kind"], "watchdog")
            self.assertEqual(received[2]["body"]["body"]["role"], "watcher")
            self.assertEqual(received[2]["body"]["body"]["name"], "beelink-test")
            self.assertEqual(received[2]["body"]["body"]["checks"][0]["status"], "ok")
            self.assertEqual(received[3]["body"]["type"], "error")
            self.assertEqual(received[3]["body"]["reqId"], "req-1")
            self.assertIn("watcher-only", received[3]["body"]["msg"])

    def test_daemon_boot_grace_sends_machine_but_defers_watchdog(self):
        with tempfile.TemporaryDirectory() as td:
            cfg_path = os.path.join(td, "checks.json")
            state_path = os.path.join(td, "state.json")
            with open(cfg_path, "w") as f:
                json.dump(
                    {
                        "name": "beelink-test",
                        "role": "watcher",
                        "intervalS": 60,
                        "bootGraceS": 120,
                        "checks": [{"id": "c1", "type": "path", "paths": ["/nonexistent-during-boot"]}],
                    },
                    f,
                )
            daemon = rp.WatcherDaemon(os.path.join(td, "reins.sock"), cfg_path, state_path=state_path)
            sent = []
            daemon._send = lambda _sock, ev: sent.append(ev)
            with mock.patch.object(rp, "_host_uptime_s", return_value=25.0):
                delay = daemon._send_tick(None)
            self.assertEqual([e.get("kind") for e in sent], ["machine"])
            self.assertEqual(delay, 60)

            sent.clear()
            with mock.patch.object(rp, "_host_uptime_s", return_value=130.0):
                delay = daemon._send_tick(None)
            self.assertEqual([e.get("kind") for e in sent], ["machine", "watchdog"])
            self.assertEqual(delay, 60)


if __name__ == "__main__":
    unittest.main()
