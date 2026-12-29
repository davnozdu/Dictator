#!/usr/bin/env python3
"""
export.py <checkpoint of train.py> <net.bin>

Writes the network as GlideNet.load reads it: "GLN1", width, blocks, inputs, outputs, the kernel and dilation of
every block, then all weights as 16-bit floats. The batch normalisation is folded into the convolution before it.
"""
import struct
import sys

import numpy as np
import torch

checkpoint = torch.load(sys.argv[1], map_location="cpu")
kernels, sd = checkpoint["ks"], checkpoint["sd"]
d, inputs = sd["inp.weight"].shape[:2]
out = []


def add(weights):
    out.append(np.asarray(weights, np.float32).ravel())


add(sd["inp.weight"].permute(2, 1, 0))
add(sd["inp.bias"])
for i in range(len(kernels)):
    p = f"b.{i}."
    gain = sd[p + "n.weight"] / torch.sqrt(sd[p + "n.running_var"] + 1e-5)
    add((sd[p + "dw.weight"][:, 0] * gain[:, None]).T)
    add((sd[p + "dw.bias"] - sd[p + "n.running_mean"]) * gain + sd[p + "n.bias"])
    for q in ("p1", "p2"):
        add(sd[p + q + ".weight"][:, :, 0].T)
        add(sd[p + q + ".bias"])
add(sd["out.weight"][:, :, 0].T)
add(sd["out.bias"])

weights = np.concatenate(out)
assert abs(weights).max() < 6e4
with open(sys.argv[2], "wb") as f:
    f.write(b"GLN1" + struct.pack("<4i", d, len(kernels), inputs, sd["out.weight"].shape[0]))
    for kernel in kernels:
        f.write(struct.pack("<2i", *kernel))
    f.write(weights.astype("<f2").tobytes())
print(len(weights), "weights")
