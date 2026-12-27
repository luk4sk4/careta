# El laboratorio

Escrito el 27 de diciembre de 2026. Es la apuesta 1 de [PLAN.md](../PLAN.md).

## Qué pregunta contesta

> Un experto recibe una foto que dice venir de un Galaxy S24. ¿Puede saber si es de verdad o si la hizo Careta?

La respuesta es un número de 0 a 100 por versión. **100: acierta lo mismo que tirando una moneda. 0: acierta siempre.** Con él se ve
si un cambio protege más o menos que antes, sin fiarse de la impresión de nadie.

## Resultado

| Versión | Nota | Con qué se midió |
|---|---|---|
| 1.5 | 7 ± 2 | Este laboratorio. En su primera forma le ponía 9 ± 3 |
| **La próxima** | **76 ± 10** | 839 fotos reales descritas y 85 archivos, de 15 móviles; copias a partir de 980 fotos de 183 personas |

**Examen con gente nueva.** Las reglas de la app se aprendieron mirando casi las mismas fotos con las que se pone la nota, así que 76 puede ser optimista. Para
comprobarlo se bajaron descripciones de fotógrafos que no se habían mirado. Solo salieron 21 fotos que sirvan, de 15 personas:

- Las reglas se cumplen en 51 de 52 comprobaciones. Falla el brillo de un S22, que también entre las conocidas tiene alguna foto suelta así.
- El ataque a los valores da 54 ± 17 con las 12 fotos de los tres móviles que tienen al menos tres personas nuevas (S24, S23 y A35). Son demasiado pocas para
  confirmar el 76 o desmentirlo.
- De los Pixel solo hay una foto nueva, así que sus reglas están casi sin examinar.

| Control | Resultado |
|---|---|
| Fotos reales que se hacen pasar por copias (tendría que dar 100) | 99 en formato, 83 en valores |
| Siete fallos de formato puestos a propósito (tendría que dar 0) | De 13 a 22 |
| Cuatro fallos en los valores puestos a propósito | De 0 a 16 |

El margen es ancho porque hay pocos fotógrafos por móvil. La nota de un móvil suelto (59 el A54, 100 el S23) dice poco; la media, bastante más.

## Qué delataba a la 1.5 y cómo escribe cada móvil

Las reglas están en `core/Meter.kt` y salen de miles de fotos con licencia libre. La copia solo toma de la original **cuánta luz había**, movida un poco al azar, y
reparte el resto como lo haría su móvil. Así tampoco se puede volver a la original buscando sus mismos números.

1. **ISO.** De día, cada móvil se queda en su ISO más bajo y solo cambia el tiempo: 25 en el S24 y el S23, 50 en el S21, 40 en el A54, 32 en el A35, 50 en el A34.
   Los Pixel usan cualquier número entero de un margen propio, como de 18 a 27 en el 9. El S22 europeo dice 50 aunque usara 20, y se le nota en el brillo.
2. **Brillo.** Cada Samsung lo anota con su desviación: el A34 unos 2 puntos de más y en décimas, el A35 entre medio punto y dos de menos. El S21 con Android 11 lo escribía
   multiplicado por 2,56. En los Pixel cuadra a la centésima con el tiempo, el ISO y la apertura. Los Samsung lo dejan en blanco cuando saldría negativo.
3. **Milésimas de segundo.** Los Samsung no las anotan hasta Android 13. En Android 12, además, escriben la velocidad como logaritmo.
4. **Exposición.** Desde One UI 7 (primavera de 2025), los Samsung la escriben en nanosegundos: `2296731/1000000000` en vez de `1/435`. En los Pixel es siempre
   un número entero de líneas del sensor, de 6,3 microsegundos en el 9 y 42,8 en el 6a.
5. **Enfoque.** La lente de un Pixel se mueve a pasos, así que solo existen ciertas distancias. El 6a nunca dice "infinito".
6. **Giro.** Un Samsung guarda la foto vertical tumbada y anota que hay que girarla. Las copias de fotos ya giradas por otro móvil salían de pie.
7. **Miniatura.** Hasta Android 12 los Samsung parten las imágenes en cuatro partes iguales, y después la primera lleva un cuadro más. Si la miniatura no cabe, no la ponen;
   Careta ponía una escrita de otra forma.

**Una corrección.** La primera versión de este documento decía que la miniatura del S21 llevaba los bloques en otro orden. Era un fallo del laboratorio: su imagen de
prueba tenía tanto grano que la miniatura no cabía. Ahora pesan de 37 a 62 KB, como las reales (de 25 a 64). También comparaba a los Galaxy europeos con los
americanos, que llevan otro chip y otro ISO, y no miraba si una foto vertical estaba tumbada.

## Qué falta

- **Pocas fotos.** El A34, el A35 y el S22 aún no tienen archivos de tres personas de la misma época, y el OnePlus 11 solo tiene fotos de dos personas: ahí
  falta esa parte de la nota.
- **La miniatura de los Pixel.** En las fotos reales su lado largo va de 271 a 511 puntos y no sabemos de qué depende; en las copias es casi siempre 510.
- **OnePlus y Xiaomi** siguen con las reglas de antes, porque no hay fotos de las que aprender. El Xiaomi saca 0 en formato y ya no se da a identidades nuevas.
- **Los bloques privados** del fabricante. Sin ellos, quien los busque distingue todas las copias de Samsung y al menos la mitad de las de Pixel. Van fuera de la nota.

## Qué había y qué faltaba

`tools/delator.py` compara una copia con fotos reales del mismo móvil y lista las diferencias. Tres pruebas de hoy marcan el diseño:

1. **Las fotos reales también "fallan".** De 54 fotos reales comparadas con otras de su mismo móvil, 44 tienen alguna diferencia: tablas
   de compresión que cambian de una foto a otra, o campos que solo a veces están. Contar diferencias sin más castigaría a las copias
   por parecerse a las reales. Hay que juzgar a las reales igual y comparar.
2. **Hay miles de fotos descritas, no unas 60.** Commons da los metadatos sin bajar la foto. De las 174 que tenemos de las dos formas,
   173 dan los mismos números y a la otra le falta una fecha en la descripción. Con miles se puede entrenar un clasificador; con 60, no.
3. **Casi todos los móviles añaden bloques privados del fabricante** que Careta no inventa a propósito (ver "Lo que Careta no hará" en el
   plan). Quien los busque distingue la copia siempre. Eso no se arregla con código, así que va aparte y a la vista.

## Cómo se mide

Tres ataques. Cada uno da un acierto (AUC: la probabilidad de que, ante una copia y una foto real, sepa cuál es cuál) y se pasa a puntos con la
fórmula de [SDMetrics](https://docs.sdv.dev/sdmetrics/data-metrics/metrics-in-beta/detection-single-table): `200 × (1 − AUC)`, y 100 si el AUC baja de 0,5.

| Ataque | Mira | Con qué | Cómo |
|---|---|---|---|
| **Formato** | Orden de los bloques, tablas, códigos Huffman, tipos y unidades de cada campo, miniatura | Archivos reales | `delator`. Se aparta una foto real y se juzgan ella y las copias contra **las mismas** fotos restantes. El experto conoce Careta, porque su código es público: ha hecho copias y sabe qué diferencias tienen ellas y no las reales |
| **Valores** | Qué números escribe: ISO, exposición, brillo, milisegundos, enfoque… y si encajan entre sí | Descripciones de Commons | Un bosque aleatorio por móvil, que siempre se examina con fotógrafos que no ha visto. Solo se comparan fotos del mismo examen |
| **Bloques privados** | Si faltan los bloques que ese móvil siempre pone | Archivos reales | Se cuenta. **No entra en la nota**: es un límite conocido |

La nota de un móvil es la **peor** de formato y valores, porque un experto elige el ataque que mejor funciona. La nota de la versión es la media de
los móviles que reciben las identidades nuevas.

## Cómo no engañarnos

Un laboratorio que siempre da buena nota no sirve. Estas reglas están para eso:

- **Fotógrafos separados.** Un clasificador puede aprender que "esta persona hace fotos de noche". Las fotos de una persona, y las copias hechas
  a partir de ellas, están siempre en el mismo lado: o entrenan o examinan. Y nadie aporta más de 15 fotos por móvil.
- **Copias de fotos verdaderas.** Las copias salen de la exposición, ISO, giro, tamaño y fecha de fotos reales de *otros* móviles, como pasa en la
  vida real: tu móvil es uno y el de la identidad es otro.
- **La misma época.** Los móviles cambian su forma de escribir. Un Samsung, por ejemplo, no anotaba las milésimas hasta Android 13. Las copias de cada
  móvil llevan fechas de los mismos meses que sus fotos reales; si no, se castigaría a la copia por ser más nueva.
- **Control limpio.** Se repite el ataque con fotos reales en los dos lados, separadas por fotógrafo. Tiene que salir cerca de 100. Lo que
  falte es ruido de la medida: ni una app perfecta sacaría más.
- **Control sucio.** Se estropean fotos reales a propósito (una compresión de aplicación, un ISO imposible, un brillo que no cuadra…) y se
  hacen pasar por copias. Cada fallo tiene que hundir la nota. Si uno no lo hace, el laboratorio está ciego ahí. Se hace con fotos reales y
  no con copias para que el control valga igual cuando las copias sean malas y cuando sean buenas.
- **Los ajustes se eligen con los controles.** Nunca mirando la nota de Careta: sería elegir el ataque que mejor la deja.
- **Mismas gafas.** Solo se usan campos que se leen igual en el archivo y en la descripción de Commons. Si no, el clasificador distinguiría
  la forma de leer, no la foto.
- **El código de la app.** Las copias las monta el mismo código que en el móvil, no una imitación. Para eso, el montaje pasa de `media/` a `core/`.
- **Margen de error.** Cada nota lleva el suyo, sorteando fotógrafos. Con pocas fotos será ancho, y se verá.

## Piezas

```
pruebas/fotos ──> tools/lab.py collect ──> lab/real.json, sources.tsv, months.tsv     (a mano, cuando haya fotos nuevas)
                                                     │
core/ ──> gradlew -p core-tests copies ──> core-tests/build/copies/*.jpg      (en cada cambio)
                                                     │
                                       tools/lab.py score ──> tabla y lab/score.json
```

- **`collect`** resume las fotos reales en tres archivos pequeños que sí van en el repositorio, porque GitHub no tiene `pruebas/`. Solo lo que se
  mide: ni imágenes, ni nombres, ni lugares, ni días ni horas: de cada foto real se guarda como mucho el mes. Los fotógrafos son un número.
- **`copies`** hace copias con `core/`: unas enteras, para el formato, y muchas con una imagen mínima, para los valores.
- **`score`** ataca, imprime la tabla y las pistas que más ayudan, y compara con la nota guardada.

En GitHub se ejecuta con cada subida. **Falla si la nota baja más de 3 puntos, o la de un móvil más de 15,** respecto a `lab/score.json`. Cuando sube, se guarda la nueva en el mismo
cambio, así que el historial de ese archivo es el de la protección.

Dependencias: `scikit-learn` para el bosque y la separación por fotógrafo. Está muy probada, y escribirla a mano añadiría errores justo donde no se
pueden ver. Solo la usa el laboratorio; la app no cambia.

## Qué queda fuera, y por qué

| | Por qué no ahora |
|---|---|
| Vídeo | Solo tenemos dos grabaciones originales con las que comparar, una de un Samsung y otra de un Pixel |
| Huella del sensor y lugar según una IA | Miran la imagen, no el archivo. Son otro ataque y necesitan fotos enteras y modelos grandes |
| Muchas copias juntas de una identidad | Es la etapa "Identidades" del plan |
| Copias que no ocupan la foto entera del móvil | Las guarda el codificador de Android, que no existe en el ordenador. Ya las cubren los tests de la app |

## Hecho cuando

1. Hay una nota para la 1.5, con sus dos controles bien.
2. GitHub la calcula con cada cambio y se queja si baja.
3. La lista de pistas dice qué arreglar primero.

El objetivo del plan (que un clasificador acierte poco más que una moneda) queda así: **80 puntos o más** en la nota, que es acertar 6 de cada 10 veces,
con los bloques privados contados aparte. No es más porque las propias fotos reales se quedan entre 83 y 88 en el ataque a los valores.

## Referencias

- [Lopez-Paz y Oquab, 2017](https://arxiv.org/abs/1610.06545): entrenar un clasificador para saber si dos grupos de datos son iguales.
- [SDMetrics](https://docs.sdv.dev/sdmetrics/data-metrics/metrics-in-beta/detection-single-table): la misma idea para datos inventados, y la fórmula de la nota. Avisa de que
  la nota depende del clasificador: otro mejor podría acertar más.
- [Kee, Johnson y Farid, 2011](https://farid.berkeley.edu/downloads/publications/tifs11a.pdf): tablas, códigos Huffman, miniatura y metadatos distinguen las cámaras.
