"""Crea una partición base mínima (una muestra) para build_user_cache.py cuando no se mezclan datos sintéticos
(--mathwriting 0): el guion abre la partición base aunque no tome nada de ella."""
import json, sys
from pathlib import Path
import numpy as np
cache = Path(sys.argv[1]); d = cache / "base"; d.mkdir(parents=True, exist_ok=True)
meta = json.loads((cache / "train" / "meta.json").read_text())
np.zeros((4, meta["n_features"]), np.float16).tofile(d / "points.f16")
np.array([1, 9, 2], np.int16).tofile(d / "target.i16")
np.save(d / "point_off.npy", np.array([0, 4], np.int64)); np.save(d / "target_off.npy", np.array([0, 3], np.int64))
(d / "meta.json").write_text(json.dumps({**meta, "split": "base", "n_samples": 1}))
print("partición base vacía en", d)
