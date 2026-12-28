"""Stamps of the Android antenna, computed without the modules Python for Android lacks.

Needs rns 1.6.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_android_stamps.py
"""
from pathlib import Path
import subprocess
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
ANDROID_PYTHON = ROOT / "overlay/android/python"

# In its own process: _posixshmem comes from the app's sources or not at all, as on a phone.
# Python 3.13.16 imports resource_tracker before it forks. The Python that runs this test may
# not, so the script imports it.
SCRIPT = """
import importlib.machinery
import sys

class LikeAndroid:
    @staticmethod
    def find_spec(name, path=None, target=None):
        if name != "_posixshmem":
            return None
        spec = importlib.machinery.PathFinder.find_spec(name, [sys.argv[1]])
        if spec is None:
            raise ModuleNotFoundError(f"No module named {name!r}", name=name)
        return spec

sys.meta_path.insert(0, LikeAndroid)

import multiprocessing.resource_tracker
import RNS.Stamps as stamps

COST = 10  # From 8 on, Reticulum uses every core, as for the real announce.
message_id = bytes(32)
workblock = stamps.stamp_workblock(message_id, expand_rounds=2)
stamp, rounds = stamps.job_android(stamps.cost_to_fp(COST), workblock, message_id, stamps.STAMP_SIZE)
assert stamps.stamp_value(workblock, stamp) >= COST
assert not multiprocessing.active_children()
print("stamp computed")
"""


class AndroidStamps(unittest.TestCase):
    def compute(self, sources):
        return subprocess.run([sys.executable, "-B", "-c", SCRIPT, str(sources)],
                              capture_output=True, text=True, timeout=120)

    def test_a_stamp_is_computed_with_the_modules_of_the_app(self):
        result = self.compute(ANDROID_PYTHON)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("stamp computed", result.stdout)

    def test_the_missing_module_is_noticed(self):
        result = self.compute(ROOT / "tests")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("No module named '_posixshmem'", result.stderr)


if __name__ == "__main__":
    unittest.main()
