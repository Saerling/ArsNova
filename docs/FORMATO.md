# Formato de los cuadernos de ArsNova

Inspirado en la guía de formato de AbelNotes: los cuadernos son archivos abiertos, legibles por cualquier programa, sin cifrar.

## Dónde viven

En la tablet, en la carpeta interna de la app (`files/nb/`):

| Archivo | Qué es |
|---|---|
| `<id>.json` | El cuaderno completo (JSON, UTF-8). `<id>` es un UUID. |
| `<id>.bak` | El guardado anterior, por si el principal se daña. |
| `<id>.png` | Miniatura de la primera página. |
| `<id>-<n>.jpg` | Fondo de la página `n` de un PDF importado. |
| `index.json` | Lista de cuadernos (título, fecha, texto para buscar). Se reconstruye sola si falta. |

«Exportar todo» en Ajustes mete todo eso en un `.zip`.

## El cuaderno (`Notebook`)

| Campo | Tipo | Notas |
|---|---|---|
| `id` | texto | UUID |
| `title` | texto | |
| `cover` | entero | color ARGB de la tapa |
| `template` | texto | plantilla por defecto de las páginas nuevas |
| `updated` | entero | milisegundos desde 1970 |
| `pages` | lista de `Page` | en orden |
| `recs` | lista | grabaciones de audio: `file`, `start`, `dur` |
| `pattern`, `folder` | | dibujo de la tapa y carpeta |

## La página (`Page`)

| Campo | Notas |
|---|---|
| `id` | entero único (se usa para fusionar al sincronizar) |
| `template` | `BLANK`, `LINED`, `GRID`, `DOTS`, `CORNELL`, `MUSIC`, `HEX`, `MM`, `ISO`… |
| `strokes` | trazos, en el orden en que se pintan |
| `items` | texto (`kind` 0), imagen (1) o fórmula LaTeX (2, el código va en `text`) |
| `bg` | archivo de fondo (PDF importado) |
| `paper`, `spacing` | color del papel y separación de líneas (`-1` / `0` = por defecto) |
| `ocr`, `lines` | texto reconocido de la escritura a mano y dónde está cada renglón (para buscar) |
| `tex` | versión LaTeX de la página |

La hoja mide 1404 × 1872 unidades (`Ink.PAGE_W` × `Ink.PAGE_H`).

## El trazo (`Stroke`)

| Campo | Notas |
|---|---|
| `id` | entero único |
| `color` | ARGB |
| `width` | grosor base |
| `style` | 0 bolígrafo, 1 pluma, 2 lápiz, 3 pincel, 4 monolínea, 5 rotulador, 6 resaltador, 7 caligrafía, 8 neón, 9 acuarela, 10 puntillismo, 11 cinta, 12 crayón, 13 discontinua |
| `pts` | puntos `x, y, presión` como `float32` little-endian en base64 |
| `hl`, `hid`, `fill`, `tilt`, `t` | resaltador, cinta tapada, relleno de figura, inclinación, momento (para el audio) |

Los campos que faltan toman su valor por defecto: las notas antiguas siempre se abren (prueba `EstabilidadTest.abreNotasAntiguas`).

## En el servidor (sincronización WebDAV)

```
<tu carpeta>/ArsNova/manifest.json    { "nb": { "<id>": { "rev": "<sha1>", "del": false, "t": <fecha> } }, "files": [...] }
<tu carpeta>/ArsNova/<id>.json        el mismo JSON de arriba
<tu carpeta>/ArsNova/files/<nombre>   fondos, imágenes y audios
```

Al sincronizar, cada lado se compara con la última versión que ambos tenían. Si cambió uno solo, se copia; si cambiaron los dos, se fusionan página por página y trazo por trazo (`data/Merge.kt`).
