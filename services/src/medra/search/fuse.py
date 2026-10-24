"""Reciprocal rank fusion (Cormack et al., 2009): each ranking gives an item weight / (k + its place), summed."""

from collections.abc import Hashable, Sequence


def fuse[K: Hashable](rankings: Sequence[Sequence[K]], k: int = 60, weights: Sequence[float] | None = None) -> list[tuple[K, float]]:
    """The items of [rankings] (each best first) with their fused score, best first. An item missing from a ranking gets
    nothing from it. Ties keep the order in which the items were first seen."""
    weights = list(weights) if weights is not None else [1.0] * len(rankings)
    if len(weights) != len(rankings):
        raise ValueError("one weight per ranking")
    scores: dict[K, float] = {}
    for ranking, weight in zip(rankings, weights, strict=True):
        for place, item in enumerate(ranking, start=1):
            scores[item] = scores.get(item, 0.0) + weight / (k + place)
    return sorted(scores.items(), key=lambda pair: -pair[1])
