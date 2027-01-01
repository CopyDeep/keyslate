#!/usr/bin/env python3
"""Unit tests for tools/keyslate_driver.py (stdlib only, zero device needed)."""

from __future__ import annotations

import base64
import json
import subprocess
import unittest
from unittest import mock

from tools.keyslate_driver import (
    KeySlateClient,
    KeySlateRpcError,
    ScreenRect,
    _JSON_B64_RE,
    _parse_content_call_output,
)


def _b64(obj: dict) -> str:
    return base64.b64encode(json.dumps(obj, ensure_ascii=False).encode("utf-8")).decode("ascii")


class KeySlateDriverUnitTest(unittest.TestCase):

    def test_json_b64_regex_picks_real_bundle_key_ignoring_embedded_text(self) -> None:
        real_payload = {"ok": True, "editor": {"text": "fake jsonB64=AAAA inside text"}}
        encoded = _b64(real_payload)
        stdout = (
            f"Result: Bundle[{{errorCode=OK, json={{\"editor\":{{\"text\":\"jsonB64=AAAA\"}}}}, "
            f"jsonB64={encoded}, ok=true, protocolVersion=1.0, seq=3}}]"
        )
        matches = list(_JSON_B64_RE.finditer(stdout))
        self.assertTrue(matches)
        parsed = _parse_content_call_output(stdout)
        self.assertEqual(parsed, real_payload)

    def test_launch_and_call_quote_shell_metacharacters_safely(self) -> None:
        client = KeySlateClient()
        captured_args: list[list[str]] = []

        def fake_run(args, **kwargs):
            captured_args.append(list(args))
            return subprocess.CompletedProcess(
                args=args,
                returncode=0,
                stdout=f"Result: Bundle[{{ok=true, jsonB64={_b64({'ok': True})}}}]",
                stderr="",
            )

        with mock.patch("subprocess.run", side_effect=fake_run):
            client.launch(stage="demo", field_id="a; rm -rf / && $(id)", wait_ready=False)
        self.assertGreaterEqual(len(captured_args), 1)
        joined = " ".join(captured_args[0])
        self.assertIn("'a; rm -rf / && $(id)'", joined)

    def test_call_rejects_invalid_method_name(self) -> None:
        client = KeySlateClient()
        with self.assertRaises(KeySlateRpcError) as ctx:
            client.call("ping; touch /tmp/pwn")
        self.assertEqual(ctx.exception.error_code, "INVALID_ARGUMENT")

    def test_call_maps_permission_denied_and_malformed_b64(self) -> None:
        client = KeySlateClient()
        denied = {"ok": False, "errorCode": "PERMISSION_DENIED", "errorMessage": "Caller uid 10444 denied"}
        fake_ok = subprocess.CompletedProcess(
            args=["adb"],
            returncode=0,
            stdout=f"Result: Bundle[{{ok=false, errorCode=PERMISSION_DENIED, jsonB64={_b64(denied)}}}]",
            stderr="",
        )
        with mock.patch("subprocess.run", return_value=fake_ok):
            with self.assertRaises(KeySlateRpcError) as ctx:
                client.call("ping")
            self.assertEqual(ctx.exception.error_code, "PERMISSION_DENIED")
            self.assertIn("10444", ctx.exception.error_message)

        bad_b64 = subprocess.CompletedProcess(
            args=["adb"],
            returncode=0,
            stdout="Result: Bundle[{ok=true, jsonB64=%%%not_valid_base64%%%}]",
            stderr="",
        )
        with mock.patch("subprocess.run", return_value=bad_b64):
            with self.assertRaises(KeySlateRpcError) as ctx:
                client.call("ping")
            self.assertEqual(ctx.exception.error_code, "TRANSPORT_PARSE_ERROR")

    def test_timeout_zero_is_not_coerced_to_default(self) -> None:
        client = KeySlateClient()
        captured: dict[str, object] = {}

        def fake_run(args, **kwargs):
            captured["timeout"] = kwargs.get("timeout")
            return subprocess.CompletedProcess(args=args, returncode=0, stdout="", stderr="")

        with mock.patch("subprocess.run", side_effect=fake_run):
            client.adb("devices", timeout_s=0.0)
        self.assertEqual(captured["timeout"], 0.0)

    def test_windows_payload_size_guard_rejects_oversized_payload(self) -> None:
        client = KeySlateClient()
        huge = {"text": "A" * 30000}
        with mock.patch("tools.keyslate_driver.os.name", "nt"):
            with self.assertRaises(KeySlateRpcError) as ctx:
                client.call("edit_action", huge)
        self.assertEqual(ctx.exception.error_code, "PAYLOAD_TOO_LARGE")

    def test_screen_rect_and_ime_rect_geometry(self) -> None:
        rect = ScreenRect(left=100, top=200, right=500, bottom=600)
        self.assertEqual(rect.width, 400)
        self.assertEqual(rect.height, 400)
        self.assertEqual(rect.rel_point(0.5, 0.5), (300, 400))
        self.assertEqual(rect.rel_point(0.25, 0.5), (200, 400))

    def test_fast_session_gracefully_falls_back_on_unknown_method(self) -> None:
        client = KeySlateClient()
        unknown = {"ok": False, "errorCode": "UNKNOWN_METHOD", "errorMessage": "Unknown method: session_bridge"}
        fake_res = subprocess.CompletedProcess(
            args=["adb"],
            returncode=0,
            stdout=f"Result: Bundle[{{ok=false, errorCode=UNKNOWN_METHOD, jsonB64={_b64(unknown)}}}]",
            stderr="",
        )
        with mock.patch("subprocess.run", return_value=fake_res):
            active = client.open_fast_session(persistent_input_shell=False)
            self.assertFalse(active)
            self.assertFalse(client.is_fast_session_active)

    def test_fast_session_routes_calls_over_tcp_socket_and_cleans_up(self) -> None:
        import socket
        import threading

        received: list[dict] = []
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.bind(("127.0.0.1", 0))
        port = srv.getsockname()[1]
        srv.listen(1)

        def serve() -> None:
            conn, _ = srv.accept()
            with conn:
                rfile = conn.makefile("rb")
                while True:
                    line = rfile.readline()
                    if not line:
                        break
                    req = json.loads(line.decode("utf-8"))
                    received.append(req)
                    resp = {"ok": True, "echoMethod": req["method"], "tokenOk": req["token"] == "tok123"}
                    conn.sendall((json.dumps(resp) + "\n").encode("utf-8"))
                    if req["method"] == "session_bridge":
                        break
            srv.close()

        t = threading.Thread(target=serve, daemon=True)
        t.start()

        client = KeySlateClient()
        start_resp = {"ok": True, "active": True, "socketName": "keyslate_rpc_test", "token": "tok123"}

        def fake_run(args, **kwargs):
            if "content" in args:
                return subprocess.CompletedProcess(
                    args=args,
                    returncode=0,
                    stdout=f"Result: Bundle[{{ok=true, jsonB64={_b64(start_resp)}}}]",
                    stderr="",
                )
            if "forward" in args and "tcp:0" in args:
                return subprocess.CompletedProcess(args=args, returncode=0, stdout=f"{port}\n", stderr="")
            return subprocess.CompletedProcess(args=args, returncode=0, stdout="", stderr="")

        with mock.patch("subprocess.run", side_effect=fake_run):
            with client.fast_session(persistent_input_shell=False):
                self.assertTrue(client.is_fast_session_active)
                res = client.call("ping")
                self.assertTrue(res["ok"])
                self.assertEqual(res["echoMethod"], "ping")
                self.assertTrue(res["tokenOk"])
                b_res = client.batch([{"method": "ping"}], compact=True)
                self.assertEqual(b_res["echoMethod"], "batch")
            self.assertFalse(client.is_fast_session_active)
        t.join(timeout=2.0)
        self.assertEqual([r["method"] for r in received], ["ping", "batch", "session_bridge"])

        client = KeySlateClient()
        state = {
            "geometry": {
                "screenWidthPx": 1080,
                "screenHeightPx": 2400,
                "imeVisible": True,
                "imeBottomInsetPx": 780,
            }
        }
        ime = client.ime_rect(state)
        self.assertIsNotNone(ime)
        assert ime is not None
        self.assertEqual((ime.left, ime.top, ime.right, ime.bottom), (0, 1620, 1080, 2400))


if __name__ == "__main__":
    unittest.main()
