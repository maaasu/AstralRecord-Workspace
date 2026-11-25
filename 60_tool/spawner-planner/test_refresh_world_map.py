import json
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib
from argparse import Namespace
from contextlib import contextmanager
from pathlib import Path
from unittest.mock import patch

from refresh_world_map import SCAN_ERROR_FILENAME, publish, sha256
from test_terrain_detail import chunk_nbt


class RefreshWorldMapTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.filebase = self.root / "filebase"
        (self.filebase / "60.features.world").mkdir(parents=True)

    def fixture(self, world_id):
        (self.filebase / "60.features.world" / f"{world_id}.yml").write_text(
            f"id: {world_id}\ndisplayName: Test World\nspawnLocation: {{x: 3, y: 72, z: 7}}\n"
            "adventureGuide: {recommendedLevelMin: 15}\n", encoding="utf-8"
        )
        snapshot = self.root / f"snapshot-{world_id}"
        copied_world = snapshot / world_id
        region = copied_world / "region"
        region.mkdir(parents=True)
        payload = zlib.compress(chunk_nbt())
        chunk = struct.pack(">i", len(payload) + 1) + b"\x02" + payload
        header = b"\x00\x00\x02\x01" + bytes(8188)
        (region / "r.0.0.mca").write_bytes(header + chunk.ljust(4096, b"\x00"))
        analysis = snapshot / "analysis"
        analysis.mkdir()
        (analysis / "snapshot-receipt.json").write_text(json.dumps({
            "sourceServer": str(self.root / "dev"),
            "targetWorld": str(copied_world),
        }), encoding="utf-8")
        terrain = analysis / "continent-terrain.json"
        terrain.write_text(json.dumps({
            "schemaVersion": 2, "world": world_id, "capturedAt": "2026-11-07T00:00:00Z",
            "minX": 0, "minZ": 0, "width": 32, "height": 16, "cellSize": 16,
            "cells": [{"x": 0, "z": 0, "status": "ok", "safeCount": 0},
                      {"x": 16, "z": 0, "status": "absent"}],
        }), encoding="utf-8")
        cache = self.root / "cache"
        args = Namespace(world_id=world_id, filebase=self.filebase, snapshot_root=snapshot,
                         cache_root=cache, policy=None, terrain_only=False, java="java", scan_timeout_seconds=3600)
        return args, terrain, cache / "worlds" / world_id

    def test_publishes_complete_world_specific_generations_and_reuses_identical_export(self):
        for world_id in ("verdia", "skyhaven_isle"):
            args, terrain, world_cache = self.fixture(world_id)
            publish(args)
            revision = (world_cache / "current.txt").read_text().strip()
            self.assertRegex(revision, r"^[a-f0-9]{64}$")
            output = world_cache / revision
            self.assertEqual({file.name for file in output.iterdir()}, {
                "manifest.json", "cells.json", "regions.json", "terrain-detail.json", "terrain-detail.png",
            })
            manifest = json.loads((output / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["spawn"], {"x": 3, "y": 72, "z": 7})
            self.assertEqual(manifest["mode"], "terrain-only")
            self.assertEqual(manifest["radiusOptions"], [])
            self.assertEqual(manifest["files"]["proposals"], {})
            for name in ("manifest", "cells", "regions"):
                document = json.loads((output / f"{name}.json").read_text(encoding="utf-8"))
                self.assertEqual(document["exportRevision"], revision)
                self.assertEqual(document["worldId"], world_id)
                self.assertEqual(document["terrainFingerprint"], sha256(terrain))
            publish(args)
            self.assertEqual({entry.name for entry in world_cache.iterdir()}, {"current.txt", revision})

    def test_failed_refresh_keeps_previous_generation(self):
        args, terrain, world_cache = self.fixture("eriva_supercontinent")
        args.terrain_only = True
        publish(args)
        pointer = world_cache / "current.txt"
        revision = pointer.read_text().strip()
        terrain.write_text('{"schemaVersion": 2, "world": "wrong_world"}', encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "selected world"):
            publish(args)
        self.assertEqual(pointer.read_text().strip(), revision)
        self.assertEqual({entry.name for entry in world_cache.iterdir()}, {"current.txt", revision})

    def prepare_scan(self, args, terrain):
        snapshot = args.snapshot_root
        scanner = snapshot / "plugins" / "region-terrain-scanner.jar"
        scanner.parent.mkdir()
        scanner.write_bytes(b"fixture scanner")
        receipt = terrain.parent / "snapshot-receipt.json"
        details = json.loads(receipt.read_text(encoding="utf-8"))
        receipt.write_text(json.dumps({**details, "scannerSha256": sha256(scanner), "scanMode": "continent"}),
                           encoding="utf-8")
        (snapshot / "server.properties").write_text(f"server-ip=127.0.0.1\nlevel-name={args.world_id}\n", encoding="utf-8")
        original = terrain.read_text(encoding="utf-8")
        terrain.unlink()
        (snapshot / "logs").mkdir()
        args.java = sys.executable
        args.scan_timeout_seconds = 2
        return original

    @contextmanager
    def fake_scanner(self, args, source):
        popen = subprocess.Popen
        launched = []

        def launch(command, **options):
            self.assertEqual(command[-3:], ["-jar", "server.jar", "nogui"])
            self.assertEqual(options["cwd"], args.snapshot_root)
            child = popen([sys.executable, "-c", source], **options)
            self.addCleanup(child.wait)
            self.addCleanup(child.kill)
            launched.append(child)
            return child

        with (patch("refresh_world_map.subprocess.Popen", side_effect=launch),
              patch("refresh_world_map.SCAN_POLL_SECONDS", 0.02),
              patch("refresh_world_map.SCAN_SHUTDOWN_GRACE_SECONDS", 0.05)):
            yield launched

    def test_exited_scan_reports_marker_and_keeps_previous_generation(self):
        args, terrain, world_cache = self.fixture("verdia")
        publish(args)
        pointer = world_cache / "current.txt"
        previous = pointer.read_bytes()
        previous_files = {item.name for item in world_cache.iterdir()}
        self.prepare_scan(args, terrain)
        marker = f"analysis/{SCAN_ERROR_FILENAME}"
        reason = (r"Terrain scanner could not start: java.io.IOException: "
                  r"Truncated MCA location header (1/4096 bytes): C:\snapshot\r.-1.1.mca")
        child_code = f"from pathlib import Path; Path({marker!r}).write_text({reason!r}, encoding='utf-8')"

        with self.fake_scanner(args, child_code), self.assertRaisesRegex(ValueError, r"ヘッダー.*1/4096 バイト.*r\.-1\.1\.mca"):
            publish(args)

        self.assertEqual(pointer.read_bytes(), previous)
        self.assertEqual({item.name for item in world_cache.iterdir()}, previous_files)
        self.assertTrue((terrain.parent / SCAN_ERROR_FILENAME).is_file())
        self.assertFalse(terrain.with_name(".scan.lock").exists())

    def test_failed_scan_ends_owned_server_when_it_remains_running(self):
        log_prefix = "[23:41:13] [Server thread/ERROR]: [RegionTerrainScanner] "
        for world, output, error_file_contents, expected_reason in (
            ("verdia", f"analysis/{SCAN_ERROR_FILENAME}", "明示的な解析エラー", "明示的な解析エラー"),
            ("skyhaven_isle", "logs/latest.log",
             log_prefix + "Terrain scan aborted; existing output retained: test scan failure\n", "test scan failure"),
            ("midgard_greenfields", "logs/latest.log",
             log_prefix + "Terrain scan failed at chunk -3,4: test chunk failure\n", "test chunk failure"),
        ):
            with self.subTest(output=output):
                args, terrain, world_cache = self.fixture(world)
                self.prepare_scan(args, terrain)
                if output == "logs/latest.log":
                    (args.snapshot_root / output).write_text("previous log; " * 40, encoding="utf-8")
                child_code = (
                    "from pathlib import Path; import time; "
                    f"Path({output!r}).write_text({error_file_contents!r}, encoding='utf-8'); "
                    "time.sleep(60)"
                )
                with self.fake_scanner(args, child_code) as launched:
                    with self.assertRaisesRegex(ValueError, f"地形解析に失敗しました.*{expected_reason}"):
                        publish(args)
                self.assertEqual(len(launched), 1)
                self.assertNotEqual(launched[0].poll(), 0)
                self.assertIsNotNone(launched[0].returncode)
                self.assertFalse(terrain.with_name(".scan.lock").exists())
                self.assertFalse(world_cache.exists())

    def test_scan_ignores_stale_marker_and_preexisting_legacy_log(self):
        args, terrain, world_cache = self.fixture("verdia")
        original = self.prepare_scan(args, terrain)
        marker = terrain.parent / SCAN_ERROR_FILENAME
        marker.write_text("error from the previous attempt", encoding="utf-8")
        previous_log = "[23:41:13] [Server thread/ERROR]: [RegionTerrainScanner] Terrain scanner could not start: stale\n"
        (args.snapshot_root / "logs" / "latest.log").write_text(previous_log, encoding="utf-8")
        child_code = (
            "from pathlib import Path\nimport time\n"
            "with open('logs/latest.log', 'a', encoding='utf-8') as log:\n    log.write('unrelated line\\n')\n"
            f"time.sleep(0.1); Path('analysis/{terrain.name}').write_text({original!r}, encoding='utf-8')"
        )
        with self.fake_scanner(args, child_code):
            publish(args)
        self.assertTrue((world_cache / "current.txt").is_file())
        self.assertFalse(marker.exists())
        self.assertFalse(terrain.with_name(".scan.lock").exists())

    def test_scan_failure_discards_new_terrain_and_the_next_attempt_scans_again(self):
        args, terrain, world_cache = self.fixture("verdia")
        publish(args)
        pointer = world_cache / "current.txt"
        previous = pointer.read_bytes()
        terrain_json = self.prepare_scan(args, terrain)
        new_terrain = terrain_json.replace("2026-11-07", "2026-11-08")
        failure = (
            f"from pathlib import Path; Path('analysis/{terrain.name}').write_text({new_terrain!r}, encoding='utf-8'); "
            f"Path('analysis/{SCAN_ERROR_FILENAME}').write_text('failed after writing terrain', encoding='utf-8')"
        )
        with self.fake_scanner(args, failure), self.assertRaisesRegex(ValueError, "failed after writing terrain"):
            publish(args)
        self.assertFalse(terrain.exists())
        self.assertFalse(terrain.with_name(".scan.lock").exists())
        self.assertEqual(pointer.read_bytes(), previous)
        self.assertEqual({item.name for item in world_cache.iterdir()}, {"current.txt", previous.decode("ascii").strip()})

        retry = f"from pathlib import Path; Path('analysis/{terrain.name}').write_text({new_terrain!r}, encoding='utf-8')"
        with self.fake_scanner(args, retry) as launched:
            publish(args)
        self.assertEqual(len(launched), 1)
        self.assertNotEqual(pointer.read_bytes(), previous)

    def test_timed_out_scan_reaps_owned_process_and_releases_lock(self):
        args, terrain, _ = self.fixture("verdia")
        self.prepare_scan(args, terrain)
        args.scan_timeout_seconds = 0.2
        with self.fake_scanner(args, "import time; time.sleep(60)") as launched:
            with self.assertRaisesRegex(ValueError, "制限時間"):
                publish(args)
        self.assertIsNotNone(launched[0].returncode)
        self.assertFalse(terrain.with_name(".scan.lock").exists())

    def test_legacy_receipt_rejects_publishing_inside_source_server(self):
        args, terrain, _ = self.fixture("verdia")
        source_server = self.root / "dev"
        (terrain.parent / "snapshot-receipt.json").write_text(json.dumps({
            "sourceWorld": str(source_server / "plugins" / "AstralRecord" / "worlds" / "verdia"),
            "targetWorld": str(args.snapshot_root / "verdia"),
        }), encoding="utf-8")
        args.cache_root = source_server / "map-cache"
        with self.assertRaisesRegex(ValueError, "Cache must be separate"):
            publish(args)
        self.assertFalse(source_server.exists())

    def test_invalid_policy_radii_keep_previous_generation(self):
        args, _, world_cache = self.fixture("verdia")
        publish(args)
        pointer = world_cache / "current.txt"
        revision = pointer.read_text().strip()
        args.policy = self.root / "policy.json"
        policy = {
            "schemaVersion": 1, "worldId": "verdia", "minSafeColumns": 128, "spawnSafeRadius": 48,
            "fieldSpawnerIds": {"grass": [], "forest": []},
            "draftEnemyIds": {"grass": [], "forest": [], "snow": [], "dry": []},
            "distanceBands": [{"maxDistance": None, "level": 15, "name": "test"}],
        }
        for radii in ([], [16], [64, 64], [32.0]):
            with self.subTest(radii=radii):
                args.policy.write_text(json.dumps({**policy, "radii": radii}), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "distinct radii"):
                    publish(args)
                self.assertEqual(pointer.read_text().strip(), revision)
                self.assertEqual({entry.name for entry in world_cache.iterdir()}, {"current.txt", revision})

    def test_manifest_over_editor_limit_keeps_previous_generation(self):
        args, _, world_cache = self.fixture("verdia")
        publish(args)
        pointer = world_cache / "current.txt"
        revision = pointer.read_text().strip()
        world = self.filebase / "60.features.world" / "verdia.yml"
        world.write_text(world.read_text().replace("Test World", "X" * (1024 * 1024)), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "manifest exceeds the editor's 1 MiB limit"):
            publish(args)
        self.assertEqual(pointer.read_text().strip(), revision)
        self.assertEqual({entry.name for entry in world_cache.iterdir()}, {"current.txt", revision})

    def symlink(self, link, target, directory=False):
        try:
            link.symlink_to(target, target_is_directory=directory)
        except (OSError, NotImplementedError) as error:
            self.skipTest(f"Symlinks are unavailable: {error}")

    def test_linked_snapshot_ancestor_or_child_is_rejected_before_publication(self):
        args, _, world_cache = self.fixture("verdia")
        actual_root = args.snapshot_root
        linked_parent = self.root / "linked-parent"
        self.symlink(linked_parent, self.root, directory=True)
        args.snapshot_root = linked_parent / actual_root.name
        with self.assertRaisesRegex(ValueError, "Linked path is not supported"):
            publish(args)
        args.snapshot_root = actual_root
        external = self.root / "external-analysis"
        (actual_root / "analysis").rename(external)
        self.symlink(actual_root / "analysis", external, directory=True)
        with self.assertRaisesRegex(ValueError, "Linked path is not supported"):
            publish(args)
        self.assertFalse(world_cache.exists())

    def test_identical_linked_file_in_existing_revision_is_rejected(self):
        args, terrain, world_cache = self.fixture("verdia")
        publish(args)
        pointer = world_cache / "current.txt"
        previous = pointer.read_text().strip()
        original = terrain.read_text(encoding="utf-8")
        terrain.write_text(original.replace("2026-11-07", "2026-11-08"), encoding="utf-8")
        publish(args)
        current = pointer.read_text().strip()
        terrain.write_text(original, encoding="utf-8")
        cells = world_cache / previous / "cells.json"
        external = self.root / "external-cells.json"
        cells.rename(external)
        self.symlink(cells, external)
        with self.assertRaisesRegex(ValueError, "Linked path is not supported"):
            publish(args)
        self.assertEqual(pointer.read_text().strip(), current)


if __name__ == "__main__":
    unittest.main()
