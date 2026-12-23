#!/usr/bin/env python3
"""Cuadernos de ejemplo (inventados) para medir y capturar la app con algo dentro."""
import base64, json, math, random, struct, sys, pathlib
out = pathlib.Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True); random.seed(7)
titulos = ["Termodinámica", "Cálculo", "Fluidos", "Orgánica", "Apuntes", "Economía"]
colores = [-14906177, -14710182, -7452462, -2537441, -12895429, -4964695]
for n, titulo in enumerate(titulos):
    pags = []
    for p in range(8):
        trazos = []
        for r in range(22):
            for w in range(9):
                x0 = 120 + w * 190; y0 = 180 + r * 118
                pts = []
                for i in range(40):
                    pts += [x0 + i * 3.6 + 14 * math.sin(i / 2 + w), y0 + 30 * math.sin(i / 3 + r) + random.random(), 0.55]
                trazos.append({"id": n * 10**7 + p * 10**5 + r * 100 + w + 1, "color": -14935016, "width": 4.2,
                               "pts": base64.b64encode(struct.pack("<%df" % len(pts), *pts)).decode(), "t": 1})
        pags.append({"id": n * 100 + p + 1, "template": "LINED", "strokes": trazos})
    nb = {"id": f"00000000-0000-0000-0000-00000000000{n}", "title": titulo, "cover": colores[n], "template": "LINED",
          "updated": 1766000000000 + (6 - n) * 3600000, "pages": pags, "pattern": n % 3}
    (out / f"{nb['id']}.json").write_text(json.dumps(nb))
