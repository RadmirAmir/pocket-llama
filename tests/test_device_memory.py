"""Disposable device responses only. Never use the developer's ADB connection."""
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import device_memory as probe  # noqa: E402


PACKAGE = "dev.pocketllama.preview.mobile171"
PROCESSES = " PID   UID\n   1     0\n 432 10234\n 433 10234\n 434 10445\n"


class Phone:
    def __init__(self, before=PROCESSES, after=PROCESSES):
        self.batches = iter([before, after])
        self.requests = []
        self.values = {
            432: "** MEMINFO in pid 432 [private] **\n TOTAL PSS: 45330   TOTAL RSS: 70001",
            433: "** MEMINFO in pid 433 [private] **\n TOTAL: 20345   TOTAL SWAP PSS: 30",
        }

    def __call__(self, *args):
        self.requests.append(args)
        if args[0] == "am":
            return "0"
        if args[0] == "pm":
            return ("package:dev.pocketllama versionCode:1 uid:10010\n"
                    f"package:{PACKAGE}.sibling versionCode:72 uid:10239\n"
                    f"package:{PACKAGE} versionCode:45 uid:10234")
        if args[0] == "ps":
            return next(self.batches)
        if args[:2] == ("dumpsys", "meminfo"):
            return self.values[int(args[-1])]
        if args[:2] == ("dumpsys", "thermalservice"):
            return "Thermal Status: 2\nmValue=45\nprivate"
        if args[0] == "cat":
            return "MemTotal: 7012345 kB\nMemFree: 12 kB\nMemAvailable:   4433021 kB"
        if args[0] == "getprop":
            return {"ro.build.version.sdk": "36", "ro.boot.qemu": "1",
                    "ro.product.cpu.abi": "arm64-v8a", "ro.product.model": "Sample A",
                    "ro.board.platform": "test-board"}.get(args[1], "")
        if args[0] == "getconf":
            return "16384"
        raise AssertionError("unexpected shell command")


class DeviceMemory(unittest.TestCase):
    def test_totals_only_and_selected_uid(self):
        phone = Phone()
        with patch.object(probe, "shell", side_effect=phone):
            result = probe.report(PACKAGE)
        self.assertEqual(result["maxObservedPssKiB"], 65675)
        self.assertEqual(result["validSamples"], 1)
        sample, = result["samples"]
        self.assertEqual(sample["processCount"], 2)
        self.assertEqual(sample["thermalStatus"], 2)
        self.assertEqual(sample["availableKiB"], 4433021)
        self.assertEqual(result["device"]["pageBytes"], 16384)
        self.assertEqual(result["device"]["chip"], "test-board")
        self.assertEqual(result["device"]["versionCode"], 45)
        self.assertTrue(result["device"]["emulatorFlag"])
        for term in ("private", "10234", "sibling", "serial"):
            self.assertNotIn(term, json.dumps(result))
        self.assertNotIn(("dumpsys", "meminfo", "-s", "434"), phone.requests)

    def test_missing_worker_cannot_lower_the_peak(self):
        for phone, state in [
            (Phone(after=PROCESSES.replace(" 433 ", " 435 ")), "process-change"),
            (Phone(before="PID UID\n1 0\n"), "no-process"),
            (Phone(), "incomplete"),
        ]:
            phone.values[433] = "No process"
            with patch.object(probe, "shell", side_effect=phone):
                result = probe.report(PACKAGE)
            self.assertIsNone(result["maxObservedPssKiB"])
            self.assertIsNone(result["samples"][0]["appPssKiB"])
            self.assertEqual(result["samples"][0]["state"], state)
            self.assertEqual(result["validSamples"], 0)

    def test_no_unrelated_dump_values(self):
        self.assertIsNone(probe.read_pss("TOTAL PSS: 1234", 7))
        self.assertIsNone(probe.read_pss("MEMINFO in pid 8\n TOTAL: 1234", 7))
        self.assertIsNone(probe.read_pss("MEMINFO in pid 7\n TOTAL RSS: 6144", 7))
        self.assertIsNone(probe.read_pss("MEMINFO in pid 7\n TOTAL SWAP PSS: 900", 7))
        with patch.object(probe, "shell", return_value="permission denied"):
            with self.assertRaises(probe.ProbeUnavailable):
                probe.processes(10234)

    def test_package_and_android_user_boundaries(self):
        with patch.object(probe, "shell") as run:
            for bad in ("third.party", "dev.pocketllama.other;date", PACKAGE + "\n", "-x"):
                with self.assertRaises(probe.ProbeUnavailable):
                    probe.identity(bad)
            run.assert_not_called()
        for listing in (f"package:{PACKAGE} versionCode:45 uid:10234",
                        f"package:{PACKAGE}.test versionCode:45 uid:1010234",
                        f"package:{PACKAGE} versionCode:45 uid:1001000"):
            with patch.object(probe, "shell", side_effect=["10", listing]):
                with self.assertRaises(probe.ProbeUnavailable):
                    probe.identity(PACKAGE)
        with patch.object(probe, "shell", side_effect=[
            "10", f"package:{PACKAGE} uid:1010234 versionCode:45"
        ]):
            self.assertEqual(probe.identity(PACKAGE), (1010234, 45))

    def test_private_adb_failure(self):
        with patch.object(probe.subprocess, "check_output", side_effect=OSError("private address")):
            with self.assertRaises(probe.ProbeUnavailable) as ctx:
                probe.shell("getprop", "ro.product.model")
            self.assertNotIn("private", str(ctx.exception))
            self.assertEqual(probe.optional("dumpsys", "thermalservice"), "")

    def test_multi_sample_report(self):
        phone = Phone()
        phone.batches = iter([PROCESSES] * 4)
        with patch.object(probe, "shell", side_effect=phone), \
                patch.object(probe.time, "monotonic", side_effect=[0, 0, 1, 5, 6]), \
                patch.object(probe.time, "sleep") as sleep:
            report = probe.report(PACKAGE, 8, 5)
        self.assertEqual([r["atMs"] for r in report["samples"]], [0, 5000])
        self.assertEqual(report["validSamples"], 2)
        sleep.assert_called_once_with(4)


if __name__ == "__main__":
    unittest.main()
