"""CP配分の基準・目標と、移植元のPaper版に合わせた職業別ポイント計算。"""
from collections import Counter, defaultdict
from fractions import Fraction
from functools import cache
import re

from astral_common import FILEBASE, WORK, read_json, require


@cache
def initial_points():
    config = (FILEBASE.parent / "10_plugin/AstralRecord/src/main/resources/config.yml").read_text(encoding="utf-8")
    section = re.search(r"^skilltree:[^\n]*\n((?:[ \t]+[^\n]*\n?|#[^\n]*\n?|\n)*)", config, re.M)

    def setting(name, default):
        line = re.search(rf"^  {name}:[ \t]*([^#\n]+)", section[1], re.M) if section else None
        value = int(line[1]) if line else default
        require(value >= 0, f"初期ポイントが負 {name}")
        return value

    return setting("initialPassivePoints", 5), setting("initialClassPoints", 4)


def earned_class_points(class_id, class_level):
    """開放済みの職業が指定の職業レベルで得るCPを返す。"""
    _, initial_cp = initial_points()
    points_per_level = 2 if class_id == "adventurer" else 1
    return initial_cp + max(0, class_level - 1) * points_per_level


def rounded(value, digits):
    """正負とも表示精度の最小単位で四捨五入する。"""
    scale = 10 ** digits
    units = int(abs(value) * scale + Fraction(1, 2))
    return Fraction(units if value >= 0 else -units, scale)


def totals(nodes):
    sums = {"positive": Counter(), "negative": Counter()}
    for node in nodes:
        for effect in node["effects"]:
            value = Fraction(str(effect["value"]))
            sums["positive" if value > 0 else "negative"][effect["status"]] += value
    return sums


class Budget:
    """調整前の正の象限平均から系統別のPP比率を求め、祖先職ごとに平均する。"""

    def __init__(self, nodes, classes, primary):
        self.baseline = read_json(WORK / "rebalance_baseline.json")["classes"]
        pp, _ = initial_points()
        pp_nodes = [node for node in nodes.values() if node["pointType"] == "PP"]
        total_cost = sum(node["pointCost"] for node in pp_nodes)
        pp_share = Fraction(49 + pp, total_cost)
        standard = Counter()
        for node in pp_nodes:
            for effect in node["effects"]:
                if effect["type"] == "status" and effect["status"] not in primary:
                    standard[effect["status"]] += Fraction(str(effect["value"])) * pp_share

        chains = defaultdict(list)
        self.k = {}
        for cls in self.baseline:
            maximum, parents, _ = classes[cls]
            self.k[cls] = Fraction(maximum - 1, earned_class_points(cls, maximum))
            if not parents:
                continue
            (parent, _), = parents
            if parent != "adventurer":
                chain = ("adventurer", parent, cls)
                for member in chain:
                    chains[member].append(chain)

        self.f = {}
        for cls in self.baseline:
            factors = dict.fromkeys(primary, Fraction(1, 2))
            for stat, pp_amount in standard.items():
                ratios = []
                for chain in chains[cls]:
                    cp_amount = sum(Fraction(str(q["positive"].get(stat, 0)))
                                    for member in chain for q in self.baseline[member].values()) / 4
                    ratios.append(pp_amount / (pp_amount + cp_amount))
                factors[stat] = rounded(max(Fraction(1, 2), 1 - sum(ratios) / len(ratios)), 2)
            self.f[cls] = factors

    def factor(self, cls, stat):
        return self.f[cls].get(stat, 1) * self.k[cls]

    def target(self, cls, quadrant, sign, stat, digits):
        original = self.baseline[cls][quadrant][sign].get(stat, 0)
        return rounded(Fraction(str(original)) * self.factor(cls, stat), digits)
