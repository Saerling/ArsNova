"""Convierte el modelo de la app (math_ink.ablm) en un checkpoint de PyTorch para seguir entrenándolo con
ml/src/train.py --init-from de AbelNotes. También deja vocab.json y meta.json en la carpeta de caché.

uso: python ablm_a_pt.py math_ink.ablm --src abelnotes/ml/src --out base.pt --cache cache
"""
import argparse, json, struct, sys
from pathlib import Path
import numpy as np

ap = argparse.ArgumentParser()
ap.add_argument("ablm", type=Path)
ap.add_argument("--src", type=Path, required=True, help="carpeta ml/src de AbelNotes")
ap.add_argument("--out", type=Path, default=Path("base.pt"))
ap.add_argument("--cache", type=Path, default=Path("cache"))
a = ap.parse_args()
sys.path.insert(0, str(a.src))
import torch
from model import Config, InkToLatex

b = a.ablm.read_bytes()
assert b[:4] == b"ABLM", "no es un archivo ABLM"
jl = struct.unpack("<I", b[8:12])[0]
h = json.loads(b[12:12 + jl]); start = 12 + jl
raw = dict(h["config"]); raw["stem_strides"] = tuple(raw["stem_strides"])
cfg = Config(**raw)
model = InkToLatex(cfg)
sd = {}
for t in h["tensors"]:
    dt = {"f16": np.float16, "f32": np.float32, "i32": np.int32}[t["dtype"]]
    arr = np.frombuffer(b, dtype=dt, count=int(np.prod(t["shape"])), offset=start + t["offset"]).reshape(t["shape"])
    sd[t["name"]] = torch.from_numpy(arr.astype(np.float32))
missing, unexpected = model.load_state_dict(sd, strict=False)
missing = [m for m in missing if m != "decoder.head.weight"]  # atada a la tabla de entrada
assert not missing and not unexpected, f"no cuadran: faltan {missing}, sobran {unexpected}"
torch.save({"model": model.state_dict(), "config": {**h["config"]}, "epoch": 0}, a.out)
a.cache.mkdir(parents=True, exist_ok=True)
(a.cache / "vocab.json").write_text(json.dumps({"itos": h["vocab"]}, ensure_ascii=False, indent=1))
tr = a.cache / "train"; tr.mkdir(exist_ok=True)
(tr / "meta.json").write_text(json.dumps({"split": "train", "n_samples": 0, "n_features": cfg.n_features, "step": 0.05,
                                          "max_points": 4096, "max_tokens": cfg.max_target_len}, indent=1))
print(f"{a.out}: {sum(p.numel() for p in model.parameters()) / 1e6:.2f}M parámetros, vocabulario {len(h['vocab'])}")
