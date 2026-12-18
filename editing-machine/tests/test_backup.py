import shutil
import subprocess
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import clipsync_backup as b  # noqa: E402
from clipsync_cli import main as cli  # noqa: E402

GB = 1024**3


def test_plan():
    local = {"p/a.mp4": 10, "p/b.mp4": 20, "p/c.txt": 1}
    remote = {"p/a.mp4": 10, "p/b.mp4": 5, "p/old.mp4": 7}
    plan = b.make_plan(local, remote)
    assert plan.upload == ["p/b.mp4", "p/c.txt"]
    assert plan.delete == ["p/old.mp4"]
    assert plan.upload_bytes == 21
    assert b.on_drive(local, remote) == ["p/a.mp4"]


def test_local_files_skip_hidden_and_partial(tmp_path):
    for name in ["p/a.mp4", "p/a.mp4.part", "p/.a.markers.txt.tmp", ".hidden/x.mp4", "p/a.markers.txt"]:
        f = tmp_path / name
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_bytes(b"x")
    assert sorted(b.local_files(tmp_path)) == ["p/a.markers.txt", "p/a.mp4"]


def test_photos_candidates():
    sizes = {"p/a.mp4": GB, "p/big.mp4": 12 * GB, "p/a.markers.txt": 1, "p/done.mp4": GB, "p/pic.JPG": 5}
    queue, too_big = b.photos_candidates(sorted(sizes), sizes, {"p/done.mp4"})
    assert queue == ["p/a.mp4", "p/pic.JPG"]
    assert too_big == ["p/big.mp4"]


def test_photos_search_url():
    assert b.photos_search_url("clock/PXL_20261216_201531645.mp4") == \
        "https://photos.google.com/search/PXL_20261216_201531645"


def test_clear_photos_batches(tmp_path, monkeypatch):
    monkeypatch.setattr(b, "STATE_FILE", tmp_path / "state.txt")
    opened = []
    answers = iter(["", "s", "q"])
    queue = [f"p/{i}.mp4" for i in range(7)]
    done = b.clear_photos(queue, 2, open_url=opened.append, ask=lambda _: next(answers))
    assert done == 2
    assert len(opened) == 6
    assert b.read_cleared() == {"p/0.mp4", "p/1.mp4"}


needs_rclone = pytest.mark.skipif(not shutil.which("rclone"), reason="rclone not installed")


def write(root, name, data=b"x"):
    f = root / name
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_bytes(data)


@needs_rclone
def test_mirror_with_rclone(tmp_path):
    src, dest = tmp_path / "src", tmp_path / "drive"
    write(src, "clock/a.mp4", b"aaaa")
    write(src, "clock/a.markers.txt")
    write(src, "clock/b.mp4.part")
    write(dest, "clock/gone.mp4")
    assert cli(["backup", "--source", str(src), "--dest", str(dest), "--no-photos"]) == 0
    files = sorted(p.relative_to(dest).as_posix() for p in dest.rglob("*") if p.is_file())
    assert files == ["clock/a.markers.txt", "clock/a.mp4"]


@needs_rclone
def test_delete_limit_stops_before_changing_anything(tmp_path):
    src, dest = tmp_path / "src", tmp_path / "drive"
    write(src, "clock/a.mp4")
    for i in range(3):
        write(dest, f"clock/old{i}.mp4")
    assert cli(["backup", "--source", str(src), "--dest", str(dest), "--no-photos", "--allow-deletes", "2"]) == 1
    assert len(list(dest.rglob("*.mp4"))) == 3
    assert not (dest / "clock/a.mp4").exists()


def test_empty_source_refuses(tmp_path):
    (tmp_path / "src").mkdir()
    with pytest.raises(SystemExit):
        cli(["backup", "--source", str(tmp_path / "src"), "--dest", str(tmp_path / "drive")])
