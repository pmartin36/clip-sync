# Editing machine tools

These run on the editing machine, not the phone:

- `clipsync-mark` turns phrases you say while recording into a markers file next to each video.
- `clipsync-backup` mirrors the projects folder to Google Drive, then opens Google Photos searches so you can delete the copies the phone backed up there.

## Install

Needs Python 3.10 or newer, pipx, and (for `clipsync-backup`) rclone. From the repository root:

```
pipx install --editable ./editing-machine
```

This puts both commands in `~/.local/bin`. Because the install is editable, pulling the repository updates them.

## clipsync-mark

While recording, say "clip sync", "clip sync mark", "clip mark" or "mark clip", then what happened:

> "Clip sync, the drone shot worked."

`clipsync-mark` transcribes each video with Whisper and writes `VIDEO_NAME.markers.txt` beside it:

```
# transcribed
01:23  the drone shot worked
04:10  dog ran through the frame
```

The time is when you started the phrase, counted from the start of the clip. The note runs until you pause or finish the sentence. Saying the phrase with nothing after it writes the time alone.

```
clipsync-mark ~/Videos/YouTube/clock
```

Folders are searched recursively (hidden folders are skipped), and video files can be passed directly. Any video works, from any camera.

A video is skipped when its markers file contains the `# transcribed` line, so running it again only processes new clips. Lines already in a markers file, such as notes you typed, are kept, and the voice markers are merged in by time. To transcribe a clip again, delete the `# transcribed` line from its file.

Options:

- `--model`: Whisper model, default `large-v3`.
- `--device`: `auto` (default) uses the NVIDIA GPU when there is one and the CPU otherwise. `cuda` or `cpu` forces one.
- `--language`: spoken language, default `en`. `auto` detects it.

The first run downloads the Whisper model (about 3 GB). The CUDA libraries it needs come with the install. On an RTX 5070 Ti, a 5-minute clip takes about 2 seconds.

## clipsync-backup

```
clipsync-backup
```

1. Compares `~/Videos/YouTube` with the `Clip Sync` folder on Google Drive by path and size.
2. Uploads new and changed files (videos, photos and markers files) and deletes from Drive the files deleted here. Hidden files and partial uploads (`.part`) are left out. Drive keeps deleted files in its trash for 30 days.
3. For each photo or video now on Drive at full size, opens its Google Photos search in the browser, 10 at a time. Delete the clip there, then press Enter to mark the batch done; `s` skips the batch until the next run and `q` stops. Batches marked done aren't opened again. They're listed in `~/.local/state/clip-sync/photos-cleared.txt`.

Videos over 10 GB are listed but not opened, because Google Photos doesn't back them up.

If a run would delete more than 10 files from Drive, it stops before changing anything and shows the list. Run it again with `--allow-deletes N` if that's what you meant. A missing or empty projects folder is never treated as "delete everything".

Options:

- `--dry-run`: show what would be uploaded and deleted, and change nothing.
- `--no-photos`: back up only.
- `--source`, `--dest`: the folder and rclone destination, default `~/Videos/YouTube` and `gdrive:Clip Sync`.
- `--allow-deletes N`, `--batch N`: the delete limit and Photos batch size.

It exits with status 1 if any file isn't on Drive afterwards.

### Connecting Google Drive

Install rclone (the `rclone` binary from rclone.org in `~/.local/bin` works), then connect it to Drive once:

```
rclone config create gdrive drive scope=drive.file
```

This opens the browser to sign in to Google. The `drive.file` scope lets rclone see only the files it uploaded, not the rest of your Drive.

## Tests

```
python3 -m venv editing-machine/.venv
editing-machine/.venv/bin/pip install -e ./editing-machine pytest
editing-machine/.venv/bin/python -m pytest editing-machine/tests
```

The backup tests use rclone against local folders when rclone is installed.
