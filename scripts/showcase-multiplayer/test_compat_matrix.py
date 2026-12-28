"""Offline regression cases for the formal release boundary."""
from hashlib import sha256
from pathlib import Path
import json
import tempfile
import unittest
import zipfile

from compat_matrix import matrix, require_supported


def candidate(jar, side, version):
    metadata = {"id": "openysm_showcase_" + side, "version": version + "+mc26.2"}
    with zipfile.ZipFile(jar, "w") as archive:
        archive.writestr("fabric.mod.json", json.dumps(metadata))


class MatrixTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.client = self.root / "candidate-client.jar"
        self.server = self.root / "candidate-server.jar"
        candidate(self.client, "client", "1.2.6")
        candidate(self.server, "server", "1.2.6")
        self.formal = {"client": {}, "server": {}}

    def cases(self, *tags):
        return matrix(self.client, self.server, self.formal, tags, self.root)

    def publish(self, side, version, *, embedded=None):
        folder = self.root / f"showcase-{side}-{version}"
        folder.mkdir()
        suffix = "-linux-x64" if side == "server" else ""
        jar = folder / f"openysm-showcase-{side}-fabric-{version}+mc26.2{suffix}.jar"
        candidate(jar, side, embedded or version)
        manifest = f"{sha256(jar.read_bytes()).hexdigest()}  {jar.name}\n".encode()
        (folder / "SHA256SUMS").write_bytes(manifest)
        self.formal[side][version] = sha256(manifest).hexdigest()
        return jar

    def test_storage_floor_excludes_older_writers_on_both_sides(self):
        for side, jar in (("client", self.client), ("server", self.server)):
            for version in ("1.2.5", "1.2.6", "1.2.10"):
                with self.subTest(side=side, version=version):
                    candidate(jar, side, version)
                    if version == "1.2.5":
                        with self.assertRaisesRegex(ValueError, "1.2.6 or later"):
                            require_supported(jar, side)
                        with self.assertRaisesRegex(ValueError, "1.2.6 or later"):
                            self.cases()
                    else:
                        require_supported(jar, side)

    def test_candidate_metadata_is_checked_before_launch(self):
        candidate(self.client, "server", "1.2.6")
        with self.assertRaisesRegex(ValueError, "Incorrect Showcase client"):
            self.cases()
        self.client.write_bytes(b"partial")
        with self.assertRaisesRegex(ValueError, "Invalid client distribution"):
            self.cases()

    def test_before_first_publication(self):
        self.assertEqual(self.cases("showcase-client-1.2.5", "showcase-server-1.2.6-rc.1",
                                    "showcase-client-1.2.7-dev.1", "showcase-1.2.0"),
                         [("current", self.client, self.server)])

    def test_independent_cumulative_sides(self):
        client6 = self.publish("client", "1.2.6")
        client10 = self.publish("client", "1.2.10")
        client7 = self.publish("client", "1.2.7")
        server6 = self.publish("server", "1.2.6")
        server8 = self.publish("server", "1.2.8")
        self.assertEqual(self.cases("showcase-client-1.2.7"), [
            ("current", self.client, self.server),
            ("client-1.2.6", client6, self.server),
            ("client-1.2.7", client7, self.server),
            ("client-1.2.10", client10, self.server),
            ("server-1.2.6", self.client, server6),
            ("server-1.2.8", self.client, server8),
        ])
        with self.assertRaisesRegex(ValueError, "publication status"):
            self.cases("showcase-server-1.2.7")

    def test_missing_baseline_or_wrong_version(self):
        self.publish("client", "1.2.9")
        with self.assertRaisesRegex(ValueError, "baseline"):
            self.cases()
        self.publish("client", "1.2.6")
        self.publish("client", "1.2.5")
        with self.assertRaisesRegex(ValueError, "Pre-baseline"):
            self.cases()
        del self.formal["client"]["1.2.5"]
        self.publish("client", "1.2.7-rc.1")
        with self.assertRaisesRegex(ValueError, "formal release"):
            self.cases()

    def test_archive_required_and_pinned(self):
        path = self.publish("server", "1.2.6")
        path.unlink()
        with self.assertRaises(FileNotFoundError):
            self.cases()
        path.write_bytes(b"modified")
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.cases()
        (path.parent / "SHA256SUMS").write_text(f"{sha256(b'modified').hexdigest()}  {path.name}\n")
        with self.assertRaisesRegex(ValueError, "manifest"):
            self.cases()

    def test_pinned_release_must_actually_contain_the_claimed_version(self):
        self.publish("client", "1.2.6", embedded="1.2.5")
        with self.assertRaisesRegex(ValueError, "1.2.6 or later"):
            self.cases()
        self.formal["client"].clear()
        self.publish("server", "1.2.6", embedded="1.2.7")
        with self.assertRaisesRegex(ValueError, "Release metadata mismatch"):
            self.cases()


if __name__ == "__main__":
    unittest.main()
