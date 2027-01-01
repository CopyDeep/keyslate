#!/usr/bin/env python3
"""Zero-dependency Python SDK & CLI driver for KeySlate (Protocol v1.0).

Designed for fast, shell-escape-free automated IME testing (any Android
keyboard) and full programmatic control of KeySlate over ADB.

Quick Python usage:
    from tools.keyslate_driver import KeySlateClient

    client = KeySlateClient()
    client.ensure_ready()
    state = client.prepare_case(
        field_id="text_email",
        text="hello",
        focus=True,
        show_ime=True,
        wait_for_ic=True,
    )
    print(state["editor"]["actualEditorInfo"]["inputTypeHex"])
"""

from __future__ import annotations

import argparse
import base64
import binascii
from contextlib import contextmanager
from dataclasses import dataclass
import json
import os
import pathlib
import re
import shlex
import socket
import subprocess
import sys
from typing import Any, Dict, Iterator, List, Optional, Sequence, Tuple, Union

AUTHORITY = "com.copydeep.keyslate.test"
CONTENT_URI = f"content://{AUTHORITY}"
PACKAGE_NAME = "com.copydeep.keyslate"
MAIN_ACTIVITY = f"{PACKAGE_NAME}/.CanvasActivity"

_METHOD_NAME_RE = re.compile(r"^[a-z0-9_]+$")
_JSON_B64_RE = re.compile(r"(?:[{,]\s*)jsonB64=([A-Za-z0-9+/=]+)(?=[,}])")
_WINDOWS_SAFE_B64_LIMIT = 28000


class KeySlateRpcError(RuntimeError):
    """Raised when KeySlate RPC returns ok=false or transport fails."""

    def __init__(self, error_code: str, message: str, response: Optional[Dict[str, Any]] = None):
        super().__init__(f"[{error_code}] {message}")
        self.error_code = error_code
        self.error_message = message
        self.response = response or {}


@dataclass(frozen=True)
class ScreenRect:
    left: int
    top: int
    right: int
    bottom: int

    @property
    def width(self) -> int:
        return max(0, self.right - self.left)

    @property
    def height(self) -> int:
        return max(0, self.bottom - self.top)

    def rel_point(self, rx: float, ry: float) -> Tuple[int, int]:
        x = int(round(self.left + self.width * max(0.0, min(1.0, rx))))
        y = int(round(self.top + self.height * max(0.0, min(1.0, ry))))
        return x, y


def _encode_b64_json(payload: Dict[str, Any]) -> str:
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return base64.b64encode(raw).decode("ascii")


def _parse_content_call_output(stdout: str) -> Dict[str, Any]:
    matches = _JSON_B64_RE.findall(stdout)
    if matches:
        try:
            decoded = base64.b64decode(matches[-1], validate=True).decode("utf-8")
            parsed = json.loads(decoded)
            if isinstance(parsed, dict):
                return parsed
        except (binascii.Error, UnicodeDecodeError, json.JSONDecodeError, ValueError) as exc:
            raise KeySlateRpcError(
                "TRANSPORT_PARSE_ERROR",
                f"Failed to decode jsonB64 payload: {exc}",
            ) from exc
    raise KeySlateRpcError("TRANSPORT_PARSE_ERROR", f"Unable to parse content call output: {stdout.strip()}")


class KeySlateClient:
    """High-level ADB RPC & device input client for KeySlate."""

    def __init__(
        self,
        serial: Optional[str] = None,
        adb_path: str = "adb",
        command_timeout_s: float = 35.0,
    ) -> None:
        self.serial = serial
        self.adb_path = adb_path
        self.command_timeout_s = command_timeout_s
        self._bridge_socket: Optional[socket.socket] = None
        self._bridge_reader: Any = None
        self._bridge_token: Optional[str] = None
        self._bridge_local_port: Optional[int] = None
        self._bridge_remote_name: Optional[str] = None
        self._shell_proc: Optional[subprocess.Popen[str]] = None
        self._shell_seq: int = 0

    @property
    def is_fast_session_active(self) -> bool:
        return self._bridge_socket is not None and self._bridge_token is not None

    def _adb_base(self) -> List[str]:
        cmd = [self.adb_path]
        if self.serial:
            cmd.extend(["-s", self.serial])
        return cmd

    def adb_run(self, *args: str, timeout_s: Optional[float] = None) -> Tuple[int, str, str]:
        cmd = self._adb_base() + list(args)
        effective_timeout = self.command_timeout_s if timeout_s is None else timeout_s
        try:
            proc = subprocess.run(
                cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=effective_timeout,
            )
        except FileNotFoundError as exc:
            raise KeySlateRpcError("ADB_NOT_FOUND", f"adb executable not found: {self.adb_path}") from exc
        except subprocess.TimeoutExpired as exc:
            raise KeySlateRpcError(
                "ADB_TIMEOUT",
                f"adb {' '.join(args[:4])} timed out after {effective_timeout}s",
            ) from exc
        return proc.returncode, proc.stdout, proc.stderr

    def adb(self, *args: str, timeout_s: Optional[float] = None, check: bool = True) -> str:
        rc, out, err = self.adb_run(*args, timeout_s=timeout_s)
        if check and rc != 0:
            msg = (err or out).strip()
            raise KeySlateRpcError("ADB_ERROR", f"adb {' '.join(args)} failed ({rc}): {msg}")
        return out

    def install_apk(self, apk_path: Optional[str] = None, *, release: bool = False) -> str:
        if apk_path is None:
            root = pathlib.Path(__file__).resolve().parents[1]
            candidate: Optional[pathlib.Path] = None
            variant = "release" if release else "debug"
            gradle_apk = root / "app" / "build" / "outputs" / "apk" / variant / f"app-{variant}.apk"
            if gradle_apk.is_file():
                candidate = gradle_apk
            else:
                patterns = (
                    ["keyslate-*-release.apk", "KeySlate-*-release.apk", "keyslate-*.apk", "KeySlate-*.apk"]
                    if release
                    else [
                        "keyslate-*-debug.apk",
                        "KeySlate-*-debug.apk",
                        "keyslate-*-release.apk",
                        "KeySlate-*-release.apk",
                        "keyslate-*.apk",
                        "KeySlate-*.apk",
                    ]
                )
                for search_dir in (root / "dist", root / "releases", root):
                    if not search_dir.is_dir():
                        continue
                    for pat in patterns:
                        matches = sorted(
                            (p for p in search_dir.glob(pat) if p.is_file()),
                            key=lambda p: p.stat().st_mtime,
                            reverse=True,
                        )
                        if matches:
                            candidate = matches[0]
                            break
                    if candidate is not None:
                        break
            if candidate is None:
                raise KeySlateRpcError(
                    "APK_NOT_FOUND",
                    "APK not found locally. Pass an explicit APK path (e.g. `python tools/keyslate_driver.py install keyslate-v1.0.0-arm64-release.apk`).",
                )
            apk_path = str(candidate)
        if not os.path.isfile(apk_path):
            raise KeySlateRpcError("APK_NOT_FOUND", f"APK not found: {apk_path}")
        return self.adb("install", "--no-streaming", "-r", "-t", apk_path, timeout_s=120.0)

    def call(
        self,
        method: str,
        payload: Optional[Dict[str, Any]] = None,
        *,
        check: bool = True,
        timeout_s: Optional[float] = None,
    ) -> Dict[str, Any]:
        if not _METHOD_NAME_RE.match(method):
            raise KeySlateRpcError("INVALID_ARGUMENT", f"Invalid RPC method name: {method!r}")
        if self._bridge_socket is not None and self._bridge_token is not None:
            return self._call_via_bridge(method, payload, check=check, timeout_s=timeout_s)
        return self._call_via_content_provider(method, payload, check=check, timeout_s=timeout_s)

    def _call_via_content_provider(
        self,
        method: str,
        payload: Optional[Dict[str, Any]] = None,
        *,
        check: bool = True,
        timeout_s: Optional[float] = None,
    ) -> Dict[str, Any]:
        req = dict(payload or {})
        req["responseEncoding"] = "base64"
        b64 = _encode_b64_json(req)
        if os.name == "nt" and len(b64) > _WINDOWS_SAFE_B64_LIMIT:
            raise KeySlateRpcError(
                "PAYLOAD_TOO_LARGE",
                f"Encoded payloadB64 length ({len(b64)}) exceeds safe Windows command-line limit ({_WINDOWS_SAFE_B64_LIMIT}).",
            )
        rc, out, err = self.adb_run(
            "shell",
            "content",
            "call",
            "--uri",
            shlex.quote(CONTENT_URI),
            "--method",
            shlex.quote(method),
            "--extra",
            shlex.quote(f"payloadB64:s:{b64}"),
            timeout_s=timeout_s,
        )
        if rc != 0:
            msg = (err or out).strip()
            raise KeySlateRpcError("ADB_ERROR", f"content call {method} failed ({rc}): {msg}")
        combined = f"{out}\n{err}".strip()
        if "Could not find provider:" in combined:
            raise KeySlateRpcError(
                "PROVIDER_NOT_FOUND",
                f"KeySlate provider ({AUTHORITY}) not found on device. Install KeySlate APK first (e.g. `python tools/keyslate_driver.py install <path-to-KeySlate.apk>`).",
            )
        if "Error while accessing provider" in combined and "jsonB64=" not in out:
            raise KeySlateRpcError("CONTENT_CALL_ERROR", combined)
        parsed = _parse_content_call_output(out)
        if check and not parsed.get("ok", False):
            raise KeySlateRpcError(
                str(parsed.get("errorCode", "UNKNOWN_ERROR")),
                str(parsed.get("errorMessage", "RPC call failed")),
                parsed,
            )
        return parsed

    def _call_via_bridge(
        self,
        method: str,
        payload: Optional[Dict[str, Any]] = None,
        *,
        check: bool = True,
        timeout_s: Optional[float] = None,
    ) -> Dict[str, Any]:
        sock = self._bridge_socket
        reader = self._bridge_reader
        token = self._bridge_token
        if sock is None or reader is None or token is None:
            return self._call_via_content_provider(method, payload, check=check, timeout_s=timeout_s)
        effective_timeout = self.command_timeout_s if timeout_s is None else timeout_s
        envelope = {
            "token": token,
            "method": method,
            "payload": dict(payload or {}),
        }
        wire = (json.dumps(envelope, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8")
        try:
            sock.settimeout(effective_timeout)
            sock.sendall(wire)
            raw_line = reader.readline()
            if not raw_line:
                raise OSError("Fast bridge socket closed unexpectedly")
            parsed = json.loads(raw_line.decode("utf-8"))
        except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
            # Close broken fast pipe and transparently fall back to content provider.
            self._teardown_bridge_client_only()
            return self._call_via_content_provider(method, payload, check=check, timeout_s=timeout_s)
        if not isinstance(parsed, dict):
            raise KeySlateRpcError("TRANSPORT_PARSE_ERROR", "Fast bridge returned non-object JSON")
        if check and not parsed.get("ok", False):
            raise KeySlateRpcError(
                str(parsed.get("errorCode", "UNKNOWN_ERROR")),
                str(parsed.get("errorMessage", "RPC call failed")),
                parsed,
            )
        return parsed

    def open_fast_session(
        self,
        *,
        idle_timeout_ms: int = 120_000,
        persistent_input_shell: bool = True,
    ) -> bool:
        """Opens KeySlate's SO_PEERCRED + token-authenticated LocalServerSocket fast RPC pipe.

        Returns True when the fast pipe is active, or False when gracefully falling back
        to standard `adb shell content call` (e.g. older KeySlate APK).
        """
        if self.is_fast_session_active:
            if persistent_input_shell:
                self._ensure_input_shell()
            return True
        res = self._call_via_content_provider(
            "session_bridge",
            {"action": "start", "idleTimeoutMs": idle_timeout_ms},
            check=False,
        )
        if not res.get("ok"):
            if res.get("errorCode") == "UNKNOWN_METHOD":
                if persistent_input_shell:
                    self._ensure_input_shell()
                return False
            raise KeySlateRpcError(
                str(res.get("errorCode", "UNKNOWN_ERROR")),
                str(res.get("errorMessage", "Failed to start session_bridge")),
                res,
            )
        socket_name = str(res["socketName"])
        token = str(res["token"])
        fwd_out = self.adb("forward", "tcp:0", f"localabstract:{socket_name}").strip()
        try:
            local_port = int(fwd_out.splitlines()[-1].strip())
        except (IndexError, ValueError) as exc:
            raise KeySlateRpcError("ADB_ERROR", f"Unexpected adb forward output: {fwd_out!r}") from exc
        try:
            sock = socket.create_connection(("127.0.0.1", local_port), timeout=5.0)
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            reader = sock.makefile("rb")
        except OSError as exc:
            self.adb_run("forward", "--remove", f"tcp:{local_port}")
            raise KeySlateRpcError("TRANSPORT_ERROR", f"Failed connecting to forwarded bridge port {local_port}: {exc}") from exc
        self._bridge_socket = sock
        self._bridge_reader = reader
        self._bridge_token = token
        self._bridge_local_port = local_port
        self._bridge_remote_name = socket_name
        if persistent_input_shell:
            self._ensure_input_shell()
        return True

    def _teardown_bridge_client_only(self) -> None:
        reader = self._bridge_reader
        sock = self._bridge_socket
        port = self._bridge_local_port
        self._bridge_reader = None
        self._bridge_socket = None
        self._bridge_token = None
        self._bridge_local_port = None
        self._bridge_remote_name = None
        if reader is not None:
            try:
                reader.close()
            except Exception:
                pass
        if sock is not None:
            try:
                sock.close()
            except Exception:
                pass
        if port is not None:
            try:
                self.adb_run("forward", "--remove", f"tcp:{port}", timeout_s=5.0)
            except Exception:
                pass

    def close_fast_session(self) -> None:
        """Stops the remote LocalServerSocket bridge, removes adb forward, and closes input shell."""
        if self.is_fast_session_active:
            try:
                self._call_via_bridge("session_bridge", {"action": "stop"}, check=False, timeout_s=5.0)
            except Exception:
                pass
        self._teardown_bridge_client_only()
        self._close_input_shell()

    @contextmanager
    def fast_session(
        self,
        *,
        idle_timeout_ms: int = 120_000,
        persistent_input_shell: bool = True,
    ) -> Iterator["KeySlateClient"]:
        """Context manager activating low-latency LocalSocket RPC + persistent input shell."""
        self.open_fast_session(
            idle_timeout_ms=idle_timeout_ms,
            persistent_input_shell=persistent_input_shell,
        )
        try:
            yield self
        finally:
            self.close_fast_session()

    def batch(
        self,
        steps: Sequence[Dict[str, Any]],
        *,
        stop_on_error: bool = True,
        compact: bool = False,
        check: bool = True,
        timeout_s: Optional[float] = None,
    ) -> Dict[str, Any]:
        """Executes up to 128 RPC steps sequentially inside KeySlate in one round-trip."""
        return self.call(
            "batch",
            {
                "steps": list(steps),
                "stopOnError": stop_on_error,
                "compact": compact,
            },
            check=check,
            timeout_s=timeout_s,
        )

    def _ensure_input_shell(self) -> Optional[subprocess.Popen[str]]:
        proc = self._shell_proc
        if proc is not None and proc.poll() is None:
            return proc
        try:
            proc = subprocess.Popen(
                self._adb_base() + ["shell"],
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                text=True,
                encoding="utf-8",
                errors="replace",
                bufsize=1,
            )
            self._shell_proc = proc
            return proc
        except Exception:
            self._shell_proc = None
            return None

    def _close_input_shell(self) -> None:
        proc = self._shell_proc
        self._shell_proc = None
        if proc is None:
            return
        try:
            if proc.stdin is not None:
                proc.stdin.write("exit\n")
                proc.stdin.flush()
                proc.stdin.close()
        except Exception:
            pass
        try:
            proc.wait(timeout=2.0)
        except Exception:
            try:
                proc.kill()
            except Exception:
                pass

    def run_input_commands(self, commands: Sequence[str]) -> None:
        """Runs one or more shell input commands (reusing persistent adb shell when active)."""
        if not commands:
            return
        joined = "; ".join(commands)
        proc = self._shell_proc
        if proc is not None and proc.poll() is None and proc.stdin is not None and proc.stdout is not None:
            self._shell_seq += 1
            marker = f"__KS_INPUT_DONE_{self._shell_seq}__"
            try:
                proc.stdin.write(f"{joined}; echo {marker}\n")
                proc.stdin.flush()
                while True:
                    line = proc.stdout.readline()
                    if not line:
                        raise OSError("Persistent input shell closed")
                    if marker in line:
                        return
            except OSError:
                self._close_input_shell()
        self.adb("shell", joined)

    # ------------------------ Lifecycle & IME Helpers ------------------------

    def describe(self) -> Dict[str, Any]:
        return self.call("describe")

    def ping(self) -> Dict[str, Any]:
        return self.call("ping")

    def launch(
        self,
        *,
        reset_session: bool = False,
        stage: Optional[str] = None,
        field_id: Optional[str] = None,
        focus: Optional[bool] = None,
        show_ime: Optional[bool] = None,
        wait_ready: bool = True,
        timeout_ms: int = 5000,
    ) -> Dict[str, Any]:
        args = ["shell", "am", "start", "-W", "-n", shlex.quote(MAIN_ACTIVITY)]
        if reset_session:
            args.extend(["--ez", "resetSession", "true"])
        if stage:
            args.extend(["--es", "stage", shlex.quote(stage)])
        if field_id:
            args.extend(["--es", "fieldId", shlex.quote(field_id)])
        if focus is not None:
            args.extend(["--ez", "focus", "true" if focus else "false"])
        if show_ime is not None:
            args.extend(["--ez", "showIme", "true" if show_ime else "false"])
        self.adb(*args)
        if wait_ready:
            return self.wait_for(host_ready=True, expected_stage=stage, timeout_ms=timeout_ms)
        return self.ping()

    def ensure_ready(self, *, timeout_ms: int = 5000) -> Dict[str, Any]:
        info = self.ping()
        if info.get("hostState") == "ATTACHED" and info.get("isResumed"):
            return info
        self.launch(wait_ready=True, timeout_ms=timeout_ms)
        return self.ping()

    def reset(self) -> Dict[str, Any]:
        return self.call("reset_session")

    def list_imes(self) -> List[str]:
        out = self.adb("shell", "ime", "list", "-s")
        return [line.strip() for line in out.splitlines() if line.strip()]

    def current_ime(self) -> Optional[str]:
        val = self.adb("shell", "settings", "get", "secure", "default_input_method").strip()
        return None if not val or val == "null" else val

    def set_ime(self, ime_id: str, *, enable: bool = True) -> None:
        quoted = shlex.quote(ime_id)
        if enable:
            self.adb("shell", "ime", "enable", quoted)
        self.adb("shell", "ime", "set", quoted)

    # ------------------------ Fields & Custom Groups ------------------------

    def list_fields(
        self,
        *,
        scope: Optional[str] = None,
        category: Optional[str] = None,
        group: Optional[str] = None,
        quirk: Optional[str] = None,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {}
        if scope is not None:
            payload["scope"] = scope
        if category is not None:
            payload["category"] = category
        if group is not None:
            payload["group"] = group
        if quirk is not None:
            payload["quirk"] = quirk
        return self.call("list_fields", payload)

    def manage_groups(
        self,
        action: str = "list",
        *,
        group_id: Optional[str] = None,
        name: Optional[str] = None,
        field_ids: Optional[Sequence[str]] = None,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {"action": action}
        if group_id is not None:
            payload["groupId"] = group_id
        if name is not None:
            payload["name"] = name
        if field_ids is not None:
            payload["fieldIds"] = list(field_ids)
        return self.call("manage_groups", payload)

    def list_groups(self) -> Dict[str, Any]:
        return self.manage_groups("list")

    def create_group(self, field_ids: Sequence[str], name: Optional[str] = None) -> Dict[str, Any]:
        return self.manage_groups("create", name=name, field_ids=field_ids)

    def update_group(
        self,
        group_id: str,
        *,
        name: Optional[str] = None,
        field_ids: Optional[Sequence[str]] = None,
    ) -> Dict[str, Any]:
        return self.manage_groups("update", group_id=group_id, name=name, field_ids=field_ids)

    def rename_group(self, group_id: str, name: str) -> Dict[str, Any]:
        return self.manage_groups("rename", group_id=group_id, name=name)

    def delete_group(self, group_id: str) -> Dict[str, Any]:
        return self.manage_groups("delete", group_id=group_id)

    # ------------------------ State, Wait & Case Setup ------------------------

    def get_state(
        self,
        *,
        field_id: Optional[str] = None,
        slot: Optional[str] = None,
        since_seq: int = 0,
        max_events: int = 64,
        max_text_chars: int = 4096,
        include_events: bool = True,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {
            "sinceSeq": since_seq,
            "maxEvents": max_events,
            "maxTextChars": max_text_chars,
            "includeEvents": include_events,
        }
        if field_id is not None:
            payload["fieldId"] = field_id
        if slot is not None:
            payload["slot"] = slot
        return self.call("get_state", payload)

    def wait_for(
        self,
        *,
        field_id: Optional[str] = None,
        slot: Optional[str] = None,
        since_seq: int = 0,
        event_types: Optional[Sequence[str]] = None,
        text_equals: Optional[str] = None,
        text_contains: Optional[str] = None,
        composing_empty: Optional[bool] = None,
        ime_visible: Optional[bool] = None,
        focused: Optional[bool] = None,
        min_ic_count: Optional[int] = None,
        min_recreate_count: Optional[int] = None,
        host_ready: Optional[bool] = None,
        expected_stage: Optional[str] = None,
        timeout_ms: int = 3000,
        max_events: int = 64,
        max_text_chars: int = 4096,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {
            "sinceSeq": since_seq,
            "timeoutMs": timeout_ms,
            "maxEvents": max_events,
            "maxTextChars": max_text_chars,
        }
        if field_id is not None:
            payload["fieldId"] = field_id
        if slot is not None:
            payload["slot"] = slot
        if event_types:
            payload["eventTypes"] = list(event_types)
        if text_equals is not None:
            payload["textEquals"] = text_equals
        if text_contains is not None:
            payload["textContains"] = text_contains
        if composing_empty is not None:
            payload["composingEmpty"] = composing_empty
        if ime_visible is not None:
            payload["imeVisible"] = ime_visible
        if focused is not None:
            payload["focused"] = focused
        if min_ic_count is not None:
            payload["minInputConnectionCount"] = min_ic_count
        if min_recreate_count is not None:
            payload["minRecreateCount"] = min_recreate_count
        if host_ready is not None:
            payload["hostReady"] = host_ready
        if expected_stage is not None:
            payload["expectedStage"] = expected_stage
        return self.call("wait_for", payload, timeout_s=max(self.command_timeout_s, timeout_ms / 1000.0 + 10.0))

    def prepare_case(
        self,
        *,
        stage: Optional[str] = None,
        slot: Optional[str] = None,
        dual_slot: Optional[bool] = None,
        secondary: Optional[Dict[str, Any]] = None,
        category: Optional[str] = None,
        field_id: Optional[str] = None,
        input_type: Optional[Union[int, str]] = None,
        ime_options: Optional[Union[int, str]] = None,
        exact_raw: Optional[bool] = None,
        clear_no_enter_action: Optional[bool] = None,
        action_label: Optional[str] = None,
        action_id: Optional[int] = None,
        private_ime_options: Optional[str] = None,
        max_length: Optional[int] = None,
        multi_line: Optional[bool] = None,
        is_password: Optional[bool] = None,
        quirks: Optional[Sequence[str]] = None,
        ic_policy: Optional[Dict[str, Any]] = None,
        triggers: Optional[Sequence[Dict[str, Any]]] = None,
        note: Optional[str] = None,
        appearance: Optional[Dict[str, Any]] = None,
        clipboard: Optional[Dict[str, Any]] = None,
        text: Optional[str] = None,
        selection_start: Optional[int] = None,
        selection_end: Optional[int] = None,
        use_sample: bool = False,
        clear: bool = True,
        reset_events: bool = True,
        focus: bool = True,
        show_ime: bool = True,
        wait_for_ic: bool = False,
        timeout_ms: int = 3000,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {
            "useSample": use_sample,
            "clear": clear,
            "resetEvents": reset_events,
            "focus": focus,
            "showIme": show_ime,
            "waitForInputConnection": wait_for_ic,
            "timeoutMs": timeout_ms,
        }
        opt_map = {
            "stage": stage,
            "slot": slot,
            "dualSlot": dual_slot,
            "secondary": secondary,
            "category": category,
            "fieldId": field_id,
            "inputType": input_type,
            "imeOptions": ime_options,
            "exactRaw": exact_raw,
            "clearNoEnterAction": clear_no_enter_action,
            "actionLabel": action_label,
            "actionId": action_id,
            "privateImeOptions": private_ime_options,
            "maxLength": max_length,
            "multiLine": multi_line,
            "isPassword": is_password,
            "quirks": list(quirks) if quirks is not None else None,
            "icPolicy": ic_policy,
            "triggers": list(triggers) if triggers is not None else None,
            "note": note,
            "appearance": appearance,
            "clipboard": clipboard,
            "text": text,
            "selectionStart": selection_start,
            "selectionEnd": selection_end,
        }
        for k, v in opt_map.items():
            if v is not None:
                payload[k] = v
        return self.call("prepare_case", payload, timeout_s=max(self.command_timeout_s, timeout_ms / 1000.0 + 10.0))

    def prepare_dual_slot(
        self,
        *,
        primary: Dict[str, Any],
        secondary: Dict[str, Any],
        focus_slot: str = "primary",
        show_ime: bool = True,
        wait_for_ic: bool = False,
        timeout_ms: int = 3000,
    ) -> Dict[str, Any]:
        payload = dict(primary)
        payload["stage"] = "demo"
        payload["dualSlot"] = True
        payload["slot"] = "primary"
        payload["secondary"] = dict(secondary)
        payload["focus"] = focus_slot == "primary"
        payload["showIme"] = show_ime if focus_slot == "primary" else False
        payload["waitForInputConnection"] = wait_for_ic and focus_slot == "primary"
        payload["timeoutMs"] = timeout_ms
        timeout_s = max(self.command_timeout_s, timeout_ms / 1000.0 + 10.0)
        res = self.call("prepare_case", payload, timeout_s=timeout_s)
        if focus_slot == "secondary":
            ic_before = 0
            if wait_for_ic:
                sec_state = self.get_state(slot="secondary", include_events=False)
                ic_before = int(sec_state.get("editor", {}).get("inputConnectionCount", 0) or 0)
            focused_res = self.focus(slot="secondary", show_ime=show_ime)
            if wait_for_ic:
                waited = self.wait_for(
                    slot="secondary",
                    min_ic_count=ic_before + 1,
                    timeout_ms=timeout_ms,
                )
                waited["inputConnectionReady"] = bool(waited.get("matched", False))
                return waited
            return focused_res
        return res

    # ------------------------ Edit / Host / UI / Appearance / Clipboard ------------------------

    def edit(
        self,
        action: str,
        *,
        field_id: Optional[str] = None,
        slot: Optional[str] = None,
        **kwargs: Any,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {"action": action}
        if field_id is not None:
            payload["fieldId"] = field_id
        if slot is not None:
            payload["slot"] = slot
        payload.update({k: v for k, v in kwargs.items() if v is not None})
        return self.call("edit_action", payload)

    def set_text(
        self,
        text: str,
        *,
        field_id: Optional[str] = None,
        slot: Optional[str] = None,
        selection_start: Optional[int] = None,
        selection_end: Optional[int] = None,
        reset_events: bool = False,
    ) -> Dict[str, Any]:
        return self.edit(
            "set_text",
            field_id=field_id,
            slot=slot,
            text=text,
            selectionStart=selection_start,
            selectionEnd=selection_end,
            resetEvents=reset_events,
        )

    def insert_text(self, text: str, *, offset: Optional[int] = None, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.edit("insert_text", field_id=field_id, slot=slot, text=text, offset=offset)

    def delete_range(self, start: int, end: int, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.edit("delete_range", field_id=field_id, slot=slot, start=start, end=end)

    def clear(self, *, scope: str = "active", field_id: Optional[str] = None, slot: Optional[str] = None, reset_events: bool = False, keep_focus: bool = True) -> Dict[str, Any]:
        return self.edit("clear", field_id=field_id, slot=slot, scope=scope, resetEvents=reset_events, keepFocus=keep_focus)

    def set_selection(self, start: int, end: Optional[int] = None, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.edit("set_selection", field_id=field_id, slot=slot, selectionStart=start, selectionEnd=start if end is None else end)

    def reset_events(self, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.edit("reset_events", field_id=field_id, slot=slot)

    def focus(self, *, field_id: Optional[str] = None, slot: Optional[str] = None, show_ime: bool = True) -> Dict[str, Any]:
        return self.edit("focus", field_id=field_id, slot=slot, showIme=show_ime)

    def unfocus(self) -> Dict[str, Any]:
        return self.edit("unfocus")

    def host(
        self,
        action: str,
        *,
        field_id: Optional[str] = None,
        slot: Optional[str] = None,
        **kwargs: Any,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {"action": action}
        if field_id is not None:
            payload["fieldId"] = field_id
        if slot is not None:
            payload["slot"] = slot
        payload.update({k: v for k, v in kwargs.items() if v is not None})
        timeout_ms = kwargs.get("timeoutMs")
        if timeout_ms is None:
            timeout_ms = 5000
        return self.call("host_action", payload, timeout_s=max(self.command_timeout_s, float(timeout_ms) / 1000.0 + 10.0))

    def toggle_password(self, visible: Optional[bool] = None, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.host("toggle_password", field_id=field_id, slot=slot, visible=visible)

    def restart_input(self, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.host("restart_input", field_id=field_id, slot=slot)

    def cancel_composing(self, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.host("cancel_composing", field_id=field_id, slot=slot)

    def finish_composing(self, *, field_id: Optional[str] = None, slot: Optional[str] = None) -> Dict[str, Any]:
        return self.host("finish_composing", field_id=field_id, slot=slot)

    def launch_stage(self, stage: str, *, field_id: Optional[str] = None, category: Optional[str] = None, timeout_ms: int = 5000) -> Dict[str, Any]:
        return self.host("launch_stage", stage=stage, field_id=field_id, category=category, timeoutMs=timeout_ms)

    def recreate_rotation(self, *, wait_for_ready: bool = True, timeout_ms: int = 5000) -> Dict[str, Any]:
        return self.host("recreate", waitForReady=wait_for_ready, timeoutMs=timeout_ms)

    def close_rotation(self, *, wait_for_ready: bool = True, timeout_ms: int = 4000) -> Dict[str, Any]:
        return self.host("close_rotation", waitForReady=wait_for_ready, timeoutMs=timeout_ms)

    def set_orientation(self, orientation: str) -> Dict[str, Any]:
        return self.host("set_orientation", orientation=orientation)

    def set_bench_filter(self, filter_key: str) -> Dict[str, Any]:
        return self.host("set_bench_filter", category=filter_key)

    def ui(self, action: str, **kwargs: Any) -> Dict[str, Any]:
        payload: Dict[str, Any] = {"action": action}
        payload.update({k: v for k, v in kwargs.items() if v is not None})
        timeout_ms = kwargs.get("timeoutMs")
        timeout_s = max(self.command_timeout_s, float(timeout_ms) / 1000.0 + 10.0) if timeout_ms is not None else None
        return self.call("ui_action", payload, timeout_s=timeout_s)

    def open_deck(self, tab: str = "appearance") -> Dict[str, Any]:
        return self.ui("open_deck", tab=tab)

    def close_deck(self) -> Dict[str, Any]:
        return self.ui("close_deck")

    def expand_color_row(self, row: str) -> Dict[str, Any]:
        return self.ui("expand_color_row", row=row)

    def bench_step(self, *, direction: str = "next", index: Optional[int] = None, show_ime: bool = False) -> Dict[str, Any]:
        return self.ui("bench_step", direction=direction if index is None else None, index=index, showIme=show_ime)

    def bench_fill_samples(self) -> Dict[str, Any]:
        return self.ui("bench_fill_samples")

    def bench_inspector(self, expanded: Optional[bool] = None) -> Dict[str, Any]:
        return self.ui("bench_inspector", expanded=expanded)

    def bench_picker(self, open: bool = True, group_id: Optional[str] = None) -> Dict[str, Any]:
        return self.ui("bench_picker", open=open, groupId=group_id)

    def dismiss_modals(self) -> Dict[str, Any]:
        return self.ui("dismiss_modals")

    def back(self) -> Dict[str, Any]:
        return self.ui("back")

    def set_system_night_mode(self, dark: bool, *, timeout_ms: int = 5000) -> Dict[str, Any]:
        return self.ui("set_system_night_mode", dark=dark, timeoutMs=timeout_ms)

    def set_appearance(self, **kwargs: Any) -> Dict[str, Any]:
        return self.call("set_appearance", {k: v for k, v in kwargs.items() if v is not None})

    def set_clipboard(
        self,
        text: Optional[str] = None,
        *,
        sensitive: bool = False,
        clear: bool = False,
        read: bool = False,
    ) -> Dict[str, Any]:
        payload: Dict[str, Any] = {}
        if clear:
            payload["clear"] = True
        elif read:
            payload["read"] = True
        else:
            if text is None:
                raise ValueError("text is required unless clear=True or read=True")
            payload["text"] = text
            payload["sensitive"] = sensitive
        return self.call("set_clipboard", payload)

    # ------------------------ Group Runner & Input Injection ------------------------

    def iter_group(
        self,
        group_or_category: str,
        *,
        use_bench: bool = False,
        show_ime: bool = True,
        wait_for_ic: bool = False,
        timeout_ms: int = 3000,
    ) -> Iterator[Tuple[int, int, Dict[str, Any], Dict[str, Any]]]:
        """Iterates over every field in a custom group, built-in category, 'core', or 'all'."""
        listing = self.list_fields(group=group_or_category)
        fields: List[Dict[str, Any]] = listing.get("fields", [])
        total = len(fields)
        stage = "bench" if use_bench else "demo"
        if use_bench:
            self.set_bench_filter(group_or_category)
        for idx, meta in enumerate(fields):
            state = self.prepare_case(
                stage=stage,
                field_id=meta["id"],
                category=group_or_category if use_bench else None,
                clear=True,
                reset_events=True,
                focus=True,
                show_ime=show_ime,
                wait_for_ic=wait_for_ic,
                timeout_ms=timeout_ms,
            )
            yield idx, total, meta, state

    def ime_rect(self, state: Optional[Dict[str, Any]] = None) -> Optional[ScreenRect]:
        snap = state or self.get_state(include_events=False)
        geom = snap.get("geometry", {})
        ime_h = int(geom.get("imeBottomInsetPx", 0) or 0)
        if not geom.get("imeVisible") or ime_h <= 0:
            return None
        w = int(geom.get("screenWidthPx", 0) or 0)
        h = int(geom.get("screenHeightPx", 0) or 0)
        if w <= 0 or h <= 0:
            return None
        return ScreenRect(left=0, top=max(0, h - ime_h), right=w, bottom=h)

    def tap(self, x: int, y: int) -> None:
        self.run_input_commands([f"cmd input tap {int(x)} {int(y)}"])

    def tap_batch(self, points: Sequence[Tuple[int, int]], *, sleep_between_s: float = 0.0) -> None:
        """Dispatches a sequence of screen taps over one shell round-trip."""
        cmds: List[str] = []
        for idx, (x, y) in enumerate(points):
            cmds.append(f"cmd input tap {int(x)} {int(y)}")
            if sleep_between_s > 0 and idx + 1 < len(points):
                cmds.append(f"sleep {sleep_between_s:.3f}")
        self.run_input_commands(cmds)

    def tap_ime_rel(self, rx: float, ry: float, *, state: Optional[Dict[str, Any]] = None) -> Tuple[int, int]:
        rect = self.ime_rect(state)
        if rect is None:
            raise KeySlateRpcError("IME_NOT_VISIBLE", "Soft keyboard is not visible; cannot compute IME relative tap.")
        x, y = rect.rel_point(rx, ry)
        self.tap(x, y)
        return x, y

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 180) -> None:
        self.run_input_commands([f"cmd input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {int(duration_ms)}"])

    def swipe_ime_rel(
        self,
        rx1: float,
        ry1: float,
        rx2: float,
        ry2: float,
        *,
        duration_ms: int = 180,
        state: Optional[Dict[str, Any]] = None,
    ) -> None:
        rect = self.ime_rect(state)
        if rect is None:
            raise KeySlateRpcError("IME_NOT_VISIBLE", "Soft keyboard is not visible; cannot compute IME relative swipe.")
        x1, y1 = rect.rel_point(rx1, ry1)
        x2, y2 = rect.rel_point(rx2, ry2)
        self.swipe(x1, y1, x2, y2, duration_ms=duration_ms)

    def keyevent(self, keycode: Union[int, str]) -> None:
        self.run_input_commands([f"cmd input keyevent {shlex.quote(str(keycode))}"])

    def screencap(self, output_path: str) -> None:
        cmd = self._adb_base() + ["exec-out", "screencap", "-p"]
        proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=self.command_timeout_s)
        if proc.returncode != 0:
            raise KeySlateRpcError("ADB_ERROR", f"screencap failed: {proc.stderr.decode('utf-8', 'replace').strip()}")
        with open(output_path, "wb") as f:
            f.write(proc.stdout)


# ------------------------ CLI Entrypoint ------------------------


def _parse_json_arg(raw: Optional[str]) -> Dict[str, Any]:
    if not raw:
        return {}
    return json.loads(raw)


def _print_json(data: Any) -> None:
    print(json.dumps(data, ensure_ascii=False, indent=2))


def main(argv: Optional[Sequence[str]] = None) -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description="KeySlate v1.0 ADB RPC CLI & IME test driver")
    parser.add_argument("-s", "--serial", help="Target ADB device serial")
    parser.add_argument("--adb", default="adb", help="Path to adb executable")

    sub = parser.add_subparsers(dest="cmd", required=True)
    sub.add_parser("describe", help="Show self-describing RPC schema")
    sub.add_parser("ping", help="Check host lifecycle state & device metrics")
    sub.add_parser("reset", help="Reset session overlays, dual-slot, and telemetry")
    sub.add_parser("imes", help="List installed IMEs and current default IME")

    p_set_ime = sub.add_parser("set-ime", help="Enable and switch default Android IME")
    p_set_ime.add_argument("ime_id", help="IME component ID, e.g. com.example.ime/.ExampleImeService")

    p_launch = sub.add_parser("launch", help="Launch KeySlate and wait until host is ready")
    p_launch.add_argument("--stage", choices=["demo", "bench", "rotation_recreate"])
    p_launch.add_argument("--field", dest="field_id")
    p_launch.add_argument("--reset", action="store_true")

    p_install = sub.add_parser("install", help="Install KeySlate APK (ColorOS-safe --no-streaming)")
    p_install.add_argument("apk", nargs="?", help="Path to KeySlate APK (auto-detects local APK when omitted)")
    p_install.add_argument("--release", action="store_true", help="Prefer Release APK when auto-detecting")

    p_fields = sub.add_parser("fields", help="List catalog fields by scope/category/group/quirk")
    p_fields.add_argument("--scope")
    p_fields.add_argument("--category")
    p_fields.add_argument("--group")
    p_fields.add_argument("--quirk")

    p_groups = sub.add_parser("groups", help="List or manage custom groups")
    p_groups.add_argument("action", nargs="?", default="list", choices=["list", "create", "update", "rename", "delete"])
    p_groups.add_argument("--id", dest="group_id")
    p_groups.add_argument("--name")
    p_groups.add_argument("--fields", help="Comma-separated fieldIds")

    p_prep = sub.add_parser("prepare", help="Prepare a test case via prepare_case")
    p_prep.add_argument("--json", dest="json_payload", help="Raw JSON payload merged with flags")
    p_prep.add_argument("--stage")
    p_prep.add_argument("--slot", choices=["primary", "secondary"])
    p_prep.add_argument("--field", dest="field_id")
    p_prep.add_argument("--input-type")
    p_prep.add_argument("--ime-options")
    p_prep.add_argument("--quirks", help="Comma-separated quirks")
    p_prep.add_argument("--text")
    p_prep.add_argument("--no-focus", action="store_true")
    p_prep.add_argument("--no-ime", action="store_true")
    p_prep.add_argument("--wait-ic", action="store_true")

    p_state = sub.add_parser("state", help="Read current atomic state snapshot")
    p_state.add_argument("--field", dest="field_id")
    p_state.add_argument("--slot", choices=["primary", "secondary"])
    p_state.add_argument("--since-seq", type=int, default=0)
    p_state.add_argument("--max-events", type=int, default=64)

    p_wait = sub.add_parser("wait", help="Event-driven wait_for")
    p_wait.add_argument("--json", dest="json_payload")
    p_wait.add_argument("--since-seq", type=int, default=0)
    p_wait.add_argument("--events", help="Comma-separated eventTypes")
    p_wait.add_argument("--text-contains")
    p_wait.add_argument("--timeout-ms", type=int, default=3000)

    p_ui = sub.add_parser("ui", help="Execute a ui_action command")
    p_ui.add_argument("action")
    p_ui.add_argument("--json", dest="json_payload")

    p_host = sub.add_parser("host", help="Execute a host_action command")
    p_host.add_argument("action")
    p_host.add_argument("--json", dest="json_payload")

    p_edit = sub.add_parser("edit", help="Execute an edit_action command")
    p_edit.add_argument("action")
    p_edit.add_argument("--json", dest="json_payload")

    p_app = sub.add_parser("appearance", help="Patch appearance/palettes")
    p_app.add_argument("--json", dest="json_payload", required=True)

    p_clip = sub.add_parser("clipboard", help="Write/clear/read clipboard")
    p_clip.add_argument("--text")
    p_clip.add_argument("--sensitive", action="store_true")
    p_clip.add_argument("--clear", action="store_true")
    p_clip.add_argument("--read", action="store_true")

    p_recreate = sub.add_parser("recreate", help="Trigger rotation-stage Activity recreate() and wait")
    p_recreate.add_argument("--timeout-ms", type=int, default=5000)

    p_call = sub.add_parser("call", help="Invoke any raw RPC method with JSON payload")
    p_call.add_argument("method")
    p_call.add_argument("--json", dest="json_payload")

    args = parser.parse_args(argv)
    client = KeySlateClient(serial=args.serial, adb_path=args.adb)

    try:
        if args.cmd == "describe":
            _print_json(client.describe())
        elif args.cmd == "ping":
            _print_json(client.ping())
        elif args.cmd == "reset":
            _print_json(client.reset())
        elif args.cmd == "imes":
            _print_json({"currentIme": client.current_ime(), "installed": client.list_imes()})
        elif args.cmd == "set-ime":
            client.set_ime(args.ime_id)
            _print_json({"ok": True, "currentIme": client.current_ime()})
        elif args.cmd == "launch":
            _print_json(client.launch(reset_session=args.reset, stage=args.stage, field_id=args.field_id))
        elif args.cmd == "install":
            out = client.install_apk(args.apk, release=args.release)
            _print_json({"ok": True, "output": out.strip()})
        elif args.cmd == "fields":
            _print_json(client.list_fields(scope=args.scope, category=args.category, group=args.group, quirk=args.quirk))
        elif args.cmd == "groups":
            fids = [x.strip() for x in args.fields.split(",") if x.strip()] if args.fields else None
            _print_json(client.manage_groups(args.action, group_id=args.group_id, name=args.name, field_ids=fids))
        elif args.cmd == "prepare":
            payload = _parse_json_arg(args.json_payload)
            if args.stage:
                payload["stage"] = args.stage
            if args.slot:
                payload["slot"] = args.slot
            if args.field_id:
                payload["fieldId"] = args.field_id
            if args.input_type:
                payload["inputType"] = args.input_type
            if args.ime_options:
                payload["imeOptions"] = args.ime_options
            if args.quirks:
                payload["quirks"] = [x.strip() for x in args.quirks.split(",") if x.strip()]
            if args.text is not None:
                payload["text"] = args.text
            if args.no_focus:
                payload["focus"] = False
            if args.no_ime:
                payload["showIme"] = False
            if args.wait_ic:
                payload["waitForInputConnection"] = True
            prep_timeout_ms = payload.get("timeoutMs")
            prep_timeout_s = max(client.command_timeout_s, float(prep_timeout_ms) / 1000.0 + 10.0) if prep_timeout_ms is not None else None
            _print_json(client.call("prepare_case", payload, timeout_s=prep_timeout_s))
        elif args.cmd == "state":
            _print_json(client.get_state(field_id=args.field_id, slot=args.slot, since_seq=args.since_seq, max_events=args.max_events))
        elif args.cmd == "wait":
            payload = _parse_json_arg(args.json_payload)
            if args.since_seq:
                payload["sinceSeq"] = args.since_seq
            if args.events:
                payload["eventTypes"] = [x.strip() for x in args.events.split(",") if x.strip()]
            if args.text_contains is not None:
                payload["textContains"] = args.text_contains
            payload.setdefault("timeoutMs", args.timeout_ms)
            wait_timeout_s = max(client.command_timeout_s, float(payload["timeoutMs"]) / 1000.0 + 10.0)
            _print_json(client.call("wait_for", payload, timeout_s=wait_timeout_s))
        elif args.cmd == "ui":
            payload = _parse_json_arg(args.json_payload)
            payload["action"] = args.action
            ui_t = payload.get("timeoutMs")
            ui_ts = max(client.command_timeout_s, float(ui_t) / 1000.0 + 10.0) if ui_t is not None else None
            _print_json(client.call("ui_action", payload, timeout_s=ui_ts))
        elif args.cmd == "host":
            payload = _parse_json_arg(args.json_payload)
            payload["action"] = args.action
            host_t = payload.get("timeoutMs")
            host_ts = max(client.command_timeout_s, float(host_t) / 1000.0 + 10.0) if host_t is not None else None
            _print_json(client.call("host_action", payload, timeout_s=host_ts))
        elif args.cmd == "edit":
            payload = _parse_json_arg(args.json_payload)
            payload["action"] = args.action
            _print_json(client.call("edit_action", payload))
        elif args.cmd == "appearance":
            _print_json(client.call("set_appearance", _parse_json_arg(args.json_payload)))
        elif args.cmd == "clipboard":
            _print_json(client.set_clipboard(text=args.text, sensitive=args.sensitive, clear=args.clear, read=args.read))
        elif args.cmd == "recreate":
            _print_json(client.recreate_rotation(wait_for_ready=True, timeout_ms=args.timeout_ms))
        elif args.cmd == "call":
            _print_json(client.call(args.method, _parse_json_arg(args.json_payload)))
        return 0
    except KeySlateRpcError as exc:
        _print_json({"ok": False, "errorCode": exc.error_code, "errorMessage": exc.error_message, "detail": exc.response})
        return 1
    except (json.JSONDecodeError, ValueError) as exc:
        _print_json({"ok": False, "errorCode": "INVALID_ARGUMENT", "errorMessage": str(exc), "detail": {}})
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
