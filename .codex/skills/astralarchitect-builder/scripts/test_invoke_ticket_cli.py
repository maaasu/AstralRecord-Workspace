"""Unit tests for the AstralArchitect safe CLI wrapper."""

from __future__ import annotations

import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import invoke_ticket_cli as wrapper


class InvokeTicketCliTest(unittest.TestCase):

    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve()
        self.plugin = self.root / "plugins" / "AstralArchitect"
        self.ticket = self.plugin / "tickets" / "20260730-test-ticket"
        self.ticket.mkdir(parents=True)
        (self.ticket / "ticket.json").write_text(
            json.dumps({"id": self.ticket.name, "state": "CREATED"}), encoding="utf-8"
        )
        (self.ticket / "source.schem").write_bytes(b"source")
        (self.ticket / "candidate.schem").write_bytes(b"candidate")
        self.tool = self.plugin / "tools" / "ticket_cli.py"
        self.tool.parent.mkdir(parents=True)
        self.tool.write_text("raise SystemExit('untrusted tool must not run')\n", encoding="utf-8")

    def arguments(self, command: str = "info") -> list[str]:
        return ["--ticket", str(self.ticket), "--", command]

    def test_builds_expected_shell_free_argument_vector(self) -> None:
        command = wrapper.build_invocation(self.arguments("diff"))
        self.assertEqual(str(wrapper.TRUSTED_TOOL_PATH.resolve()), command[1])
        self.assertNotEqual(str(self.tool), command[1])
        self.assertEqual(["diff", str(self.ticket)], command[2:])

    def test_inserts_ticket_after_command_before_forwarded_arguments(self) -> None:
        operations = self.root / "operations.json"
        command = wrapper.build_invocation(
            self.arguments("apply-ops") + ["--ops", str(operations)]
        )
        self.assertEqual(
            ["apply-ops", str(self.ticket), "--ops", str(operations)], command[2:]
        )

    def test_forwards_preview_camera_and_output(self) -> None:
        arguments = [
            "--eye", "110", "80", "180", "--target", "101", "65", "200",
            "--output", str(self.root / "view.png"),
        ]
        command = wrapper.build_invocation(self.arguments("preview") + arguments)
        self.assertEqual(["preview", str(self.ticket), *arguments], command[2:])

    def test_rejects_relative_ticket_path(self) -> None:
        with self.assertRaises(wrapper.SafetyError):
            wrapper.build_invocation(["--ticket", "tickets/example", "--", "info"])

    def test_rejects_parent_reference_in_ticket_path(self) -> None:
        traversal = str(self.ticket.parent / ".." / "trash" / self.ticket.name)
        with self.assertRaisesRegex(wrapper.SafetyError, "must not contain"):
            wrapper.build_invocation(["--ticket", traversal, "--", "info"])

    def test_rejects_ticket_outside_tickets_directory(self) -> None:
        other = self.plugin / "active" / self.ticket.name
        other.parent.mkdir(parents=True)
        self.ticket.rename(other)
        with self.assertRaisesRegex(wrapper.SafetyError, "immediate child"):
            wrapper.build_invocation(["--ticket", str(other), "--", "info"])

    def test_rejects_ticket_under_non_astralarchitect_plugin_root(self) -> None:
        fake_plugin = self.root / "plugins" / "OtherPlugin"
        fake_ticket = fake_plugin / "tickets" / self.ticket.name
        fake_ticket.parent.mkdir(parents=True)
        self.ticket.rename(fake_ticket)
        with self.assertRaisesRegex(wrapper.SafetyError, "AstralArchitect"):
            wrapper.build_invocation(["--ticket", str(fake_ticket), "--", "info"])

    def test_rejects_trash_ticket(self) -> None:
        trash = self.plugin / "trash" / self.ticket.name
        trash.parent.mkdir(parents=True)
        self.ticket.rename(trash)
        with self.assertRaisesRegex(wrapper.SafetyError, "trash"):
            wrapper.build_invocation(["--ticket", str(trash), "--", "info"])

    def test_rejects_metadata_id_mismatch(self) -> None:
        (self.ticket / "ticket.json").write_text(
            json.dumps({"id": "20260730-other-ticket", "state": "CREATED"}),
            encoding="utf-8",
        )
        with self.assertRaisesRegex(wrapper.SafetyError, "does not match"):
            wrapper.build_invocation(self.arguments())

    def test_rejects_world_mutation_commands(self) -> None:
        for command in ("apply", "rollback", "delete", "restore"):
            with self.subTest(command=command), self.assertRaises(wrapper.SafetyError):
                wrapper.build_invocation(self.arguments(command))

    def test_rejects_ticket_override_in_forwarded_arguments(self) -> None:
        with self.assertRaisesRegex(wrapper.SafetyError, "override"):
            wrapper.build_invocation(
                self.arguments("info") + ["--ticket", str(self.plugin / "trash")]
            )

    def test_rejects_candidate_edit_in_applied_state(self) -> None:
        (self.ticket / "ticket.json").write_text(
            json.dumps({"id": self.ticket.name, "state": "APPLIED"}), encoding="utf-8"
        )
        with self.assertRaisesRegex(wrapper.SafetyError, "APPLIED"):
            wrapper.build_invocation(self.arguments("apply-ops") + ["ops.json"])

    def test_rejects_oversized_ticket_metadata(self) -> None:
        (self.ticket / "ticket.json").write_bytes(b" " * (1024 * 1024 + 1))
        with self.assertRaisesRegex(wrapper.SafetyError, "1 MiB"):
            wrapper.build_invocation(self.arguments())

    def test_main_invokes_subprocess_without_shell(self) -> None:
        completed = type("Completed", (), {"returncode": 7})()
        with patch.object(wrapper.subprocess, "run", return_value=completed) as run:
            result = wrapper.main(self.arguments("info"))
        self.assertEqual(7, result)
        _, keyword_arguments = run.call_args
        self.assertEqual({"shell": False, "check": False}, keyword_arguments)


class BuildTicketBridgeTest(unittest.TestCase):

    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.work_root = Path(self.temporary.name).resolve()

    def _sample_minestom_schem(self, bounds: dict[str, int], *, include_entity: bool = True) -> bytes:
        import build_ticket_bridge as bridge
        from astralarchitect_ticket import nbt

        sx = bounds["maxX"] - bounds["minX"] + 1
        sy = bounds["maxY"] - bounds["minY"] + 1
        sz = bounds["maxZ"] - bounds["minZ"] + 1
        vol = sx * sy * sz
        blocks = {
            "Palette": nbt.Tag(nbt.TAG_COMPOUND, {"minecraft:stone": nbt.Tag(nbt.TAG_INT, 0)}),
            "Data": nbt.Tag(nbt.TAG_BYTE_ARRAY, bytes([0] * vol)),
        }
        schem: dict[str, nbt.Tag] = {
            "Version": nbt.Tag(nbt.TAG_INT, 3),
            "DataVersion": nbt.Tag(nbt.TAG_INT, 4786),
            "Width": nbt.Tag(nbt.TAG_SHORT, sx),
            "Height": nbt.Tag(nbt.TAG_SHORT, sy),
            "Length": nbt.Tag(nbt.TAG_SHORT, sz),
            "Offset": nbt.Tag(nbt.TAG_INT_ARRAY, [bounds["minX"], bounds["minY"], bounds["minZ"]]),
            "Blocks": nbt.Tag(nbt.TAG_COMPOUND, blocks),
        }
        if include_entity:
            schem["Entities"] = nbt.Tag(
                nbt.TAG_LIST,
                nbt.ListValue(
                    nbt.TAG_COMPOUND,
                    [nbt.Tag(nbt.TAG_COMPOUND, {"Id": nbt.Tag(nbt.TAG_STRING, "minecraft:item_frame")})],
                ),
            )
        doc = nbt.Document("", nbt.Tag(nbt.TAG_COMPOUND, {"Schematic": nbt.Tag(nbt.TAG_COMPOUND, schem)}))
        return bridge._gzip_nbt(doc)

    def test_resync_preserves_lock_and_rejects_busy_or_invalid_lock_before_writing(self) -> None:
        import os
        import subprocess
        import sys
        import build_ticket_bridge as bridge

        bounds = {"minX": 10, "minY": 64, "minZ": 20, "maxX": 12, "maxY": 66, "maxZ": 22}
        responses = {
            "build-tickets/B-TEST01": json.dumps({
                "ticketId": "id", "shortId": "B-TEST01", "worldId": "world", "ownerUuid": "owner",
                "bounds": bounds,
            }).encode(),
            "build-tickets/B-TEST01/source": self._sample_minestom_schem(bounds),
            "build-tickets/server-status": b'{"online":false}',
        }

        def sync():
            return bridge.sync_ticket("B-TEST01", config=bridge.ApiConfig("https://127.0.0.1", "", "", None))[0]

        with patch.dict(os.environ, {"ASTRAL_ARCHITECT_WORK_ROOT": str(self.work_root)}), patch.object(
            bridge, "_request_bytes", side_effect=lambda api, method, path, **kw: (200, responses[path])
        ):
            with patch.object(bridge.schematic, "is_reparse_point", side_effect=lambda path: path == self.work_root):
                with self.assertRaisesRegex(bridge.BridgeError, "Unsafe staging directory"):
                    sync()
                self.assertFalse(bridge.get_work_root().exists())
            ticket = sync()
            lock = bridge.get_work_root() / ".locks" / f"{ticket.name}.lock"
            self.assertEqual(b"\0", lock.read_bytes())
            lock.write_bytes(b"unchanged")
            sync()
            self.assertEqual(b"unchanged", lock.read_bytes())

            candidate = ticket / "candidate.schem"
            candidate.write_bytes(b"local edit")
            # POSIX のレコードロックも競合させるため、別プロセスで保持する。
            holder = (
                "import sys, pathlib\n"
                "from astralarchitect_ticket.schematic import candidate_lock\n"
                "with candidate_lock(pathlib.Path(sys.argv[1])):\n"
                "    print('locked', flush=True)\n"
                "    sys.stdin.readline()\n"
            )
            with subprocess.Popen(
                [sys.executable, "-c", holder, str(ticket)], cwd=bridge.TOOLS_DIR,
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
            ) as process:
                try:
                    self.assertEqual("locked\n", process.stdout.readline())
                    with self.assertRaisesRegex(bridge.BridgeError, "another process"):
                        sync()
                finally:
                    process.communicate(input="release\n", timeout=10)
            self.assertEqual(b"local edit", candidate.read_bytes())
            extra = self.work_root / "linked-lock"
            extra.hardlink_to(lock)
            with self.assertRaisesRegex(bridge.BridgeError, "hard link"):
                sync()
            extra.unlink()
            lock.write_bytes(b"")
            with self.assertRaisesRegex(bridge.BridgeError, "not initialized"):
                sync()
            self.assertEqual(b"", lock.read_bytes())
            self.assertEqual(b"local edit", candidate.read_bytes())

    def test_sync_cli_edit_and_submit_roundtrip_online_and_offline(self) -> None:
        import os
        import subprocess
        import build_ticket_bridge as bridge
        from astralarchitect_ticket import nbt

        bounds = {"minX": 10, "minY": 64, "minZ": 20, "maxX": 12, "maxY": 66, "maxZ": 22}
        raw_source = self._sample_minestom_schem(bounds, include_entity=True)
        uploaded_blobs: list[bytes] = []

        detail_payload = json.dumps({
            "ticketId": "11111111-2222-3333-4444-555555555555",
            "shortId": "B-TEST01",
            "title": "テスト橋",
            "status": "OPEN",
            "worldId": "overworld",
            "bounds": bounds,
            "ownerUuid": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            "ownerMcid": "BuilderOne",
            "latestRevision": 0,
        }).encode("utf-8")

        def fake_request_online(config, method, rel_path, *, body=None, content_type=None, timeout=30.0):
            if method == "GET" and rel_path == "build-tickets/B-TEST01":
                return 200, detail_payload
            if method == "GET" and rel_path == "build-tickets/B-TEST01/source":
                return 200, raw_source
            if method == "GET" and rel_path == "build-tickets/server-status":
                return 200, json.dumps({"online": True, "serverId": "dev"}).encode("utf-8")
            if method == "PUT" and rel_path == "build-tickets/B-TEST01/candidate":
                assert body is not None
                marker = b"Content-Type: application/octet-stream\r\n\r\n"
                start = body.index(marker) + len(marker)
                end = body.rindex(b"\r\n--")
                uploaded_blobs.append(body[start:end])
                return 200, json.dumps({"shortId": "B-TEST01", "latestRevision": 1}).encode("utf-8")
            if method == "POST" and rel_path.startswith("build-tickets/B-TEST01/apply?"):
                return 200, json.dumps({
                    "requestId": "99999999-8888-7777-6666-555555555555",
                    "queued": True,
                    "serverOnline": True,
                    "status": "PENDING",
                    "shortId": "B-TEST01",
                    "revision": 1,
                    "serverId": "dev",
                }).encode("utf-8")
            if method == "GET" and rel_path == "build-tickets/apply-requests/99999999-8888-7777-6666-555555555555":
                return 200, json.dumps({
                    "status": "SUCCEEDED",
                    "changedBlocks": 12,
                    "appliedBlockEntities": 0,
                    "appliedEntities": 1,
                }).encode("utf-8")
            raise AssertionError(f"Unexpected request: {method} {rel_path}")

        dummy_cfg = bridge.ApiConfig("https://127.0.0.1/api", "k", "dk", None)
        with patch.dict(os.environ, {"ASTRAL_ARCHITECT_WORK_ROOT": str(self.work_root)}):
            with patch.object(bridge, "_request_bytes", side_effect=fake_request_online):
                staged_dir, summary = bridge.sync_ticket("b-test01", config=dummy_cfg)
                self.assertEqual("B-TEST01", summary["shortId"])
                self.assertTrue(summary["devServerOnline"])

                # 実際の ticket_cli.py info が正規化済み source/candidate をエラーなく読めることを検証
                cli_cmd = wrapper.build_invocation(["--ticket-id", "B-TEST01", "--", "info"])
                proc = subprocess.run(cli_cmd, capture_output=True, text=True, check=False)
                self.assertEqual(0, proc.returncode, msg=proc.stderr)
                info_json = json.loads(proc.stdout)
                self.assertTrue(info_json["ok"])
                self.assertEqual(27, info_json["bounds"]["volume"])

                edit = wrapper.build_invocation(["--ticket-id", "B-TEST01", "--", "apply-ops",
                                                 "--ops", "-", "--expect-candidate-sha256",
                                                 info_json["hashes"]["candidateSha256"]])
                operation = json.dumps({"op": "set", "x": 11, "y": 65, "z": 21, "block": "minecraft:andesite"})
                result = subprocess.run(edit, input=operation, capture_output=True, text=True, check=False)
                self.assertEqual(0, result.returncode, msg=result.stdout + result.stderr)
                self.assertEqual(1, json.loads(result.stdout)["changedBlockCount"])

                # オンライン時の submit → 自動反映 SUCCEEDED & Offset/Entities 復元検証
                submit_res = bridge.submit_ticket("B-TEST01", note="AI初案", config=dummy_cfg)
                self.assertTrue(submit_res["applied"])
                self.assertEqual(1, submit_res["revision"])
                self.assertEqual(12, submit_res["changedBlocks"])
                self.assertEqual(1, len(uploaded_blobs))
                restored_doc = bridge._gunzip_nbt(uploaded_blobs[0])
                schem = bridge._schematic_compound(restored_doc)
                self.assertEqual([10, 64, 20], schem["Offset"].value)
                self.assertIn("Entities", schem)

            # dev サーバー停止中の submit → 候補のみ保存し applied=False を返す
            def fake_request_offline(config, method, rel_path, *, body=None, content_type=None, timeout=30.0):
                if method == "PUT" and rel_path == "build-tickets/B-TEST01/candidate":
                    return 200, json.dumps({"shortId": "B-TEST01", "latestRevision": 2}).encode("utf-8")
                if method == "POST" and rel_path.startswith("build-tickets/B-TEST01/apply?"):
                    return 200, json.dumps({
                        "requestId": None,
                        "queued": False,
                        "serverOnline": False,
                        "status": "SERVER_OFFLINE",
                        "shortId": "B-TEST01",
                        "revision": 2,
                    }).encode("utf-8")
                raise AssertionError(f"Unexpected offline request: {method} {rel_path}")

            with patch.object(bridge, "_request_bytes", side_effect=fake_request_offline):
                offline_res = bridge.submit_ticket("B-TEST01", note="AI修正案", config=dummy_cfg)
                self.assertFalse(offline_res["applied"])
                self.assertFalse(offline_res["devServerOnline"])
                self.assertEqual("SERVER_OFFLINE", offline_res["applyStatus"])
                self.assertEqual(2, offline_res["revision"])


if __name__ == "__main__":
    unittest.main()
