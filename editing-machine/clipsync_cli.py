"""clipsync: Clip Sync tools for the editing machine."""

from __future__ import annotations

import argparse
import sys

import clipsync_backup
import clipsync_config
import clipsync_markers

COMMANDS = {
    "mark": clipsync_markers,
    "backup": clipsync_backup,
    "config": clipsync_config,
}


def build_parser() -> tuple[argparse.ArgumentParser, dict[str, argparse.ArgumentParser]]:
    parser = argparse.ArgumentParser(
        prog="clipsync",
        description="Clip Sync tools for the editing machine.",
        add_help=False,
    )
    parser.add_argument("-h", "--help", action="store_true", help="show this help")
    sub = parser.add_subparsers(dest="command", metavar="COMMAND")
    subparsers = {}
    for name, module in COMMANDS.items():
        p = sub.add_parser(name, help=module.HELP, description=module.DESCRIPTION,
                           formatter_class=argparse.RawDescriptionHelpFormatter)
        module.add_arguments(p)
        subparsers[name] = p
    sub.add_parser("help", help="show this help")
    return parser, subparsers


def full_help(parser: argparse.ArgumentParser, subparsers: dict[str, argparse.ArgumentParser]) -> str:
    sections = [parser.format_help()]
    for p in subparsers.values():
        sections.append("-" * 72 + "\n" + p.format_help())
    return "\n".join(sections)


def main(argv: list[str] | None = None) -> int:
    parser, subparsers = build_parser()
    args = parser.parse_args(argv)
    if args.help or args.command in (None, "help"):
        print(full_help(parser, subparsers))
        return 0
    return COMMANDS[args.command].run(args, subparsers[args.command])


if __name__ == "__main__":
    sys.exit(main())
