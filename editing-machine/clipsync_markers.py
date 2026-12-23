"""Write spoken "clip sync" markers for every video in a folder.

For each video, Whisper transcribes the audio and every "clip sync ...",
"clip sync mark ...", "clip mark ..." or "mark clip ..." phrase becomes a line in VIDEO_NAME.markers.txt next to the
video, timed from the start of the clip:

    # transcribed
    01:23  the drone shot worked

The "# transcribed" line means the clip has been processed. Clips whose
markers file has it are skipped. Lines already in the file (notes added by
hand or from the app) are kept, and the voice markers are merged in by time.
"""

from __future__ import annotations

import argparse
import ctypes
import glob
import os
import re
import sys
import time
from dataclasses import dataclass
from pathlib import Path

import clipsync_config

VIDEO_EXTENSIONS = {".mp4", ".mov", ".m4v", ".mkv", ".avi", ".mts", ".m2ts", ".webm", ".3gp"}
SIDECAR_SUFFIX = ".markers.txt"
TRANSCRIBED = "# transcribed"

# Whisper writes "clip sync" in several ways. Each entry is the normalized
# token sequence that counts as the trigger.
TRIGGERS = [
    ["clipsync"], ["clipsink"], ["clipsynch"], ["clipssync"],
    *[[first, second]
      for first in ("clip", "clips", "klip")
      for second in ("sync", "sink", "synch", "sinc", "syncs", "sinks")],
    ["clipmark"], ["markclip"],
    *[[clip, mark] for clip in ("clip", "klip") for mark in ("mark", "marc")],
    *[[mark, clip] for mark in ("mark", "marc") for clip in ("clip", "klip")],
]
MARK_WORDS = {"mark", "marker", "marked", "marks"}
PAUSE_SECONDS = 1.5
MAX_NOTE_WORDS = 40
SENTENCE_END = (".", "!", "?")

MARKER_LINE = re.compile(r"^\s*((?:\d+:)?\d{1,2}:\d{2})\s+(.*?)\s*$")
BARE_TIME_LINE = re.compile(r"^\s*((?:\d+:)?\d{1,2}:\d{2})\s*$")


@dataclass(frozen=True)
class Word:
    text: str
    start: float
    end: float


@dataclass(frozen=True)
class Marker:
    seconds: int
    text: str


def normalize(token: str) -> str:
    return re.sub(r"[^a-z0-9]", "", token.lower())


def trigger_length(words: list[Word], i: int) -> int:
    """Number of words at position i that form a trigger, or 0."""
    for trigger in TRIGGERS:
        n = len(trigger)
        if i + n <= len(words) and [normalize(w.text) for w in words[i:i + n]] == trigger:
            return n
    return 0


def trigger_start(trigger: list[Word]) -> float:
    """Whisper sometimes stamps the first word of a trigger long before it
    was said. When the trigger's words are a pause apart, use the last one."""
    for a, b in zip(trigger, trigger[1:]):
        if b.start - a.end > PAUSE_SECONDS:
            return trigger[-1].start
    return trigger[0].start


def find_markers(words: list[Word]) -> list[Marker]:
    """Every trigger becomes a marker at the trigger's start time. Triggers
    said back to back ("clip sync, clip mark") count as one. The note is the
    words after them, minus a leading "mark", up to a pause, the end of the
    sentence or the next trigger."""
    markers = []
    i = 0
    while i < len(words):
        n = trigger_length(words, i)
        if not n:
            i += 1
            continue
        start = trigger_start(words[i:i + n])
        j = i + n
        while j < len(words) and words[j].start - words[j - 1].end <= PAUSE_SECONDS:
            if normalize(words[j].text) in MARK_WORDS:
                j += 1
            elif m := trigger_length(words, j):
                j += m
            else:
                break
        note: list[Word] = []
        prev_end = words[j - 1].end
        ends_sentence = False
        while j < len(words) and not ends_sentence and len(note) < MAX_NOTE_WORDS:
            if words[j].start - prev_end > PAUSE_SECONDS or trigger_length(words, j):
                break
            note.append(words[j])
            prev_end = words[j].end
            ends_sentence = words[j].text.strip().endswith(SENTENCE_END)
            j += 1
        markers.append(Marker(int(start), clean_note(note)))
        i = j
    return markers


def clean_note(words: list[Word]) -> str:
    text = " ".join(w.text.strip() for w in words).strip()
    text = text.lstrip(",:;-. ").rstrip(",:;- ")
    if text.endswith(".") and not text.endswith(".."):
        text = text[:-1]
    return text


def format_time(seconds: int, long_clip: bool) -> str:
    h, rest = divmod(seconds, 3600)
    m, s = divmod(rest, 60)
    if long_clip or h:
        return f"{h}:{m:02d}:{s:02d}"
    return f"{m:02d}:{s:02d}"


def parse_time(text: str) -> int:
    total = 0
    for part in text.split(":"):
        total = total * 60 + int(part)
    return total


def merge(existing: str, voice: list[Marker], duration: float) -> str:
    """Return the new markers file: the transcribed line, then the lines that
    aren't markers in their original order, then every marker sorted by time.
    A voice marker that is already in the file isn't added again."""
    long_clip = duration >= 3600
    other: list[str] = []
    markers: list[Marker] = []
    for line in existing.splitlines():
        if line.strip() == TRANSCRIBED:
            continue
        m = MARKER_LINE.match(line) or BARE_TIME_LINE.match(line)
        if m:
            markers.append(Marker(parse_time(m.group(1)), m.group(2).strip() if m.lastindex == 2 else ""))
        elif line.strip():
            other.append(line.rstrip())
    for marker in voice:
        if marker not in markers:
            markers.append(marker)
    markers.sort(key=lambda m: m.seconds)
    lines = [TRANSCRIBED, *other]
    for marker in markers:
        stamp = format_time(marker.seconds, long_clip)
        lines.append(f"{stamp}  {marker.text}" if marker.text else stamp)
    return "\n".join(lines) + "\n"


def sidecar_for(video: Path) -> Path:
    return video.with_name(video.stem + SIDECAR_SUFFIX)


def is_transcribed(sidecar: Path) -> bool:
    if not sidecar.exists():
        return False
    return any(line.strip() == TRANSCRIBED for line in sidecar.read_text(errors="replace").splitlines())


def find_videos(roots: list[Path]) -> list[Path]:
    videos = []
    for root in roots:
        if root.is_file():
            candidates = [root]
        else:
            candidates = []
            for dirpath, dirnames, filenames in os.walk(root):
                dirnames[:] = sorted(d for d in dirnames if not d.startswith("."))
                candidates += [Path(dirpath) / name for name in sorted(filenames)]
        videos += [p for p in candidates if p.suffix.lower() in VIDEO_EXTENSIONS and not p.name.startswith(".")]
    return videos


def write_atomic(path: Path, text: str) -> None:
    tmp = path.with_name(f".{path.name}.tmp")
    tmp.write_text(text)
    os.replace(tmp, path)


def preload_cuda_libraries() -> None:
    """Make the pip-installed cuBLAS and cuDNN visible to CTranslate2."""
    try:
        import nvidia
    except ImportError:
        return
    for base in nvidia.__path__:
        for pattern in ("cublas/lib/libcublas*.so.*", "cudnn/lib/libcudnn*.so.*"):
            for lib in sorted(glob.glob(os.path.join(base, pattern))):
                try:
                    ctypes.CDLL(lib, mode=ctypes.RTLD_GLOBAL)
                except OSError:
                    pass


def load_model(name: str, device: str):
    preload_cuda_libraries()
    from faster_whisper import WhisperModel

    if device in ("auto", "cuda"):
        try:
            return WhisperModel(name, device="cuda", compute_type="float16")
        except Exception as error:  # no usable GPU
            if device == "cuda":
                raise
            print(f"GPU not available ({error}), using the CPU", file=sys.stderr)
    return WhisperModel(name, device="cpu", compute_type="int8")


def transcribe(model, video: Path, language: str | None) -> tuple[list[Word], float]:
    segments, info = model.transcribe(
        str(video),
        language=language,
        word_timestamps=True,
        vad_filter=True,
        initial_prompt="Okay. Clip sync, the drone shot worked. Clip mark, nice light here. Mark clip, good take.",
    )
    words = [Word(w.word, w.start, w.end) for segment in segments for w in (segment.words or [])]
    return words, info.duration



HELP = 'Write VIDEO_NAME.markers.txt next to each video from the "clip sync", "clip mark" or "mark clip" phrases spoken in it.'
DESCRIPTION = HELP + """

Folders are searched recursively. A video is skipped when its markers file
has the "# transcribed" line, so running it again only processes new clips.
Notes already in a markers file are kept and the voice markers are merged in
by time. To transcribe a clip again, delete its "# transcribed" line."""


def add_arguments(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("paths", nargs="*", type=Path,
                        help="folders or video files (default: the projects setting, see clipsync config)")
    parser.add_argument("--model", default="large-v3", help="Whisper model (default: large-v3)")
    parser.add_argument("--device", choices=("auto", "cuda", "cpu"), default="auto",
                        help="auto uses the NVIDIA GPU when there is one (default: auto)")
    parser.add_argument("--language", default="en", help='spoken language (default: en, "auto" to detect)')


def run(args: argparse.Namespace, parser: argparse.ArgumentParser) -> int:
    args.paths = [p.expanduser() for p in (args.paths or [Path(clipsync_config.get("projects"))])]
    missing = [p for p in args.paths if not p.exists()]
    if missing:
        parser.error(f"not found: {', '.join(map(str, missing))}")

    todo = [v for v in find_videos(args.paths) if not is_transcribed(sidecar_for(v))]
    if not todo:
        print("Nothing to do: every video already has markers.")
        return 0

    print(f"{len(todo)} video(s) to transcribe. Loading {args.model}...")
    model = load_model(args.model, args.device)
    language = None if args.language == "auto" else args.language
    failed = 0
    for index, video in enumerate(todo, 1):
        began = time.monotonic()
        print(f"[{index}/{len(todo)}] {video}", flush=True)
        try:
            words, duration = transcribe(model, video, language)
        except Exception as error:
            failed += 1
            print(f"  failed: {error}", file=sys.stderr)
            continue
        found = find_markers(words)
        sidecar = sidecar_for(video)
        existing = sidecar.read_text(errors="replace") if sidecar.exists() else ""
        write_atomic(sidecar, merge(existing, found, duration))
        print(f"  {len(found)} marker(s), {time.monotonic() - began:.0f}s")
    return 1 if failed else 0
