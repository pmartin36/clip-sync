# clipsync-mark

Runs on the editing machine, not the phone. It turns phrases you say while recording into a markers file next to each video.

While recording, say "clip sync", "clip sync mark", "clip mark" or "mark clip", then what happened:

> "Clip sync, the drone shot worked."

`clipsync-mark` transcribes each video with Whisper and writes `VIDEO_NAME.markers.txt` beside it:

```
# transcribed
01:23  the drone shot worked
04:10  dog ran through the frame
```

The time is when you started the phrase, counted from the start of the clip. The note runs until you pause or finish the sentence. Saying the phrase with nothing after it writes the time alone.

## Usage

```
clipsync-mark ~/Videos/YouTube/clock
```

Folders are searched recursively (hidden folders are skipped), and video files can be passed directly. Any video works, from any camera.

A video is skipped when its markers file contains the `# transcribed` line, so running it again only processes new clips. Lines already in a markers file, such as notes you typed, are kept, and the voice markers are merged in by time. To transcribe a clip again, delete the `# transcribed` line from its file.

Options:

- `--model`: Whisper model, default `large-v3`.
- `--device`: `auto` (default) uses the NVIDIA GPU when there is one and the CPU otherwise. `cuda` or `cpu` forces one.
- `--language`: spoken language, default `en`. `auto` detects it.

## Install

Needs Python 3.10 or newer and pipx. From the repository root:

```
pipx install --editable ./markers
```

This puts `clipsync-mark` in `~/.local/bin`. The first run downloads the Whisper model (about 3 GB). The CUDA libraries it needs come with the install. On an RTX 5070 Ti, a 5-minute clip takes about 2 seconds.

## Tests

```
python3 -m venv markers/.venv
markers/.venv/bin/pip install -e ./markers pytest
markers/.venv/bin/python -m pytest markers/tests
```
