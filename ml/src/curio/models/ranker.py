"""The ranker: a small network that weighs every signal we have about each candidate.

The features are listed in FEATURES, in order. Features.java computes the same numbers, and shared
worked examples keep the two in step.
"""

from __future__ import annotations

from dataclasses import dataclass

import torch
import torch.nn.functional as F
from torch import Tensor, nn

FEATURES = (
    "visitor_match",  # two-tower score
    "group_match",  # collaborative filtering score, log scaled
    "popularity",  # recent popularity, log scaled
    "closest_recent",  # similarity to the most similar listing in the history
    "newest_recent",  # similarity to the newest listing in the history
    "keen_recent",  # similarity to listings the visitor liked or more, on average
    "price_gap",  # distance from the visitor's usual price, log scale
    "price_above",  # the same, only when the candidate costs more
    "same_brand",  # share of the history with this brand
    "same_group",
    "same_category",
    "same_subcategory",
    "history_size",  # how much we know about the visitor
    "condition",
    "freshness",  # days since the listing was first seen, log scaled
)


@dataclass(frozen=True)
class RankerSettings:
    hidden: int = 64
    dropout: float = 0.1
    learning_rate: float = 2e-3
    weight_decay: float = 1e-4
    batch_size: int = 256
    epochs: int = 8
    seed: int = 7


class Ranker(nn.Module):
    mean: Tensor
    spread: Tensor

    def __init__(self, settings: RankerSettings) -> None:
        super().__init__()
        n = len(FEATURES)
        self.register_buffer("mean", torch.zeros(n))
        self.register_buffer("spread", torch.ones(n))
        self.body = nn.Sequential(
            nn.Linear(n, settings.hidden),
            nn.GELU(),
            nn.Dropout(settings.dropout),
            nn.Linear(settings.hidden, settings.hidden // 2),
            nn.GELU(),
            nn.Linear(settings.hidden // 2, 1),
        )
        # Starts close to the two-tower order, so the ranker only has to learn what to change.
        self.shortcut = nn.Parameter(torch.tensor(1.0))

    def forward(self, features: Tensor) -> Tensor:
        """features [..., len(FEATURES)] to one score per row."""
        scaled = ((features - self.mean) / self.spread).clamp(-8.0, 8.0)
        return self.body(scaled).squeeze(-1) + self.shortcut * scaled[..., 0]


def train_ranker(
    batches: list[tuple[Tensor, Tensor, Tensor, Tensor]],
    settings: RankerSettings,
    device: torch.device,
) -> Ranker:
    """Each batch is (features [n, c, f], candidate mask, position of the right answer, weight)."""
    torch.manual_seed(settings.seed)
    model = Ranker(settings).to(device)
    sample = torch.cat([f[m][:: max(1, m.sum().item() // 20000)] for f, m, _, _ in batches[:50]])
    sample = sample.to(device)
    model.mean.copy_(sample.mean(0))
    model.spread.copy_(sample.std(0).clamp(min=1e-3))
    optimiser = torch.optim.AdamW(
        model.parameters(), lr=settings.learning_rate, weight_decay=settings.weight_decay
    )
    total = settings.epochs * len(batches)
    schedule = torch.optim.lr_scheduler.CosineAnnealingLR(optimiser, total)
    generator = torch.Generator().manual_seed(settings.seed)
    model.train()
    for _ in range(settings.epochs):
        for i in torch.randperm(len(batches), generator=generator).tolist():
            features, mask, answer, weight = (t.to(device) for t in batches[i])
            scores = model(features).masked_fill(~mask, -1e9)
            losses = F.cross_entropy(scores, answer, reduction="none")
            loss = (losses * weight).sum() / weight.sum()
            optimiser.zero_grad(set_to_none=True)
            loss.backward()
            optimiser.step()
            schedule.step()
    return model.eval()
