"""共有する外周の菱形と直線を4本のPP軸に配置する。"""
from astral_common import ROOT_ID, save_region

# 方角、外向き単位ベクトル、無料列、小円の2経路、主要、外周7個、直線の先頭。
ARMS = (
    ("北", (0, -1), [1049], [1056, 1057, 1058], [1059, 1074, 1075], 1084, list(range(1495, 1502)), 2468),
    ("東", (1, 0), [1050, 1052], [1060, 1061, 1062], [1063, 1072, 1073], 1081, [1502, 1503, 1504, 1511, 1512, 1513, 1514], 2486),
    ("南", (0, 1), [1055], [1064, 1065, 1066], [1067, 1076, 1077], 1082, list(range(1515, 1522)), 2504),
    ("西", (-1, 0), [1048, 1054], [1068, 1069, 1070], [1071, 1078, 1079], 1083, list(range(1488, 1495)), 2522),
)


def build_pp():
    positions, edges = {}, []
    for direction, (dx, dz), free, left, right, major, outer, first in ARMS:
        def place(n, step, side=0):
            positions[n] = (dx * step * 20 - dz * side, dz * step * 20 + dx * side)

        for step, n in enumerate(free, 1):
            place(n, step)
        edges.extend(zip([ROOT_ID, *free], free))
        for path, side in [(left, -10), (right, 10)]:
            for step, n in enumerate(path, len(free) + 1):
                place(n, step, side)
            edges.extend(zip([free[-1], *path], [*path, major]))
        step = len(free) + 4
        place(major, step)
        for n, (advance, side) in zip(outer, [(1, 0), (2, 0), (3, 0), (4, -10), (5, 0), (4, 10), (6, 0)], strict=True):
            place(n, step + advance, side)
        tail = range(first, first + 18)
        for offset, n in enumerate(tail, 7):
            place(n, step + offset)
        a, b, fork, left_tip, join, right_tip, end = outer
        edges.extend([(major, a), (a, b), (b, fork), (fork, left_tip), (fork, right_tip),
                      (left_tip, join), (right_tip, join), (join, end)])
        edges.extend(zip([end, *tail], tail))
    return positions, edges


if __name__ == "__main__":
    positions, edges = build_pp()
    save_region({}, positions, edges, {ROOT_ID})
