"""Regression checks for live capture using synthetic pg_restore and docker output."""

import hashlib
import importlib.util
import io
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import MagicMock, patch


spec = importlib.util.spec_from_file_location("capture_live", Path(__file__).with_name("capture-live-files.py"))
live = importlib.util.module_from_spec(spec)
spec.loader.exec_module(live)
content = b"original file\x00"
metadata = (len(content), hashlib.sha256(content).hexdigest())


def archive(items):
    stream = io.BytesIO()
    with tarfile.open(fileobj=stream, mode="w") as writer:
        for name, data in items:
            item = tarfile.TarInfo(name)
            item.size = len(data)
            writer.addfile(item, io.BytesIO(data))
    return stream.getvalue()


def process(data, exit_code=0):
    proc = MagicMock()
    proc.__enter__.return_value = proc
    proc.stdout = io.BytesIO(data)
    proc.wait.return_value = exit_code
    return patch.object(live.subprocess, "Popen", return_value=proc)


class LiveCaptureTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.output = Path(folder.name) / "files.tar"

    def capture(self, items, expected, exit_code=0):
        with process(archive(items), exit_code):
            live.capture("app", "/files", self.output, expected)

    def test_snapshot_excludes_later_upload(self):
        self.capture([("./later", b"new"), ("./first", content)], {"first": metadata})
        with tarfile.open(self.output) as result:
            self.assertEqual(result.getnames(), ["./first"])
            self.assertEqual(result.extractfile("./first").read(), content)

    def test_missing_snapshot_file(self):
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.capture([], {"first": metadata})

    def test_changed_bytes_of_same_length(self):
        with self.assertRaisesRegex(ValueError, "mismatch"):
            self.capture([("first", content[::-1])], {"first": metadata})

    def test_imports_preserve_staging(self):
        self.capture([("./import.xlsx", content)], None)
        with tarfile.open(self.output) as result:
            self.assertEqual(result.extractfile("./import.xlsx").read(), content)

    def test_docker_failure(self):
        with self.assertRaises(RuntimeError):
            self.capture([], {}, 1)

    def test_path_traversal(self):
        with self.assertRaisesRegex(ValueError, "Unsafe"):
            self.capture([("../file", content)], None)

    def test_duplicate_path(self):
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            self.capture([("x", content), ("./x", content)], {"x": metadata})

    def test_import_status(self):
        for status in (b"PENDING", b"RUNNING", b"UNKNOWN", b"FAILED", b"COMPLETED", b"CANCELLED"):
            data = b"COPY public.import_jobs (status) FROM stdin;\n" + status + b"\n\\.\n"
            with self.subTest(status=status), process(data):
                if status in (b"PENDING", b"RUNNING", b"UNKNOWN"):
                    with self.assertRaisesRegex(ValueError, "unfinished"):
                        live.manifest("pg_restore", "db.dump", "import_jobs")
                else:
                    self.assertEqual(live.manifest("pg_restore", "db.dump", "import_jobs"), {})

    def test_metadata_and_legacy_null_hash(self):
        for digest in (metadata[1].encode(), b"\\N"):
            data = (b"COPY public.attachments (storage_key, size_bytes, sha256) FROM stdin;\n"
                    + b"x\t" + str(metadata[0]).encode() + b"\t" + digest + b"\n\\.\n")
            with self.subTest(digest=digest), process(data):
                if digest == b"\\N":
                    with self.assertRaisesRegex(ValueError, "Unverifiable"):
                        live.manifest("pg_restore", "db.dump", "attachments")
                else:
                    self.assertEqual(live.manifest("pg_restore", "db.dump", "attachments"), {"x": metadata})

    def test_interrupted_copy(self):
        with self.assertRaisesRegex(ValueError, "incomplete"):
            list(live.snapshot_rows([b"COPY public.import_jobs (status) FROM stdin;\n"], "import_jobs"))


if __name__ == "__main__":
    unittest.main()
