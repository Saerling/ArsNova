# Créditos

ArsNova se distribuye bajo la licencia AGPL-3.0 o posterior (ver `LICENSE`). Las piezas tomadas de proyectos GPL-3.0 siguen bajo su licencia y se combinan con la AGPL según la sección 13 de ambas.

- **Mochy Music** — github.com/realidkroo/Mochy-Music (GPL-3.0). De ahí vienen, copiados y adaptados, los archivos de
  `app/src/main/java/com/arsnova/ui/mochy/` (pulsación con rebote, resalte redondeado, inclinación 3D, esquinas
  continuas, interruptor y aparición escalonada), además de la paleta monocroma y la tipografía.
- **BitChord** — github.com/kushagrasinghx/BitChord (GPL-3.0). La ventana de actualización sigue la forma de su
  `UpdateAvailableDialog`, y `ui/bitchord/ContinuousCornerShape.kt` (esquinas continuas) está copiado de ahí.
- **JLaTeXMath** — github.com/opencollab/jlatexmath (GPL-2.0 o posterior, con excepción de enlace) mediante
  `ru.noties:jlatexmath-android` (Apache-2.0): dibuja las fórmulas LaTeX.
- **Filtro 1 €** — Casiez, Roussel y Vogel (CHI 2012), algoritmo público: base de la estabilización del trazo (`ink/OneEuro.kt`, implementación propia).
- **Ramer-Douglas-Peucker** (1972-73) y **ajuste por mínimos cuadrados** de curvas de Bézier: algoritmos públicos usados por el reconocedor de formas (`ink/Shapes.kt`, implementación propia).
- **Jetpack Ink** (androidx.ink, Apache-2.0): evaluado como motor alternativo; no se incluye todavía (ver `docs/motor-tinta.md`).
- **Geist** (Vercel) e **Instrument Serif** — SIL Open Font License 1.1.

El motor de tinta (`ink/Nib.kt`, `ink/Ink.kt`, `ink/InkView.kt`) y los iconos (`ui/ArsIcons.kt`) son código propio.
StarNote, Notewise, FreeNotes, Notability y similares son solo referencias de funciones: su código es cerrado y no se usa.
- **AbelNotes** — github.com/abelnotes/abelnotes (AGPL-3.0). Inspiración para la sincronización con WebDAV/Nextcloud
  con fusión de 3 vías por elemento, la guía del formato de archivo y el papel isométrico. `ink/MathInk.kt` es un port a
  Kotlin de su reconocedor de fórmulas (`lib/features/canvas/data/ink_recognizer/`, AGPL-3.0).
- **Modelo de fórmulas `assets/models/math_ink.ablm`** — de AbelNotes, licencia **CC BY-SA 4.0** (ver su `ml/MODEL_CARD.md`).
  Entrenado con símbolos de HWRT (Martin Thoma, ODbL 1.0, zenodo.org/records/50022), etiquetas LaTeX de MathWriting
  (CC BY-SA 4.0) y escritura del autor de AbelNotes. Se distribuye sin cambios (sha256 `4e247ea7…b24b3`).
- **Jetpack Ink** (androidx.ink, Apache-2.0) para la capa de tinta de baja latencia, **ML Kit Digital Ink Recognition**
  (Google) para leer la escritura a mano y **OkHttp** (Apache-2.0) para hablar con el servidor WebDAV.
- **Decisor de renglones `assets/models/region_router.abnn`** — de AbelNotes (AGPL-3.0, con atribución CC BY 4.0 al
  conjunto CGHD de DFKI, zenodo.org/records/15333233). `ink/Router.kt` es un port a Kotlin de su
  `packages/circuit_engine/src/region_router.c` y de la parte de `abnn.c` que usa este modelo; las pruebas
  (`RouterTest`, datos de su `test/fixtures/region_router`) comprueban que da lo mismo que el original en C.
