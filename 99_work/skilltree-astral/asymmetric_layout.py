"""非対称クラスター円盤（PoE 2風）レイアウトの決定論的生成と幾何検証。

設計原則：
1. 中央聖域（r < 14.5）にノード・接続線を一切置かない（将来の新ポイント孤立強ノード＋円状拡張リング用）。
2. 0PP 7ノードで開始リング（r ≈ 16.5）を組み、そこからうねる非対称 PP 4幹線を伸ばす。
3. 下位職ほど中央寄り、上位職ほど外周寄り（冒険者 r=19..35 → 一次職 r=36..55 → 二次職 r=56..77.5）。
4. 同心円の二重リング構造を廃止し、「うねる主街道＋大小多様なクラスター塊（二重三日月・密集大輪・滴・三叉扇）
   ＋部分連絡路＋大胆な星間余白」を4象限それぞれ異なる重心・疎密・エッジ構造で組む。
5. 全体を引いて見たときに外縁が半径 r ≈ 77 の大きな丸（円盤）に収まる。
"""
from __future__ import annotations

import math
from collections import deque
from pathlib import Path
import json


# =============================================================================
# 座標系・セクター角度・幾何ユーティリティ
# =============================================================================

def pp_angle(direction: str, r: float) -> float:
    """4本のPP幹線の中心角（度数法、東=0°, 南=+90°, 西=180°, 北=-90°）。"""
    t = max(0.0, r - 16.5)
    if direction == "N":
        return -96.0 + 4.2 * math.sin(t / 14.5) - 1.5 * math.sin(t / 7.8)
    if direction == "E":
        return -9.0 - 4.4 * math.sin(t / 16.5) + 1.5 * math.cos(t / 9.2)
    if direction == "S":
        return 83.4 + 4.2 * math.sin(t / 14.8) - 1.4 * math.cos(t / 8.8)
    if direction == "W":
        return 174.5 - 3.9 * math.sin(t / 16.0) + 1.5 * math.sin(t / 8.3)
    raise ValueError(direction)


def _angle_diff_cw(start_deg: float, end_deg: float) -> float:
    d = (end_deg - start_deg) % 360.0
    return d if d > 0 else 360.0


SECTOR_BOUNDS = {
    "NW": ("W", "N"),
    "NE": ("N", "E"),
    "SE": ("E", "S"),
    "SW": ("S", "W"),
}


def sector_span(quadrant: str, r: float, margin_blocks: float = 4.7) -> tuple[float, float]:
    left_pp, right_pp = SECTOR_BOUNDS[quadrant]
    a0 = pp_angle(left_pp, r)
    a1 = pp_angle(right_pp, r)
    span = _angle_diff_cw(a0, a1)
    pad = math.degrees(margin_blocks / max(r, 12.0))
    return a0 + pad, max(10.0, span - 2.0 * pad)


def sp(quadrant: str, r: float, s: float, margin_blocks: float = 4.7) -> tuple[float, float]:
    """正規化セクター位置 s in [0, 1] のブロック座標 (x, z)。"""
    a0, span = sector_span(quadrant, r, margin_blocks)
    rad = math.radians(a0 + span * s)
    return r * math.cos(rad), r * math.sin(rad)


def polar_xy(r: float, deg: float) -> tuple[float, float]:
    rad = math.radians(deg)
    return r * math.cos(rad), r * math.sin(rad)


def to_tenths(x: float, z: float) -> tuple[int, int]:
    return int(round(x * 10)), int(round(z * 10))


def local_frame(x: float, z: float) -> tuple[tuple[float, float], tuple[float, float]]:
    r = math.hypot(x, z) or 1.0
    return (x / r, z / r), (-z / r, x / r)


def offset_local(base: tuple[float, float], dr: float, dt: float) -> tuple[float, float]:
    ur, ut = local_frame(*base)
    return base[0] + ur[0] * dr + ut[0] * dt, base[1] + ur[1] * dr + ut[1] * dt


def rot_local(center: tuple[float, float], dr: float, dt: float, tilt_deg: float = 0.0) -> tuple[float, float]:
    ur, ut = local_frame(*center)
    rad = math.radians(tilt_deg)
    c, s = math.cos(rad), math.sin(rad)
    rdr = dr * c - dt * s
    rdt = dr * s + dt * c
    return center[0] + ur[0] * rdr + ut[0] * rdt, center[1] + ur[1] * rdr + ut[1] * rdt


def lerp2(a: tuple[float, float], b: tuple[float, float], t: float) -> tuple[float, float]:
    return a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t


def _orient(a, b, c) -> int:
    return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])


def seg_intersects(a, b, c, d) -> bool:
    for axis in (0, 1):
        if max(a[axis], b[axis]) < min(c[axis], d[axis]) or max(c[axis], d[axis]) < min(a[axis], b[axis]):
            return False
    return _orient(a, b, c) * _orient(a, b, d) <= 0 and _orient(c, d, a) * _orient(c, d, b) <= 0


def point_seg_dist(px: float, pz: float, ax: float, az: float, bx: float, bz: float) -> float:
    dx, dz = bx - ax, bz - az
    l2 = dx * dx + dz * dz
    if l2 == 0:
        return math.hypot(px - ax, pz - az)
    t = max(0.0, min(1.0, ((px - ax) * dx + (pz - az) * dz) / l2))
    return math.hypot(px - (ax + t * dx), pz - (az + t * dz))


def check_planar(pos_t: dict, edges: list[tuple], min_dist_t: int = 19, min_edge_clear: float = 1.05) -> tuple[float, list, list, float, list]:
    keys = list(pos_t.keys())
    close = []
    min_sq = 10**18
    for i in range(len(keys)):
        a = keys[i]
        ax, az = pos_t[a]
        for j in range(i + 1, len(keys)):
            b = keys[j]
            bx, bz = pos_t[b]
            sq = (ax - bx) ** 2 + (az - bz) ** 2
            if sq < min_sq:
                min_sq = sq
            if sq < min_dist_t * min_dist_t:
                close.append((a, b, math.sqrt(sq) / 10.0))
    cross = []
    for i in range(len(edges)):
        a, b = edges[i]
        pa, pb = pos_t[a], pos_t[b]
        for j in range(i + 1, len(edges)):
            c, d = edges[j]
            if a in (c, d) or b in (c, d):
                continue
            if seg_intersects(pa, pb, pos_t[c], pos_t[d]):
                cross.append((a, b, c, d))
    min_ec = 1e9
    edge_close = []
    pad = int(math.ceil(min_edge_clear * 10)) + 2
    for n, (nx, nz) in pos_t.items():
        for a, b in edges:
            if n in (a, b):
                continue
            ax, az = pos_t[a]
            bx, bz = pos_t[b]
            if max(ax, bx) + pad < nx or min(ax, bx) - pad > nx or max(az, bz) + pad < nz or min(az, bz) - pad > nz:
                continue
            d = point_seg_dist(nx / 10.0, nz / 10.0, ax / 10.0, az / 10.0, bx / 10.0, bz / 10.0)
            if d < min_ec:
                min_ec = d
            if d < min_edge_clear:
                edge_close.append((n, a, b, d))
    return math.sqrt(min_sq) / 10.0, close, cross, min_ec, edge_close


def shortest_dists(start, edges: list[tuple], allowed=None) -> dict:
    adj = {}
    for a, b in edges:
        adj.setdefault(a, []).append(b)
        adj.setdefault(b, []).append(a)
    dist = {start: 0}
    q = deque([start])
    while q:
        u = q.popleft()
        for v in adj.get(u, ()):
            if (allowed is None or v in allowed) and v not in dist:
                dist[v] = dist[u] + 1
                q.append(v)
    return dist


def relax_spacing(
    pos_f: dict[str, tuple[float, float]],
    edges: list[tuple[str, str]],
    fixed: set[str] | None = None,
    min_dist: float = 2.08,
    min_edge_dist: float = 1.22,
    max_r: float = 77.2,
    min_r: float = 16.0,
    iters: int = 60,
    quadrant: str | None = None,
) -> dict[str, tuple[float, float]]:
    """交差を増やさず、近接ノード対およびノード〜非接続辺をそっと押し離す決定論的な局所緩和。"""
    fixed = fixed or set()
    pts = {k: [v[0], v[1]] for k, v in pos_f.items()}

    # 非接続辺チェック用にノードのインシデント辺リストを作る
    incident_edges = {k: [] for k in pts}
    for idx, (a, b) in enumerate(edges):
        incident_edges[a].append(idx)
        incident_edges[b].append(idx)

    keys = sorted(pts.keys())

    def inside_sector(x: float, z: float) -> bool:
        r = math.hypot(x, z)
        if r < min_r or r > max_r:
            return False
        if quadrant is None:
            return True
        a0, span = sector_span(quadrant, r, margin_blocks=4.3)
        deg = math.degrees(math.atan2(z, x))
        rel = (deg - a0) % 360.0
        return 0.0 <= rel <= span

    def causes_crossing(node_key: str, nx: float, nz: float) -> bool:
        old = pts[node_key]
        pts[node_key] = [nx, nz]
        bad = False
        for ei in incident_edges[node_key]:
            a, b = edges[ei]
            pa = to_tenths(*pts[a])
            pb = to_tenths(*pts[b])
            for ej, (c, d) in enumerate(edges):
                if ej == ei or a in (c, d) or b in (c, d):
                    continue
                if seg_intersects(pa, pb, to_tenths(*pts[c]), to_tenths(*pts[d])):
                    bad = True
                    break
            if bad:
                break
        pts[node_key] = old
        return bad

    for _ in range(iters):
        moved = False
        for i in range(len(keys)):
            a = keys[i]
            for j in range(i + 1, len(keys)):
                b = keys[j]
                dx = pts[b][0] - pts[a][0]
                dz = pts[b][1] - pts[a][1]
                d = math.hypot(dx, dz)
                if d >= min_dist:
                    continue
                if d < 1e-6:
                    dx, dz, d = 1.0, 0.0, 1.0
                push = (min_dist - d) * 0.55 + 0.03
                ux, uz = dx / d, dz / d
                if a not in fixed:
                    nx, nz = pts[a][0] - ux * push, pts[a][1] - uz * push
                    if inside_sector(nx, nz) and not causes_crossing(a, nx, nz):
                        pts[a][0], pts[a][1] = nx, nz
                        moved = True
                if b not in fixed:
                    nx, nz = pts[b][0] + ux * push, pts[b][1] + uz * push
                    if inside_sector(nx, nz) and not causes_crossing(b, nx, nz):
                        pts[b][0], pts[b][1] = nx, nz
                        moved = True
        # ノード〜非接続辺のクリアランス確保（台座と導線ビームの誤認接触を防ぐ）
        for n in keys:
            px, pz = pts[n]
            for a, b in edges:
                if n in (a, b):
                    continue
                ax, az = pts[a]
                bx, bz = pts[b]
                if max(ax, bx) + min_edge_dist < px or min(ax, bx) - min_edge_dist > px:
                    continue
                if max(az, bz) + min_edge_dist < pz or min(az, bz) - min_edge_dist > pz:
                    continue
                dx, dz = bx - ax, bz - az
                l2 = dx * dx + dz * dz
                if l2 < 1e-9:
                    continue
                t = max(0.0, min(1.0, ((px - ax) * dx + (pz - az) * dz) / l2))
                cx, cz = ax + t * dx, az + t * dz
                ox, oz = px - cx, pz - cz
                d = math.hypot(ox, oz)
                if d >= min_edge_dist:
                    continue
                if d < 1e-6:
                    # 辺の法線方向へ押し出す
                    L = math.sqrt(l2)
                    ux, uz = -dz / L, dx / L
                else:
                    ux, uz = ox / d, oz / d
                push = (min_edge_dist - d) * 0.55 + 0.04
                if n not in fixed:
                    nx, nz = px + ux * push, pz + uz * push
                    if inside_sector(nx, nz) and not causes_crossing(n, nx, nz):
                        pts[n][0], pts[n][1] = nx, nz
                        px, pz = nx, nz
                        moved = True
                # 辺の端点も少し反対方向へ逃がす
                epush = push * 0.35
                for end_k in (a, b):
                    if end_k not in fixed:
                        ex, ez = pts[end_k][0] - ux * epush, pts[end_k][1] - uz * epush
                        if inside_sector(ex, ez) and not causes_crossing(end_k, ex, ez):
                            pts[end_k][0], pts[end_k][1] = ex, ez
                            moved = True
        if not moved:
            break
    return {k: (v[0], v[1]) for k, v in pts.items()}


# =============================================================================
# 汎用クラスタービルダー（PoE 2風の多彩な形状）
# =============================================================================

def place_polyline(pts: list[tuple[float, float]], count: int) -> list[tuple[float, float]]:
    if count == 1:
        return [pts[0]]
    cum = [0.0]
    for a, b in zip(pts, pts[1:]):
        cum.append(cum[-1] + math.hypot(b[0] - a[0], b[1] - a[1]))
    total = cum[-1]
    out = []
    for i in range(count):
        target = total * i / (count - 1)
        seg = 0
        while seg < len(pts) - 2 and cum[seg + 1] < target:
            seg += 1
        seg_len = max(1e-9, cum[seg + 1] - cum[seg])
        u = (target - cum[seg]) / seg_len
        out.append(lerp2(pts[seg], pts[seg + 1], u))
    return out


def cluster_ring_pts(
    center: tuple[float, float],
    n: int,
    rx: float,
    rt: float,
    tilt_deg: float = 0.0,
    start_angle_deg: float = 180.0,
) -> list[tuple[float, float]]:
    out = []
    for i in range(n):
        a = math.radians(start_angle_deg + 360.0 * i / n)
        out.append(rot_local(center, rx * math.cos(a), rt * math.sin(a), tilt_deg))
    return out


def cluster_crescent_pts(
    anchor: tuple[float, float],
    n: int,
    radius: float,
    arc_deg: float,
    tilt_deg: float = 0.0,
    inward: bool = False,
) -> list[tuple[float, float]]:
    sign = -1.0 if inward else 1.0
    out = []
    for i in range(n):
        u = (i / (n - 1)) * 2.0 - 1.0 if n > 1 else 0.0
        a = math.radians(u * (arc_deg * 0.5))
        out.append(rot_local(anchor, sign * radius * math.cos(a), radius * math.sin(a), tilt_deg))
    return out


def cluster_double_arc(
    base: tuple[float, float],
    inner_n: int,
    outer_n: int,
    r_in: float,
    r_out: float,
    arc_deg: float,
    tilt_deg: float = 0.0,
    inward: bool = False,
) -> tuple[list[tuple[float, float]], list[tuple[float, float]]]:
    inner = cluster_crescent_pts(base, inner_n, r_in, arc_deg * 0.82, tilt_deg, inward)
    outer = cluster_crescent_pts(base, outer_n, r_out, arc_deg, tilt_deg, inward)
    return inner, outer


def cluster_fan_3(
    entry: tuple[float, float],
    left_len: int,
    mid_len: int,
    right_len: int,
    step: float = 2.35,
    spread_deg: float = 46.0,
    tilt_deg: float = 0.0,
    inward: bool = False,
) -> tuple[list[tuple[float, float]], list[tuple[float, float]], list[tuple[float, float]]]:
    sign = -1.0 if inward else 1.0
    def arm(count: int, ang: float) -> list[tuple[float, float]]:
        rad = math.radians(ang)
        return [
            rot_local(entry, sign * step * i * math.cos(rad), step * i * math.sin(rad), tilt_deg)
            for i in range(1, count + 1)
        ]
    return arm(left_len, -spread_deg), arm(mid_len, 0.0), arm(right_len, spread_deg)


# =============================================================================
# 1. 開始リング（0PP 7ノード）＋ うねる非対称 PP 4幹線（計135ノード）
# =============================================================================

START_RING_SPECS = (
    (1049, 16.5, -96.0, "PP_N"),     # パワー (0PP)
    (1050, 16.6, -48.0, "ADV_NE"),   # テクニック (0PP)
    (1052, 16.5, -5.0, "PP_E"),      # アジリティ (0PP)
    (1055, 16.6, 51.0, "ADV_SE"),    # タフネス (0PP) + PP_S 起点
    (1047, 16.7, 107.0, "ADV_SW"),   # メディテーション (0PP, root)
    (1048, 16.5, 163.0, "PP_W"),     # マインド (0PP)
    (1054, 16.6, -145.0, "ADV_NW"),  # ラック (0PP)
)

ADVENTURER_RING_ANCHOR = {
    "NW": 1054,
    "NE": 1050,
    "SE": 1055,
    "SW": 1047,
}

PP_ARMS = (
    ("N", 1049, [1056, 1057, 1058], [1059, 1074, 1075], 1084, list(range(1495, 1502)), 2468),
    ("E", 1052, [1060, 1061, 1062], [1063, 1072, 1073], 1081, [1502, 1503, 1504, 1511, 1512, 1513, 1514], 2486),
    ("S", 1055, [1064, 1065, 1066], [1067, 1076, 1077], 1082, list(range(1515, 1522)), 2504),
    ("W", 1048, [1068, 1069, 1070], [1071, 1078, 1079], 1083, list(range(1488, 1495)), 2522),
)


def build_pp_layout() -> tuple[dict[int, tuple[int, int]], list[tuple[int, int]]]:
    pos_f: dict[int, tuple[float, float]] = {}
    edges: list[tuple[int, int]] = []

    ring_ids = [item[0] for item in START_RING_SPECS]
    for nid, r, deg, _ in START_RING_SPECS:
        pos_f[nid] = polar_xy(r, deg)
    for i in range(len(ring_ids)):
        edges.append((ring_ids[i], ring_ids[(i + 1) % len(ring_ids)]))

    def place_on_pp(direction: str, r: float, dt: float) -> tuple[float, float]:
        return offset_local(polar_xy(r, pp_angle(direction, r)), 0.0, dt)

    arm_styles = {
        "N": dict(
            r_loop=(19.8, 22.4, 25.0), dt_a=(-1.5, -2.3, -1.5), dt_b=(1.2, 1.6, 1.1), r_major=27.5, dt_major=-0.2,
            r_outer=(30.0, 32.5, 35.1, 37.6, 40.1, 37.6, 42.6),
            dt_outer=(0.1, 0.5, 0.2, -1.7, 0.2, 1.9, 0.4),
            tail_step=2.24, tail_loop_at=7, tail_loop_side=1,
        ),
        "E": dict(
            r_loop=(19.7, 22.3, 24.9), dt_a=(-1.1, -1.6, -1.1), dt_b=(1.6, 2.3, 1.5), r_major=27.3, dt_major=0.3,
            r_outer=(29.8, 32.3, 34.8, 37.3, 39.8, 37.3, 42.3),
            dt_outer=(0.2, -0.3, -0.2, -1.9, -0.3, 1.6, -0.2),
            tail_step=2.20, tail_loop_at=3, tail_loop_side=-1,
        ),
        "S": dict(
            r_loop=(20.4, 23.0, 25.6), dt_a=(-1.6, -2.2, -1.5), dt_b=(1.4, 1.9, 1.3), r_major=28.1, dt_major=0.0,
            r_outer=(30.6, 33.1, 35.6, 38.2, 40.7, 38.2, 43.2),
            dt_outer=(-0.2, 0.1, 0.3, -1.6, 0.3, 2.0, 0.0),
            tail_step=2.22, tail_loop_at=9, tail_loop_side=1,
        ),
        "W": dict(
            r_loop=(19.8, 22.4, 25.0), dt_a=(-1.3, -1.9, -1.2), dt_b=(1.5, 2.2, 1.4), r_major=27.4, dt_major=-0.2,
            r_outer=(29.9, 32.4, 34.9, 37.4, 39.9, 37.4, 42.4),
            dt_outer=(0.0, 0.4, -0.1, -1.8, -0.2, 1.8, 0.1),
            tail_step=2.20, tail_loop_at=5, tail_loop_side=-1,
        ),
    }

    for direction, anchor, route_a, route_b, major, outer, first in PP_ARMS:
        st = arm_styles[direction]
        for i, nid in enumerate(route_a):
            pos_f[nid] = place_on_pp(direction, st["r_loop"][i], st["dt_a"][i])
        for i, nid in enumerate(route_b):
            pos_f[nid] = place_on_pp(direction, st["r_loop"][i], st["dt_b"][i])
        pos_f[major] = place_on_pp(direction, st["r_major"], st["dt_major"])
        edges.extend([(anchor, route_a[0]), (route_a[0], route_a[1]), (route_a[1], route_a[2]), (route_a[2], major)])
        edges.extend([(anchor, route_b[0]), (route_b[0], route_b[1]), (route_b[1], route_b[2]), (route_b[2], major)])

        a, b, fork, left_tip, join, right_tip, end = outer
        for nid, r_val, dt_val in zip(outer, st["r_outer"], st["dt_outer"]):
            pos_f[nid] = place_on_pp(direction, r_val, dt_val)
        edges.extend([(major, a), (a, b), (b, fork), (fork, left_tip), (fork, right_tip),
                      (left_tip, join), (right_tip, join), (join, end)])

        # 尾部18ノード：非対称の滴ループ(6ノード)＋外周での小枝分岐(2ノード)
        tail = list(range(first, first + 18))
        r0 = st["r_outer"][-1] + 2.35
        dr = st["tail_step"]
        k = st["tail_loop_at"]
        side = st["tail_loop_side"]

        pre = tail[:k]
        c_entry, c_l1, c_l2, c_r1, c_r2, c_tip = tail[k:k + 6]
        rest = tail[k + 6:]
        spur = rest[-3:-1] if len(rest) >= 4 else []
        post = [n for n in rest if n not in spur]

        step = 0
        prev = end
        for nid in pre:
            r_cur = r0 + step * dr
            wiggle = 0.85 * math.sin(step * 0.72 + side)
            pos_f[nid] = place_on_pp(direction, r_cur, wiggle)
            edges.append((prev, nid))
            prev = nid
            step += 1

        r_e = r0 + step * dr
        pos_f[c_entry] = place_on_pp(direction, r_e, 0.1 * side)
        edges.append((prev, c_entry))
        pos_f[c_l1] = place_on_pp(direction, r_e + 1.0 * dr, -1.75 * side)
        pos_f[c_l2] = place_on_pp(direction, r_e + 2.0 * dr, -1.95 * side)
        pos_f[c_r1] = place_on_pp(direction, r_e + 1.0 * dr, 1.40 * side)
        pos_f[c_r2] = place_on_pp(direction, r_e + 2.0 * dr, 1.30 * side)
        pos_f[c_tip] = place_on_pp(direction, r_e + 3.0 * dr, 0.0)
        edges.extend([
            (c_entry, c_l1), (c_l1, c_l2), (c_l2, c_tip),
            (c_entry, c_r1), (c_r1, c_r2), (c_r2, c_tip),
        ])
        prev = c_tip
        step += 4

        spur_anchor_idx = max(0, len(post) - 3)
        for idx, nid in enumerate(post):
            r_cur = r0 + step * dr
            wiggle = 0.95 * math.sin((idx + 1) * 0.65) * side
            pos_f[nid] = place_on_pp(direction, r_cur, wiggle)
            edges.append((prev, nid))
            if spur and idx == spur_anchor_idx:
                s0, s1 = spur
                pos_f[s0] = place_on_pp(direction, r_cur + 1.1, -2.2 * side)
                pos_f[s1] = place_on_pp(direction, r_cur + 3.2, -2.5 * side)
                edges.extend([(nid, s0), (s0, s1)])
            prev = nid
            step += 1

    # 開始リングから PP-S / PP-W の滑らかな導入
    pos_f[1064] = polar_xy(20.1, 66.0)
    pos_f[1067] = polar_xy(19.9, 75.5)
    pos_f[1065] = polar_xy(22.7, 71.5)
    pos_f[1076] = polar_xy(22.6, 81.2)
    pos_f[1066] = polar_xy(25.4, 76.0)
    pos_f[1077] = polar_xy(25.3, 83.8)
    pos_f[1068] = polar_xy(19.9, 169.0)
    pos_f[1071] = polar_xy(19.9, 176.5)

    # 全体を 77.2 ブロック以内に軽く収める（PP-N/PP-S 先端が 77.5 超えないよう調整）
    for nid, (x, z) in list(pos_f.items()):
        r = math.hypot(x, z)
        if r > 76.8:
            sc = 76.8 / r
            pos_f[nid] = (x * sc, z * sc)

    pos_f = relax_spacing(pos_f, edges, fixed=set(ring_ids), min_dist=2.05, max_r=77.0, min_r=16.0, iters=40)
    return {nid: to_tenths(x, z) for nid, (x, z) in pos_f.items()}, edges


# =============================================================================
# 2. 冒険者領域（各象限 30ノード＋NEジャスト回避1350、r = 19.5 .. 35.5）
# =============================================================================

ADV_SLOTS = (
    "E", "A1", "B1", "A2", "B2", "N1", "D1", "D2", "D3", "K",
    "C1L", "W0L", "W1L", "W2L", "W3L", "W4L", "ML", "G1L", "G2L", "G3L",
    "C1H", "W0H", "W1H", "W2H", "W3H", "W4H", "MH", "G1H", "G2H", "G3H",
)


def build_adventurer_layouts() -> tuple[
    dict[str, dict[str, tuple[int, int]]],
    dict[str, list[tuple[str, str]]],
    tuple[int, int],
]:
    coords_by_q: dict[str, dict[str, tuple[int, int]]] = {}
    edges_by_q: dict[str, list[tuple[str, str]]] = {}

    raw_q = {
        "NW": (
            {
                "E": sp("NW", 19.6, 0.34), "A1": sp("NW", 21.6, 0.21), "B1": sp("NW", 23.9, 0.16),
                "A2": sp("NW", 21.9, 0.50), "B2": sp("NW", 24.4, 0.61), "N1": sp("NW", 25.2, 0.35),
                "D1": sp("NW", 27.7, 0.42), "D2": sp("NW", 30.2, 0.49), "D3": sp("NW", 32.6, 0.55), "K": sp("NW", 34.9, 0.61),
                "C1L": sp("NW", 25.5, 0.08), "W0L": sp("NW", 27.3, 0.15), "W1L": sp("NW", 28.4, 0.04),
                "W2L": sp("NW", 30.8, 0.10), "W3L": sp("NW", 30.3, 0.21), "W4L": sp("NW", 28.1, 0.26),
                "ML": sp("NW", 29.1, 0.36), "G1L": sp("NW", 31.1, 0.02), "G2L": sp("NW", 33.4, 0.05), "G3L": sp("NW", 35.4, 0.09),
                "C1H": sp("NW", 25.5, 0.74), "W0H": sp("NW", 27.6, 0.80), "W1H": sp("NW", 29.4, 0.90),
                "W2H": sp("NW", 31.7, 0.86), "W3H": sp("NW", 31.0, 0.75), "W4H": sp("NW", 28.9, 0.70),
                "MH": sp("NW", 29.5, 0.60), "G1H": sp("NW", 32.0, 0.94), "G2H": sp("NW", 34.0, 0.90), "G3H": sp("NW", 35.5, 0.81),
            },
            [
                ("E", "A1"), ("A1", "B1"), ("B1", "N1"), ("E", "A2"), ("A2", "B2"), ("B2", "N1"),
                ("N1", "D1"), ("D1", "D2"), ("D2", "D3"), ("D3", "K"),
                ("B1", "C1L"), ("C1L", "W0L"), ("W0L", "W1L"), ("W1L", "W2L"),
                ("W2L", "W3L"), ("W3L", "W4L"), ("W4L", "W0L"), ("W4L", "ML"), ("ML", "D2"),
                ("W1L", "G1L"), ("G1L", "G2L"), ("G2L", "G3L"),
                ("B2", "C1H"), ("C1H", "W0H"), ("W0H", "W1H"), ("W1H", "W2H"),
                ("W0H", "W4H"), ("W4H", "W3H"), ("W3H", "W2H"), ("W4H", "MH"), ("MH", "D2"),
                ("W1H", "G1H"), ("G1H", "G2H"), ("G2H", "G3H"),
            ],
        ),
        "NE": (
            {
                "E": sp("NE", 19.8, 0.56), "A1": sp("NE", 21.5, 0.41), "B1": sp("NE", 23.4, 0.27),
                "A2": sp("NE", 21.8, 0.70), "B2": sp("NE", 24.0, 0.80), "N1": sp("NE", 25.0, 0.54),
                "D1": sp("NE", 27.4, 0.48), "D2": sp("NE", 29.8, 0.42), "D3": sp("NE", 32.2, 0.36), "K": sp("NE", 34.5, 0.29),
                "C1L": sp("NE", 25.1, 0.16), "W0L": sp("NE", 26.9, 0.21), "W1L": sp("NE", 28.2, 0.08),
                "W2L": sp("NE", 30.4, 0.13), "W3L": sp("NE", 29.9, 0.25), "W4L": sp("NE", 27.7, 0.30),
                "ML": sp("NE", 28.9, 0.36), "G1L": sp("NE", 30.9, 0.03), "G2L": sp("NE", 33.2, 0.06), "G3L": sp("NE", 35.4, 0.12),
                "C1H": sp("NE", 26.2, 0.84), "W0H": sp("NE", 28.2, 0.78), "W1H": sp("NE", 29.6, 0.90),
                "W2H": sp("NE", 31.9, 0.84), "W3H": sp("NE", 31.3, 0.72), "W4H": sp("NE", 29.3, 0.66),
                "MH": sp("NE", 29.6, 0.54), "G1H": sp("NE", 32.1, 0.95), "G2H": sp("NE", 34.0, 0.89), "G3H": sp("NE", 35.5, 0.80),
            },
            [
                ("E", "A1"), ("A1", "B1"), ("B1", "N1"), ("E", "A2"), ("A2", "B2"), ("B2", "N1"),
                ("N1", "D1"), ("D1", "D2"), ("D2", "D3"), ("D3", "K"),
                ("B1", "C1L"), ("C1L", "W0L"), ("W0L", "W1L"), ("W1L", "W2L"),
                ("W0L", "W4L"), ("W4L", "W3L"), ("W3L", "W2L"), ("W4L", "ML"), ("ML", "D2"),
                ("W1L", "G1L"), ("G1L", "G2L"), ("G2L", "G3L"),
                ("B2", "C1H"), ("C1H", "W0H"), ("W0H", "W1H"), ("W1H", "W2H"),
                ("W0H", "W4H"), ("W4H", "W3H"), ("W3H", "W2H"), ("W4H", "MH"), ("MH", "D2"),
                ("W1H", "G1H"), ("G1H", "G2H"), ("G2H", "G3H"),
            ],
        ),
        "SE": (
            {
                "E": sp("SE", 19.9, 0.61), "A1": sp("SE", 22.0, 0.45), "B1": sp("SE", 24.4, 0.37),
                "A2": sp("SE", 21.8, 0.75), "B2": sp("SE", 24.1, 0.82), "N1": sp("SE", 25.6, 0.59),
                "D1": sp("SE", 28.1, 0.54), "D2": sp("SE", 30.6, 0.49), "D3": sp("SE", 32.9, 0.43), "K": sp("SE", 35.1, 0.36),
                "C1L": sp("SE", 25.0, 0.23), "W0L": sp("SE", 26.8, 0.14), "W1L": sp("SE", 29.2, 0.07),
                "W2L": sp("SE", 31.3, 0.16), "W3L": sp("SE", 29.9, 0.27), "W4L": sp("SE", 27.6, 0.28),
                "ML": sp("SE", 29.1, 0.39), "G1L": sp("SE", 31.8, 0.04), "G2L": sp("SE", 33.9, 0.08), "G3L": sp("SE", 35.5, 0.16),
                "C1H": sp("SE", 26.3, 0.86), "W0H": sp("SE", 28.2, 0.78), "W1H": sp("SE", 29.4, 0.90),
                "W2H": sp("SE", 31.7, 0.85), "W3H": sp("SE", 31.3, 0.73), "W4H": sp("SE", 29.3, 0.67),
                "MH": sp("SE", 30.1, 0.58), "G1H": sp("SE", 32.0, 0.96), "G2H": sp("SE", 34.1, 0.92), "G3H": sp("SE", 35.5, 0.84),
            },
            [
                ("E", "A1"), ("A1", "B1"), ("B1", "N1"), ("E", "A2"), ("A2", "B2"), ("B2", "N1"),
                ("N1", "D1"), ("D1", "D2"), ("D2", "D3"), ("D3", "K"),
                ("B1", "C1L"), ("C1L", "W0L"), ("W0L", "W1L"), ("W1L", "W2L"),
                ("W2L", "W3L"), ("W3L", "W4L"), ("W4L", "C1L"), ("W3L", "ML"), ("ML", "D2"),
                ("W1L", "G1L"), ("G1L", "G2L"), ("G2L", "G3L"),
                ("B2", "C1H"), ("C1H", "W0H"), ("W0H", "W1H"), ("W1H", "W2H"),
                ("W2H", "W3H"), ("W3H", "W4H"), ("W4H", "W0H"), ("W4H", "MH"), ("MH", "D2"),
                ("W1H", "G1H"), ("G1H", "G2H"), ("G2H", "G3H"),
            ],
        ),
        "SW": (
            {
                "E": sp("SW", 19.8, 0.31), "A1": sp("SW", 21.9, 0.21), "B1": sp("SW", 24.2, 0.18),
                "A2": sp("SW", 21.6, 0.46), "B2": sp("SW", 23.8, 0.58), "N1": sp("SW", 25.0, 0.37),
                "D1": sp("SW", 27.6, 0.42), "D2": sp("SW", 30.1, 0.48), "D3": sp("SW", 32.6, 0.53), "K": sp("SW", 34.9, 0.60),
                "C1L": sp("SW", 25.8, 0.10), "W0L": sp("SW", 27.8, 0.16), "W1L": sp("SW", 29.2, 0.05),
                "W2L": sp("SW", 31.5, 0.11), "W3L": sp("SW", 30.8, 0.23), "W4L": sp("SW", 28.6, 0.27),
                "ML": sp("SW", 29.5, 0.37), "G1L": sp("SW", 31.9, 0.03), "G2L": sp("SW", 34.0, 0.07), "G3L": sp("SW", 35.5, 0.14),
                "C1H": sp("SW", 24.5, 0.73), "W0H": sp("SW", 26.5, 0.80), "W1H": sp("SW", 28.1, 0.91),
                "W2H": sp("SW", 30.4, 0.87), "W3H": sp("SW", 30.2, 0.75), "W4H": sp("SW", 28.0, 0.70),
                "MH": sp("SW", 29.1, 0.60), "G1H": sp("SW", 30.8, 0.96), "G2H": sp("SW", 33.1, 0.92), "G3H": sp("SW", 35.3, 0.86),
            },
            [
                ("E", "A1"), ("A1", "B1"), ("B1", "N1"), ("E", "A2"), ("A2", "B2"), ("B2", "N1"),
                ("N1", "D1"), ("D1", "D2"), ("D2", "D3"), ("D3", "K"),
                ("B1", "C1L"), ("C1L", "W0L"), ("W0L", "W1L"), ("W1L", "W2L"),
                ("W2L", "W3L"), ("W3L", "W4L"), ("W4L", "W0L"), ("W4L", "ML"), ("ML", "D2"),
                ("W1L", "G1L"), ("G1L", "G2L"), ("G2L", "G3L"),
                ("B2", "C1H"), ("C1H", "W0H"), ("W0H", "W1H"), ("W1H", "W2H"),
                ("W2H", "W3H"), ("W3H", "W4H"), ("W4H", "W0H"), ("W4H", "MH"), ("MH", "D2"),
                ("W1H", "G1H"), ("G1H", "G2H"), ("G2H", "G3H"),
            ],
        ),
    }

    just_dodge_pos = None
    for q, (pos_f, edges) in raw_q.items():
        if q == "NE":
            pos_f["JD"] = sp("NE", 33.0, 0.19)
            edges_with_jd = [*edges, ("W2L", "JD")]
            relaxed = relax_spacing(pos_f, edges_with_jd, fixed={"E", "G3L", "G3H"}, min_dist=2.05, max_r=35.6, min_r=19.2, iters=60, quadrant=q)
            just_dodge_pos = to_tenths(*relaxed.pop("JD"))
        else:
            relaxed = relax_spacing(pos_f, edges, fixed={"E", "G3L", "G3H"}, min_dist=2.05, max_r=35.6, min_r=19.2, iters=60, quadrant=q)
        coords_by_q[q] = {k: to_tenths(*v) for k, v in relaxed.items()}
        edges_by_q[q] = edges

    return coords_by_q, edges_by_q, just_dodge_pos


# =============================================================================
# 3. 一次職領域（各象限 60スロット＋SK1/SK2、r = 37.5 .. 55.2）
# =============================================================================

TIER1_SLOT_ORDER = [
    "EL", "IL1", "IL2", "IL3", "IL4", "IL5",
    "EH", "IH1", "IH2", "IH3", "IH4", "IH5",
    "NI", "SL", "SM", "SH",
    "WL0", "WL1", "WL2", "WL3", "WL4", "WL5",
    "WM0", "WM1", "WM2", "WM3", "WM4", "WM5",
    "WH0", "WH1", "WH2", "WH3", "WH4", "WH5",
    "O0", "O1", "O2", "O3", "O4", "O5", "O6", "O7", "O8", "O9", "O10", "O11", "O12", "O13", "O14",
    "XL", "XH", "YL", "YH",
    "KS1", "KS2", "KY",
    "GL1", "GL2", "GH1", "GH2",
]


def _build_t1_quadrant(
    q: str,
    spine_ctrl: list[tuple[float, float]],
    c_o4: dict,
    c_wl: dict,
    c_wm: dict,
    c_wh: dict,
    c_o10: dict,
    ky_spec: dict,
    gl_spec: dict,
    gh_spec: dict,
    sk1_off: tuple[float, float],
    sk2_off: tuple[float, float],
    bridges: list[tuple[str, str]] | None = None,
) -> tuple[dict[str, tuple[int, int]], list[tuple[str, str]]]:
    pos: dict[str, tuple[float, float]] = {}
    edges: list[tuple[str, str]] = []

    spine_slots = ["EL", "IL1", "IL2", "IL3", "IL4", "IL5", "NI", "IH5", "IH4", "IH3", "IH2", "IH1", "EH"]
    spine_pts = place_polyline([sp(q, r, s) for r, s in spine_ctrl], len(spine_slots))
    for sl, pt in zip(spine_slots, spine_pts):
        pos[sl] = pt
    for a, b in zip(spine_slots, spine_slots[1:]):
        edges.append((a, b))

    def add_8_cluster(spec: dict, stem: str, ring_slots: list[str], extra: str):
        anchor = spec["anchor"]
        a_pt = pos[anchor]
        kind = spec["kind"]
        center = sp(q, spec["r"], spec["s"])
        tilt = spec.get("tilt", 0.0)
        inward = spec.get("inward", False)

        if kind == "double_arc":
            pos[stem] = offset_local(a_pt, -2.2 if inward else 2.2, spec.get("stem_dt", 0.0))
            inner, outer = cluster_double_arc(pos[stem], 3, 4, 2.55, 4.85, 108.0, tilt, inward)
            pos[ring_slots[0]], pos[ring_slots[1]], pos[ring_slots[5]] = inner[1], inner[0], inner[2]
            pos[ring_slots[2]], pos[ring_slots[3]], pos[ring_slots[4]], pos[extra] = outer[0], outer[2], outer[3], outer[1]
            edges.extend([
                (anchor, stem),
                (stem, ring_slots[1]), (ring_slots[1], ring_slots[0]), (ring_slots[0], ring_slots[5]), (ring_slots[5], stem),
                (ring_slots[1], ring_slots[2]), (ring_slots[2], extra), (extra, ring_slots[3]),
                (ring_slots[3], ring_slots[4]), (ring_slots[4], ring_slots[5]),
            ])
        elif kind == "wheel_spur":
            pts = cluster_ring_pts(center, 6, spec.get("rx", 2.35), spec.get("rt", 2.35), tilt, 0.0 if inward else 180.0)
            for sl, pt in zip(ring_slots, pts):
                pos[sl] = pt
            pos[stem] = lerp2(a_pt, pts[0], 0.5)
            pos[extra] = rot_local(pts[3], -2.35 if inward else 2.35, spec.get("extra_dt", 0.0), tilt)
            edges.extend([(anchor, stem), (stem, ring_slots[0])])
            for i in range(6):
                edges.append((ring_slots[i], ring_slots[(i + 1) % 6]))
            edges.append((ring_slots[3], extra))
        elif kind == "crescent_arch":
            pos[stem] = offset_local(a_pt, -2.2 if inward else 2.2, spec.get("stem_dt", 0.0))
            arc5 = cluster_crescent_pts(pos[stem], 5, spec.get("arc_r", 4.35), 118.0, tilt, inward)
            pos[ring_slots[1]], pos[ring_slots[2]], pos[ring_slots[3]], pos[ring_slots[4]], pos[ring_slots[5]] = arc5
            pos[ring_slots[0]] = lerp2(pos[stem], arc5[0], 0.50)
            pos[extra] = lerp2(pos[stem], arc5[4], 0.50)
            edges.extend([
                (anchor, stem),
                (stem, ring_slots[0]), (ring_slots[0], ring_slots[1]), (ring_slots[1], ring_slots[2]),
                (ring_slots[2], ring_slots[3]), (ring_slots[3], ring_slots[4]), (ring_slots[4], ring_slots[5]),
                (ring_slots[5], extra), (extra, stem),
            ])
        elif kind == "fan_3":
            pos[stem] = offset_local(a_pt, -2.2 if inward else 2.2, spec.get("stem_dt", 0.0))
            l_arm, m_arm, r_arm = cluster_fan_3(pos[stem], 2, 3, 2, step=2.3, spread_deg=44.0, tilt_deg=tilt, inward=inward)
            pos[ring_slots[0]], pos[ring_slots[1]] = l_arm
            pos[ring_slots[2]], pos[extra], pos[ring_slots[3]] = m_arm
            pos[ring_slots[4]], pos[ring_slots[5]] = r_arm
            edges.extend([
                (anchor, stem),
                (stem, ring_slots[0]), (ring_slots[0], ring_slots[1]),
                (stem, ring_slots[2]), (ring_slots[2], extra), (extra, ring_slots[3]),
                (stem, ring_slots[4]), (ring_slots[4], ring_slots[5]),
            ])
        else:
            raise ValueError(kind)

    add_8_cluster(c_o4,  "O0", ["O1", "O2", "O3", "O4", "O5", "O6"], "O7")
    add_8_cluster(c_wl,  "SL", [f"WL{i}" for i in range(6)], "XL")
    add_8_cluster(c_wm,  "SM", [f"WM{i}" for i in range(6)], "YL")
    add_8_cluster(c_wh,  "SH", [f"WH{i}" for i in range(6)], "YH")
    add_8_cluster(c_o10, "O8", ["O9", "O11", "O12", "O10", "O13", "O14"], "XH")

    for sl, (r_v, s_v) in zip(("KS1", "KS2", "KY"), ky_spec["pts"]):
        pos[sl] = sp(q, r_v, s_v)
    edges.extend([(ky_spec["anchor"], "KS1"), ("KS1", "KS2"), ("KS2", "KY")])

    for g1, g2, gspec in (("GL1", "GL2", gl_spec), ("GH1", "GH2", gh_spec)):
        p2 = sp(q, *gspec["p2"])
        pos[g2] = p2
        if "p1" in gspec:
            pos[g1] = sp(q, *gspec["p1"])
        else:
            # 親スロットから GL2/GH2 へ滑らかにつなぐ中間点（極端に長い1本線を防ぐ）
            mid = lerp2(pos[gspec["anchor"]], p2, 0.52)
            pos[g1] = offset_local(mid, gspec.get("mid_dr", 0.5), gspec.get("mid_dt", 0.0))
        edges.extend([(gspec["anchor"], g1), (g1, g2)])

    pos["SK1"] = offset_local(pos["O4"], *sk1_off)
    pos["SK2"] = offset_local(pos["O10"], *sk2_off)
    edges.extend([("O4", "SK1"), ("O10", "SK2")])

    if bridges:
        edges.extend(bridges)

    pos = relax_spacing(pos, edges, fixed={"EL", "EH", "GL2", "GH2"}, min_dist=2.08, max_r=55.3, min_r=37.4, iters=80, quadrant=q)
    return {k: to_tenths(*v) for k, v in pos.items()}, edges


def build_tier1_layouts() -> tuple[
    dict[str, dict[str, tuple[int, int]]],
    dict[str, list[tuple[str, str]]],
]:
    coords_by_q: dict[str, dict[str, tuple[int, int]]] = {}
    edges_by_q: dict[str, list[tuple[str, str]]] = {}

    coords_by_q["NW"], edges_by_q["NW"] = _build_t1_quadrant(
        "NW",
        spine_ctrl=[(37.6, 0.09), (42.8, 0.25), (45.2, 0.44), (41.4, 0.65), (37.8, 0.81)],
        c_o4= dict(anchor="IL1", kind="crescent_arch", r=47.0, s=0.14, arc_r=4.2, tilt=-18, stem_dt=-0.5),
        c_wl= dict(anchor="IL3", kind="wheel_spur",    r=49.5, s=0.32, rx=2.3, rt=2.3, tilt=8, extra_dt=0.4),
        c_wm= dict(anchor="NI",  kind="double_arc",    r=49.2, s=0.50, tilt=10),
        c_wh= dict(anchor="IH2", kind="fan_3",         r=46.2, s=0.74, tilt=12),
        c_o10=dict(anchor="IH1", kind="wheel_spur",    r=46.8, s=0.89, rx=2.25, rt=2.25, tilt=-14, extra_dt=-0.3),
        ky_spec=dict(anchor="IH4", pts=((45.0, 0.61), (47.8, 0.62), (50.6, 0.63))),
        gl_spec=dict(anchor="O2",  p2=(55.1, 0.13), mid_dr=0.6, mid_dt=-0.4),
        gh_spec=dict(anchor="O10", p2=(55.1, 0.86), mid_dr=0.5, mid_dt=0.4),
        sk1_off=(2.4, -0.4), sk2_off=(2.4, -1.0),
        bridges=[("XL", "WM2")],
    )

    coords_by_q["NE"], edges_by_q["NE"] = _build_t1_quadrant(
        "NE",
        spine_ctrl=[(37.6, 0.12), (40.5, 0.30), (45.8, 0.56), (43.0, 0.72), (37.8, 0.80)],
        c_o4= dict(anchor="IL1", kind="wheel_spur",    r=47.2, s=0.12, rx=2.3, rt=2.3, tilt=12, extra_dt=-1.2),
        c_wl= dict(anchor="IL3", kind="fan_3",         r=45.6, s=0.29, tilt=-10),
        c_wm= dict(anchor="NI",  kind="crescent_arch", r=50.0, s=0.54, arc_r=4.2, tilt=-8),
        c_wh= dict(anchor="IH3", kind="double_arc",    r=49.0, s=0.73, tilt=10),
        c_o10=dict(anchor="IH1", kind="wheel_spur",    r=47.2, s=0.90, rx=2.25, rt=2.25, tilt=14, extra_dt=0.5),
        ky_spec=dict(anchor="IL5", pts=((47.0, 0.41), (49.6, 0.40), (52.2, 0.40))),
        gl_spec=dict(anchor="O4",  p2=(55.2, 0.15), mid_dr=0.5, mid_dt=-0.3),
        gh_spec=dict(anchor="O10", p2=(55.2, 0.84), mid_dr=0.5, mid_dt=0.3),
        sk1_off=(2.3, 1.4), sk2_off=(2.3, -1.2),
        bridges=[("WM4", "WH2")],
    )

    coords_by_q["SE"], edges_by_q["SE"] = _build_t1_quadrant(
        "SE",
        spine_ctrl=[(37.7, 0.16), (43.5, 0.32), (45.2, 0.50), (41.2, 0.70), (37.8, 0.84)],
        c_o4= dict(anchor="IL1", kind="double_arc",    r=46.6, s=0.14, tilt=-14),
        c_wl= dict(anchor="IL3", kind="wheel_spur",    r=49.8, s=0.33, rx=2.35, rt=2.3, tilt=10, extra_dt=0.3),
        c_wm= dict(anchor="NI",  kind="wheel_spur",    r=50.2, s=0.52, rx=2.35, rt=2.35, tilt=-10, extra_dt=-0.3),
        c_wh= dict(anchor="IH3", kind="crescent_arch", r=47.2, s=0.73, arc_r=4.1, tilt=12),
        c_o10=dict(anchor="IH1", kind="fan_3",         r=45.6, s=0.89, tilt=14),
        ky_spec=dict(anchor="IH5", pts=((46.8, 0.62), (49.5, 0.63), (52.1, 0.63))),
        gl_spec=dict(anchor="O4",  p2=(55.2, 0.15), mid_dr=0.6, mid_dt=-0.4),
        gh_spec=dict(anchor="O10", p2=(55.2, 0.86), mid_dr=0.5, mid_dt=0.4),
        sk1_off=(2.3, -0.8), sk2_off=(2.3, 0.7),
        bridges=[("O5", "WL1")],
    )

    coords_by_q["SW"], edges_by_q["SW"] = _build_t1_quadrant(
        "SW",
        spine_ctrl=[(37.7, 0.14), (40.8, 0.32), (45.4, 0.56), (43.2, 0.74), (37.8, 0.86)],
        c_o4= dict(anchor="IL1", kind="fan_3",         r=45.5, s=0.12, tilt=-16),
        c_wl= dict(anchor="IL3", kind="crescent_arch", r=47.0, s=0.31, arc_r=4.0, tilt=-8),
        c_wm= dict(anchor="NI",  kind="wheel_spur",    r=50.2, s=0.55, rx=2.35, rt=2.3, tilt=12, extra_dt=0.2),
        c_wh= dict(anchor="IH3", kind="double_arc",    r=49.0, s=0.74, tilt=10),
        c_o10=dict(anchor="IH1", kind="crescent_arch", r=46.8, s=0.90, arc_r=4.0, tilt=15),
        ky_spec=dict(anchor="IL5", pts=((46.8, 0.43), (49.5, 0.43), (52.2, 0.43))),
        gl_spec=dict(anchor="O4",  p2=(55.2, 0.14), mid_dr=0.5, mid_dt=-0.3),
        gh_spec=dict(anchor="O10", p2=(55.2, 0.86), mid_dr=0.5, mid_dt=0.3),
        sk1_off=(2.3, 0.7), sk2_off=(2.3, -0.6),
        bridges=[("WM4", "WH2")],
    )

    return coords_by_q, edges_by_q


# =============================================================================
# 4. 二次職領域（各象限 125スロット、r = 57.5 .. 77.2）
# =============================================================================

TIER2_SLOT_ORDER = [
    "EL", "EH",
    *(f"I{i}" for i in range(25)),
    *(f"O{i}" for i in range(29)),
    *(s for k in range(1, 6) for s in (f"W{k}_0", f"W{k}_1", f"W{k}_2", f"W{k}_3", f"W{k}_4", f"W{k}_5", f"S{k}", f"B{k}", f"C{k}")),
    *(s for k in (1, 2) for s in (f"V{k}_0", f"V{k}_1", f"V{k}_2", f"V{k}_3", f"V{k}_4", f"V{k}_5", f"VB{k}", f"VC{k}")),
    "GL1", "GL", "GH1", "GH", "K1A", "K1", "K2A", "K2",
]


def _build_t2_quadrant(
    q: str,
    spine_ctrl: list[tuple[float, float]],
    clusters: list[dict],
    k1_spec: dict,
    k2_spec: dict,
    gl_spec: dict,
    gh_spec: dict,
    bridges: list[tuple[str, str]] | None = None,
) -> tuple[dict[str, tuple[int, int]], list[tuple[str, str]]]:
    pos: dict[str, tuple[float, float]] = {}
    edges: list[tuple[str, str]] = []

    spine_slots = ["EL", *(f"I{i}" for i in range(25)), "EH"]
    spine_pts = place_polyline([sp(q, r, s) for r, s in spine_ctrl], len(spine_slots))
    for sl, pt in zip(spine_slots, spine_pts):
        pos[sl] = pt
    for a, b in zip(spine_slots, spine_slots[1:]):
        edges.append((a, b))

    for cl in clusters:
        kind = cl["kind"]
        anchor = cl["anchor"]
        a_pt = pos[anchor]
        slots = cl["slots"]
        notable_idx = cl["notable_idx"]
        tilt = cl.get("tilt", 0.0)
        inward = cl.get("inward", False)
        center = sp(q, cl["r"], cl["s"])
        sign = -1.0 if inward else 1.0

        n = len(slots)
        notable_sl = slots[notable_idx]
        others = [s for i, s in enumerate(slots) if i != notable_idx]

        if kind == "mega_double_arc":
            stem = others[0]
            pos[stem] = offset_local(a_pt, sign * 2.35, cl.get("stem_dt", 0.0))
            n_in = 4
            n_out = n - 1 - n_in
            in_pts, out_pts = cluster_double_arc(pos[stem], n_in, n_out, 2.9, 5.5, 114.0, tilt, inward)
            in_sl = others[1:1 + n_in]
            rem = others[1 + n_in:]
            mid_out = n_out // 2
            out_sl = rem[:mid_out] + [notable_sl] + rem[mid_out:]
            for sl, pt in zip(in_sl, in_pts):
                pos[sl] = pt
            for sl, pt in zip(out_sl, out_pts):
                pos[sl] = pt
            if not cl.get("detach_anchor"):
                edges.append((anchor, stem))
            edges.extend([(stem, in_sl[0]), (stem, in_sl[-1])])
            for a, b in zip(in_sl, in_sl[1:]):
                edges.append((a, b))
            for a, b in zip(out_sl, out_sl[1:]):
                edges.append((a, b))
            edges.extend([(in_sl[0], out_sl[0]), (in_sl[-1], out_sl[-1])])

        elif kind == "dense_wheel_crown":
            stem = others[0]
            ring6 = others[1:7]
            extras = others[7:]
            rx = cl.get("rx", 2.35)
            rt = cl.get("rt", 2.35)
            pts6 = cluster_ring_pts(center, 6, rx, rt, tilt, 0.0 if inward else 180.0)
            pos[stem] = lerp2(a_pt, pts6[0], 0.5)
            edges.extend([(anchor, stem), (stem, ring6[0])])
            if not extras:
                for sl, pt in zip(ring6, pts6):
                    pos[sl] = pt
                for i in range(6):
                    edges.append((ring6[i], ring6[(i + 1) % 6]))
                pos[notable_sl] = rot_local(pts6[3], sign * 2.35, 0.0, tilt)
                edges.append((ring6[3], notable_sl))
            else:
                # notable_sl は常に一番外（開放側）の冠頂点に配置し、スキル接続余白を確保する！
                crown_all = [ring6[5]] + extras  # 2..4ノード（中央に notable_sl を差し込む）
                ring_full = ring6[:5] + [crown_all.pop()]
                mid_c = len(crown_all) // 2
                crown_sl = crown_all[:mid_c] + [notable_sl] + crown_all[mid_c:]
                for sl, pt in zip(ring_full, pts6):
                    pos[sl] = pt
                for i in range(6):
                    edges.append((ring_full[i], ring_full[(i + 1) % 6]))
                crown_pts = cluster_crescent_pts(center, len(crown_sl), rx + 2.45, 72.0, tilt, inward)
                for sl, pt in zip(crown_sl, crown_pts):
                    pos[sl] = pt
                for a, b in zip(crown_sl, crown_sl[1:]):
                    edges.append((a, b))
                # 輪の肩(pts6[2], pts6[4])と冠の両端(crown_pts[0], crown_pts[-1])の距離が近い組で結ぶ（交差防止）
                d_direct = math.hypot(pts6[2][0] - crown_pts[0][0], pts6[2][1] - crown_pts[0][1]) + math.hypot(pts6[4][0] - crown_pts[-1][0], pts6[4][1] - crown_pts[-1][1])
                d_swap = math.hypot(pts6[4][0] - crown_pts[0][0], pts6[4][1] - crown_pts[0][1]) + math.hypot(pts6[2][0] - crown_pts[-1][0], pts6[2][1] - crown_pts[-1][1])
                if d_direct <= d_swap:
                    edges.append((ring_full[2], crown_sl[0]))
                    edges.append((ring_full[4], crown_sl[-1]))
                else:
                    edges.append((ring_full[4], crown_sl[0]))
                    edges.append((ring_full[2], crown_sl[-1]))

        elif kind == "crescent_petal":
            stem = others[0]
            pos[stem] = offset_local(a_pt, sign * 2.35, cl.get("stem_dt", 0.0))
            arc_n = n - 3
            arc_pts = cluster_crescent_pts(pos[stem], arc_n, cl.get("arc_r", 4.65), cl.get("arc_deg", 116.0), tilt, inward)
            left_b, right_b = others[1], others[2]
            rem = others[3:]
            mid = arc_n // 2
            arc_sl = rem[:mid] + [notable_sl] + rem[mid:]
            pos[left_b] = lerp2(pos[stem], arc_pts[0], 0.50)
            pos[right_b] = lerp2(pos[stem], arc_pts[-1], 0.50)
            for sl, pt in zip(arc_sl, arc_pts):
                pos[sl] = pt
            edges.extend([(anchor, stem), (stem, left_b), (left_b, arc_sl[0]), (stem, right_b), (right_b, arc_sl[-1])])
            for a, b in zip(arc_sl, arc_sl[1:]):
                edges.append((a, b))

        elif kind == "teardrop_cluster":
            stem = others[0]
            ring_n = min(8, n - 1)
            extra = others[ring_n:]
            body = others[1:ring_n]
            mid = len(body) // 2
            ring_sl = body[:mid] + [notable_sl] + body[mid:]
            pts = cluster_ring_pts(center, len(ring_sl), cl.get("rx", 3.15), cl.get("rt", 2.05), tilt, 0.0 if inward else 180.0)
            shift = (len(ring_sl) // 2) - mid
            pts = [pts[(i + shift) % len(ring_sl)] for i in range(len(ring_sl))]
            for sl, pt in zip(ring_sl, pts):
                pos[sl] = pt
            pos[stem] = lerp2(a_pt, pts[0], 0.52)
            edges.extend([(anchor, stem), (stem, ring_sl[0])])
            for i in range(len(ring_sl)):
                edges.append((ring_sl[i], ring_sl[(i + 1) % len(ring_sl)]))
            prev = notable_sl
            for idx, ex in enumerate(extra, 1):
                pos[ex] = rot_local(pos[notable_sl], sign * 2.3 * idx, 0.0, tilt)
                edges.append((prev, ex))
                prev = ex

        elif kind == "fan_3":
            stem = others[0]
            pos[stem] = offset_local(a_pt, sign * 2.35, cl.get("stem_dt", 0.0))
            rem = others[1:]
            l_n = len(rem) // 3
            r_n = len(rem) // 3
            m_n = len(rem) - l_n - r_n + 1
            l_pts, m_pts, r_pts = cluster_fan_3(pos[stem], l_n, m_n, r_n, step=2.45, spread_deg=54.0, tilt_deg=tilt, inward=inward)
            l_sl = rem[:l_n]
            r_sl = rem[l_n:l_n + r_n]
            m_sl = rem[l_n + r_n:] + [notable_sl]
            for arm_sl, arm_pts in ((l_sl, l_pts), (m_sl, m_pts), (r_sl, r_pts)):
                prev = stem
                for sl, pt in zip(arm_sl, arm_pts):
                    pos[sl] = pt
                    edges.append((prev, sl))
                    prev = sl
            edges.append((anchor, stem))
        else:
            raise ValueError(kind)

    for k_a, k_end, kspec in (("K1A", "K1", k1_spec), ("K2A", "K2", k2_spec)):
        if "p1" in kspec:
            pos[k_a] = sp(q, *kspec["p1"])
            pos[k_end] = sp(q, *kspec["p2"])
        else:
            ap = pos[kspec["anchor"]]
            tilt = kspec.get("tilt", 0.0)
            sign = -1.0 if kspec.get("inward") else 1.0
            pos[k_a] = rot_local(ap, sign * 2.35, kspec.get("dt1", 0.0), tilt)
            pos[k_end] = rot_local(ap, sign * 4.70, kspec.get("dt2", 0.0), tilt)
        edges.extend([(kspec["anchor"], k_a), (k_a, k_end)])

    for g1, g_end, gspec in (("GL1", "GL", gl_spec), ("GH1", "GH", gh_spec)):
        if "p1" in gspec:
            pos[g1] = sp(q, *gspec["p1"])
            pos[g_end] = sp(q, *gspec["p2"])
        else:
            # 親スロット(O5/O28)から外縁(r≈76.7)へ均等な2段ゲートを伸ばす
            ap = pos[gspec["anchor"]]
            ang = math.degrees(math.atan2(ap[1], ap[0]))
            r_a = math.hypot(*ap)
            r1 = (r_a + 76.7) * 0.50
            pos[g1] = polar_xy(r1, ang + gspec.get("da1", 0.0))
            pos[g_end] = polar_xy(76.7, ang + gspec.get("da2", 0.0))
        edges.extend([(gspec["anchor"], g1), (g1, g_end)])

    if bridges:
        edges.extend(bridges)

    # 外周は半径 76.9 以内の円盤シルエットに収める（GL/GH は 76.7 固定）
    for sl, (x, z) in list(pos.items()):
        if sl in ("EL", "EH", "GL", "GH"):
            continue
        r = math.hypot(x, z)
        if r > 76.8:
            sc = 76.8 / r
            pos[sl] = (x * sc, z * sc)

    pos = relax_spacing(pos, edges, fixed={"EL", "EH", "GL", "GH"}, min_dist=2.08, max_r=77.0, min_r=57.2, iters=90, quadrant=q)
    return {k: to_tenths(*v) for k, v in pos.items()}, edges


def build_tier2_layouts() -> tuple[
    dict[str, dict[str, tuple[int, int]]],
    dict[str, list[tuple[str, str]]],
]:
    coords_by_q: dict[str, dict[str, tuple[int, int]]] = {}
    edges_by_q: dict[str, list[tuple[str, str]]] = {}

    W1, W2, W3, W4, W5 = ([f"S{k}", f"B{k}", f"C{k}", f"W{k}_0", f"W{k}_1", f"W{k}_2", f"W{k}_3", f"W{k}_4", f"W{k}_5"] for k in range(1, 6))
    V1, V2 = ([f"VB{k}", f"VC{k}", f"V{k}_0", f"V{k}_1", f"V{k}_2", f"V{k}_3", f"V{k}_4", f"V{k}_5"] for k in (1, 2))
    O_L = [f"O{i}" for i in range(0, 11)]   # 11 slots, notable=O7(idx 7)
    O_M = [f"O{i}" for i in range(11, 19)]  # 8 slots,  notable=O14(idx 3)
    O_R = [f"O{i}" for i in range(19, 29)]  # 10 slots, notable=O21(idx 2)

    # 重要：各クラスターの角度 s を厳密に非重複帯へ配置しつつ、
    # 主幹線が大きく外へ膨らんだ裏のポケット(r≈59..64)に内側クラスター(V1/V2/W5)を咲かせ、
    # かつ技能親スロット(I0, I1, I5, I9, I19, I23, O21, W3_3)の周囲に余白を確保する！
    # さらに GL / GH は外縁 r ≈ 76.8 に堂々と配置する！

    # 1) NW（左外周に巨大密集塊 + 中央内ポケットに双子クラスター + 右に大胆余白）
    coords_by_q["NW"], edges_by_q["NW"] = _build_t2_quadrant(
        "NW",
        spine_ctrl=[(57.6, 0.13), (62.8, 0.25), (68.0, 0.46), (67.6, 0.64), (61.5, 0.78), (57.8, 0.87)],
        clusters=[
            dict(anchor="I2",  slots=O_L, notable_idx=7, kind="mega_double_arc",   r=70.0, s=0.11, tilt=-16, detach_anchor=True),
            dict(anchor="I6",  slots=W1,  notable_idx=6, kind="dense_wheel_crown", r=71.2, s=0.27, rx=2.2, rt=2.2, tilt=4),
            dict(anchor="I10", slots=W2,  notable_idx=6, kind="crescent_petal",    r=72.8, s=0.40, arc_r=4.2, tilt=-6),
            dict(anchor="I13", slots=W3,  notable_idx=6, kind="fan_3",             r=72.8, s=0.53, tilt=4),
            dict(anchor="I17", slots=O_M, notable_idx=3, kind="teardrop_cluster",  r=73.0, s=0.65, rx=2.6, rt=1.9, tilt=-6),
            dict(anchor="I20", slots=W4,  notable_idx=6, kind="teardrop_cluster",  r=70.2, s=0.76, rx=2.7, rt=1.9, tilt=8),
            dict(anchor="I22", slots=O_R, notable_idx=2, kind="mega_double_arc",   r=69.5, s=0.91, tilt=18, stem_dt=1.2, detach_anchor=True),
            # 内側ポケット（主幹線が r=68 に膨らんでいる s=0.38..0.68 の裏）
            dict(anchor="I10", slots=V1,  notable_idx=5, kind="teardrop_cluster",  r=61.4, s=0.40, rx=2.4, rt=1.9, tilt=10, inward=True),
            dict(anchor="I14", slots=W5,  notable_idx=6, kind="dense_wheel_crown", r=61.4, s=0.54, rx=2.1, rt=2.1, tilt=-4, inward=True),
            dict(anchor="I17", slots=V2,  notable_idx=5, kind="fan_3",             r=61.8, s=0.67, tilt=-10, inward=True),
        ],
        k1_spec=dict(anchor="V1_4",  p1=(60.2, 0.32), p2=(58.4, 0.28)),
        k2_spec=dict(anchor="W2_1",  p1=(74.6, 0.36), p2=(76.6, 0.34)),
        gl_spec=dict(anchor="O5",    da1=-1.8, da2=-3.4),
        gh_spec=dict(anchor="O28",   da1=1.8,  da2=3.4),
        bridges=[("O10", "C1"), ("W4_4", "O25"), ("W2_5", "C3"), ("W5_4", "V2_0")],
    )

    # 2) NE（北端＆東端の双極密集＋中央大きく凹んで広い星間余白）
    coords_by_q["NE"], edges_by_q["NE"] = _build_t2_quadrant(
        "NE",
        spine_ctrl=[(57.7, 0.15), (67.6, 0.30), (61.2, 0.52), (67.6, 0.72), (57.8, 0.85)],
        clusters=[
            dict(anchor="I2",  slots=O_L, notable_idx=7, kind="mega_double_arc",   r=70.0, s=0.11, tilt=-14, detach_anchor=True),
            dict(anchor="I7",  slots=W1,  notable_idx=6, kind="crescent_petal",    r=72.6, s=0.35, arc_r=4.1, tilt=10),
            dict(anchor="I10", slots=W2,  notable_idx=6, kind="teardrop_cluster",  r=70.6, s=0.43, rx=2.7, rt=1.9, tilt=-6),
            dict(anchor="I13", slots=W3,  notable_idx=6, kind="dense_wheel_crown", r=70.0, s=0.53, rx=2.2, rt=2.2, tilt=4),
            dict(anchor="I15", slots=O_M, notable_idx=3, kind="fan_3",             r=71.0, s=0.61, tilt=-6),
            dict(anchor="I17", slots=W4,  notable_idx=6, kind="teardrop_cluster",  r=72.0, s=0.69, rx=2.4, rt=1.8, tilt=-8),
            dict(anchor="I22", slots=O_R, notable_idx=2, kind="mega_double_arc",   r=69.5, s=0.91, tilt=14, stem_dt=1.4, detach_anchor=True),
            dict(anchor="I7",  slots=V1,  notable_idx=5, kind="dense_wheel_crown", r=60.8, s=0.34, rx=2.1, rt=2.1, tilt=6, inward=True),
            dict(anchor="I17", slots=V2,  notable_idx=5, kind="teardrop_cluster",  r=61.4, s=0.69, rx=2.4, rt=1.9, tilt=8, inward=True),
            dict(anchor="I11", slots=W5,  notable_idx=6, kind="crescent_petal",    r=66.4, s=0.47, arc_r=3.6, tilt=2),
        ],
        k1_spec=dict(anchor="W2_3",  p1=(74.6, 0.44), p2=(76.6, 0.46)),
        k2_spec=dict(anchor="W3_4",  p1=(74.6, 0.56), p2=(76.6, 0.57)),
        gl_spec=dict(anchor="O5",    da1=-2.0, da2=-3.8),
        gh_spec=dict(anchor="O28",   da1=2.0,  da2=3.8),
        bridges=[("O10", "W1_0"), ("W4_4", "O25"), ("W1_3", "W2_0"), ("B3", "O13")],
    )

    # 3) SE（中央東に巨大要塞塊＋南側はゆったり星間空間）
    coords_by_q["SE"], edges_by_q["SE"] = _build_t2_quadrant(
        "SE",
        spine_ctrl=[(57.7, 0.15), (67.4, 0.31), (67.6, 0.50), (60.8, 0.70), (57.8, 0.86)],
        clusters=[
            dict(anchor="I2",  slots=O_L, notable_idx=7, kind="mega_double_arc",   r=70.0, s=0.11, tilt=-15, detach_anchor=True),
            dict(anchor="I6",  slots=W1,  notable_idx=6, kind="dense_wheel_crown", r=72.8, s=0.28, rx=2.2, rt=2.2, tilt=4),
            dict(anchor="I10", slots=W2,  notable_idx=6, kind="crescent_petal",    r=72.8, s=0.42, arc_r=4.2, tilt=6),
            dict(anchor="I14", slots=W3,  notable_idx=6, kind="dense_wheel_crown", r=72.2, s=0.55, rx=2.2, rt=2.2, tilt=-6),
            dict(anchor="I17", slots=O_M, notable_idx=3, kind="teardrop_cluster",  r=69.8, s=0.66, rx=2.7, rt=1.9, tilt=6),
            dict(anchor="I20", slots=W4,  notable_idx=6, kind="fan_3",             r=70.2, s=0.77, tilt=-4),
            dict(anchor="I22", slots=O_R, notable_idx=2, kind="mega_double_arc",   r=69.6, s=0.91, tilt=14, stem_dt=1.3, detach_anchor=True),
            dict(anchor="I6",  slots=V1,  notable_idx=5, kind="teardrop_cluster",  r=61.2, s=0.30, rx=2.3, rt=1.9, tilt=-8, inward=True),
            dict(anchor="I11", slots=V2,  notable_idx=5, kind="dense_wheel_crown", r=61.2, s=0.44, rx=2.1, rt=2.1, tilt=4, inward=True),
            dict(anchor="I14", slots=W5,  notable_idx=6, kind="crescent_petal",    r=61.6, s=0.57, arc_r=3.7, tilt=-6, inward=True),
        ],
        k1_spec=dict(anchor="W2_1",  p1=(74.8, 0.37), p2=(76.6, 0.35)),
        k2_spec=dict(anchor="W5_4",  p1=(60.2, 0.65), p2=(58.4, 0.69)),
        gl_spec=dict(anchor="O5",    da1=-1.8, da2=-3.4),
        gh_spec=dict(anchor="O28",   da1=1.8,  da2=3.4),
        bridges=[("O10", "C1"), ("W4_1", "O25"), ("O18", "C4"), ("W5_0", "V2_0")],
    )

    # 4) SW（南西外周に斜め星座ベルト＋左中央に開いた余白と扇クラスター）
    coords_by_q["SW"], edges_by_q["SW"] = _build_t2_quadrant(
        "SW",
        spine_ctrl=[(57.7, 0.14), (60.8, 0.30), (67.6, 0.52), (67.6, 0.71), (57.8, 0.87)],
        clusters=[
            dict(anchor="I2",  slots=O_L, notable_idx=7, kind="mega_double_arc",   r=70.0, s=0.11, tilt=-15, detach_anchor=True),
            dict(anchor="I5",  slots=W1,  notable_idx=6, kind="fan_3",             r=69.2, s=0.33, tilt=-2),
            dict(anchor="I10", slots=W2,  notable_idx=6, kind="teardrop_cluster",  r=72.0, s=0.46, rx=2.6, rt=1.85, tilt=-4),
            dict(anchor="I13", slots=W3,  notable_idx=6, kind="dense_wheel_crown", r=72.2, s=0.56, rx=2.2, rt=2.2, tilt=4),
            dict(anchor="I17", slots=O_M, notable_idx=3, kind="crescent_petal",    r=72.0, s=0.65, arc_r=4.0, tilt=-6),
            dict(anchor="I19", slots=W4,  notable_idx=6, kind="teardrop_cluster",  r=72.2, s=0.73, rx=2.4, rt=1.8, tilt=-6),
            dict(anchor="I23", slots=O_R, notable_idx=2, kind="mega_double_arc",   r=69.5, s=0.91, tilt=18, stem_dt=1.6, detach_anchor=True),
            dict(anchor="I11", slots=W5,  notable_idx=6, kind="crescent_petal",    r=61.4, s=0.47, arc_r=3.7, tilt=-6, inward=True),
            dict(anchor="I14", slots=V1,  notable_idx=5, kind="dense_wheel_crown", r=61.2, s=0.58, rx=2.1, rt=2.1, tilt=4, inward=True),
            dict(anchor="I18", slots=V2,  notable_idx=5, kind="teardrop_cluster",  r=61.2, s=0.72, rx=2.4, rt=1.9, tilt=8, inward=True),
        ],
        k1_spec=dict(anchor="W5_1",  p1=(60.2, 0.39), p2=(58.5, 0.35)),
        k2_spec=dict(anchor="W3_4",  p1=(74.8, 0.60), p2=(76.6, 0.61)),
        gl_spec=dict(anchor="O5",    da1=-2.2, da2=-4.2),
        gh_spec=dict(anchor="O28",   da1=1.8,  da2=3.4),
        bridges=[("O10", "C1"), ("W4_5", "O25"), ("V1_5", "W5_4"), ("O18", "C4")],
    )

    return coords_by_q, edges_by_q


# =============================================================================
# 5. 二次職の技能ノード自動配置（全6職の既存スキルと技能間前提を非交差・間隔>=2.0で配置）
# =============================================================================

def place_tier2_skills(
    base_pos_t: dict[str, tuple[int, int]],
    base_edges: list[tuple[str, str]],
    quadrant: str,
    skills: dict[str, dict],
) -> dict[str, tuple[int, int]]:
    """二次職1象限のスキル群を親スロット・親スキルから非交差かつ最小距離>=2.0で配置する。"""
    pos = dict(base_pos_t)
    edges = list(base_edges)

    # 子スキル数（複数分岐の親スキルは周囲に余白がある場所を優先する）
    child_counts: dict[str, int] = {}
    for sk_id, info in skills.items():
        p = info["parent"]
        child_counts[p] = child_counts.get(p, 0) + 1

    # トポロジカル順（スロット親を先に、スキル親を後に配置）
    remaining = dict(skills)
    placed_skills: dict[str, tuple[int, int]] = {}
    while remaining:
        progressed = False
        for sk_id in sorted(remaining.keys(), key=int):
            parent = remaining[sk_id]["parent"]
            if parent not in pos:
                continue
            px, pz = pos[parent][0] / 10.0, pos[parent][1] / 10.0
            n_children = child_counts.get(sk_id, 0)
            best = None
            # 候補を半径 2.3 〜 4.2、角度 72方向で探索し、交差ゼロ・セクター内・r<=77.3・余白最大を選ぶ
            dists = (2.4, 2.8, 3.3, 3.8, 4.3) if n_children > 0 else (2.3, 2.6, 2.9, 3.3, 3.8, 4.3)
            for dist in dists:
                for ang_i in range(72):
                    rad = math.radians(ang_i * 5.0)
                    cx, cz = px + dist * math.cos(rad), pz + dist * math.sin(rad)
                    r = math.hypot(cx, cz)
                    if r < 55.6 or r > 77.3:
                        continue
                    a0, span = sector_span(quadrant, r, margin_blocks=3.6)
                    rel = (math.degrees(math.atan2(cz, cx)) - a0) % 360.0
                    if not (0.0 <= rel <= span):
                        continue
                    cand = to_tenths(cx, cz)
                    min_sq = min((cand[0] - ox) ** 2 + (cand[1] - oz) ** 2 for ox, oz in pos.values())
                    if min_sq < 20 * 20:
                        continue
                    # 交差・非接続辺クリアランスチェック（1.10ブロック以上を確保）
                    cross = False
                    p_cand = pos[parent]
                    for ea, eb in edges:
                        if parent in (ea, eb):
                            continue
                        pa_t, pb_t = pos[ea], pos[eb]
                        if seg_intersects(p_cand, cand, pa_t, pb_t):
                            cross = True
                            break
                        if point_seg_dist(cand[0] / 10.0, cand[1] / 10.0, pa_t[0] / 10.0, pa_t[1] / 10.0, pb_t[0] / 10.0, pb_t[1] / 10.0) < 1.10:
                            cross = True
                            break
                    if cross:
                        continue
                    # 新辺 (parent, cand) が他ノードに 1.10 ブロック未満で掠めないかも確認
                    for ok, (ox, oz) in pos.items():
                        if ok == parent:
                            continue
                        if point_seg_dist(ox / 10.0, oz / 10.0, p_cand[0] / 10.0, p_cand[1] / 10.0, cand[0] / 10.0, cand[1] / 10.0) < 1.10:
                            cross = True
                            break
                    if cross:
                        continue
                    # 子スキルを持つ場合はさらに周囲の空き度合い（辺クリアランス含む）も加点
                    clearance = math.sqrt(min_sq) / 10.0
                    if n_children > 0:
                        open_dirs = 0
                        for sub_i in range(12):
                            srad = math.radians(sub_i * 30.0)
                            sx, sz = cx + 2.4 * math.cos(srad), cz + 2.4 * math.sin(srad)
                            sr = math.hypot(sx, sz)
                            if 55.6 <= sr <= 77.3:
                                scand = to_tenths(sx, sz)
                                if min((scand[0] - ox) ** 2 + (scand[1] - oz) ** 2 for ox, oz in pos.values()) >= 20 * 20:
                                    if not any(
                                        seg_intersects(cand, scand, pos[ea], pos[eb])
                                        or point_seg_dist(scand[0] / 10.0, scand[1] / 10.0, pos[ea][0] / 10.0, pos[ea][1] / 10.0, pos[eb][0] / 10.0, pos[eb][1] / 10.0) < 1.10
                                        for ea, eb in edges
                                    ):
                                        open_dirs += 1
                        score = open_dirs * 1.5 + min(clearance, 4.5) - abs(dist - 2.9) * 0.35
                    else:
                        score = min(clearance, 3.5) - abs(dist - 2.45) * 0.4
                    if best is None or score > best[0]:
                        best = (score, cand)
                if best is not None and n_children == 0:
                    break
            if best is None:
                raise RuntimeError(f"Failed to place skill {sk_id} on {quadrant}:{parent}")
            pos[sk_id] = best[1]
            placed_skills[sk_id] = best[1]
            edges.append((parent, sk_id))
            del remaining[sk_id]
            progressed = True
        if not progressed:
            raise RuntimeError(f"Cyclic skill parents: {remaining}")
    return placed_skills


def verify_all(render_png: str | None = None) -> None:
    pp_pos, pp_edges = build_pp_layout()
    adv_pos, adv_edges, jd_pos = build_adventurer_layouts()
    t1_pos, t1_edges = build_tier1_layouts()
    t2_pos, t2_edges = build_tier2_layouts()

    base_pos = {}
    base_edges = []

    for nid, p in pp_pos.items():
        base_pos[f"PP_{nid}"] = p
    for a, b in pp_edges:
        base_edges.append((f"PP_{a}", f"PP_{b}"))

    base_pos["ADV_JD"] = jd_pos
    for q in ("NW", "NE", "SE", "SW"):
        for s, p in adv_pos[q].items():
            base_pos[f"ADV_{q}_{s}"] = p
        for a, b in adv_edges[q]:
            base_edges.append((f"ADV_{q}_{a}", f"ADV_{q}_{b}"))
        base_edges.append((f"PP_{ADVENTURER_RING_ANCHOR[q]}", f"ADV_{q}_E"))
        if q == "NE":
            base_edges.append(("ADV_JD", "ADV_NE_W2L"))

        for s, p in t1_pos[q].items():
            base_pos[f"T1_{q}_{s}"] = p
        for a, b in t1_edges[q]:
            base_edges.append((f"T1_{q}_{a}", f"T1_{q}_{b}"))
        base_edges.append((f"ADV_{q}_G3L", f"T1_{q}_EL"))
        base_edges.append((f"ADV_{q}_G3H", f"T1_{q}_EH"))

        for s, p in t2_pos[q].items():
            base_pos[f"T2_{q}_{s}"] = p
        for a, b in t2_edges[q]:
            base_edges.append((f"T2_{q}_{a}", f"T2_{q}_{b}"))
        base_edges.append((f"T1_{q}_GL2", f"T2_{q}_EL"))
        base_edges.append((f"T1_{q}_GH2", f"T2_{q}_EH"))

    min_r = min(math.hypot(x / 10, z / 10) for x, z in base_pos.values())
    max_r = max(math.hypot(x / 10, z / 10) for x, z in base_pos.values())
    min_edge_r = min(
        point_seg_dist(0, 0, base_pos[a][0] / 10, base_pos[a][1] / 10, base_pos[b][0] / 10, base_pos[b][1] / 10)
        for a, b in base_edges
    )
    root_x, root_z = base_pos["PP_1047"]
    max_from_root = max(math.hypot((x - root_x) / 10, (z - root_z) / 10) for x, z in base_pos.values())

    min_d, close, cross, min_ec, e_close = check_planar(base_pos, base_edges, min_dist_t=19, min_edge_clear=1.05)
    print(f"Base: Nodes={len(base_pos)}, Edges={len(base_edges)}, r=[{min_r:.2f}..{max_r:.2f}], min_edge_r={min_edge_r:.2f}, max_from_root={max_from_root:.2f}")
    print(f"min_dist={min_d:.3f}, close(<1.9)={len(close)}, crossings={len(cross)}, min_edge_clear={min_ec:.3f}, edge_close(<1.05)={len(e_close)}")
    for item in sorted(close, key=lambda x: x[2])[:20]:
        print("  close:", item)
    for item in cross[:15]:
        print("  cross:", item)
    for item in sorted(e_close, key=lambda x: x[3])[:15]:
        print("  edge_close:", item)

    d_root = shortest_dists("PP_1047", base_edges)
    print(f"Reachable from root: {len(d_root)}/{len(base_pos)}")

    # 全6二次職のスキル配置もテスト
    work = Path(__file__).resolve().parent
    wiz_pos = None
    wiz_edges = None
    for cls in ("paladin", "swordmaster", "sharpshooter", "phantom_archer", "wizard", "archmage"):
        design = json.loads((work / f"{cls}_design.json").read_text(encoding="utf-8"))
        cls_pos = dict(base_pos)
        cls_edges = list(base_edges)
        for q in ("NW", "NE", "SE", "SW"):
            q_base_pos = {s: p for s, p in t2_pos[q].items()}
            # 同じ象限の他層ノードも含めて衝突を避ける
            for k, p in cls_pos.items():
                if not k.startswith(f"T2_{q}_"):
                    q_base_pos[f"__EXT_{k}"] = p
            q_base_edges = list(t2_edges[q])
            for ea, eb in cls_edges:
                if not (ea.startswith(f"T2_{q}_") and eb.startswith(f"T2_{q}_")):
                    la = ea.removeprefix(f"T2_{q}_") if ea.startswith(f"T2_{q}_") else f"__EXT_{ea}"
                    lb = eb.removeprefix(f"T2_{q}_") if eb.startswith(f"T2_{q}_") else f"__EXT_{eb}"
                    q_base_edges.append((la, lb))
            sk_placed = place_tier2_skills(q_base_pos, q_base_edges, q, design["quadrants"][q]["skills"])
            for sk_id, pt in sk_placed.items():
                cls_pos[f"SK_{q}_{sk_id}"] = pt
            for sk_id, info in design["quadrants"][q]["skills"].items():
                p = info["parent"]
                p_key = f"SK_{q}_{p}" if p.isdigit() else f"T2_{q}_{p}"
                cls_edges.append((p_key, f"SK_{q}_{sk_id}"))
        md, cl, cr, mec, ecl = check_planar(cls_pos, cls_edges, min_dist_t=18, min_edge_clear=1.05)
        print(f"  Tier2 {cls:15s}: nodes={len(cls_pos)}, min_dist={md:.3f}, close(<1.8)={len(cl)}, cross={len(cr)}, min_ec={mec:.3f}, eclose(<1.05)={len(ecl)}")
        if cls == "wizard":
            wiz_pos, wiz_edges = cls_pos, cls_edges

    if render_png and wiz_pos is not None:
        from PIL import Image, ImageDraw
        size = 1600
        img = Image.new("RGB", (size, size), (11, 16, 32))
        draw = ImageDraw.Draw(img)
        cx = cy = size / 2
        sc = (size * 0.46) / 800.0
        for rb, col in ((7.0, (95, 68, 25)), (11.0, (25, 85, 100)), (14.5, (45, 55, 85)), (77.5, (55, 65, 95))):
            rr = rb * 10 * sc
            draw.ellipse((cx - rr, cy - rr, cx + rr, cy + rr), outline=col, width=1)
        for a, b in wiz_edges:
            ax, az = wiz_pos[a]
            bx, bz = wiz_pos[b]
            col = (145, 95, 200) if a.startswith("PP_") and b.startswith("PP_") else (95, 115, 150)
            draw.line((cx + ax * sc, cy + az * sc, cx + bx * sc, cy + bz * sc), fill=col, width=2)
        for key, (x, z) in wiz_pos.items():
            px, py = cx + x * sc, cy + z * sc
            if key == "PP_1047":
                r, col = 7, (255, 220, 90)
            elif key.startswith("SK_"):
                r, col = 6, (251, 146, 60)
            elif key.startswith("PP_"):
                r, col = 4, (192, 132, 252)
            elif key.startswith("ADV_"):
                r, col = 4, (52, 211, 153)
            elif key.startswith("T1_"):
                r, col = 4, (96, 165, 250)
            else:
                r, col = 4, (244, 114, 182)
            if key.endswith(("_K", "_KY", "_K1", "_K2")):
                r, col = 6, (251, 191, 36)
            draw.ellipse((px - r, py - r, px + r, py + r), fill=col)
        img.save(render_png)
        print("Saved preview:", render_png)


def sync_design_templates() -> None:
    """一次職設計3件・二次職ひな形・二次職設計6件へ非対称クラスター円盤の明示座標・接続を書き出す。"""
    from astral_common import WORK, blocks, read_json, write_json

    pp_pos, pp_edges = build_pp_layout()
    adv_pos, adv_edges, jd_pos = build_adventurer_layouts()
    t1_pos, t1_edges = build_tier1_layouts()
    t2_pos, t2_edges = build_tier2_layouts()

    def pair_blocks(pt: tuple[int, int]) -> list[int | float]:
        return [blocks(pt[0]), blocks(pt[1])]

    # 1. 一次職設計（swordsman / hunter / mage）の共通象限座標・接続を更新
    for cls in ("swordsman", "hunter", "mage"):
        path = WORK / f"{cls}_design.json"
        design = read_json(path)
        slot_keys = [*design["slotOrder"], "SK1", "SK2"]
        q_coords = {
            q: {sl: pair_blocks(t1_pos[q][sl]) for sl in slot_keys}
            for q in ("NW", "NE", "SW", "SE")
        }
        q_edges = {
            q: [["aG3L", "EL"], ["aG3H", "EH"], *([a, b] for a, b in t1_edges[q])]
            for q in ("NW", "NE", "SW", "SE")
        }
        updated = {}
        for k, v in design.items():
            if k == "note":
                updated[k] = (
                    f"{cls}領域の象限別実座標(x,z)・接続・スロット割り当て（非対称クラスター円盤）。"
                    "aG3L/aG3H は同じ象限の冒険者道標。SK1/SK2 はスキルを割り当てた象限だけ配置する。"
                )
            elif k in ("coords", "quadrantCoords"):
                updated["quadrantCoords"] = q_coords
            elif k in ("edges", "quadrantEdges"):
                updated["quadrantEdges"] = q_edges
            else:
                updated[k] = v
        if "quadrantCoords" not in updated:
            updated["quadrantCoords"] = q_coords
        if "quadrantEdges" not in updated:
            updated["quadrantEdges"] = q_edges
        write_json(path, updated)
        print(f"Updated {path.name}")

    # 2. 二次職ひな形（tier2_template.json）の象限別座標・接続を更新
    tpl_path = WORK / "tier2_template.json"
    tpl = read_json(tpl_path)
    slot_order = tpl["slotOrder"]
    quadrants_block = {
        q: {
            "coords": {sl: pair_blocks(t2_pos[q][sl]) for sl in slot_order},
            "edges": [[a, b] for a, b in t2_edges[q]],
        }
        for q in ("NW", "NE", "SW", "SE")
    }
    new_tpl = {
        "slotOrder": slot_order,
        "quadrants": quadrants_block,
        "notable": tpl["notable"],
        "keystone": tpl["keystone"],
        "gateway": tpl["gateway"],
        "entrances": tpl["entrances"],
    }
    write_json(tpl_path, new_tpl)
    print(f"Updated {tpl_path.name}")

    # 3. 二次職設計6件の技能実座標を更新（ベース領域＋全象限との衝突・交差ゼロで配置）
    base_pos: dict[str, tuple[int, int]] = {}
    base_edges: list[tuple[str, str]] = []
    for nid, p in pp_pos.items():
        base_pos[f"PP_{nid}"] = p
    for a, b in pp_edges:
        base_edges.append((f"PP_{a}", f"PP_{b}"))
    base_pos["ADV_JD"] = jd_pos
    for q in ("NW", "NE", "SE", "SW"):
        for s, p in adv_pos[q].items():
            base_pos[f"ADV_{q}_{s}"] = p
        for a, b in adv_edges[q]:
            base_edges.append((f"ADV_{q}_{a}", f"ADV_{q}_{b}"))
        base_edges.append((f"PP_{ADVENTURER_RING_ANCHOR[q]}", f"ADV_{q}_E"))
        if q == "NE":
            base_edges.append(("ADV_JD", "ADV_NE_W2L"))
        for s, p in t1_pos[q].items():
            base_pos[f"T1_{q}_{s}"] = p
        for a, b in t1_edges[q]:
            base_edges.append((f"T1_{q}_{a}", f"T1_{q}_{b}"))
        base_edges.extend([(f"ADV_{q}_G3L", f"T1_{q}_EL"), (f"ADV_{q}_G3H", f"T1_{q}_EH")])
        for s, p in t2_pos[q].items():
            base_pos[f"T2_{q}_{s}"] = p
        for a, b in t2_edges[q]:
            base_edges.append((f"T2_{q}_{a}", f"T2_{q}_{b}"))
        base_edges.extend([(f"T1_{q}_GL2", f"T2_{q}_EL"), (f"T1_{q}_GH2", f"T2_{q}_EH")])

    for cls in ("paladin", "swordmaster", "sharpshooter", "phantom_archer", "wizard", "archmage"):
        path = WORK / f"{cls}_design.json"
        design = read_json(path)
        for q in ("NW", "NE", "SE", "SW"):
            q_base_pos = dict(t2_pos[q])
            for k, p in base_pos.items():
                if not k.startswith(f"T2_{q}_"):
                    q_base_pos[f"__EXT_{k}"] = p
            q_base_edges = list(t2_edges[q])
            for ea, eb in base_edges:
                if not (ea.startswith(f"T2_{q}_") and eb.startswith(f"T2_{q}_")):
                    la = ea.removeprefix(f"T2_{q}_") if ea.startswith(f"T2_{q}_") else f"__EXT_{ea}"
                    lb = eb.removeprefix(f"T2_{q}_") if eb.startswith(f"T2_{q}_") else f"__EXT_{eb}"
                    q_base_edges.append((la, lb))
            sk_placed = place_tier2_skills(q_base_pos, q_base_edges, q, design["quadrants"][q]["skills"])
            for sk_id, pt in sk_placed.items():
                design["quadrants"][q]["skills"][sk_id]["coords"] = pair_blocks(pt)
        write_json(path, design)
        print(f"Updated {path.name}")


if __name__ == "__main__":
    import sys
    if "--sync-designs" in sys.argv:
        sync_design_templates()
    else:
        out = sys.argv[1] if len(sys.argv) > 1 else None
        verify_all(out)
