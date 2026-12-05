"""Capture files for an existing LogSheet custom-format dump in a private staging directory."""

import argparse
import hashlib
from pathlib import Path, PurePosixPath
import re
import subprocess
import tarfile


def snapshot_rows(lines, table):
    # pg_restore emits COPY text for these tables from our plain pg_dump -Fc.
    # Tabs/newlines in data are COPY-escaped. Only generated keys, sizes, digests
    # and enum values are consumed. Reject an unfamiliar dump representation.
    prefix = f"COPY public.{table} (".encode()
    suffix = b") FROM stdin;"
    columns = None
    complete = False
    for raw in lines:
        line = raw.rstrip(b"\r\n")
        if columns is None:
            if line.startswith(prefix) and line.endswith(suffix):
                if complete:
                    raise ValueError(f"duplicate COPY for {table}")
                columns = line[len(prefix):-len(suffix)].decode("ascii").split(", ")
        elif line == b"\\.":
            complete = True
            columns = None
        else:
            yield dict(zip(columns, line.split(b"\t"), strict=True))
    if not complete or columns is not None:
        raise ValueError(f"incomplete COPY for {table}")


def manifest(restore, dump, table):
    result = {}
    cmd = [restore, "--data-only", "--schema=public", "--table=" + table, "--file=-", str(dump)]
    with subprocess.Popen(cmd, stdout=subprocess.PIPE) as proc:
        try:
            for row in snapshot_rows(proc.stdout, table):
                if table == "import_jobs":
                    if row["status"] not in (b"COMPLETED", b"CANCELLED", b"FAILED"):
                        raise ValueError("Dump contains unfinished import work. Retry with a fresh dump.")
                    continue
                key = row["storage_key"].decode("utf-8")
                digest = row["sha256"].decode("ascii").lower()
                if (key in result or not re.fullmatch(r"[0-9a-f]{64}", digest)
                        or "\\" in key or PurePosixPath(key).is_absolute() or ".." in PurePosixPath(key).parts):
                    raise ValueError(f"Unverifiable storage metadata in {table}: {key!r}")
                result[key] = (int(row["size_bytes"]), digest)
        finally:
            proc.stdout.close()
        if proc.wait():
            raise RuntimeError(f"pg_restore could not read {table}")
    return result


def capture(container, directory, output, expected):
    # A pipe owned by Python preserves binary bytes on Windows PowerShell 5.1.
    cmd = ["docker", "exec", container, "tar", "-cf", "-", "-C", directory, "."]
    seen = set()
    with subprocess.Popen(cmd, stdout=subprocess.PIPE) as proc:
        try:
            with tarfile.open(fileobj=proc.stdout, mode="r|") as src, tarfile.open(output, "x") as dest:
                for item in src:
                    path = PurePosixPath(item.name)
                    if path.is_absolute() or ".." in path.parts or "\\" in item.name or ":" in item.name:
                        raise ValueError("Unsafe archive path")
                    if item.isdir():
                        continue
                    if not item.isfile():
                        raise ValueError("Unexpected non-regular file in storage")
                    key = path.as_posix()
                    if expected is not None and key not in expected:
                        continue
                    if key in seen:
                        raise ValueError(f"Duplicate archive member: {key!r}")
                    seen.add(key)
                    dest.addfile(item, src.extractfile(item))
            # Some tar implementations pad the stream beyond the end marker.
            while proc.stdout.read(65536):
                pass
        finally:
            proc.stdout.close()
        if proc.wait():
            raise RuntimeError(f"docker exec tar failed for {directory}")
    if expected is None:
        return
    if seen != expected.keys():
        raise ValueError(f"Missing {len(expected.keys() - seen)} referenced files in {directory}")
    with tarfile.open(output, "r|") as saved:
        for item in saved:
            size, digest = expected[PurePosixPath(item.name).as_posix()]
            with saved.extractfile(item) as data:
                actual = hashlib.sha256()
                while chunk := data.read(1024 * 1024):
                    actual.update(chunk)
                if item.size != size or actual.hexdigest() != digest:
                    raise ValueError(f"Content mismatch for {item.name!r}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("pg_restore", "run", "container", "attachments", "imports", "guides"):
        parser.add_argument(name)
    args = parser.parse_args()
    run = Path(args.run)
    dump = run / "db.dump"
    manifest(args.pg_restore, dump, "import_jobs")
    for name, directory, table in (
        ("attachments", args.attachments, "attachments"),
        ("template-guides", args.guides, "log_sheet_template_guides"),
        ("imports", args.imports, None),
    ):
        expected = manifest(args.pg_restore, dump, table) if table else None
        capture(args.container, directory, run / (name + ".tar"), expected)


if __name__ == "__main__":
    main()
