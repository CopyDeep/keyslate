#!/usr/bin/env python3
"""End-to-end smoke suite exercising KeySlate RPC v1.0 against the active device IME.

Demonstrates:
  1. Iterating a built-in category ('password_privacy') with zero-escape Base64 RPC
  2. Dual-slot cross-View focus switching (primary <-> secondary) + icPolicy & triggers
  3. Custom group CRUD + Bench in-group stepping + Top Control Deck UI automation
  4. Real Activity destruction & recreation via the rotation_recreate stage

Run directly:
    python tools/examples/smoke_ime_suite.py
"""

from __future__ import annotations

import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from tools.keyslate_driver import KeySlateClient  # noqa: E402


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    client = KeySlateClient()
    created_group_id: str | None = None
    in_rotation = False
    try:
        ping = client.ensure_ready()
        print(f"[1/5] Connected: v{ping['appVersionName']} protocol={ping['protocolVersion']} IME={ping.get('currentIme')}")

        # 2. Iterate built-in category (password_privacy) on Demo stage (verify wait_for_ic on first case)
        print("[2/5] Iterating category 'password_privacy'...")
        for idx, total, meta, state in client.iter_group("password_privacy", show_ime=False):
            decoded = state["editor"]["decodedEditorInfo"]
            print(f"      ({idx + 1}/{total}) {meta['id']} -> {decoded['inputTypeHex']} ({decoded['compactSummary']})")
        ic_checked = client.prepare_case(field_id="text_email", focus=True, show_ime=True, wait_for_ic=True, timeout_ms=4000)
        assert ic_checked.get("inputConnectionReady") is True, "wait_for_ic must confirm InputConnection readiness"

        # 3. Dual-slot cross-View focus switch + allowRegex policy + external edit
        print("[3/5] Testing dual-slot focus switch & icPolicy...")
        dual = client.prepare_dual_slot(
            primary={"fieldId": "text_password", "text": "secret"},
            secondary={
                "fieldId": "text_multiline_default",
                "text": "hello",
                "icPolicy": {"allowRegex": "^[a-zA-Z ]*$"},
            },
            focus_slot="primary",
            show_ime=False,
        )
        assert dual["host"]["dualSlotActive"] is True
        assert dual["editor"]["slot"] == "primary"

        sec = client.focus(slot="secondary", show_ime=False)
        assert sec["editor"]["slot"] == "secondary"
        assert sec["editor"]["viewId"] != dual["editor"]["viewId"]
        after_ok = client.insert_text(" world", slot="secondary")
        assert after_ok["editor"]["text"] == "hello world"
        after_rej = client.insert_text("999", slot="secondary")
        assert after_rej["editor"]["text"] == "hello world", "allowRegex must reject digits"
        print(f"      Primary viewId={dual['editor']['viewIdHex']} -> Secondary viewId={sec['editor']['viewIdHex']} OK")

        # 4. Custom group CRUD + Bench stepping + Top Control Deck control
        print("[4/5] Testing custom group CRUD & full App UI control...")
        created = client.create_group(["text_email", "action_send_multiline", "edge_classless_visible_password"], name="Smoke组")
        created_group_id = created["group"]["id"]
        client.set_bench_filter(created_group_id)
        step0 = client.bench_step(direction="next", show_ime=False)
        assert step0["editor"]["fieldId"] == "text_email"
        step1 = client.bench_step(direction="next", show_ime=False)
        assert step1["editor"]["fieldId"] == "action_send_multiline"

        client.launch_stage("demo")
        deck = client.open_deck(tab="appearance")
        assert deck["host"]["deckOpen"] is True
        expanded = client.expand_color_row("cursor")
        assert expanded["host"]["expandedColorRow"] == "cursor"
        client.close_deck()
        client.delete_group(created_group_id)
        created_group_id = None
        print("      Custom group + Bench stepping + Control Deck OK")

        # 5. Real Activity recreation test via the rotation_recreate stage
        print("[5/5] Testing rotation_recreate real recreate()...")
        client.launch_stage("rotation_recreate", field_id="text_email")
        in_rotation = True
        recreated = client.recreate_rotation(wait_for_ready=True, timeout_ms=5000)
        assert recreated["matched"] is True
        assert recreated["host"]["recreateCount"] >= 1
        assert recreated["editor"]["fieldId"] == "text_email"
        client.close_rotation(wait_for_ready=True)
        in_rotation = False
        print(f"      recreateCount={recreated['host']['recreateCount']} fieldId={recreated['editor']['fieldId']} OK")
        print("ALL SMOKE CHECKS PASSED!")
        return 0
    finally:
        if created_group_id is not None:
            try:
                client.delete_group(created_group_id)
            except Exception:
                pass
        if in_rotation:
            try:
                client.close_rotation(wait_for_ready=True)
            except Exception:
                pass
        try:
            client.reset()
        except Exception:
            pass


if __name__ == "__main__":
    raise SystemExit(main())
