"""Two-tower retrieval: one network for listings, one for visitors, meeting in a shared space.

The listing tower sees only what a listing says about itself (title, brand, category, condition,
price). It never sees a listing id, so a listing added a minute ago gets a sensible vector too.
The visitor tower turns the vectors of recently touched listings into one vector. Listings whose
vectors point the same way are what the visitor is likely to care about next.
"""

from __future__ import annotations

import math
import time
from collections.abc import Callable
from dataclasses import dataclass

import numpy as np
import torch
import torch.nn.functional as F
from torch import Tensor, nn

from curio.dataset import TITLE_BUCKETS, Listings
from curio.history import HISTORY_LENGTH, Examples


@dataclass(frozen=True)
class TwoTowerSettings:
    dim: int = 64
    title_dim: int = 128
    hidden: int = 256
    heads: int = 4
    dropout: float = 0.1
    feature_dropout: float = 0.1  # hides a brand or product group now and then
    temperature: float = 0.05
    view_weight: float = 0.3  # a view counts less than a like
    batch_size: int = 2048
    extra_negatives: int = 4096
    learning_rate: float = 2e-3
    weight_decay: float = 1e-5
    epochs: int = 3
    max_examples: int = 0  # 0 means all of them
    seed: int = 7


class ListingFeatures:
    """Listing attributes on the training device."""

    def __init__(self, listings: Listings, device: torch.device) -> None:
        def put(values: np.ndarray) -> Tensor:
            return torch.from_numpy(values).to(device)

        self.tokens = put(listings.title_tokens)
        self.group = put(listings.group)
        self.brand = put(listings.brand)
        self.category = put(listings.category)
        self.subcategory = put(listings.subcategory)
        self.condition = put(listings.condition)
        self.log_price = put(listings.log_price)

    def rows(self, index: Tensor) -> tuple[Tensor, ...]:
        return (
            self.tokens[index].long(),
            self.group[index].long(),
            self.brand[index].long(),
            self.category[index].long(),
            self.subcategory[index].long(),
            self.condition[index].long(),
            self.log_price[index],
        )


class ListingTower(nn.Module):
    PRICE_STEPS = 24

    def __init__(self, sizes: dict[str, int], s: TwoTowerSettings) -> None:
        super().__init__()
        self.feature_dropout = s.feature_dropout
        # Sparse: a step touches only the few words it saw, not the whole table.
        self.title = nn.Embedding(TITLE_BUCKETS, s.title_dim, padding_idx=0, sparse=True)
        self.group = nn.Embedding(sizes["group"], 32, sparse=True)
        self.brand = nn.Embedding(sizes["brand"], 48, sparse=True)
        self.category = nn.Embedding(sizes["category"], 16)
        self.subcategory = nn.Embedding(sizes["subcategory"], 32)
        self.condition = nn.Embedding(sizes["condition"], 8)
        self.price = nn.Embedding(self.PRICE_STEPS, 16)
        for table in self.children():
            if isinstance(table, nn.Embedding):
                nn.init.normal_(table.weight, std=0.05)
        with torch.no_grad():
            self.title.weight[0].zero_()
        width = s.title_dim + 32 + 48 + 16 + 32 + 8 + 16
        self.mix = nn.Sequential(
            nn.Linear(width, s.hidden),
            nn.GELU(),
            nn.LayerNorm(s.hidden),
            nn.Dropout(s.dropout),
            nn.Linear(s.hidden, s.dim),
        )
        self.title_out = nn.Linear(s.title_dim, s.dim, bias=False)

    def forward(
        self,
        tokens: Tensor,
        group: Tensor,
        brand: Tensor,
        category: Tensor,
        subcategory: Tensor,
        condition: Tensor,
        log_price: Tensor,
    ) -> Tensor:
        if self.training and self.feature_dropout > 0:
            brand = brand * (torch.rand(brand.shape, device=brand.device) >= self.feature_dropout)
            group = group * (torch.rand(group.shape, device=group.device) >= self.feature_dropout)
        count = (tokens > 0).sum(1, keepdim=True).clamp(min=1)
        title = self.title(tokens).sum(1) / count.sqrt()
        step = (log_price * 3).long().clamp(0, self.PRICE_STEPS - 1)
        joined = torch.cat(
            [
                title,
                self.group(group),
                self.brand(brand),
                self.category(category),
                self.subcategory(subcategory),
                self.condition(condition),
                self.price(step),
            ],
            dim=1,
        )
        return F.normalize(self.mix(joined) + self.title_out(title), dim=1)


class VisitorTower(nn.Module):
    """One attention layer over recent listings, added to a learned weighted average of them."""

    def __init__(self, s: TwoTowerSettings) -> None:
        super().__init__()
        width = s.hidden // 2
        self.heads = s.heads
        self.enter = nn.Linear(s.dim, width)
        self.strength = nn.Embedding(7, width)
        self.place = nn.Parameter(torch.randn(HISTORY_LENGTH, width) * 0.02)
        self.age = nn.Linear(1, width)
        self.norm = nn.LayerNorm(width)
        self.to_qkv = nn.Linear(width, 3 * width)
        self.after = nn.Linear(width, width)
        self.feed_norm = nn.LayerNorm(width)
        self.feed = nn.Sequential(
            nn.Linear(width, 2 * width),
            nn.GELU(),
            nn.Dropout(s.dropout),
            nn.Linear(2 * width, width),
        )
        self.importance = nn.Linear(width, 1)
        self.leave = nn.Linear(width, s.dim)

    def forward(self, vectors: Tensor, strengths: Tensor, log_ages: Tensor) -> Tensor:
        """vectors [n, history, dim], strengths [n, history] with 0 = empty, log_ages same shape."""
        used = strengths > 0
        x = self.enter(vectors) + self.strength(strengths) + self.place
        x = x + self.age(log_ages.unsqueeze(-1) / 10.0)
        _n, length, width = x.shape
        q, k, v = self.to_qkv(self.norm(x)).chunk(3, dim=-1)

        def split(t: Tensor) -> Tensor:
            return t.reshape(-1, length, self.heads, width // self.heads).transpose(1, 2)

        q, k, v = split(q), split(k), split(v)
        scores = q @ k.transpose(-2, -1) / math.sqrt(width // self.heads)
        empty = ~used[:, None, None, :]
        attention = scores.masked_fill(empty, -1e4).softmax(-1)
        mixed = (attention @ v).transpose(1, 2).reshape(-1, length, width)
        x = x + self.after(mixed)
        x = x + self.feed(self.feed_norm(x))
        weight = self.importance(x).squeeze(-1).masked_fill(~used, -1e4).softmax(-1).unsqueeze(-1)
        return F.normalize((weight * vectors).sum(1) + (weight * self.leave(x)).sum(1), dim=1)


class TwoTower(nn.Module):
    def __init__(self, sizes: dict[str, int], settings: TwoTowerSettings) -> None:
        super().__init__()
        self.settings = settings
        self.listing = ListingTower(sizes, settings)
        self.visitor = VisitorTower(settings)


def log_ages(ages: Tensor) -> Tensor:
    return torch.log1p(ages.clamp(min=0).float())


def train_two_tower(
    examples: Examples,
    listings: Listings,
    known_items: np.ndarray,
    settings: TwoTowerSettings,
    device: torch.device,
    on_epoch: Callable[[int, TwoTower, dict[str, float]], None] | None = None,
    between_steps: Callable[[], None] | None = None,
) -> TwoTower:
    """Learn to pick the listing a shopper met next out of thousands of others.

    `known_items` are the listings that existed before the cutoff; random wrong answers are drawn
    from them so that nothing from the future is used.
    """
    torch.manual_seed(settings.seed)
    rng = np.random.default_rng(settings.seed)
    usable = np.flatnonzero(examples.seen > 0)
    model = TwoTower(listings.sizes, settings).to(device)
    features = ListingFeatures(listings, device)

    popularity = np.bincount(examples.target[usable], minlength=len(listings)).astype(np.float64)
    popularity /= max(popularity.sum(), 1)
    chance = settings.batch_size * popularity + settings.extra_negatives / len(known_items)
    log_chance = torch.from_numpy(np.log(chance).astype(np.float32)).to(device)
    pool = torch.from_numpy(known_items.astype(np.int64)).to(device)

    # Everything lives on the device, so the processor has almost nothing to do while training.
    target = torch.from_numpy(examples.target).to(device)
    history = torch.from_numpy(examples.items).to(device)
    strengths = torch.from_numpy(examples.strengths).to(device)
    ages = torch.from_numpy(examples.ages).to(device)
    weights = torch.from_numpy(
        np.where(examples.strong, 1.0, settings.view_weight).astype(np.float32)
    ).to(device)

    sparse: list[Tensor] = []
    decay: list[nn.Parameter] = []
    plain: list[nn.Parameter] = []
    for module in (model.listing.title, model.listing.group, model.listing.brand):
        sparse.append(module.weight)
    for name, parameter in model.named_parameters():
        if any(parameter is table for table in sparse):
            continue
        (plain if parameter.ndim < 2 or "norm" in name else decay).append(parameter)
    dense_optimiser = torch.optim.AdamW(
        [
            {"params": decay, "weight_decay": settings.weight_decay},
            {"params": plain, "weight_decay": 0.0},
        ],
        lr=settings.learning_rate,
        fused=device.type == "cuda",
    )
    optimisers = [dense_optimiser, torch.optim.SparseAdam(sparse, lr=settings.learning_rate)]
    per_epoch = min(settings.max_examples or len(usable), len(usable))
    steps_per_epoch = max(1, per_epoch // settings.batch_size)
    total = steps_per_epoch * settings.epochs
    warmup = max(1, min(500, total // 10))

    def pace(step: int) -> float:
        """Warm up, then ease down to almost nothing."""
        ramp = min(1.0, (step + 1) / warmup)
        return ramp * (0.5 + 0.5 * math.cos(math.pi * min(1.0, step / total))) + 0.01

    schedules = [torch.optim.lr_scheduler.LambdaLR(o, pace) for o in optimisers]
    use_amp = device.type == "cuda"
    for epoch in range(settings.epochs):
        model.train()
        started, running = time.time(), torch.zeros((), device=device)
        order = torch.from_numpy(rng.permutation(usable)[:per_epoch]).to(device)
        for step in range(steps_per_epoch):
            rows = order[step * settings.batch_size : (step + 1) * settings.batch_size]
            if len(rows) < 2:
                break
            goal = target[rows].long()
            past = history[rows].long()
            strong = strengths[rows].long()
            age = log_ages(ages[rows])
            weight = weights[rows]
            extra = pool[torch.randint(len(pool), (settings.extra_negatives,), device=device)]

            used = past >= 0
            wanted = torch.cat([goal, extra, past[used]])
            unique, place = torch.unique(wanted, return_inverse=True)
            with torch.autocast(device.type, dtype=torch.bfloat16, enabled=use_amp):
                vectors = model.listing(*features.rows(unique))
            vectors = F.normalize(vectors.float(), dim=1)
            candidates = vectors[place[: len(goal) + len(extra)]]
            past_vectors = torch.zeros(
                (*past.shape, vectors.shape[1]), device=device, dtype=vectors.dtype
            )
            past_vectors[used] = vectors[place[len(goal) + len(extra) :]]
            with torch.autocast(device.type, dtype=torch.bfloat16, enabled=use_amp):
                visitor = model.visitor(past_vectors, strong, age)
            visitor = F.normalize(visitor.float(), dim=1)

            ids = torch.cat([goal, extra])
            logits = visitor @ candidates.T / settings.temperature - log_chance[ids]
            # The same listing can appear twice in a batch; it is not a wrong answer.
            same = ids.unsqueeze(0) == goal.unsqueeze(1)
            same[torch.arange(len(goal)), torch.arange(len(goal))] = False
            logits = logits.masked_fill(same, -1e9)
            losses = F.cross_entropy(
                logits, torch.arange(len(goal), device=device), reduction="none"
            )
            loss = (losses * weight).sum() / weight.sum()
            for optimiser in optimisers:
                optimiser.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(decay + plain, 1.0)
            for optimiser, schedule in zip(optimisers, schedules, strict=True):
                optimiser.step()
                schedule.step()
            running += loss.detach()
            if between_steps:
                between_steps()
        facts = {"loss": float(running / steps_per_epoch), "seconds": time.time() - started}
        if on_epoch:
            on_epoch(epoch, model, facts)
    model.eval()
    return model


@torch.no_grad()
def encode_listings(
    model: TwoTower, listings: Listings, rows: np.ndarray, device: torch.device, batch: int = 16384
) -> np.ndarray:
    """Vectors for the given item rows."""
    model.eval()
    features = ListingFeatures(listings, device)
    out = np.empty((len(rows), model.settings.dim), np.float32)
    for start in range(0, len(rows), batch):
        index = torch.from_numpy(rows[start : start + batch].astype(np.int64)).to(device)
        out[start : start + batch] = model.listing(*features.rows(index)).float().cpu().numpy()
    return out
