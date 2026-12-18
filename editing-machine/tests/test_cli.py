import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from clipsync_cli import main  # noqa: E402


def test_help_covers_every_command(capsys):
    for argv in ([], ["help"], ["--help"]):
        assert main(argv) == 0
        out = capsys.readouterr().out
        assert "usage: clipsync mark" in out and "usage: clipsync backup" in out
        assert "--allow-deletes" in out and "--model" in out


def test_mark_skips_transcribed_clips_without_loading_a_model(tmp_path, capsys):
    (tmp_path / "a.mp4").write_bytes(b"")
    (tmp_path / "a.markers.txt").write_text("# transcribed\n")
    assert main(["mark", str(tmp_path)]) == 0
    assert "Nothing to do" in capsys.readouterr().out
