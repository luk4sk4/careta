# El laboratorio: diseño

Escrito el 27 de diciembre de 2026, con la versión 1.5. Es la apuesta 1 de [PLAN.md](../PLAN.md).

## Qué pregunta contesta

> Un experto recibe una foto que dice venir de un Galaxy S24. ¿Puede saber si es de verdad o si la hizo Careta?

La respuesta es un número de 0 a 100 por versión. **100: acierta lo mismo que tirando una moneda. 0: acierta siempre.** Con él se ve
si un cambio protege más o menos que antes, sin fiarse de la impresión de nadie.

## Qué había y qué faltaba

`tools/delator.py` compara una copia con fotos reales del mismo móvil y lista las diferencias. Tres pruebas de hoy marcan el diseño:

1. **Las fotos reales también "fallan".** De 54 fotos reales comparadas con otras de su mismo móvil, 44 tienen alguna diferencia: tablas
   de compresión que cambian de una foto a otra, o campos que solo a veces están. Contar diferencias sin más castigaría a las copias
   por parecerse a las reales. Hay que juzgar a las reales igual y comparar.
2. **Hay miles de fotos descritas, no unas 60.** Commons da los metadatos sin bajar la foto. En 93 archivos que tenemos de las dos formas,
   los campos de disparo coinciden casi siempre. Con miles se puede entrenar un clasificador; con 60, no.
3. **Casi todos los móviles añaden bloques privados del fabricante** que Careta no inventa a propósito (ver "Lo que Careta no hará" en el
   plan). Quien los busque distingue la copia siempre. Eso no se arregla con código, así que va aparte y a la vista.

## Cómo se mide

Tres ataques. Cada uno da un acierto (AUC: la probabilidad de que, ante una copia y una foto real, sepa cuál es cuál) y se pasa a puntos con la
fórmula de [SDMetrics](https://docs.sdv.dev/sdmetrics/data-metrics/metrics-in-beta/detection-single-table): `200 × (1 − AUC)`, y 100 si el AUC baja de 0,5.

| Ataque | Mira | Con qué | Cómo |
|---|---|---|---|
| **Formato** | Orden de los bloques, tablas, códigos Huffman, tipos y unidades de cada campo, miniatura | Archivos reales | `delator`. Se aparta una foto real y se juzgan ella y las copias contra **las mismas** fotos restantes. Gana quien tenga menos diferencias |
| **Valores** | Qué números escribe: ISO, exposición, brillo, milisegundos, enfoque… y si encajan entre sí | Descripciones de Commons | Un bosque aleatorio por móvil, que siempre se examina con fotógrafos que no ha visto |
| **Bloques privados** | Si faltan los bloques que ese móvil siempre pone | Archivos reales | Se cuenta. **No entra en la nota**: es un límite conocido |

La nota de un móvil es la **peor** de formato y valores, porque un experto elige el ataque que mejor funciona. La nota de la versión es la media de
los móviles que reciben las identidades nuevas.

## Cómo no engañarnos

Un laboratorio que siempre da buena nota no sirve. Estas reglas están para eso:

- **Fotógrafos separados.** Un clasificador puede aprender que "esta persona hace fotos de noche". Las fotos de una persona, y las copias hechas
  a partir de ellas, están siempre en el mismo lado: o entrenan o examinan. Y nadie aporta más de 15 fotos por móvil.
- **Copias de fotos verdaderas.** Las copias salen de la exposición, ISO, giro, tamaño y fecha de fotos reales de *otros* móviles, como pasa en la
  vida real: tu móvil es uno y el de la identidad es otro.
- **Control limpio.** Se repite el ataque con fotos reales en los dos lados, separadas por fotógrafo. Tiene que salir cerca de 100. Lo que
  falte es ruido de la medida, y se enseña al lado de la nota.
- **Control sucio.** Se estropean copias a propósito (una compresión de aplicación, un ISO imposible, un brillo que no cuadra…). Cada
  fallo tiene que hundir la nota. Si uno no lo hace, el laboratorio está ciego ahí.
- **Mismas gafas.** Solo se usan campos que se leen igual en el archivo y en la descripción de Commons. Si no, el clasificador distinguiría
  la forma de leer, no la foto.
- **El código de la app.** Las copias las monta el mismo código que en el móvil, no una imitación. Para eso, el montaje pasa de `media/` a `core/`.
- **Margen de error.** Cada nota lleva el suyo, sorteando fotógrafos. Con pocas fotos será ancho, y se verá.

## Piezas

```
pruebas/fotos ──> tools/lab.py collect ──> lab/real.json, lab/sources.tsv     (a mano, cuando haya fotos nuevas)
                                                     │
core/ ──> gradlew -p core-tests copies ──> core-tests/build/copies/*.jpg      (en cada cambio)
                                                     │
                                       tools/lab.py score ──> tabla y lab/score.json
```

- **`collect`** resume las fotos reales en dos archivos pequeños que sí van en el repositorio, porque GitHub no tiene `pruebas/`. Solo lo que se
  mide: ni imágenes, ni nombres, ni lugares, ni la hora exacta. Los fotógrafos son un número.
- **`copies`** hace copias con `core/`: unas enteras, para el formato, y muchas con una imagen mínima, para los valores.
- **`score`** ataca, imprime la tabla y las pistas que más ayudan, y compara con la nota guardada.

En GitHub se ejecuta con cada subida. **Falla si la nota baja más que el margen** respecto a `lab/score.json`. Cuando sube, se guarda la nueva en el mismo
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

El objetivo del plan (que un clasificador acierte poco más que una moneda) queda así: **90 puntos o más** en la nota, con los bloques privados
contados aparte.

## Referencias

- [Lopez-Paz y Oquab, 2017](https://arxiv.org/abs/1610.06545): entrenar un clasificador para saber si dos grupos de datos son iguales.
- [SDMetrics](https://docs.sdv.dev/sdmetrics/data-metrics/metrics-in-beta/detection-single-table): la misma idea para datos inventados, y la fórmula de la nota. Avisa de que
  la nota depende del clasificador: otro mejor podría acertar más.
- [Kee, Johnson y Farid, 2011](https://farid.berkeley.edu/downloads/publications/tifs11a.pdf): tablas, códigos Huffman, miniatura y metadatos distinguen las cámaras.
