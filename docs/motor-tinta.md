# Motor de tinta: estado y migración posible a Jetpack Ink

## Hoy
Motor propio en `app/src/main/java/com/arsnova/ink`:
- `Nib.kt`: geometría del trazo (presión con inercia, afinado de puntas, Catmull-Rom, unión de piezas convexas). Se puede construir por tramos (`addRange`) y sabe qué parte del trazo ya es definitiva (`nodes(..., stable)`).
- `Ink.kt`: pinceles (bolígrafo continuo, en guiones o en puntos, pluma, pluma suave, lápiz con grano e inclinación, rotulador, pincel, caligrafía, resaltador, cinta; monolínea, crayón y acuarela solo se dibujan en notas antiguas) y el trazo en curso incremental (`Ink.Live`: la parte seca se guarda, cada cuadro solo arma la cola).
- `InkView.kt`: entrada (puntos históricos, predicción `androidx.input:motionprediction`, `requestUnbufferedDispatch`, rechazo de palma, `FLAG_CANCELED`), cachés en bitmap por página, repintado de la zona sucia, deshacer/rehacer.
- `Shapes.kt`: reconocimiento al mantener el lápiz (elipse/círculo, rectángulo/cuadrado, triángulo, polígonos 5-8, flecha, línea quebrada, curva) y regla de 15°.

## Capa de baja latencia (ya integrada, opcional)
Ajustes › Lápiz › «Tinta de baja latencia». Un `InProgressStrokesView` (androidx.ink 1.0.0) va encima de `InkView` dentro del mismo `FrameLayout` y recibe los mismos `MotionEvent` que el motor propio (con la predicción). Solo pinta la tinta húmeda de bolígrafo y pluma (`StockBrushes.pressurePen`) y de monolínea y rotulador (`marker`); al soltar, el trazo se guarda en nuestro formato y la capa lo retira dos cuadros después. Si el trazo se endereza a figura, pasa a borrador, es la palma o el estabilizador está alto, la capa se descarta y sigue el motor propio. Falta medir en la tablet con vídeo a 240 fps.

## Por qué no se migró del todo a androidx.ink
`androidx.ink` 1.0.0 es estable (dic. 2025) y la rama 1.1.0-alpha añade pinceles programables, serialización de mallas y arreglos de inclinación. Aporta `InProgressStrokesView` (front buffer de baja latencia) y geometría para borrador y lazo. No se adopta todavía porque:
1. Formato: guarda `StrokeInputBatch` + `BrushFamily`; las notas actuales (puntos x, y, presión en base64 + estilo) habría que convertirlas al abrir, y los estilos propios (cinta, acuarela, discontinua, caligrafía de plumilla) no tienen equivalente directo.
2. Riesgo: cambiaría a la vez el dibujo en vivo, el borrador, el lazo, el deshacer y la exportación; no se puede medir latencia ni el M-Pencil sin la tablet.
3. Lo más valioso (predicción de movimiento, despacho sin búfer, trazo seco/húmedo) ya está en el motor propio.

## Plan de migración (cuando se pueda probar en la tablet)
1. Añadir `androidx.ink:ink-authoring`, `ink-brush`, `ink-strokes`, `ink-rendering` (misma versión) y `androidx.graphics:graphics-core`.
2. Solo para el trazo en curso: poner un `InProgressStrokesView` encima de `InkView`, alimentarlo con los mismos `MotionEvent` y, al terminar (`onStrokesFinished`), convertir el `Stroke` de Ink a nuestro `Stroke` (x, y, presión de su `StrokeInputBatch`) y dibujarlo con `Ink.drawStroke`. Así se gana el front buffer sin tocar el formato.
3. Mapear pinceles: bolígrafo → `StockBrushes.pressurePen`, rotulador → `marker`, resaltador → `highlighter`; el resto se queda con el motor propio.
4. Medir con un vídeo a 240 fps en la tablet; si mejora, pasar el resto de pinceles con `BrushFamily` propios.
5. Mantener la lectura del formato actual con la prueba `EstabilidadTest.abreNotasAntiguas`.

## Borrado (`Borrado.kt`)
- El borrador barre una cápsula entre muestra y muestra (no deja saltos al ir rápido); el de píxel corta justo en el borde del círculo, contando el grosor del trazo.
- Tachar para borrar: bolígrafo, pluma o pluma suave, al menos cinco pasadas sobre lo escrito. Se apaga en el panel del lápiz.

## Grafito y portapapeles de tinta

- El lápiz de grafito se pinta en pasadas translúcidas (`Nib.capasGrafito`): la primera cubre todo el trazo y las demás solo los tramos donde se apretó más. Así oscurece con la presión, sin modos de mezcla (sirve al exportar a PDF).
- El grano tiene "diente de papel": algunos puntos casi no toman grafito.
- Con el lazo: Copiar y Cortar guardan la selección; Pegar la pone en el centro de lo que se ve, también en otra hoja u otro cuaderno (las imágenes se copian con el nombre del cuaderno destino).
- Pluma suave (estilo 14): cuerpo lleno y puntas redondas, sin afinado marcado.
- Lazo: Agrupar/Desagrupar (campo opcional `grupo` del trazo), Al frente y Atrás.

## Ventana de zoom y regla (`ZoomBox.kt`, `Ruler.kt`)
- Ventana de zoom: panel abajo (28 % del alto) con la zona marcada en la hoja; la esquina azul la arrastra. Un trazo que termina pasado el 80 % del panel la avanza tras 0,7 s. Botones: aumento, atrás, adelante, renglón nuevo y cerrar.
- Regla: se arrastra por el centro y se gira con el tirador (se pega cada 15°). Un trazo que empieza junto a un borde sigue ese borde.

## Bolígrafo como en StarNote (23 dic)
- Grosor en milímetros (hoja de 210 mm = 1404 unidades). De fábrica 0,40 mm; atajos 0,30 · 0,40 · 0,60 mm.
  0,40 mm es el grosor del 89 % de los trazos en las notas de StarNote del usuario (campo 5 = 4,726 a 300 ppp).
- Estabilización sin retraso (`Estabilizar.kt`): la punta queda bajo el lápiz y se asienta lo que va detrás.
  De fábrica 50 %. Solo por encima del 70 % se suma la "cuerda" con arrastre.
- La capa de baja latencia vuelve a usarse con el bolígrafo (la sensibilidad de fábrica de 15 % la había apagado).
- Guiones: tramo y hueco de 3 grosores (la medida de las líneas discontinuas guardadas por StarNote).
