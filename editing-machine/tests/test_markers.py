import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from clipsync_markers import (  # noqa: E402
    Marker, Word, find_markers, find_videos, format_time, is_transcribed, merge, sidecar_for,
)


def words(spec):
    """'clip@10 sync,@10.3' -> Words; each word lasts 0.3s."""
    out = []
    for item in spec.split():
        text, at = item.rsplit("@", 1)
        out.append(Word(" " + text, float(at), float(at) + 0.3))
    return out


def test_trigger_with_mark_word():
    ws = words("so@1 clip@83.2 sync@83.5 mark@83.8 the@84.1 drone@84.4 shot@84.7 worked.@85.0 anyway@86")
    assert find_markers(ws) == [Marker(83, "the drone shot worked")]


def test_trigger_without_mark_word():
    ws = words("Clip@10 sync,@10.3 dog@10.6 ran@10.9 through@11.2")
    assert find_markers(ws) == [Marker(10, "dog ran through")]


def test_whisper_spellings():
    assert find_markers(words("ClipSync,@5 nice@5.3")) == [Marker(5, "nice")]
    assert find_markers(words("clip@5 sink@5.3 nice@5.6")) == [Marker(5, "nice")]
    assert find_markers(words("Clip-sync.@5 Nice@5.3 cut.@5.6")) == [Marker(5, "Nice cut")]


def test_clip_mark_and_mark_clip():
    assert find_markers(words("Clip@5 mark,@5.3 nice@5.6 light.@5.9")) == [Marker(5, "nice light")]
    assert find_markers(words("Mark@7 clip.@7.3 Good@7.6 take.@7.9")) == [Marker(7, "Good take")]
    assert find_markers(words("clipmark@9 wow@9.3")) == [Marker(9, "wow")]
    assert find_markers(words("clip@1 sync@1.3 mark@1.6 one@1.9")) == [Marker(1, "one")]


def test_note_stops_at_pause():
    ws = words("clip@1 sync@1.3 good@1.6 take@1.9 now@5 talking@5.3")
    assert find_markers(ws) == [Marker(1, "good take")]


def test_trigger_alone():
    assert find_markers(words("clip@61 sync.@61.3 later@70")) == [Marker(61, "")]


def test_back_to_back_triggers():
    ws = words("clip@1 sync@1.3 one@1.6 clip@2.2 sync@2.5 two@2.8")
    assert find_markers(ws) == [Marker(1, "one"), Marker(2, "two")]


def test_stacked_triggers_are_one_marker():
    ws = words("Clip@3623.8 sync,@3624.1 clip@3624.6 mark,@3625.3 finished@3625.7 jigsawing.@3626.1")
    assert find_markers(ws) == [Marker(3623, "finished jigsawing")]


def test_trigger_word_stamped_early_uses_the_last_word():
    ws = [Word(" clip", 3599.6, 3600.5), *words("sync@3624.3 tape@3624.6 reveal.@3624.9")]
    assert find_markers(ws) == [Marker(3624, "tape reveal")]


def test_plain_speech_has_no_markers():
    assert find_markers(words("we@1 clipped@1.3 the@1.6 wire@1.9 in@2.2 sync@2.5")) == []


def test_format_time():
    assert format_time(83, False) == "01:23"
    assert format_time(83, True) == "0:01:23"
    assert format_time(5142, False) == "1:25:42"


def test_merge_new_file():
    assert merge("", [Marker(83, "drone"), Marker(4, "")], 600) == "# transcribed\n00:04\n01:23  drone\n"


def test_merge_keeps_notes_and_sorts():
    existing = "great light in this one\n02:00  my note\n"
    out = merge(existing, [Marker(83, "drone")], 600)
    assert out == "# transcribed\ngreat light in this one\n01:23  drone\n02:00  my note\n"


def test_merge_does_not_duplicate():
    once = merge("", [Marker(83, "drone")], 600)
    redo = once.replace("# transcribed\n", "")
    assert merge(redo, [Marker(83, "drone")], 600) == once


def test_skip_rule(tmp_path):
    video = tmp_path / "a.mp4"
    video.write_bytes(b"")
    side = sidecar_for(video)
    assert side.name == "a.markers.txt"
    assert not is_transcribed(side)
    side.write_text("01:00  note from the app\n")
    assert not is_transcribed(side)
    side.write_text("# transcribed\n")
    assert is_transcribed(side)


def test_find_videos(tmp_path):
    for name in ["a.mp4", "b.MOV", "c.mp4.part", "a.markers.txt", ".hidden/d.mp4", "sub/e.mkv", "f.jpg"]:
        p = tmp_path / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(b"")
    found = [p.relative_to(tmp_path).as_posix() for p in find_videos([tmp_path])]
    assert found == ["a.mp4", "b.MOV", "sub/e.mkv"]
