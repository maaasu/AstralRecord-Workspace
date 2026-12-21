#!/usr/bin/env python3
"""Bridge between Minestom build tickets (HTTP API) and AstralArchitect's ticket CLI."""

from __future__ import annotations

import base64
from dataclasses import dataclass
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import re
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

SKILL_ROOT = Path(__file__).resolve().parents[1]
WORKSPACE_ROOT = SKILL_ROOT.parents[2]
TOOLS_DIR = WORKSPACE_ROOT / "10_plugin" / "AstralArchitect" / "tools"
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from astralarchitect_ticket import nbt, schematic  # noqa: E402

DEFAULT_API_CONFIG_PATH = Path(r"C:\server\AstralRecord-Dev\10_Dev\config\api.json")
WEB_TICKET_BASE_URL = "https://astralrecord.com/Builder/Tickets/"
SHORT_ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{2,63}$")
MAX_DECOMPRESSED_NBT_BYTES = 64 * 1024 * 1024


class BridgeError(ValueError):
    """Raised when syncing or submitting a Minestom build ticket fails."""


@dataclass(frozen=True, slots=True)
class ApiConfig:
    api_base: str
    api_key: str
    builder_dev_key: str
    ssl_context: ssl.SSLContext | None


def normalize_ticket_id(raw: str) -> str:
    value = (raw or "").strip()
    if not value or not SHORT_ID_PATTERN.fullmatch(value):
        raise BridgeError(f"Invalid build ticket ID: {raw!r}")
    return value.upper() if value.upper().startswith("B-") else value


def staged_dir_name(short_id: str) -> str:
    safe = re.sub(r"[^a-z0-9-]+", "-", short_id.lower()).strip("-")
    name = f"ticket-{safe}"
    if len(name) < 8:
        name = f"{name}-work"
    return name[:79]


def get_work_root() -> Path:
    override = os.environ.get("ASTRAL_ARCHITECT_WORK_ROOT")
    if override:
        # resolve() は検査前にジャンクション等の存在を隠してしまう。
        base = Path(override).absolute()
        if ".." in base.parts:
            raise BridgeError("ASTRAL_ARCHITECT_WORK_ROOT must not contain '..'")
    else:
        local_app = os.environ.get("LOCALAPPDATA")
        base = (Path(local_app) / "AstralRecord" / "architect-work") if local_app else (Path.home() / ".astralrecord" / "architect-work")
    return base / "AstralArchitect"


def load_api_config(config_path: Path | None = None) -> ApiConfig:
    env_path = os.environ.get("ASTRAL_BUILDER_API_CONFIG")
    path = config_path or (Path(env_path) if env_path else DEFAULT_API_CONFIG_PATH)
    if not path.is_file():
        raise BridgeError(f"API config not found: {path}")
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise BridgeError(f"Failed to read API config: {path}") from exc

    api_base = str(raw.get("api_base") or "").strip().rstrip("/")
    api_key = str(raw.get("api_key") or "").strip()
    dev_key = str(raw.get("builder_dev_key") or "").strip()
    if not api_base or not api_key or not dev_key:
        raise BridgeError("api.json must contain api_base, api_key, and builder_dev_key")

    ssl_context: ssl.SSLContext | None = None
    if api_base.lower().startswith("https://"):
        ssl_context = ssl.create_default_context()
        ca_der = path.parent / "api-ca.der"
        if ca_der.is_file():
            pem = ssl.DER_cert_to_PEM_cert(ca_der.read_bytes())
            ssl_context.load_verify_locations(cadata=pem)
    return ApiConfig(api_base=api_base, api_key=api_key, builder_dev_key=dev_key, ssl_context=ssl_context)


def _request_bytes(
    config: ApiConfig,
    method: str,
    rel_path: str,
    *,
    body: bytes | None = None,
    content_type: str | None = None,
    timeout: float = 30.0,
) -> tuple[int, bytes]:
    url = f"{config.api_base}/{rel_path.lstrip('/')}"
    headers = {
        "X-Api-Key": config.api_key,
        "X-Builder-Dev-Key": config.builder_dev_key,
    }
    if content_type:
        headers["Content-Type"] = content_type
    req = urllib.request.Request(url, data=body, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout, context=config.ssl_context) as resp:
            return int(resp.status), resp.read()
    except urllib.error.HTTPError as exc:
        return int(exc.code), exc.read()
    except urllib.error.URLError as exc:
        raise BridgeError(f"Failed to connect to Build Ticket API ({url}): {exc.reason}") from exc


def _extract_error(status: int, body: bytes) -> str:
    try:
        parsed = json.loads(body.decode("utf-8"))
        if isinstance(parsed, dict) and parsed.get("message"):
            return f"HTTP {status}: {parsed['message']}"
    except (UnicodeError, json.JSONDecodeError):
        pass
    return f"HTTP {status}"


def _gzip_nbt(document: nbt.Document) -> bytes:
    raw = nbt.dumps(document)
    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf, mode="wb", filename="", mtime=0) as gz:
        gz.write(raw)
    return buf.getvalue()


def _gunzip_nbt(data: bytes) -> nbt.Document:
    try:
        with gzip.GzipFile(fileobj=io.BytesIO(data), mode="rb") as gz:
            raw = gz.read(MAX_DECOMPRESSED_NBT_BYTES + 1)
    except (OSError, EOFError) as exc:
        raise BridgeError("Schematic is not valid gzip data") from exc
    if len(raw) > MAX_DECOMPRESSED_NBT_BYTES:
        raise BridgeError("Decompressed schematic exceeds safety limit")
    return nbt.loads(raw)


def _schematic_compound(doc: nbt.Document) -> dict[str, nbt.Tag]:
    root_map = doc.root.value
    assert isinstance(root_map, dict)
    inner = root_map.get("Schematic")
    if inner is not None and inner.type_id == nbt.TAG_COMPOUND and isinstance(inner.value, dict):
        return inner.value
    return root_map


def adapt_schem_for_cli(schem_bytes: bytes, bounds: dict[str, int]) -> tuple[bytes, bytes | None]:
    """Normalize a Minestom build-ticket Sponge v3 schematic for AstralArchitect's CLI.

    Sets Offset=[0,0,0] and Metadata.WorldEdit.Origin=[minX,minY,minZ] (anchor=bounds.min),
    and strips Entities/Biomes while returning serialized Entities NBT for lossless round-trip.
    """
    doc = _gunzip_nbt(schem_bytes)
    schem = _schematic_compound(doc)

    min_x = int(bounds["minX"])
    min_y = int(bounds["minY"])
    min_z = int(bounds["minZ"])
    schem["Offset"] = nbt.Tag(nbt.TAG_INT_ARRAY, [0, 0, 0])

    meta_tag = schem.get("Metadata")
    if meta_tag is None or meta_tag.type_id != nbt.TAG_COMPOUND or not isinstance(meta_tag.value, dict):
        meta_tag = nbt.Tag(nbt.TAG_COMPOUND, {})
        schem["Metadata"] = meta_tag
    we_tag = meta_tag.value.get("WorldEdit")
    if we_tag is None or we_tag.type_id != nbt.TAG_COMPOUND or not isinstance(we_tag.value, dict):
        we_tag = nbt.Tag(nbt.TAG_COMPOUND, {})
        meta_tag.value["WorldEdit"] = we_tag
    we_tag.value["Origin"] = nbt.Tag(nbt.TAG_INT_ARRAY, [min_x, min_y, min_z])

    preserved_entities: bytes | None = None
    entities_tag = schem.pop("Entities", None)
    if entities_tag is not None:
        wrapper = nbt.Document("", nbt.Tag(nbt.TAG_COMPOUND, {"Entities": entities_tag}))
        preserved_entities = nbt.dumps(wrapper)
    schem.pop("Biomes", None)

    return _gzip_nbt(doc), preserved_entities


def restore_schem_for_api(
    schem_bytes: bytes, bounds: dict[str, int], preserved_entities: bytes | None
) -> bytes:
    """Restore Minestom build-ticket Offset and preserved Entities before uploading."""
    doc = _gunzip_nbt(schem_bytes)
    schem = _schematic_compound(doc)
    schem["Offset"] = nbt.Tag(
        nbt.TAG_INT_ARRAY, [int(bounds["minX"]), int(bounds["minY"]), int(bounds["minZ"])]
    )
    if preserved_entities:
        wrapper = nbt.loads(preserved_entities)
        if isinstance(wrapper.root.value, dict) and "Entities" in wrapper.root.value:
            schem["Entities"] = wrapper.root.value["Entities"]
    return _gzip_nbt(doc)


def _build_multipart(
    fields: dict[str, str], file_field: str, file_name: str, file_bytes: bytes
) -> tuple[str, bytes]:
    boundary = f"----AstralArchitectSubmit{uuid.uuid4().hex}"
    out = bytearray()
    for key, value in fields.items():
        out.extend(f"--{boundary}\r\n".encode("utf-8"))
        out.extend(f'Content-Disposition: form-data; name="{key}"\r\n\r\n'.encode("utf-8"))
        out.extend(value.encode("utf-8"))
        out.extend(b"\r\n")
    out.extend(f"--{boundary}\r\n".encode("utf-8"))
    out.extend(
        f'Content-Disposition: form-data; name="{file_field}"; filename="{file_name}"\r\n'.encode("utf-8")
    )
    out.extend(b"Content-Type: application/octet-stream\r\n\r\n")
    out.extend(file_bytes)
    out.extend(f"\r\n--{boundary}--\r\n".encode("utf-8"))
    return f"multipart/form-data; boundary={boundary}", bytes(out)


def _state_file(work_root: Path, dir_name: str) -> Path:
    return work_root / "bridge-state" / f"{dir_name}.json"


def staged_ticket_path(ticket_id_arg: str) -> Path:
    normalized = normalize_ticket_id(ticket_id_arg)
    return get_work_root() / "tickets" / staged_dir_name(normalized)


def _ensure_stage_directory(path: Path) -> None:
    """親を先に検査し、リンク先に子ディレクトリを作らない。"""
    for directory in (*reversed(path.parents), path):
        if not directory.exists():
            directory.mkdir(exist_ok=True)
        if schematic.is_reparse_point(directory) or not directory.is_dir():
            raise BridgeError(f"Unsafe staging directory: {directory}")


def _ensure_candidate_lock(ticket_dir: Path) -> None:
    """Minestom の同期時に Java の TicketRepository と同じ管理ロックを初期化する。"""
    lock_dir = ticket_dir.parent.parent / ".locks"
    _ensure_stage_directory(lock_dir)
    try:
        stream = (lock_dir / f"{ticket_dir.name}.lock").open("xb")
    except FileExistsError:
        # 既存ファイルの検査と競合の判定は CLI 共通の candidate_lock が行う。
        return
    with stream:
        stream.write(b"\0")
        stream.flush()
        os.fsync(stream.fileno())


def sync_ticket(
    ticket_id_arg: str,
    *,
    base_revision: int | None = None,
    config: ApiConfig | None = None,
) -> tuple[Path, dict[str, object]]:
    """Fetch a build ticket from API and stage it for AstralArchitect's CLI."""
    normalized = normalize_ticket_id(ticket_id_arg)
    api = config or load_api_config()

    status, detail_body = _request_bytes(api, "GET", f"build-tickets/{urllib.parse.quote(normalized)}")
    if status == 404:
        raise BridgeError(f"Ticket not found: {normalized}")
    if status != 200:
        raise BridgeError(f"Failed to fetch ticket {normalized} ({_extract_error(status, detail_body)})")
    detail = json.loads(detail_body.decode("utf-8"))

    short_id = str(detail["shortId"])
    bounds = detail["bounds"]
    latest_revision = int(detail.get("latestRevision") or 0)

    s_status, source_raw = _request_bytes(api, "GET", f"build-tickets/{urllib.parse.quote(short_id)}/source")
    if s_status != 200:
        raise BridgeError(f"Failed to download source.schem ({_extract_error(s_status, source_raw)})")

    candidate_raw: bytes | None = None
    target_rev = base_revision if base_revision is not None else (latest_revision if latest_revision > 0 else None)
    if target_rev is not None and target_rev > 0:
        c_path = f"build-tickets/{urllib.parse.quote(short_id)}/candidate?revision={target_rev}"
        c_status, c_body = _request_bytes(api, "GET", c_path)
        if c_status == 200:
            candidate_raw = c_body
        elif base_revision is not None:
            raise BridgeError(f"Requested revision v{base_revision} not found ({_extract_error(c_status, c_body)})")

    adapted_source, source_entities = adapt_schem_for_cli(source_raw, bounds)
    if candidate_raw is not None:
        adapted_candidate, candidate_entities = adapt_schem_for_cli(candidate_raw, bounds)
        preserved_entities = candidate_entities if candidate_entities is not None else source_entities
    else:
        adapted_candidate = adapted_source
        preserved_entities = source_entities

    work_root = get_work_root()
    dir_name = staged_dir_name(short_id)
    ticket_dir = work_root / "tickets" / dir_name

    source_path = ticket_dir / "source.schem"
    candidate_path = ticket_dir / "candidate.schem"
    source_sha = hashlib.sha256(adapted_source).hexdigest()
    candidate_sha = hashlib.sha256(adapted_candidate).hexdigest()

    min_x, min_y, min_z = int(bounds["minX"]), int(bounds["minY"]), int(bounds["minZ"])
    max_x, max_y, max_z = int(bounds["maxX"]), int(bounds["maxY"]), int(bounds["maxZ"])
    volume = (max_x - min_x + 1) * (max_y - min_y + 1) * (max_z - min_z + 1)

    ticket_json = {
        "schemaVersion": 1,
        "id": dir_name,
        "shortId": short_id,
        "ticketUuid": detail["ticketId"],
        "name": detail.get("title") or short_id,
        "state": "CREATED",
        "ownerUuid": detail["ownerUuid"],
        "ownerName": detail.get("ownerMcid") or detail["ownerUuid"],
        "worldName": detail["worldId"],
        "bounds": {
            "min": {"x": min_x, "y": min_y, "z": min_z},
            "max": {"x": max_x, "y": max_y, "z": max_z},
        },
        "anchor": {"x": min_x, "y": min_y, "z": min_z},
        "blockCount": volume,
        "sourceSha256": source_sha,
        "candidateSha256": candidate_sha,
        "minecraftVersion": "26.3",
        "latestRevision": latest_revision,
        "apiStatus": detail.get("status"),
    }
    metadata_path = ticket_dir / "ticket.json"
    state_path = _state_file(work_root, dir_name)
    bridge_state = {
        "shortId": short_id,
        "ticketUuid": detail["ticketId"],
        "worldId": detail["worldId"],
        "bounds": {
            "minX": min_x, "minY": min_y, "minZ": min_z,
            "maxX": max_x, "maxY": max_y, "maxZ": max_z,
        },
        "syncedRevision": target_rev or 0,
        "preservedEntitiesB64": base64.b64encode(preserved_entities).decode("ascii") if preserved_entities else None,
    }
    try:
        _ensure_candidate_lock(ticket_dir)
        with schematic.candidate_lock(ticket_dir):
            _ensure_stage_directory(ticket_dir)
            _ensure_stage_directory(state_path.parent)
            for target in (source_path, candidate_path, metadata_path, state_path):
                if os.path.lexists(target) and (
                    schematic.is_reparse_point(target) or not target.is_file() or target.stat().st_nlink != 1
                ):
                    raise BridgeError(f"Unsafe staging file: {target}")
            source_path.write_bytes(adapted_source)
            candidate_path.write_bytes(adapted_candidate)
            metadata_path.write_text(json.dumps(ticket_json, ensure_ascii=False, indent=2), encoding="utf-8")
            state_path.write_text(json.dumps(bridge_state, ensure_ascii=False, indent=2), encoding="utf-8")
    except (OSError, schematic.TicketError) as exc:
        raise BridgeError(f"Cannot stage ticket {short_id}: {exc}") from exc

    srv_status_code, srv_body = _request_bytes(api, "GET", "build-tickets/server-status", timeout=5.0)
    dev_online = False
    dev_server_id = None
    if srv_status_code == 200:
        srv_obj = json.loads(srv_body.decode("utf-8"))
        dev_online = bool(srv_obj.get("online"))
        dev_server_id = srv_obj.get("serverId")

    summary: dict[str, object] = {
        "ok": True,
        "command": "sync",
        "shortId": short_id,
        "ticketUuid": detail["ticketId"],
        "title": detail.get("title"),
        "note": detail.get("note"),
        "apiStatus": detail.get("status"),
        "worldId": detail["worldId"],
        "bounds": ticket_json["bounds"],
        "blockCount": volume,
        "latestRevision": latest_revision,
        "syncedFromRevision": target_rev or 0,
        "devServerOnline": dev_online,
        "devServerId": dev_server_id,
        "localTicketDir": str(ticket_dir),
        "webUrl": f"{WEB_TICKET_BASE_URL}{short_id}",
    }
    return ticket_dir, summary


def ensure_staged(ticket_id_arg: str, *, config: ApiConfig | None = None) -> Path:
    ticket_dir = staged_ticket_path(ticket_id_arg)
    if (
        ticket_dir.is_dir()
        and (ticket_dir / "ticket.json").is_file()
        and (ticket_dir / "source.schem").is_file()
        and (ticket_dir / "candidate.schem").is_file()
    ):
        return ticket_dir
    staged, _ = sync_ticket(ticket_id_arg, config=config)
    return staged


def submit_ticket(
    ticket_id_arg: str,
    *,
    note: str | None = None,
    auto_apply: bool = True,
    wait_seconds: float = 20.0,
    config: ApiConfig | None = None,
) -> dict[str, object]:
    """Upload the staged candidate.schem as a new revision and auto-apply if dev server is online."""
    normalized = normalize_ticket_id(ticket_id_arg)
    work_root = get_work_root()
    dir_name = staged_dir_name(normalized)
    ticket_dir = work_root / "tickets" / dir_name
    candidate_path = ticket_dir / "candidate.schem"
    state_path = _state_file(work_root, dir_name)

    if not candidate_path.is_file() or not state_path.is_file():
        raise BridgeError(f"Staged ticket not found for {normalized}. Run 'sync' and edit candidate first.")

    state = json.loads(state_path.read_text(encoding="utf-8"))
    short_id = str(state["shortId"])
    bounds = state["bounds"]
    entities_b64 = state.get("preservedEntitiesB64")
    preserved_entities = base64.b64decode(entities_b64) if entities_b64 else None

    restored_bytes = restore_schem_for_api(candidate_path.read_bytes(), bounds, preserved_entities)
    fields = {"sourceType": "ARCHITECT_AI"}
    if note and note.strip():
        fields["note"] = note.strip()[:500]
    content_type, body = _build_multipart(fields, "file", f"{short_id}-candidate.schem", restored_bytes)

    api = config or load_api_config()
    put_status, put_body = _request_bytes(
        api,
        "PUT",
        f"build-tickets/{urllib.parse.quote(short_id)}/candidate",
        body=body,
        content_type=content_type,
        timeout=30.0,
    )
    if put_status != 200:
        raise BridgeError(f"Failed to submit candidate for {short_id} ({_extract_error(put_status, put_body)})")
    updated = json.loads(put_body.decode("utf-8"))
    new_revision = int(updated.get("latestRevision") or 0)

    result: dict[str, object] = {
        "ok": True,
        "command": "submit",
        "shortId": short_id,
        "revision": new_revision,
        "applied": False,
        "devServerOnline": False,
        "applyStatus": "SKIPPED" if not auto_apply else "PENDING",
        "manualApplyCommand": f"/build ticket apply {short_id} {new_revision}",
        "webUrl": f"{WEB_TICKET_BASE_URL}{short_id}",
    }
    if not auto_apply:
        return result

    apply_path = (
        f"build-tickets/{urllib.parse.quote(short_id)}/apply"
        f"?revision={new_revision}&source_label=ARCHITECT_AI"
    )
    app_status, app_body = _request_bytes(api, "POST", apply_path, body=b"", timeout=15.0)
    if app_status != 200:
        raise BridgeError(f"Candidate v{new_revision} saved, but apply request failed ({_extract_error(app_status, app_body)})")
    app_obj = json.loads(app_body.decode("utf-8"))
    result["devServerOnline"] = bool(app_obj.get("serverOnline"))
    result["devServerId"] = app_obj.get("serverId")

    if not app_obj.get("queued") or not app_obj.get("requestId"):
        result["applyStatus"] = str(app_obj.get("status") or "SERVER_OFFLINE")
        result["message"] = app_obj.get("message")
        return result

    request_id = str(app_obj["requestId"])
    result["applyRequestId"] = request_id
    deadline = time.monotonic() + max(1.0, wait_seconds)
    while time.monotonic() < deadline:
        poll_status, poll_body = _request_bytes(
            api, "GET", f"build-tickets/apply-requests/{urllib.parse.quote(request_id)}", timeout=10.0
        )
        if poll_status == 200:
            poll_obj = json.loads(poll_body.decode("utf-8"))
            st = str(poll_obj.get("status") or "")
            result["applyStatus"] = st
            if st == "SUCCEEDED":
                result["applied"] = True
                result["changedBlocks"] = poll_obj.get("changedBlocks")
                result["appliedBlockEntities"] = poll_obj.get("appliedBlockEntities")
                result["appliedEntities"] = poll_obj.get("appliedEntities")
                return result
            if st == "FAILED":
                result["applied"] = False
                result["errorMessage"] = poll_obj.get("errorMessage")
                return result
        time.sleep(0.5)

    result["message"] = (
        f"Candidate v{new_revision} saved and queued for {result.get('devServerId') or 'dev'}, "
        f"but completion timed out. Check in-game or run /build ticket apply {short_id} {new_revision}."
    )
    return result
