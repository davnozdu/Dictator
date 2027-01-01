#!/usr/bin/env python3
"""
train.py <lang.words> <text.ids> <steps> <out.next> [near.txt]

Trains WordContext, which tells how much likelier a word becomes by the four before it, on what ids.cpp made of a
text, and writes it as WordContext.load reads it: int32 width, buckets, hidden; float32 scales of the three tables;
the tables as int8; the two layers as float32. Needs torch and a GPU ("mps" on a Mac, "cuda" elsewhere).

What is learnt is log P(word | before) / P(word): among the words of the same batch the right one has to stand out,
and a batch is drawn by how common words are, which takes that out of the score. The same once more among words with
the same beginning, which is where the endings are learnt, and among those of near.txt, which look alike as swipes.
"""
import struct
import sys
import time

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

WIDTH, BUCKETS, HIDDEN, BATCH = 64, 40000, 128, 4096
device = "mps" if torch.backends.mps.is_available() else "cuda"
torch.manual_seed(1)
np.random.seed(1)

data = open(sys.argv[1], "rb").read()
n = struct.unpack("<i", data[:4])[0]
words = [w.lower().replace("ё", "е") for w in data[4 + n:].decode().split("\n")[:n]]
first_of = {}
for i, w in enumerate(words):
    first_of.setdefault(w, i)
steps = int(sys.argv[3])


def bucket(piece):
    """FNV-1a, as WordContext has it."""
    x = 2166136261
    for b in piece.encode():
        x = ((x ^ b) * 16777619) & 0xFFFFFFFF
    return 1 + (x ^ (x >> 15)) % BUCKETS


def pieces(w):
    p = [bucket("=" + w)] + [bucket(">" + w[-k:]) if len(w) >= k else 0 for k in (1, 2, 3, 4)]
    p.append(bucket("<" + w[:3]) if len(w) > 3 else 0)
    p.append(bucket("<" + w[:4]) if len(w) > 5 else 0)
    p.append(bucket("<" + w[:-2]) if len(w) > 6 else 0)
    return p


# n stands for the start of a sentence, n + 1 for a word that is not known.
START, UNKNOWN = n, n + 1
table = torch.tensor([pieces(w) for w in words] + [[bucket("^")] + [0] * 7, [0] * 8], device=device)
ids = np.fromfile(sys.argv[2], dtype=np.int32)
ids[ids < 0] = UNKNOWN
count = np.bincount(ids, minlength=n + 2)[:n]
common = (count + 0.5) / (count.sum() + n / 2)

# The words with the same beginning, to be drawn by how common they are.
groups = {}
for i, w in enumerate(words):
    if first_of[w] == i:
        groups.setdefault(w[:3] if len(w) > 3 else f"#{len(w)}{w[:1]}", []).append(i)
group = np.zeros(n + 2, dtype=np.int64)
members, edges = [], []
for g, v in enumerate(groups.values()):
    group[v] = g
    members += v
    c = np.cumsum(common[v])
    edges += (c / c[-1] + g).tolist()
members, edges = np.array(members), np.array(edges)


def same_beginning(t, k):
    u = group[t][:, None] + np.random.rand(len(t), k) * 0.999999
    return members[np.minimum(np.searchsorted(edges, u), len(members) - 1)]


near = None
if len(sys.argv) > 5:
    near = np.full((n + 2, 16), UNKNOWN, dtype=np.int64)
    for i, line in enumerate(open(sys.argv[5])):
        v = [int(x) for x in line.split()]
        near[i, :len(v)] = v
    p = np.where(near < n, np.append(common, [0, 0])[np.minimum(near, n)], 0.0)
    total = p.sum(1)
    near_edges = np.cumsum(p, 1) / np.maximum(total, 1e-30)[:, None]
    log_total = np.log(np.maximum(total, 1e-9)).astype(np.float32)


def look_alikes(t, k):
    u = np.random.rand(len(t), k, 1) * 0.999999
    return np.take_along_axis(near[t], np.minimum((near_edges[t][:, None] < u).sum(2), 15), 1)


class Net(nn.Module):
    def __init__(self):
        super().__init__()
        self.before = nn.Embedding(BUCKETS + 1, WIDTH, padding_idx=0)
        self.word = nn.Embedding(BUCKETS + 1, WIDTH, padding_idx=0)
        self.common = nn.Embedding(BUCKETS + 1, 1, padding_idx=0)
        for e in (self.before, self.word):
            nn.init.normal_(e.weight, 0, 0.1)
            with torch.no_grad():
                e.weight[0] = 0
        nn.init.zeros_(self.common.weight)
        self.first = nn.Linear(4 * WIDTH, HIDDEN)
        self.second = nn.Linear(HIDDEN, WIDTH)

    def expected(self, before):
        return self.second(F.relu(self.first(self.before(table[before]).sum(2).flatten(1))))

    def words(self, w):
        return self.word(table[w]).sum(-2), self.common(table[w]).sum(-2).squeeze(-1)


def batch():
    at = np.random.randint(4, len(ids), BATCH * 2)
    at = at[ids[at] < n][:BATCH]
    before = np.stack([ids[at - k] for k in (4, 3, 2, 1)], 1)
    hidden = np.zeros(len(at), bool)  # by a start or an unknown word nearer to the word
    for k in (3, 2, 1, 0):
        before[hidden, k] = UNKNOWN
        hidden |= before[:, k] >= n
    return ids[at].astype(np.int64), before.astype(np.int64)


net = Net().to(device)
optimizer = torch.optim.Adam(net.parameters(), lr=2e-3)
began = time.time()
for step in range(1, steps + 1):
    for g in optimizer.param_groups:
        g["lr"] = 2e-3 * min(1, step / 200) * (1 - 0.97 * step / steps)
    t, before = batch()
    right = torch.zeros(len(t), dtype=torch.long, device=device)
    target = torch.tensor(t, device=device)
    e = net.expected(torch.tensor(before, device=device))
    o, b = net.words(target)
    own = (e * o).sum(-1, keepdim=True) + b[:, None]

    def against(others, shift=0.0):
        others = torch.tensor(others, device=device)
        o2, b2 = net.words(others)
        wrong = (o2 * e[:, None]).sum(-1) + b2 + shift
        return torch.cat([own, wrong.masked_fill((others == target[:, None]) | (others >= n), -1e9)], 1)

    scores = e @ o.T + b
    twice = (target[None] == target[:, None]) & ~torch.eye(len(t), dtype=torch.bool, device=device)
    loss = F.cross_entropy(scores.masked_fill(twice, -1e9), torch.arange(len(t), device=device))
    loss = loss + F.cross_entropy(against(same_beginning(t, 15)), right)
    if near is not None:
        # Two words have different look-alikes; the shift makes as if both had been drawn from one list.
        others = look_alikes(t, 12)
        shift = torch.tensor(log_total[t][:, None] - log_total[others], device=device)
        has = torch.tensor((total[t] > 0).astype(np.float32), device=device)
        loss = loss + (F.cross_entropy(against(others, shift), right, reduction="none") * has).mean()
    optimizer.zero_grad()
    loss.backward()
    optimizer.step()
    if step % 500 == 0:
        print(step, round(loss.item(), 3), f"{time.time() - began:.0f} s", flush=True)


def small(x):
    x = x.detach().cpu().numpy().astype(np.float64)
    scale = np.abs(x).max() / 127
    return np.clip(np.round(x / scale), -127, 127).astype(np.int8), scale


tables = [small(e.weight) for e in (net.before, net.word, net.common)]
with open(sys.argv[4], "wb") as f:
    f.write(struct.pack("<3i", WIDTH, BUCKETS, HIDDEN) + struct.pack("<3f", *(s for _, s in tables)))
    for t, _ in tables:
        f.write(t.tobytes())
    for x in (net.first.weight, net.first.bias, net.second.weight, net.second.bias):
        f.write(x.detach().cpu().numpy().astype("<f4").tobytes())
