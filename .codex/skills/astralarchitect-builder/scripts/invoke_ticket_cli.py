#!/usr/bin/env python3
"""Safely invoke the AstralArchitect ticket CLI for one active ticket."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import stat
import subprocess
import sys
from typing import Sequence

import build_ticket_bridge as bridge


ALLOWED_COMMANDS = frozenset(
    {
        "info", "palette", "get-block", "slice", "surface", "diff", "preview", "apply-ops",
        "live", "live-ops", "live-export", "live-stop",
    }
)
BRIDGE_COMMANDS = frozenset({"sync", "submit"})
EDITABLE_STATES = frozenset({"CREATED", "READY", "ROLLED_BACK"})
TICKET_ID_PATTERN = re.compile(r"[a-z0-9][a-z0-9-]{7,79}\Z")
REQUIRED_TICKET_FILES = ("ticket.json", "source.schem", "candidate.schem")
SKILL_ROOT = Path(__file__).resolve().parents[1]
WORKSPACE_ROOT = SKILL_ROOT.parents[2]
TRUSTED_TOOL_PATH = WORKSPACE_ROOT / "10_plugin" / "AstralArchitect" / "tools" / "ticket_cli.py"


class SafetyError(ValueError):
    """Raised when an invocation crosses the skill safety boundary."""


def _has_parent_reference(raw: str) -> bool:
    normalized = raw.replace("\\", "/")
    return ".." in normalized.split("/")


def _is_reparse_point(path: Path) -> bool:
    info = path.lstat()
    if path.is_symlink():
        return True
    attributes = getattr(info, "st_file_attributes", 0)
    flag = getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0)
    return bool(flag and attributes & flag)


def _assert_no_reparse_points(path: Path) -> None:
    current = Path(path.anchor)
    parts = path.parts[1:] if path.anchor else path.parts
    for part in parts:
        current = current / part
        if current.exists() and _is_reparse_point(current):
            raise SafetyError(f"Reparse points and symbolic links are not allowed: {current}")


def _resolve_absolute_existing(raw: str, expected_kind: str) -> Path:
    if not raw or _has_parent_reference(raw):
        raise SafetyError(f"{expected_kind} path must not contain '..'")

    value = Path(raw)
    if not value.is_absolute():
        raise SafetyError(f"{expected_kind} path must be absolute: {raw}")

    _assert_no_reparse_points(value)
    try:
        resolved = value.resolve(strict=True)
    except OSError as error:
        raise SafetyError(f"{expected_kind} path does not exist: {raw}") from error
    _assert_no_reparse_points(resolved)
    return resolved


def _assert_regular_file(path: Path, label: str) -> None:
    if not path.is_file() or _is_reparse_point(path):
        raise SafetyError(f"{label} must be a regular non-reparse file: {path}")


def _assert_ticket_location(ticket: Path) -> None:
    if any(part.casefold() == "trash" for part in ticket.parts):
        raise SafetyError("Tickets under trash are never accessible through this skill")
    if ticket.parent.name.casefold() != "tickets":
        raise SafetyError("Ticket directory must be an immediate child of a 'tickets' directory")
    if ticket.parent.parent.name.casefold() != "astralarchitect":
        raise SafetyError("Ticket must belong to an AstralArchitect plugin data directory")
    if not TICKET_ID_PATTERN.fullmatch(ticket.name):
        raise SafetyError(f"Invalid AstralArchitect ticket ID: {ticket.name}")



def validate_ticket_path(raw: str) -> tuple[Path, dict[str, object]]:
    """Validate and return an active AstralArchitect ticket directory."""
    ticket = _resolve_absolute_existing(raw, "Ticket")
    if not ticket.is_dir():
        raise SafetyError(f"Ticket path must be a directory: {ticket}")
    _assert_ticket_location(ticket)

    for filename in REQUIRED_TICKET_FILES:
        _assert_regular_file(ticket / filename, filename)

    metadata_path = ticket / "ticket.json"
    try:
        with metadata_path.open("rb") as stream:
            raw_metadata = stream.read(1024 * 1024 + 1)
        if len(raw_metadata) > 1024 * 1024:
            raise SafetyError("ticket.json exceeds the 1 MiB safety limit")
        metadata = json.loads(raw_metadata.decode("utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise SafetyError(f"ticket.json is not valid UTF-8 JSON: {metadata_path}") from error
    if not isinstance(metadata, dict):
        raise SafetyError("ticket.json root must be an object")
    if metadata.get("id") != ticket.name:
        raise SafetyError("ticket.json id does not match the ticket directory name")
    if str(metadata.get("state", "")).upper() == "TRASHED":
        raise SafetyError("TRASHED tickets are never accessible through this skill")
    return ticket, metadata


def resolve_tool_path(ticket: Path) -> Path:
    """Resolve the workspace-owned CLI rather than executable code beside untrusted ticket data."""
    if ticket.parent.parent.name.casefold() != "astralarchitect":
        raise SafetyError("Ticket must belong to an AstralArchitect plugin data directory")
    tool = TRUSTED_TOOL_PATH
    if not tool.exists():
        raise SafetyError("Workspace-trusted AstralArchitect ticket CLI was not found")
    _assert_no_reparse_points(tool)
    tool = tool.resolve(strict=True)

    _assert_regular_file(tool, "Tool")
    if tool.suffix.casefold() != ".py" or tool.name.casefold() != "ticket_cli.py":
        raise SafetyError("Tool must be a regular file named ticket_cli.py")
    expected_root = (WORKSPACE_ROOT / "10_plugin" / "AstralArchitect" / "tools").resolve(strict=True)
    if tool.parent != expected_root:
        raise SafetyError("Tool escaped the trusted AstralArchitect tools directory")
    return tool


def _normalize_cli_args(values: Sequence[str], *, allow_bridge: bool = False) -> list[str]:
    args = list(values)
    if args and args[0] == "--":
        args.pop(0)
    if not args:
        raise SafetyError("A ticket CLI command is required")
    allowed = ALLOWED_COMMANDS | BRIDGE_COMMANDS if allow_bridge else ALLOWED_COMMANDS
    if args[0] not in allowed:
        raise SafetyError(
            f"Command '{args[0]}' is not allowed; choose from {', '.join(sorted(allowed))}"
        )
    if any(value == "--ticket" or value.startswith("--ticket=") for value in args[1:]):
        raise SafetyError("Forwarded arguments must not override --ticket")
    return args


def _run_bridge_command(ticket_id: str, command: str, command_args: Sequence[str]) -> int:
    if command == "sync":
        sub = argparse.ArgumentParser(prog="sync")
        sub.add_argument("--revision", type=int, default=None)
        parsed = sub.parse_args(list(command_args))
        _, summary = bridge.sync_ticket(ticket_id, base_revision=parsed.revision)
        print(json.dumps(summary, ensure_ascii=False, indent=2))
        return 0
    if command == "submit":
        sub = argparse.ArgumentParser(prog="submit")
        sub.add_argument("--note", default=None)
        sub.add_argument("--no-apply", action="store_true")
        sub.add_argument("--wait-seconds", type=float, default=20.0)
        parsed = sub.parse_args(list(command_args))
        result = bridge.submit_ticket(
            ticket_id,
            note=parsed.note,
            auto_apply=not parsed.no_apply,
            wait_seconds=parsed.wait_seconds,
        )
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0 if result.get("ok") else 1
    raise SafetyError(f"Unknown bridge command: {command}")


def build_invocation(argv: Sequence[str]) -> list[str]:
    """Build a validated, shell-free subprocess argument vector."""
    parser = argparse.ArgumentParser(
        description="Safely invoke the AstralArchitect ticket CLI."
    )
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--ticket-id", help="Minestom build ticket short ID (e.g. B-XXXXXX)")
    target.add_argument("--ticket", help="Legacy absolute active ticket directory")
    parser.add_argument("cli_args", nargs=argparse.REMAINDER, help="Arguments after --")
    options = parser.parse_args(list(argv))

    if options.ticket_id:
        command, *command_args = _normalize_cli_args(options.cli_args, allow_bridge=True)
        if command in BRIDGE_COMMANDS:
            raise SafetyError(f"Bridge command '{command}' runs directly via main(), not subprocess")
        raw_ticket = str(
            bridge.staged_ticket_path(options.ticket_id)
            if command == "live-stop"
            else bridge.ensure_staged(options.ticket_id)
        )
    else:
        command, *command_args = _normalize_cli_args(options.cli_args, allow_bridge=False)
        raw_ticket = options.ticket

    if command == "live-stop":
        # Stopping an in-memory session is authorized by its credentials.
        # The directory may have been moved since the session was started.
        ticket = Path(raw_ticket)
        if not ticket.is_absolute() or _has_parent_reference(raw_ticket):
            raise SafetyError("Ticket path must be absolute and must not contain '..'")
        _assert_ticket_location(ticket)
    else:
        ticket, metadata = validate_ticket_path(raw_ticket)
        if command in {"apply-ops", "live"}:
            state = str(metadata.get("state", "")).upper()
            if state not in EDITABLE_STATES:
                raise SafetyError(
                    f"candidate.schem cannot be edited while the ticket state is {state or 'UNKNOWN'}"
                )
    tool = resolve_tool_path(ticket)
    return [sys.executable, str(tool), command, str(ticket), *command_args]


def main(argv: Sequence[str] | None = None) -> int:
    """Validate the invocation and return the delegated CLI exit code."""
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    try:
        parser = argparse.ArgumentParser(add_help=False)
        parser.add_argument("--ticket-id")
        parser.add_argument("--ticket")
        parser.add_argument("cli_args", nargs=argparse.REMAINDER)
        known, _ = parser.parse_known_args(raw_argv)
        if known.ticket_id and not known.ticket:
            cmd_args = _normalize_cli_args(known.cli_args, allow_bridge=True)
            if cmd_args[0] in BRIDGE_COMMANDS:
                return _run_bridge_command(known.ticket_id, cmd_args[0], cmd_args[1:])
        command = build_invocation(raw_argv)
        completed = subprocess.run(command, shell=False, check=False)
        return completed.returncode
    except (SafetyError, bridge.BridgeError) as error:
        print(f"Safety error: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
