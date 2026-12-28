#!/usr/bin/env python3
"""
Standalone zero-dependency Python 3 pre-roll ad cache seeder for Raspberry Pi (Irish IP).

Captures complete RTÉ Raidió na Gaeltachta pre-roll ads via Triton HLS from segment #0,
deduplicates against POST /api/ads/lookup using 64-bit FNV-1a ADTS fingerprints (exact parity
with ad-cache.mjs), and submits unseen ads to POST /api/ads/submit using X-Admin-Key.

Zero pip/npm dependencies (Python 3.9+ stdlib only).
"""

from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_RNAG_HLS_URL = "https://www.rte.ie/manifests/rnag.m3u8"
DEFAULT_API_BASE_URL = "https://api.cloisfeicgaeilge.eu"
DEFAULT_USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
)

ADTS_SAMPLE_RATES = [
    96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350
]
ALLOWED_BROADCAST_ADTS_RATES = {32000, 44100, 48000}
FNV64_OFFSET = 0xCBF29CE484222325
FNV64_PRIME = 0x100000001B3
FNV64_MASK = 0xFFFFFFFFFFFFFFFF
CONSENSUS_TOLERANCE_MS = 80
MAX_COLLECTED_AD_BYTES = 1_300_000


def load_env_file(path: str) -> None:
    if not path or not os.path.isfile(path):
        return
    with open(path, "r", encoding="utf-8") as fh:
        for raw in fh:
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, val = line.split("=", 1)
            key = key.strip()
            val = val.strip()
            if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
                val = val[1:-1]
            if key and key not in os.environ:
                os.environ[key] = val


def decode_id3_text(buf: bytes, start: int, end: int) -> str:
    if start >= end:
        return ""
    enc = buf[start]
    body = buf[start + 1 : end]
    if enc == 3:
        return body.decode("utf-8", errors="replace").rstrip("\x00").strip()
    if enc in (1, 2):
        has_bom = len(body) >= 2 and body[:2] in (b"\xff\xfe", b"\xfe\xff")
        if enc == 1 and (not has_bom or body[:2] == b"\xff\xfe"):
            text = body[2:] if has_bom else body
            return text.decode("utf-16-le", errors="replace").rstrip("\x00").strip()
        text = body[2:] if has_bom else body
        return text.decode("utf-16-be", errors="replace").rstrip("\x00").strip()
    return body.decode("latin-1", errors="replace").rstrip("\x00").strip()


def parse_hls_aac_segment(buf: bytes) -> dict:
    id3_end = 0
    is_ad = False
    priv_ms = None
    cue_id = ""
    ad_id = ""
    tlen_ms = None
    n = len(buf)

    while id3_end + 10 <= n and buf[id3_end : id3_end + 3] == b"ID3":
        tag_start = id3_end
        version = buf[tag_start + 3]
        tag_size = (
            ((buf[tag_start + 6] & 0x7F) << 21)
            | ((buf[tag_start + 7] & 0x7F) << 14)
            | ((buf[tag_start + 8] & 0x7F) << 7)
            | (buf[tag_start + 9] & 0x7F)
        )
        next_end = min(n, tag_start + 10 + tag_size)
        if next_end <= tag_start + 10:
            id3_end = min(n, tag_start + 10)
            break

        pos = tag_start + 10
        while pos + 10 <= next_end:
            if buf[pos] == 0:
                break
            frame_id = buf[pos : pos + 4].decode("latin-1", errors="replace")
            if version >= 4:
                frame_size = (
                    ((buf[pos + 4] & 0x7F) << 21)
                    | ((buf[pos + 5] & 0x7F) << 14)
                    | ((buf[pos + 6] & 0x7F) << 7)
                    | (buf[pos + 7] & 0x7F)
                )
            else:
                frame_size = int.from_bytes(buf[pos + 4 : pos + 8], "big")
            data_start = pos + 10
            if frame_size <= 0 or frame_size > next_end - data_start:
                break
            data_end = data_start + frame_size

            if frame_id == "PRIV":
                nul = buf.find(b"\x00", data_start, data_end)
                if nul >= data_start and nul + 9 <= data_end:
                    owner = buf[data_start:nul].decode("latin-1", errors="replace")
                    if owner == "com.apple.streaming.transportStreamTimestamp":
                        pts90k = int.from_bytes(buf[nul + 1 : nul + 9], "big")
                        priv_ms = pts90k // 90
            elif frame_id == "TLEN":
                txt = decode_id3_text(buf, data_start, data_end)
                try:
                    val = float(txt)
                    if val > 0:
                        tlen_ms = int(round(val))
                except ValueError:
                    pass
            elif frame_id == "TIT2":
                if re.search(r"advertisement", decode_id3_text(buf, data_start, data_end), re.I):
                    is_ad = True
            elif frame_id == "TXXX":
                enc = buf[data_start]
                is_utf16 = enc in (1, 2)
                sep = -1
                if is_utf16:
                    for p in range(data_start + 1, data_end - 1, 2):
                        if buf[p] == 0 and buf[p + 1] == 0:
                            sep = p
                            break
                else:
                    sep = buf.find(b"\x00", data_start + 1, data_end)
                if sep > data_start:
                    desc = decode_id3_text(buf, data_start, sep).lower()
                    val_start = sep + (2 if is_utf16 else 1)
                    val_buf = bytes([enc]) + buf[val_start:data_end]
                    val = decode_id3_text(val_buf, 0, len(val_buf))
                    if desc == "ad_vast" or (desc == "cue_type" and val.lower() == "ad"):
                        is_ad = True
                    elif desc == "cue_id" and val:
                        cue_id = val
                    elif desc == "ad_id" and val:
                        ad_id = val

            pos = data_end

        if not is_ad and next_end > tag_start + 10:
            id3_text = buf[tag_start:next_end].decode("latin-1", errors="replace")
            if (
                "ad_vast" in id3_text
                or re.search(r"cue_type[^\x20-\x7e]*ad\b", id3_text, re.I)
                or re.search(r"advertisement", id3_text, re.I)
            ):
                is_ad = True
        id3_end = next_end

    return {
        "is_ad": is_ad,
        "priv_ms": priv_ms,
        "cue_id": cue_id,
        "ad_id": ad_id,
        "tlen_ms": tlen_ms,
        "id3_bytes": id3_end,
        "audio_bytes": buf[id3_end:],
    }


class TritonAdTracker:
    def __init__(self) -> None:
        self.active_ad_key = ""
        self.active_ad_end_pts_ms = None
        self.active_ad_segments_seen = 0
        self.active_ad_max_segments = 4
        self.has_seen_any_segment = False
        self.expired_keys: list[str] = []

    def _remember_expired(self, key: str) -> None:
        if not key:
            return
        if key in self.expired_keys:
            self.expired_keys.remove(key)
        self.expired_keys.append(key)
        if len(self.expired_keys) > 200:
            self.expired_keys = self.expired_keys[-200:]

    def is_segment_active_ad(
        self,
        *,
        is_ad_title: bool,
        parsed: dict,
        dur_sec: float = 9.98458,
        is_discontinuity: bool = False,
    ) -> bool:
        is_first = not self.has_seen_any_segment
        self.has_seen_any_segment = True
        has_ad_tag = bool(is_ad_title or parsed["is_ad"])
        if not has_ad_tag:
            if self.active_ad_key:
                self._remember_expired(self.active_ad_key)
                self.active_ad_key = ""
                self.active_ad_end_pts_ms = None
            return False

        ad_key = parsed["cue_id"] or parsed["ad_id"] or "default_ad"
        if is_discontinuity and ad_key == "default_ad" and self.active_ad_key == "default_ad":
            self.active_ad_key = ""
            self.active_ad_end_pts_ms = None
            self.active_ad_segments_seen = 0
        if ad_key in self.expired_keys:
            return False

        duration_ms = max(10000, min(90000, parsed["tlen_ms"] or 35000))
        pts_ms = parsed["priv_ms"]
        seg_dur_ms = max(1000, round((dur_sec or 9.98458) * 1000))

        if ad_key != self.active_ad_key:
            if self.active_ad_key:
                self._remember_expired(self.active_ad_key)
            self.active_ad_key = ad_key
            self.active_ad_segments_seen = 1
            self.active_ad_max_segments = max(1, round(duration_ms / seg_dur_ms))
            if pts_ms is not None:
                elapsed_into_first = pts_ms if (is_first and 0 <= pts_ms < duration_ms) else 0
                self.active_ad_end_pts_ms = (pts_ms - elapsed_into_first) + duration_ms
            else:
                self.active_ad_end_pts_ms = None
            return True

        self.active_ad_segments_seen += 1
        expired_by_pts = (
            pts_ms is not None
            and self.active_ad_end_pts_ms is not None
            and pts_ms >= self.active_ad_end_pts_ms - 1500
        )
        expired_by_count = (
            self.active_ad_end_pts_ms is None
            and self.active_ad_segments_seen > self.active_ad_max_segments
        )
        if expired_by_pts or expired_by_count:
            self._remember_expired(ad_key)
            self.active_ad_key = ""
            self.active_ad_end_pts_ms = None
            return False
        return True


def parse_hls_media_playlist(playlist_text: str, playlist_url: str) -> list[dict]:
    m = re.search(r"#EXT-X-MEDIA-SEQUENCE:(\d+)", playlist_text)
    media_seq = int(m.group(1)) if m else 0
    pending_dur = 0.0
    pending_is_ad = False
    pending_disc = False
    segments = []
    idx = 0

    for raw in playlist_text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line == "#EXT-X-DISCONTINUITY":
            pending_disc = True
            continue
        if line.startswith("#EXTINF:"):
            rest = line[len("#EXTINF:") :]
            if "," in rest:
                dur_str, title = rest.split(",", 1)
            else:
                dur_str, title = rest, ""
            try:
                pending_dur = float(dur_str.strip())
            except ValueError:
                pending_dur = 0.0
            pending_is_ad = bool(re.search(r"advertisement|\bad\b", title.strip(), re.I))
            continue
        if line.startswith("#"):
            continue
        segments.append(
            {
                "seq": media_seq + idx,
                "url": urllib.parse.urljoin(playlist_url, line),
                "dur_sec": pending_dur,
                "is_ad_title": pending_is_ad,
                "is_discontinuity": pending_disc,
            }
        )
        idx += 1
        pending_dur = 0.0
        pending_is_ad = False
        pending_disc = False

    return segments


def strip_leading_id3(buf: bytes) -> bytes:
    offset = 0
    n = len(buf)
    while offset + 10 <= n and buf[offset : offset + 3] == b"ID3":
        tag_size = (
            ((buf[offset + 6] & 0x7F) << 21)
            | ((buf[offset + 7] & 0x7F) << 14)
            | ((buf[offset + 8] & 0x7F) << 7)
            | (buf[offset + 9] & 0x7F)
        )
        nxt = offset + 10 + tag_size
        if nxt <= offset or nxt > n:
            break
        offset = nxt
    return buf[offset:] if offset > 0 else buf


def parse_adts_frames(raw_buf: bytes) -> dict:
    buf = strip_leading_id3(raw_buf)
    n = len(buf)
    frames: list[tuple[int, int]] = []
    pos = 0
    locked_sr = 0

    while pos + 7 <= n:
        if pos + 10 <= n and buf[pos : pos + 3] == b"ID3":
            tag_size = (
                ((buf[pos + 6] & 0x7F) << 21)
                | ((buf[pos + 7] & 0x7F) << 14)
                | ((buf[pos + 8] & 0x7F) << 7)
                | (buf[pos + 9] & 0x7F)
            )
            nxt = pos + 10 + tag_size
            if pos < nxt <= n:
                pos = nxt
                continue

        if buf[pos] == 0xFF and (buf[pos + 1] & 0xF6) == 0xF0:
            header_len = 7 if (buf[pos + 1] & 0x01) else 9
            sr_idx = (buf[pos + 2] >> 2) & 0x0F
            sr = ADTS_SAMPLE_RATES[sr_idx] if sr_idx < len(ADTS_SAMPLE_RATES) else 0
            frame_len = (
                ((buf[pos + 3] & 0x03) << 11)
                | (buf[pos + 4] << 3)
                | ((buf[pos + 5] >> 5) & 0x07)
            )
            if (
                sr not in ALLOWED_BROADCAST_ADTS_RATES
                or frame_len <= header_len
                or pos + frame_len > n
            ):
                pos += 1
                continue
            if locked_sr == 0:
                locked_sr = sr
            elif sr != locked_sr:
                pos += 1
                continue
            frames.append((pos + header_len, pos + frame_len))
            pos += frame_len
        else:
            pos += 1

    sample_rate = locked_sr or 44100
    duration_ms = round((len(frames) * 1024 * 1000) / sample_rate) if frames else 0
    return {
        "buf": buf,
        "frames": frames,
        "sample_rate": sample_rate,
        "duration_ms": duration_ms,
    }


def index_adts_hashes(buf: bytes, frames: list[tuple[int, int]], sample_rate: int = 44100) -> dict[str, int]:
    """Build FNV-1a 64-bit 4-frame ADTS hash index (exact parity with ad-cache.mjs)."""
    out: dict[str, int] = {}
    num_frames = len(frames)
    if num_frames < 4:
        return out

    mv = memoryview(buf)
    payloads = [mv[s:e] for (s, e) in frames]
    lengths = [e - s for (s, e) in frames]

    for i in range(num_frames - 3):
        if (
            lengths[i] < 32
            or lengths[i + 1] < 32
            or lengths[i + 2] < 32
            or lengths[i + 3] < 32
        ):
            continue
        if lengths[i] == lengths[i + 1] and payloads[i] == payloads[i + 1]:
            continue
        h = FNV64_OFFSET
        for k in range(4):
            ln = lengths[i + k]
            h = ((h ^ (ln & 0xFF)) * FNV64_PRIME) & FNV64_MASK
            h = ((h ^ ((ln >> 8) & 0xFF)) * FNV64_PRIME) & FNV64_MASK
            for b in payloads[i + k]:
                h = ((h ^ b) * FNV64_PRIME) & FNV64_MASK
        hx = f"{h:016x}"
        if hx not in out:
            out[hx] = round((i * 1024 * 1000) / sample_rate)
    return out


def find_fingerprint_match(entries: list[dict], hash_index: dict[str, int], min_hits: int = 2) -> dict | None:
    if not entries or not hash_index:
        return None
    best = None
    for entry in entries:
        fps = entry.get("fingerprints") if isinstance(entry, dict) else None
        if not isinstance(fps, list) or not fps:
            continue
        deltas = []
        for pair in fps:
            if not isinstance(pair, list) or len(pair) < 2:
                continue
            cached_off = pair[0]
            h_hex = str(pair[1] or "")
            local_off = hash_index.get(h_hex)
            if local_off is not None and isinstance(cached_off, (int, float)):
                deltas.append(local_off - int(cached_off))
        if len(deltas) < min_hits:
            continue
        best_count = 0
        best_median = deltas[0]
        for anchor in deltas:
            cluster = sorted(d for d in deltas if abs(d - anchor) <= CONSENSUS_TOLERANCE_MS)
            if len(cluster) > best_count:
                best_count = len(cluster)
                best_median = cluster[len(cluster) // 2]
        if best_count >= min_hits and (best is None or best_count > best["hits"]):
            best = {"entry": entry, "hits": best_count, "delta_ms": best_median}
    return best


def http_get(url: str, user_agent: str, timeout: float = 12.0) -> tuple[int, str, bytes]:
    req = urllib.request.Request(
        url,
        headers={"User-Agent": user_agent, "Accept-Encoding": "identity"},
        method="GET",
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.status, resp.geturl(), resp.read()


def http_post_json(
    url: str,
    payload: dict,
    headers: dict[str, str],
    timeout: float = 45.0,
    retries: int = 1,
) -> tuple[int, dict | None, str]:
    body = json.dumps(payload).encode("utf-8")
    all_headers = {
        "Content-Type": "application/json",
        "User-Agent": "CloisFeicGaeilgeSeeder/1.0",
        **headers,
    }
    last_err = None
    for attempt in range(retries + 1):
        req = urllib.request.Request(url, data=body, headers=all_headers, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                try:
                    data = json.loads(raw) if raw else None
                except json.JSONDecodeError:
                    data = None
                return resp.status, data, raw
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
            try:
                data = json.loads(raw) if raw else None
            except json.JSONDecodeError:
                data = None
            if exc.code in (502, 503, 504) and attempt < retries:
                time.sleep(3.0)
                continue
            return exc.code, data, raw
        except Exception as exc:  # noqa: BLE001
            last_err = exc
            if attempt < retries:
                time.sleep(3.0)
                continue
            raise
    raise RuntimeError(f"POST {url} failed: {last_err}")


def finalize_ad_run(run: dict | None, out_list: list[dict]) -> None:
    if not run or run["overflowed"] or not run["chunks"]:
        return
    if run["total_dur_ms"] < 4000 or run["total_dur_ms"] > 65_000:
        return
    started_at_beginning = (
        run["chained"] or run["first_priv_ms"] is None or run["first_priv_ms"] < 2500
    )
    if not started_at_beginning:
        return
    if run["tlen_ms"] > 0 and run["total_dur_ms"] < run["tlen_ms"] - 3500:
        return

    combined = b"".join(run["chunks"])
    parsed = parse_adts_frames(combined)
    if len(parsed["frames"]) < 180 or parsed["duration_ms"] < 4000 or parsed["duration_ms"] > 65_000:
        return
    digest = hashlib.sha256(combined[:8192]).hexdigest()[:16]
    out_list.append(
        {
            "ad_id": run["ad_id"],
            "tlen_ms": run["tlen_ms"] or parsed["duration_ms"],
            "duration_ms": parsed["duration_ms"],
            "frames_count": len(parsed["frames"]),
            "sample_rate": parsed["sample_rate"],
            "digest": digest,
            "audio_buf": combined,
            "parsed": parsed,
        }
    )


def run_probe_session(
    *,
    rnag_hls_url: str,
    user_agent: str,
    poll_interval_sec: float = 3.0,
    max_polls: int = 24,
    max_segments: int = 10,
    session_timeout_sec: float = 120.0,
) -> dict:
    t0 = time.monotonic()
    captured: list[dict] = []
    active_run: dict | None = None
    total_bytes = 0
    segments_fetched = 0
    stop_reason = "completed"

    def collect_segment(parsed: dict, dur_sec: float) -> None:
        nonlocal active_run
        key = parsed["cue_id"] or parsed["ad_id"] or "default_ad"
        seg_dur_ms = max(1000, round((dur_sec or 9.98458) * 1000))
        chained = False
        if active_run is not None and active_run["key"] != key:
            finalize_ad_run(active_run, captured)
            active_run = None
            chained = True
        if active_run is None:
            active_run = {
                "key": key,
                "ad_id": parsed["ad_id"] or parsed["cue_id"] or "",
                "tlen_ms": parsed["tlen_ms"] or 0,
                "first_priv_ms": parsed["priv_ms"],
                "chained": chained,
                "chunks": [],
                "total_bytes": 0,
                "total_dur_ms": 0,
                "overflowed": False,
            }
        if parsed["tlen_ms"] and not active_run["tlen_ms"]:
            active_run["tlen_ms"] = parsed["tlen_ms"]
        if parsed["ad_id"] and not active_run["ad_id"]:
            active_run["ad_id"] = parsed["ad_id"]
        audio = parsed["audio_bytes"]
        if active_run["total_bytes"] + len(audio) > MAX_COLLECTED_AD_BYTES:
            active_run["overflowed"] = True
            return
        active_run["chunks"].append(audio)
        active_run["total_bytes"] += len(audio)
        active_run["total_dur_ms"] += seg_dur_ms

    status, master_final_url, master_bytes = http_get(rnag_hls_url, user_agent, timeout=20.0)
    total_bytes += len(master_bytes)
    if status < 200 or status >= 300:
        raise RuntimeError(f"Master playlist HTTP {status}")
    master_text = master_bytes.decode("utf-8", errors="replace")

    if "#EXTINF:" in master_text:
        child_url = master_final_url
        initial_media_text = master_text
    else:
        child_line = next(
            (ln.strip() for ln in master_text.splitlines() if ln.strip() and not ln.strip().startswith("#")),
            "",
        )
        if not child_line:
            raise RuntimeError("No child playlist URL found in master manifest")
        child_url = urllib.parse.urljoin(master_final_url, child_line)
        initial_media_text = ""

    tracker = TritonAdTracker()
    last_seq = -1
    last_new_seg_at = time.monotonic()
    stale_polls = 0
    polls = 0
    done = False

    while not done and polls < max_polls and (time.monotonic() - t0) < session_timeout_sec:
        if polls == 0 and initial_media_text:
            media_text = initial_media_text
        else:
            pl_status, _, pl_bytes = http_get(child_url, user_agent, timeout=20.0)
            total_bytes += len(pl_bytes)
            if pl_status < 200 or pl_status >= 300:
                raise RuntimeError(f"Child playlist HTTP {pl_status}")
            media_text = pl_bytes.decode("utf-8", errors="replace")
        polls += 1

        segments = parse_hls_media_playlist(media_text, child_url)
        if not segments:
            stale_polls += 1
            if stale_polls >= 2:
                stop_reason = "empty_playlist"
                break
            time.sleep(poll_interval_sec)
            continue

        fresh = [s for s in segments if s["seq"] > last_seq]
        if not fresh:
            stale_polls += 1
            stale_for = time.monotonic() - last_new_seg_at
            ad_complete = bool(
                active_run
                and active_run["tlen_ms"] > 0
                and active_run["total_dur_ms"] >= active_run["tlen_ms"] - 3500
            )
            if ad_complete and stale_for >= max(13.0, poll_interval_sec * 2) and stale_polls >= 2:
                stop_reason = "ad_complete_stale_playlist"
                break
            if stale_for >= max(16.0, poll_interval_sec * 3) and stale_polls >= 3:
                stop_reason = "stale_playlist"
                break
            time.sleep(poll_interval_sec)
            continue

        stale_polls = 0
        last_new_seg_at = time.monotonic()

        for seg in fresh:
            if (time.monotonic() - t0) >= session_timeout_sec:
                stop_reason = "session_timeout"
                done = True
                break
            if segments_fetched >= max_segments:
                stop_reason = "max_segments"
                done = True
                break
            if (
                active_run is not None
                and not seg["is_ad_title"]
                and active_run["tlen_ms"] > 0
                and active_run["total_dur_ms"] >= active_run["tlen_ms"] - 1500
            ):
                stop_reason = "ad_finished_fast"
                done = True
                break

            last_seq = seg["seq"]
            seg_status, _, seg_bytes = http_get(seg["url"], user_agent, timeout=20.0)
            total_bytes += len(seg_bytes)
            if seg_status < 200 or seg_status >= 300:
                raise RuntimeError(f"Segment #{seg['seq']} HTTP {seg_status}")
            segments_fetched += 1

            parsed = parse_hls_aac_segment(seg_bytes)
            if tracker.is_segment_active_ad(
                is_ad_title=seg["is_ad_title"],
                parsed=parsed,
                dur_sec=seg["dur_sec"],
                is_discontinuity=seg["is_discontinuity"],
            ):
                collect_segment(parsed, seg["dur_sec"])
                continue

            stop_reason = "ad_finished_live_reached" if active_run is not None else "no_preroll_ad"
            done = True
            break

        if not done and polls < max_polls and (time.monotonic() - t0) < session_timeout_sec:
            time.sleep(poll_interval_sec)

    if active_run is not None:
        finalize_ad_run(active_run, captured)

    return {
        "captured_ads": captured,
        "bytes": total_bytes,
        "segments_fetched": segments_fetched,
        "stop_reason": stop_reason,
        "duration_ms": round((time.monotonic() - t0) * 1000),
    }


def run_self_test() -> int:
    # Verify exact 64-bit FNV-1a ADTS hash parity against ad-cache.mjs and Android HlsRamBufferParsingTest
    frame_len = 7 + 40
    buf = bytearray(5 * frame_len)
    for i in range(5):
        base = i * frame_len
        buf[base] = 0xFF
        buf[base + 1] = 0xF1
        buf[base + 2] = 0x40 | (4 << 2)  # AAC-LC 44.1 kHz
        buf[base + 3] = 0x80 | ((frame_len >> 11) & 0x03)
        buf[base + 4] = (frame_len >> 3) & 0xFF
        buf[base + 5] = ((frame_len & 0x07) << 5) | 0x1F
        buf[base + 6] = 0xFC
        for p in range(40):
            buf[base + 7 + p] = (i * 31 + (i >> 8) * 13 + p) & 0xFF

    parsed = parse_adts_frames(bytes(buf))
    assert parsed["sample_rate"] == 44100, parsed
    assert len(parsed["frames"]) == 5, parsed
    hashes = index_adts_hashes(parsed["buf"], parsed["frames"], parsed["sample_rate"])
    assert "e4bfddf168c3674d" in hashes, f"Missing expected hash 0: {hashes}"
    assert "4b30ea264f5965ed" in hashes, f"Missing expected hash 1: {hashes}"
    print("[PiAdSeeder] Self-test OK (64-bit FNV-1a ADTS hash parity verified)")
    return 0


def main() -> int:
    args = sys.argv[1:]
    if "--self-test" in args:
        return run_self_test()

    for a in args:
        if a.startswith("--env-file="):
            load_env_file(a.split("=", 1)[1])
    load_env_file(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".env"))

    dry_run = "--dry-run" in args
    check_auth = "--check-auth" in args
    sessions_env = os.environ.get("AD_PROBE_SESSIONS", "2")
    for a in args:
        if a.startswith("--sessions="):
            sessions_env = a.split("=", 1)[1]
    sessions = max(1, min(5, int(sessions_env)))

    api_base = os.environ.get("API_BASE_URL", DEFAULT_API_BASE_URL).strip().rstrip("/")
    admin_key = os.environ.get("ADMIN_KEY", "").strip()
    app_secret = os.environ.get("APP_SECRET", "").strip()
    rnag_url = os.environ.get("RNAG_HLS_URL", DEFAULT_RNAG_HLS_URL).strip()
    user_agent = os.environ.get("AD_PROBE_USER_AGENT", DEFAULT_USER_AGENT).strip()

    if not dry_run and not admin_key:
        print("[PiAdSeeder] ERROR: ADMIN_KEY is required (or pass --dry-run)", file=sys.stderr)
        return 1

    def make_headers(include_admin: bool = False) -> dict[str, str]:
        h: dict[str, str] = {}
        if app_secret:
            h["X-App-Secret"] = app_secret
        if include_admin and admin_key:
            h["X-Admin-Key"] = admin_key
        return h

    if check_auth:
        lk_st, lk_data, _ = http_post_json(
            f"{api_base}/api/ads/lookup",
            {"adId": "", "tlenMs": 0},
            make_headers(False),
            timeout=20.0,
            retries=2,
        )
        sub_st, sub_data, sub_raw = http_post_json(
            f"{api_base}/api/ads/submit",
            {"adId": "auth-check", "tlenMs": 1000, "audioBase64": "aW52YWxpZA=="},
            make_headers(True),
            timeout=20.0,
            retries=2,
        )
        cands = len((lk_data or {}).get("candidates") or []) if isinstance(lk_data, dict) else 0
        print(
            f"[PiAdSeeder] Auth check: lookup=HTTP {lk_st} (candidates={cands}), "
            f"submit=HTTP {sub_st} ({(sub_data or {}).get('error') or sub_raw[:80]})"
        )
        return 0 if (lk_st == 200 and sub_st == 400) else 1

    print(
        f"[PiAdSeeder] Starting | sessions={sessions} dryRun={dry_run} "
        f"api={api_base} source={rnag_url}",
        flush=True,
    )

    seen_digests: set[str] = set()
    ads_captured = 0
    ads_hits = 0
    ads_new_irish = 0
    ads_new_non_irish = 0
    ads_errors = 0
    total_bytes = 0
    quota_exhausted = False

    for idx in range(sessions):
        if quota_exhausted:
            break
        if idx > 0:
            time.sleep(2.0)
        try:
            sess = run_probe_session(rnag_hls_url=rnag_url, user_agent=user_agent)
        except Exception as exc:  # noqa: BLE001
            print(f"[PiAdSeeder] Session {idx + 1} error: {exc}", file=sys.stderr, flush=True)
            continue

        total_bytes += sess["bytes"]
        ads_captured += len(sess["captured_ads"])
        print(
            f"[PiAdSeeder] Session {idx + 1}: stop={sess['stop_reason']} "
            f"segs={sess['segments_fetched']} ads={len(sess['captured_ads'])} "
            f"bytes={sess['bytes']} dur={sess['duration_ms']}ms",
            flush=True,
        )

        for ad in sess["captured_ads"]:
            if quota_exhausted:
                break
            if ad["digest"] in seen_digests:
                ads_hits += 1
                continue
            seen_digests.add(ad["digest"])
            print(
                f"[PiAdSeeder] Captured ad: adId={ad['ad_id'] or '(none)'} "
                f"tlen={ad['tlen_ms']}ms dur={ad['duration_ms']}ms "
                f"frames={ad['frames_count']} bytes={len(ad['audio_buf'])}",
                flush=True,
            )
            if dry_run:
                continue

            # 1. Lookup first to avoid uploading / re-transcribing already cached ads
            try:
                lk_status, lk_data, _ = http_post_json(
                    f"{api_base}/api/ads/lookup",
                    {"adId": ad["ad_id"], "tlenMs": ad["tlen_ms"]},
                    make_headers(False),
                    timeout=20.0,
                    retries=2,
                )
            except Exception as exc:  # noqa: BLE001
                print(f"[PiAdSeeder] Lookup warning: {exc}", file=sys.stderr, flush=True)
                lk_status, lk_data = 0, None

            if lk_status == 200 and isinstance(lk_data, dict):
                candidates = lk_data.get("candidates") or []
                if candidates:
                    parsed = ad["parsed"]
                    hash_index = index_adts_hashes(
                        parsed["buf"], parsed["frames"], parsed["sample_rate"]
                    )
                    hit = find_fingerprint_match(candidates, hash_index, min_hits=2)
                    if hit:
                        ads_hits += 1
                        entry = hit["entry"]
                        known_ids = entry.get("adIds") or []
                        if ad["ad_id"] and ad["ad_id"] not in known_ids:
                            try:
                                http_post_json(
                                    f"{api_base}/api/ads/lookup",
                                    {
                                        "adId": ad["ad_id"],
                                        "tlenMs": ad["tlen_ms"],
                                        "hitCacheKey": entry.get("cacheKey", ""),
                                    },
                                    make_headers(True),
                                    timeout=15.0,
                                    retries=1,
                                )
                            except Exception:  # noqa: BLE001
                                pass
                        print(
                            f"[PiAdSeeder] Cache hit ({ad['ad_id'] or 'anon'}, "
                            f"status={entry.get('status')}, hits={hit['hits']}, 0 tokens)",
                            flush=True,
                        )
                        continue

            # 2. Cache miss -> submit to Fly.io backend with X-Admin-Key
            try:
                sub_status, sub_data, sub_raw = http_post_json(
                    f"{api_base}/api/ads/submit",
                    {
                        "adId": ad["ad_id"],
                        "tlenMs": ad["tlen_ms"],
                        "audioBase64": base64.b64encode(ad["audio_buf"]).decode("ascii"),
                    },
                    make_headers(True),
                    timeout=60.0,
                    retries=1,
                )
            except Exception as exc:  # noqa: BLE001
                ads_errors += 1
                print(f"[PiAdSeeder] Submit error: {exc}", file=sys.stderr, flush=True)
                continue

            if sub_status == 429:
                quota_exhausted = True
                print(
                    f"[PiAdSeeder] Quota/budget limit reached (HTTP 429): {sub_raw[:160]}",
                    flush=True,
                )
                break
            if sub_status != 200 or not isinstance(sub_data, dict):
                ads_errors += 1
                print(
                    f"[PiAdSeeder] Submit HTTP {sub_status}: {sub_raw[:160]}",
                    file=sys.stderr,
                    flush=True,
                )
                continue

            entry = sub_data.get("entry") or {}
            if sub_data.get("cached"):
                ads_hits += 1
            elif entry.get("status") == "irish":
                ads_new_irish += 1
            else:
                ads_new_non_irish += 1
            print(
                f"[PiAdSeeder] Submitted ({ad['ad_id'] or 'anon'}): "
                f"cached={bool(sub_data.get('cached'))} status={entry.get('status')} "
                f"category={entry.get('category')} cues={len(entry.get('cues') or [])}",
                flush=True,
            )

    print(
        f"[PiAdSeeder] Summary: captured={ads_captured} hits={ads_hits} "
        f"newIrish={ads_new_irish} newNonIrish={ads_new_non_irish} "
        f"errors={ads_errors} bytes={total_bytes} quotaExhausted={quota_exhausted}",
        flush=True,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
